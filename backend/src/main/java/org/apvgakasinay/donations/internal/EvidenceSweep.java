package org.apvgakasinay.donations.internal;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.apvgakasinay.audit.AuditService;
import org.apvgakasinay.audit.AuditService.AuditEvent;
import org.apvgakasinay.audit.AuditService.Outcome;
import org.apvgakasinay.media.GuardedSweep;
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
public class EvidenceSweep extends GuardedSweep {

    private static final Logger LOG = LoggerFactory.getLogger(EvidenceSweep.class);
    /** A file is left alone this long after it was written: an upload writes its file before its row. */
    static final Duration GRACE = GuardedSweep.GRACE;
    /** Who the audit record names when the daily task ran the sweep. */
    static final String TASK = "retention-task";

    private final AuditService audit;

    EvidenceSweep(EvidenceStore store, EvidenceRows rows, AuditService audit, DonationClock clock, DonationSettings settings) {
        super(store, rows, clock::now, () -> new Bounds(settings.sweepSharePercent(), settings.sweepFloor(), settings.sweepHoldDays()));
        this.audit = audit;
    }

    @Override
    protected void report(Result result, boolean overridden, String operator) {
        if (result.foreign() > 0) {
            // One line for all of them, and no name: what they are is for whoever put them there to say.
            LOG.warn("Evidence directory: {} entries that the storage service did not write were left alone", result.foreign());
        }
        if (result.refusal() == Refusal.HOLDING_AREA_UNSAFE) {
            LOG.error("Evidence sweep refused: {}. Nothing was held and nothing in the holding area was touched; a file is never moved through a link. "
                    + "It will try again at its next run, once the holding area is a real directory again.", result.problem());
        } else if (result.refusal() != null) {
            LOG.error("Evidence sweep refused: {}. {} files the database does not know were spared and nothing was held or removed from the "
                            + "holding area. It will try again at its next run; an operator can let one run pass with \"operator evidence-sweep\".",
                    result.refusal() == Refusal.NO_ROWS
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
            details.put("reason", switch (result.refusal()) {
                case NO_ROWS -> "no_evidence_rows";
                case OVER_BOUND -> "over_bound";
                case HOLDING_AREA_UNSAFE -> "holding_area_unsafe";
            });
        }
        if (overridden) {
            details.put("override", "true");
        }
        try {
            // A scheduled run names its task; a run started by the operator command is that command (B2).
            AuditEvent event = AuditEvent.of("donation.evidence_sweep", result.refusal() == null ? Outcome.SUCCESS : Outcome.REFUSED).details(details);
            audit.record(operator == null ? event.task(TASK) : event.operator(operator));
        } catch (RuntimeException failure) {
            // The files are where the line above says; only the record is missing.
            LOG.error("Evidence sweep: its audit record could not be written: {}", DatabaseUnavailable.describe(failure));
        }
    }
}
