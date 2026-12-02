package org.apvgakasinay.caseadmin.internal;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.apvgakasinay.caseadmin.internal.CasePictureRepository.Picture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The case sweep, at least every five minutes (contract/case-administration.md 6.3, 9.4, 16):
 *
 * <ul>
 *   <li>a published case whose deadline's cutoff has passed: its collection recorded as ended at
 *       the cutoff, out of the featured list, the "collection ended" email queued (reads were right
 *       from the cutoff already);</li>
 *   <li>a pending handover picture unused for 24 hours: discarded;</li>
 *   <li>the files of removed pictures still listed for deletion: deleted, then forgotten.</li>
 * </ul>
 *
 * It never talks to the mail server. A log line holds counts only.
 */
@Component
public class CaseSweep {

    private static final Logger LOG = LoggerFactory.getLogger(CaseSweep.class);
    static final String TASK = "case-sweep";
    static final int BATCH = 200;
    static final Duration HANDOVER_LIFE = Duration.ofHours(24);

    private final CaseAdminService cases;
    private final CasePictureRepository pictures;
    private final CasePictureStore store;
    private final CaseClock clock;
    private final TransactionTemplate transaction;

    CaseSweep(CaseAdminService cases, CasePictureRepository pictures, CasePictureStore store, CaseClock clock, PlatformTransactionManager transactions) {
        this.cases = cases;
        this.pictures = pictures;
        this.store = store;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactions);
    }

    @Scheduled(initialDelayString = "${apv.cases.sweep-initial-delay:PT1M}", fixedDelayString = "${apv.cases.sweep-interval:PT5M}")
    void scheduled() {
        try {
            run();
        } catch (RuntimeException failure) {
            LOG.error("Case sweep failed ({})", failure.getClass().getSimpleName());
        }
    }

    /** One run. Returns the three counts: collections ended, handover pictures discarded, files deleted. */
    public int[] run() {
        int ended = cases.sweepCollections(BATCH);
        int handovers = discardStaleHandovers();
        int files = deleteDiscardedFiles();
        if (ended + handovers + files > 0) {
            LOG.info("Case sweep: {} collections ended at their deadline, {} unused handover pictures discarded, {} files deleted",
                    ended, handovers, files);
        }
        return new int[] {ended, handovers, files};
    }

    private int discardStaleHandovers() {
        Instant now = clock.now();
        List<Picture> stale = transaction.execute(status -> pictures.staleHandovers(now.minus(HANDOVER_LIFE), BATCH));
        for (Picture picture : stale) {
            transaction.executeWithoutResult(status -> pictures.byMediaId(picture.mediaId())
                    .filter(p -> p.kind().equals("handover")).ifPresent(p -> pictures.remove(p, now)));
        }
        return stale.size();
    }

    private int deleteDiscardedFiles() {
        if (!store.available()) {
            return 0;
        }
        int deleted = 0;
        for (String key : transaction.execute(status -> pictures.discarded(BATCH))) {
            try {
                store.delete(key);
                transaction.executeWithoutResult(status -> pictures.forgetDiscarded(key));
                deleted++;
            } catch (RuntimeException failure) {
                // Tried again at the next run.
                LOG.warn("Case sweep: a file listed for deletion could not be deleted now ({})", failure.getClass().getSimpleName());
            }
        }
        return deleted;
    }
}
