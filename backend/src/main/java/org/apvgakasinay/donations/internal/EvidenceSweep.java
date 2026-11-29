package org.apvgakasinay.donations.internal;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apvgakasinay.audit.AuditService;
import org.apvgakasinay.audit.AuditService.AuditEvent;
import org.apvgakasinay.audit.AuditService.Outcome;
import org.apvgakasinay.donations.internal.EvidenceStore.Held;
import org.apvgakasinay.donations.internal.EvidenceStore.Inventory;
import org.apvgakasinay.shared.DatabaseUnavailable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Clears the evidence directory of files that are no stored screenshot, without ever being
 * able to clear it of the screenshots themselves.
 *
 * <p>A row and its file are written, and removed, one after the other, so a failure between the
 * two can leave a file by itself: a deletion whose file could not be removed, an upload whose
 * commit was lost, a partial file of a server that stopped. This task removes them. It decides
 * from the database, and that is its danger: started against the wrong database, or an empty
 * one, or after the files were restored before their rows, the database knows none of the
 * files, and a task that trusted it would remove every screenshot. So:
 *
 * <ul>
 * <li><b>Own files only.</b> Only what the storage service wrote, recognised by place and name
 *     ({@link EvidenceStore#inventory}), is ever looked at. Anything else in the directory is
 *     left alone and counted in one warning line.
 * <li><b>Three kinds of file, three treatments.</b> A file whose row says the screenshot is
 *     stored is never touched. A file whose row says the screenshot is <i>deleted</i> is
 *     deleted at once: the database names that very file, and the retention the contract
 *     promises is already due. A partial file is deleted at once too: it was never a
 *     screenshot. A file the database <i>does not know</i> is the uncertain kind, and the only
 *     kind the rest of this list is about.
 * <li><b>A mass removal is refused.</b> When the database has no screenshot row at all, or the
 *     unknown files are more than the bound ({@link DonationSettings#sweepFloor} files, or
 *     {@link DonationSettings#sweepSharePercent} percent of the stored files if that is more),
 *     the run touches no unknown file and no held file, logs an error and tries again at its
 *     next run. An operator can let one run pass on purpose ({@link EvidenceCommands}).
 * <li><b>Held before deleted.</b> An unknown file is moved to the holding area inside the
 *     private directory and deleted only once it has been there
 *     {@link DonationSettings#sweepHoldDays} days. Until then it is put back by the next run
 *     if the database has come to know it, or by hand.
 * <li><b>Work in progress is not swept.</b> A file younger than {@link #GRACE} is left alone,
 *     and so is a file this process is attaching right now, however old it looks.
 * <li><b>One audit record</b> for every run that removed, held, put back or spared a file,
 *     with counts and no name.
 * </ul>
 *
 * <p>Evidence that retention or a privacy request deleted never enters the holding area: its
 * file is removed with the deletion itself, or here at once because its row says so. The
 * holding area therefore never keeps a screenshot past the period the contract gives it.
 */
@Component
public class EvidenceSweep {

    private static final Logger LOG = LoggerFactory.getLogger(EvidenceSweep.class);
    /** A file is left alone this long after it was written: an upload writes its file before its row. */
    static final Duration GRACE = Duration.ofHours(1);
    /** Who the audit record names when the daily task ran the sweep. */
    static final String TASK = "retention-task";

    /** Why a run would hold nothing, or null when it would go on. */
    public enum Refusal {
        /** The database has no screenshot row at all, and there are files it does not know. */
        NO_EVIDENCE_ROWS("no_evidence_rows"),
        /** The files the database does not know are more than the bound. */
        OVER_BOUND("over_bound");

        private final String code;

        Refusal(String code) {
            this.code = code;
        }
    }

    /**
     * What a run found and did, in counts.
     *
     * @param refusal        why the unknown files were spared, or null
     * @param stored         stored-screenshot files in the directory, of any age
     * @param bound          how many unknown files a run may hold
     * @param held           unknown files moved to the holding area by this run
     * @param spared         unknown files left where they were because the run was refused
     * @param deletedMarked  files deleted because their row says the screenshot is deleted
     * @param deletedPartial partial files deleted
     * @param expired        held files deleted because their time in the holding area was over
     * @param putBack        held files moved back because the database knows them as stored
     * @param holding        files in the holding area when the run ended
     * @param foreign        entries the storage service did not write, left alone
     */
    public record Result(Refusal refusal, int stored, long bound, int held, int spared, int deletedMarked, int deletedPartial,
                         int expired, int putBack, int holding, int foreign) {

        /** True when the run changed or spared a file: such a run is recorded. */
        public boolean worthRecording() {
            return held + spared + deletedMarked + deletedPartial + expired + putBack > 0;
        }
    }

    /** What a run would meet, without changing anything. For the operator who is about to override a refusal. */
    public record Preview(Refusal refusal, int stored, int unknown, long bound, long rows, int holding, int foreign) {
    }

    private final EvidenceStore store;
    private final EvidenceRows rows;
    private final AuditService audit;
    private final DonationClock clock;
    private final DonationSettings settings;

    EvidenceSweep(EvidenceStore store, EvidenceRows rows, AuditService audit, DonationClock clock, DonationSettings settings) {
        this.store = store;
        this.rows = rows;
        this.audit = audit;
        this.clock = clock;
        this.settings = settings;
    }

    /** What the directory and the database look like to a run that started now. */
    private record Found(Inventory inventory, List<String> unknown, List<String> marked, Map<String, Boolean> known, long rows, long bound,
                         Refusal refusal) {
    }

    private Found look() {
        Inventory inventory = store.inventory(clock.now().minus(GRACE));
        List<String> asked = new ArrayList<>(inventory.storedOld());
        inventory.held().forEach(held -> asked.add(held.key()));
        Map<String, Boolean> known = rows.known(asked);
        List<String> unknown = inventory.storedOld().stream().filter(key -> !known.containsKey(key)).toList();
        List<String> marked = inventory.storedOld().stream().filter(key -> Boolean.TRUE.equals(known.get(key))).toList();
        long count = rows.count();
        long bound = Math.max(settings.sweepFloor(), (long) inventory.stored() * settings.sweepSharePercent() / 100);
        Refusal refusal = unknown.isEmpty() ? null
                : count == 0 ? Refusal.NO_EVIDENCE_ROWS
                : unknown.size() > bound ? Refusal.OVER_BOUND
                : null;
        return new Found(inventory, unknown, marked, known, count, bound, refusal);
    }

    /** What a run would meet now. Nothing is changed. */
    public Preview preview() {
        Found found = look();
        return new Preview(found.refusal(), found.inventory().stored(), found.unknown().size(), found.bound(), found.rows(),
                found.inventory().held().size(), found.inventory().foreign());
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
            return new Result(null, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
        }
        Found found = look();
        boolean overridden = found.refusal() != null && accepted != null && accepted == found.unknown().size();
        Refusal refusal = overridden ? null : found.refusal();
        LocalDate today = LocalDate.ofInstant(clock.now(), ZoneOffset.UTC);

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
            } else if (deleted == null && refusal == null && today.isAfter(held.since().plusDays(settings.sweepHoldDays()))) {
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
                expired, putBack, holding, found.inventory().foreign());
        report(result, overridden, operator);
        return result;
    }

    private void report(Result result, boolean overridden, String operator) {
        if (result.foreign() > 0) {
            // One line for all of them, and no name: what they are is for whoever put them there to say.
            LOG.warn("Evidence directory: {} entries that the storage service did not write were left alone", result.foreign());
        }
        if (result.refusal() != null) {
            LOG.error("Evidence sweep refused: {}. {} files the database does not know were spared and nothing was held or removed from the "
                            + "holding area. It will try again at its next run; an operator can let one run pass with \"operator evidence-sweep\".",
                    result.refusal() == Refusal.NO_EVIDENCE_ROWS
                            ? "the database has no screenshot row at all"
                            : "more than the bound of " + result.bound() + " of the " + result.stored() + " stored files",
                    result.spared());
        }
        if (!result.worthRecording()) {
            return;
        }
        LOG.info("Evidence sweep: {} files held, {} deleted (row marked deleted {}, partial {}), {} deleted after their time in the holding "
                        + "area, {} put back, {} in the holding area",
                result.held(), result.deletedMarked() + result.deletedPartial(), result.deletedMarked(), result.deletedPartial(),
                result.expired(), result.putBack(), result.holding());
        // Counts under fixed keys, and nothing else: no key of a file, no name, no path.
        Map<String, String> details = new LinkedHashMap<>();
        details.put("stored", String.valueOf(result.stored()));
        details.put("bound", String.valueOf(result.bound()));
        details.put("held", String.valueOf(result.held()));
        details.put("spared", String.valueOf(result.spared()));
        details.put("deleted_marked", String.valueOf(result.deletedMarked()));
        details.put("deleted_partial", String.valueOf(result.deletedPartial()));
        details.put("expired", String.valueOf(result.expired()));
        details.put("put_back", String.valueOf(result.putBack()));
        details.put("holding", String.valueOf(result.holding()));
        details.put("foreign", String.valueOf(result.foreign()));
        if (result.refusal() != null) {
            details.put("reason", result.refusal().code);
        }
        if (overridden) {
            details.put("override", "true");
        }
        try {
            audit.record(AuditEvent.of("donation.evidence_sweep", result.refusal() == null ? Outcome.SUCCESS : Outcome.REFUSED)
                    .operator(operator == null ? TASK : operator).details(details));
        } catch (RuntimeException failure) {
            // The files are where the line above says; only the record is missing.
            LOG.error("Evidence sweep: its audit record could not be written: {}", DatabaseUnavailable.describe(failure));
        }
    }
}
