package org.apvgakasinay.media;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.apvgakasinay.media.StoredFiles.Held;
import org.apvgakasinay.media.StoredFiles.Inventory;

/**
 * Clears a directory of the storage service of files that are no stored file of its kind,
 * without ever being able to clear it of the stored files themselves. Each kind of file (payment
 * evidence, the photos of the team) runs its own sweep with its own rows, and says what a run
 * did in its own log line and audit record ({@link #report}).
 *
 * <p>A row and its file are written, and removed, one after the other, so a failure between the
 * two can leave a file by itself. The sweep decides from the database, and that is its danger:
 * started against the wrong database, or an empty one, or after the files were restored before
 * their rows, the database knows none of the files. So:
 *
 * <ul>
 * <li><b>Own files only.</b> Only what the storage service wrote, recognised by place and name
 *     ({@link StoredFiles#inventory}), is ever looked at.
 * <li><b>Three kinds of file.</b> A file whose row says it is stored is never touched. A file
 *     whose row says it is gone is deleted at once, and so is an old partial file. A file the
 *     database does not know is the uncertain kind.
 * <li><b>A mass removal is refused.</b> When the database has no row of this kind at all, or
 *     the unknown files are more than the bound, the run touches no unknown file and no held
 *     file. {@link #runAccepting} lets one such run pass on purpose.
 * <li><b>Held before deleted.</b> An unknown file is moved to the holding area and deleted only
 *     after the days of its {@link Bounds}; the next run puts it back if the database has come
 *     to know it.
 * <li><b>Work in progress is not swept.</b> A file younger than {@link #GRACE}, or one being
 *     attached right now ({@link StoredFiles#attaching}), is left alone.
 * </ul>
 */
public abstract class GuardedSweep {

    /** A file is left alone this long after it was written: an upload writes its file before its row. */
    public static final Duration GRACE = Duration.ofHours(1);

    /** What the database says of the files of this kind. */
    public interface Rows {

        /** How many rows of this kind the database has, of files stored or gone. */
        long count();

        /**
         * Of these keys, those a row has: true when the row says the file is gone, false when it
         * is stored. A key that is not in the answer is one the database does not know.
         */
        Map<String, Boolean> known(List<String> keys);
    }

    /**
     * @param sharePercent the share of the stored files, in percent, that one run may hold
     * @param floor        the number of files one run may always hold, however few are stored
     * @param holdDays     whole days a file stays in the holding area before it is deleted
     */
    public record Bounds(int sharePercent, int floor, int holdDays) {
    }

    /** Why a run would hold nothing, or null when it would go on. */
    public enum Refusal {
        /** The database has no row of this kind of file at all, and there are files it does not know. */
        NO_ROWS,
        /** The files the database does not know are more than the bound. */
        OVER_BOUND,
        /**
         * The holding area, or a directory in it, is a link or a file instead of a real directory:
         * a file held now would be moved out through it. No override lets such a run pass.
         */
        HOLDING_AREA_UNSAFE
    }

    /**
     * What a run found and did, in counts.
     *
     * @param refusal        why the unknown files were spared, or null
     * @param stored         stored files in the directory, of any age
     * @param bound          how many unknown files a run may hold
     * @param held           unknown files moved to the holding area by this run
     * @param spared         unknown files left where they were because the run was refused
     * @param deletedMarked  files deleted because their row says the file is gone
     * @param deletedPartial partial files deleted
     * @param expired        held files deleted because their time in the holding area was over
     * @param putBack        held files moved back because the database knows them as stored
     * @param holding        files in the holding area when the run ended
     * @param foreign        entries the storage service did not write, left alone
     */
    public record Result(Refusal refusal, int stored, long bound, int held, int spared, int deletedMarked, int deletedPartial,
                         int expired, int putBack, int holding, int foreign, String problem) {

        /** True when the run changed or spared a file, or found the holding area unsafe: such a run is recorded. */
        public boolean worthRecording() {
            return held + spared + deletedMarked + deletedPartial + expired + putBack > 0 || refusal == Refusal.HOLDING_AREA_UNSAFE;
        }
    }

    /** What a run would meet, without changing anything. For the operator who is about to override a refusal. */
    public record Preview(Refusal refusal, int stored, int unknown, long bound, long rows, int holding, int foreign, String problem) {
    }

    private final StoredFiles store;
    private final Rows rows;
    private final Supplier<Instant> clock;
    private final Supplier<Bounds> bounds;

    protected GuardedSweep(StoredFiles store, Rows rows, Supplier<Instant> clock, Supplier<Bounds> bounds) {
        this.store = store;
        this.rows = rows;
        this.clock = clock;
        this.bounds = bounds;
    }

    /** What the directory and the database look like to a run that started now. */
    private record Found(Inventory inventory, List<String> unknown, List<String> marked, Map<String, Boolean> known, long rows, long bound,
                         Refusal refusal, String problem) {
    }

    private Found look() {
        Bounds bounds = this.bounds.get();
        Inventory inventory = store.inventory(clock.get().minus(GRACE));
        List<String> asked = new ArrayList<>(inventory.storedOld());
        inventory.held().forEach(held -> asked.add(held.key()));
        Map<String, Boolean> known = rows.known(asked);
        List<String> unknown = inventory.storedOld().stream().filter(key -> !known.containsKey(key)).toList();
        List<String> marked = inventory.storedOld().stream().filter(key -> Boolean.TRUE.equals(known.get(key))).toList();
        long count = rows.count();
        // The share is of every file that looks stored, the unknown ones included.
        long bound = Math.max(bounds.floor(), (long) inventory.stored() * bounds.sharePercent() / 100);
        String problem = store.holdingAreaProblem(LocalDate.ofInstant(clock.get(), ZoneOffset.UTC), unknown);
        Refusal refusal = problem != null ? Refusal.HOLDING_AREA_UNSAFE
                : unknown.isEmpty() ? null
                : count == 0 ? Refusal.NO_ROWS
                : unknown.size() > bound ? Refusal.OVER_BOUND
                : null;
        return new Found(inventory, unknown, marked, known, count, bound, refusal, problem);
    }

    /** What a run would meet now. Nothing is changed. */
    public Preview preview() {
        Found found = look();
        return new Preview(found.refusal(), found.inventory().stored(), found.unknown().size(), found.bound(), found.rows(),
                found.inventory().held().size(), found.inventory().foreign(), found.problem());
    }

    /** One run of the daily task. */
    public Result run() {
        return run(null, null);
    }

    /**
     * One run that an operator lets pass although it would be refused.
     *
     * @param accepted the number of unknown files the operator agreed to have held, read from
     *                 the preview. The refusal is lifted only if the run finds exactly that
     *                 many: if the directory changed meanwhile, it is refused like any other.
     */
    public Result runAccepting(int accepted, String operator) {
        return run(accepted, operator);
    }

    private Result run(Integer accepted, String operator) {
        if (!store.available()) {
            return new Result(null, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, null);
        }
        Found found = look();
        // An operator can let a run pass that would hold many files; never one whose holding area is unsafe.
        boolean overridden = found.refusal() != null && found.refusal() != Refusal.HOLDING_AREA_UNSAFE && accepted != null
                && accepted == found.unknown().size();
        Refusal refusal = overridden ? null : found.refusal();
        LocalDate today = LocalDate.ofInstant(clock.get(), ZoneOffset.UTC);

        // Certain, whatever the rest: the database itself says these screenshots are deleted, and a partial file never was one.
        int deletedMarked = 0;
        for (String key : found.marked()) {
            store.delete(key);
            deletedMarked++;
        }
        int deletedPartial = 0;
        for (String key : found.inventory().partialOld()) {
            store.delete(key);
            deletedPartial++;
        }

        // The holding area. A held file the database has come to know goes back, or goes for good, as its row says.
        int putBack = 0;
        int expired = 0;
        int holding = 0;
        for (Held held : found.inventory().held()) {
            Boolean deleted = found.known().get(held.key());
            if (Boolean.FALSE.equals(deleted) && store.putBack(held)) {
                putBack++;
            } else if (Boolean.TRUE.equals(deleted)) {
                store.deleteHeld(held);
                deletedMarked++;
            } else if (deleted == null && refusal == null && today.isAfter(held.since().plusDays(this.bounds.get().holdDays()))) {
                store.deleteHeld(held);
                expired++;
            } else {
                holding++;
            }
        }

        // The files the database does not know: held, unless the run is refused.
        int heldNow = 0;
        int spared = 0;
        if (refusal == null) {
            for (String key : found.unknown()) {
                store.hold(key, today);
                heldNow++;
            }
            holding += heldNow;
        } else {
            spared = found.unknown().size();
        }

        Result result = new Result(refusal, found.inventory().stored(), found.bound(), heldNow, spared, deletedMarked, deletedPartial,
                expired, putBack, holding, found.inventory().foreign(), refusal == Refusal.HOLDING_AREA_UNSAFE ? found.problem() : null);
        report(result, overridden, operator);
        return result;
    }

    /**
     * Says what the run did: in the log, and in one audit record when it changed or spared a
     * file. Called once per run, after every file was dealt with.
     *
     * @param overridden true when an operator let a run pass that would have been refused
     * @param operator   who ran it, when it was not the daily task
     */
    protected abstract void report(Result result, boolean overridden, String operator);
}
