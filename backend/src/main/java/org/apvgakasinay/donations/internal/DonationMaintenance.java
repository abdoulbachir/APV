package org.apvgakasinay.donations.internal;

import java.time.Duration;
import java.util.List;
import org.apvgakasinay.shared.DatabaseUnavailable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The scheduled work of the donations module, run by the web application; it is not part of the
 * operator command.
 *
 * <p>Daily: the retention periods of {@link Retention}, then the files in the evidence
 * directory that belong to no stored screenshot ({@link #removeStrayFiles}). Every ten minutes:
 * rate-limit windows and idempotency keys that can no longer matter are removed. Each run
 * handles a bounded number of rows and each gift in its own transaction, so no run holds a
 * long one and a failure on one gift does not stop the others.
 */
@Component
public class DonationMaintenance {

    private static final Logger LOG = LoggerFactory.getLogger(DonationMaintenance.class);
    static final int BATCH = 500;
    /** A file is left alone this long after it was written: an upload writes its file before its row. */
    static final Duration STRAY_AFTER = Duration.ofHours(1);

    private final Retention retention;
    private final EvidenceStore store;
    private final DonationClock clock;
    private final DonationThrottle throttle;
    private final Idempotency idempotency;
    private final org.springframework.transaction.support.TransactionTemplate transaction;

    DonationMaintenance(Retention retention, EvidenceStore store, DonationClock clock, DonationThrottle throttle, Idempotency idempotency,
                        org.springframework.transaction.PlatformTransactionManager transactions) {
        this.retention = retention;
        this.store = store;
        this.clock = clock;
        this.throttle = throttle;
        this.idempotency = idempotency;
        this.transaction = new org.springframework.transaction.support.TransactionTemplate(transactions);
    }

    @Scheduled(initialDelayString = "${apv.donations.retention-initial-delay:PT5M}", fixedDelayString = "${apv.donations.retention-interval:PT24H}")
    void daily() {
        try {
            int done = applyRetention();
            if (done > 0) {
                LOG.info("Donation retention deleted or erased the private data of {} gifts", done);
            }
        } catch (RuntimeException failure) {
            LOG.warn("Donation retention failed: {}", DatabaseUnavailable.describe(failure));
        }
        try {
            int removed = removeStrayFiles();
            if (removed > 0) {
                LOG.info("Evidence directory: {} files that belonged to no stored screenshot were removed", removed);
            }
        } catch (RuntimeException failure) {
            LOG.warn("Evidence directory sweep failed: {}", DatabaseUnavailable.describe(failure));
        }
    }

    @Scheduled(initialDelayString = "${apv.donations.cleanup-interval:PT10M}", fixedDelayString = "${apv.donations.cleanup-interval:PT10M}")
    void housekeeping() {
        try {
            removeExpired();
        } catch (RuntimeException failure) {
            LOG.warn("Donation housekeeping failed: {}", DatabaseUnavailable.describe(failure));
        }
    }

    /** One bounded retention run. Returns how many gifts had a screenshot deleted or private details erased. */
    public int applyRetention() {
        int done = 0;
        for (Long id : retention.evidenceDue(BATCH)) {
            done += attempt(() -> retention.deleteEvidence(id));
        }
        for (Long id : retention.privateDetailsDue(BATCH)) {
            done += attempt(() -> retention.erasePrivateDetails(id));
        }
        return done;
    }

    /**
     * Removes from the evidence directory every file that belongs to no stored screenshot and
     * was written more than {@link #STRAY_AFTER} ago. Returns how many.
     *
     * <p>A row and its file are written, and removed, one after the other, never in one step,
     * so a failure between the two can leave a file by itself:
     *
     * <ul>
     * <li>a deletion (by staff or by retention) whose row says "deleted" but whose file could
     *     not be removed afterwards, or whose commit was lost on the way back, so that nobody
     *     was told it had happened and the file was left;
     * <li>an upload whose commit was lost the same way and did not reach the database: the file
     *     was kept in case it had;
     * <li>a partial file left by a server that stopped while writing one.
     * </ul>
     *
     * <p>The row decides: a file is removed only when no row has its key, or the row says the
     * screenshot is deleted. Nothing is recorded for it. The deletion of a screenshot was
     * recorded when its row was marked; a file with no row was never anybody's screenshot.
     * The opposite, a stored row whose file is gone, cannot be repaired from here and does not
     * arise from the cases above; reading such a screenshot answers 404.
     */
    public int removeStrayFiles() {
        if (!store.available()) {
            return 0;
        }
        List<String> old = store.writtenBefore(clock.now().minus(STRAY_AFTER));
        int removed = 0;
        for (int from = 0; from < old.size(); from += BATCH) {
            for (String key : retention.ofNoScreenshot(old.subList(from, Math.min(old.size(), from + BATCH)))) {
                store.delete(key);
                removed++;
            }
        }
        return removed;
    }

    /** Removes counters and idempotency keys that are older than anything that reads them. */
    public int removeExpired() {
        int removed = throttle.removeExpired(BATCH * 2);
        Integer keys = transaction.execute(status -> idempotency.removeExpired(BATCH * 2));
        return removed + (keys == null ? 0 : keys);
    }

    private static int attempt(java.util.function.BooleanSupplier one) {
        try {
            return one.getAsBoolean() ? 1 : 0;
        } catch (RuntimeException failure) {
            // One gift that cannot be handled now does not stop the rest; the next run tries it again.
            LOG.warn("Donation retention could not handle one gift: {}", DatabaseUnavailable.describe(failure));
            return 0;
        }
    }
}
