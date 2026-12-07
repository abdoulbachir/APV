package org.apvgakasinay.team.internal;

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
 * The daily sweep of the team's photo directory, with the guards of the evidence sweep
 * ({@link GuardedSweep}): only the storage service's own files, a refused run when the database
 * has no photo row at all or knows too few of the files, a holding area before anything unknown
 * is deleted, and one audit record with counts.
 *
 * <p>A file whose key is in {@code team_photo_discarded} (a photo replaced, removed, or deleted
 * with its member) is deleted at once and never held: the database names that very file. That
 * is what keeps the photo of a person who asked to be removed from staying on disk for the days
 * of the holding area when its removal right after the commit failed.
 */
@Component
public class TeamPhotoSweep extends GuardedSweep {

    private static final Logger LOG = LoggerFactory.getLogger(TeamPhotoSweep.class);
    /** Who the audit record names when the daily task ran the sweep. */
    static final String TASK = "team-photo-sweep";

    private final AuditService audit;

    TeamPhotoSweep(TeamPhotoStore store, TeamPhotoRows rows, AuditService audit, TeamClock clock, TeamSettings settings) {
        super(store, rows, clock::now, () -> new Bounds(settings.sweepSharePercent(), settings.sweepFloor(), settings.sweepHoldDays()));
        this.audit = audit;
    }

    @Override
    protected void report(Result result, boolean overridden, String operator) {
        if (result.foreign() > 0) {
            LOG.warn("Team photo directory: {} entries that the storage service did not write were left alone", result.foreign());
        }
        if (result.refusal() == Refusal.HOLDING_AREA_UNSAFE) {
            LOG.error("Team photo sweep refused: {}. Nothing was held and nothing in the holding area was touched; a file is never moved through a link. "
                    + "It will try again at its next run, once the holding area is a real directory again.", result.problem());
        } else if (result.refusal() != null) {
            LOG.error("Team photo sweep refused: {}. {} files the database does not know were spared and nothing was held or removed from the "
                            + "holding area. It will try again at its next run; an operator can let one run pass with \"operator team-photo-sweep\".",
                    result.refusal() == Refusal.NO_ROWS
                            ? "the database has no team photo row at all"
                            : "more than the bound of " + result.bound() + " of the " + result.stored() + " stored files",
                    result.spared());
        }
        if (!result.worthRecording()) {
            return;
        }
        LOG.info("Team photo sweep: {} files held, {} deleted (no longer used {}, partial {}), {} deleted after their time in the holding "
                        + "area, {} put back, {} in the holding area",
                result.held(), result.deletedMarked() + result.deletedPartial(), result.deletedMarked(), result.deletedPartial(),
                result.expired(), result.putBack(), result.holding());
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
                case NO_ROWS -> "no_photo_rows";
                case OVER_BOUND -> "over_bound";
                case HOLDING_AREA_UNSAFE -> "holding_area_unsafe";
            });
        }
        if (overridden) {
            details.put("override", "true");
        }
        try {
            // A scheduled run names its task; a run started by the operator command is that command (B2).
            AuditEvent event = AuditEvent.of("team.photo_sweep", result.refusal() == null ? Outcome.SUCCESS : Outcome.REFUSED).details(details);
            audit.record(operator == null ? event.task(TASK) : event.operator(operator));
        } catch (RuntimeException failure) {
            LOG.error("Team photo sweep: its audit record could not be written: {}", DatabaseUnavailable.describe(failure));
        }
    }
}
