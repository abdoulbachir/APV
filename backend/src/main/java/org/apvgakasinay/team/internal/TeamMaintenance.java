package org.apvgakasinay.team.internal;

import org.apvgakasinay.shared.DatabaseUnavailable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The scheduled work of the team module: once a day, the sweep of the photo directory
 * ({@link TeamPhotoSweep}), then the discarded keys whose file is gone are forgotten.
 */
@Component
class TeamMaintenance {

    private static final Logger LOG = LoggerFactory.getLogger(TeamMaintenance.class);

    private final TeamPhotoSweep sweep;
    private final TeamPhotoRows rows;
    private final TeamPhotoStore store;

    TeamMaintenance(TeamPhotoSweep sweep, TeamPhotoRows rows, TeamPhotoStore store) {
        this.sweep = sweep;
        this.rows = rows;
        this.store = store;
    }

    @Scheduled(initialDelayString = "${apv.team.sweep-initial-delay:PT5M}", fixedDelayString = "${apv.team.sweep-interval:PT24H}")
    void daily() {
        try {
            // It says itself what it did, in one line and one audit record.
            sweep.run();
            rows.forgetGone(store);
        } catch (RuntimeException failure) {
            LOG.warn("Team photo sweep failed: {}", DatabaseUnavailable.describe(failure));
        }
    }
}
