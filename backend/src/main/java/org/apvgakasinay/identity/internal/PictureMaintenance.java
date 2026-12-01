package org.apvgakasinay.identity.internal;

import org.apvgakasinay.shared.DatabaseUnavailable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Once a day, the sweep of the profile picture directory ({@link PictureSweep}), then the
 * discarded keys whose file is gone are forgotten.
 */
@Component
class PictureMaintenance {

    private static final Logger LOG = LoggerFactory.getLogger(PictureMaintenance.class);

    private final PictureSweep sweep;
    private final PictureRows rows;
    private final PictureStore store;

    PictureMaintenance(PictureSweep sweep, PictureRows rows, PictureStore store) {
        this.sweep = sweep;
        this.rows = rows;
        this.store = store;
    }

    @Scheduled(initialDelayString = "${apv.identity.picture-sweep-initial-delay:PT5M}", fixedDelayString = "${apv.identity.picture-sweep-interval:PT24H}")
    void daily() {
        try {
            sweep.run();
            rows.forgetGone(store);
        } catch (RuntimeException failure) {
            LOG.warn("Profile picture sweep failed: {}", DatabaseUnavailable.describe(failure));
        }
    }
}
