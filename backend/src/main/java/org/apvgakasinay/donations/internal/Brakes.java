package org.apvgakasinay.donations.internal;

import java.time.Duration;
import org.apvgakasinay.shared.ApiCaller;
import org.apvgakasinay.shared.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * The brakes for the whole site (contract/donation-lifecycle.md, 12.3). A flood from many
 * addresses passes every per-address limit; the review queue is one person's attention and the
 * disk is finite, so each has its own bound. A brake that holds answers 503 with Retry-After
 * and writes nothing; each time one starts to hold, one audit record is written.
 *
 * <p>The two bounds on reports are exact. A report takes its place in the hour's count inside
 * its own transaction, and the row of that count stays locked until the report commits or is
 * refused, so reports reach the bounds one at a time: the count is the number of reports the
 * site accepted, and a report sees every gift that was recorded before it. The record that a
 * brake started to hold is written after the refused report has rolled back, when the request
 * holds no connection ({@link OperationBoundary}).
 */
@Component
class Brakes {

    private static final Duration HOUR = Duration.ofHours(1);
    /** How long a client is asked to wait when the queue is full: it empties only as fast as it is reviewed. */
    private static final long QUEUE_RETRY_SECONDS = 600;

    private final DonationSettings settings;
    private final DonationThrottle throttle;
    private final DonationRepository gifts;
    private final DonationAudit audit;
    private final OperationBoundary boundary;

    Brakes(DonationSettings settings, DonationThrottle throttle, DonationRepository gifts, DonationAudit audit, OperationBoundary boundary) {
        this.settings = settings;
        this.throttle = throttle;
        this.gifts = gifts;
        this.audit = audit;
        this.boundary = boundary;
    }

    /**
     * Refuses a new report while too many wait to be reviewed, or too many were accepted this
     * hour. Called in the report's transaction, last, just before the report is recorded.
     */
    void beforeReport(ApiCaller caller) {
        // Without waiting for anyone: when a bound is already reached there is nothing to count. Neither
        // number can have gone down by a report, so a report refused here would be refused below as well,
        // and a flood past a bound never queues behind the lock taken next.
        if (gifts.waitingCount() >= settings.queueLimit()) {
            throw queueFull(caller);
        }
        DonationThrottle.Tally sofar = throttle.tallied("report.site", HOUR);
        if (sofar.count() >= settings.reportsPerHour()) {
            throw hourFull(caller, sofar);
        }
        // This report's place in the hour, which also makes reports pass here one at a time. A report
        // that is refused below, or fails for any reason later, gives its place back with its transaction.
        DonationThrottle.Tally accepted = throttle.tallyWithin("report.site", HOUR);
        if (gifts.waitingCount() >= settings.queueLimit()) {
            throw queueFull(caller);
        }
        if (accepted.count() > settings.reportsPerHour()) {
            throw hourFull(caller, accepted);
        }
    }

    private ApiException queueFull(ApiCaller caller) {
        holds("queue", caller);
        return paused(QUEUE_RETRY_SECONDS);
    }

    private ApiException hourFull(ApiCaller caller, DonationThrottle.Tally hour) {
        holds("reports_per_hour", caller);
        return paused(hour.secondsLeft());
    }

    /** Refuses a new screenshot while the stored ones fill their budget. Reports continue: evidence is optional. */
    void beforeEvidence(ApiCaller caller) {
        if (gifts.evidenceBytesStored() >= settings.evidenceBytesLimit()) {
            holds("evidence_storage", caller);
            throw unavailable(QUEUE_RETRY_SECONDS);
        }
    }

    /** Called when no decoder was free within the wait. */
    ApiException decodersBusy(ApiCaller caller) {
        holds("decoders", caller);
        return unavailable(5);
    }

    /** One audit record per brake and per hour while it holds, however many requests it refuses. */
    private void holds(String brake, ApiCaller caller) {
        boundary.afterwards(() -> {
            if (throttle.tally("brake." + brake, HOUR).count() == 1) {
                audit.noted("donation.brake_held", caller, null, DonationAudit.details().put("brake", brake));
            }
        });
    }

    private static ApiException paused(long retryAfterSeconds) {
        return ApiException.of(HttpStatus.SERVICE_UNAVAILABLE, "reporting_paused", "Reports cannot be taken at the moment")
                .header("Retry-After", String.valueOf(Math.min(3600, Math.max(1, retryAfterSeconds))));
    }

    static ApiException unavailable(long retryAfterSeconds) {
        return ApiException.of(HttpStatus.SERVICE_UNAVAILABLE, "unavailable", "Temporarily unavailable")
                .header("Retry-After", String.valueOf(Math.min(3600, Math.max(1, retryAfterSeconds))));
    }
}
