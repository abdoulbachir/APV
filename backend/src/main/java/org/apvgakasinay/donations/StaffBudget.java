package org.apvgakasinay.donations;

import java.time.Duration;
import org.apvgakasinay.donations.internal.DonationThrottle;
import org.apvgakasinay.shared.ApiCaller;
import org.springframework.stereotype.Component;

/**
 * The budget of staff work of one account (contract/donation-lifecycle.md, 12.2): 300 reads and
 * 60 writes a minute, one budget for every staff screen, not one per screen. The team of the
 * About page draws on it too (contract/team-members.md, 8; owner decision 6 of 2026-11-28).
 *
 * <p>Every attempt is counted before the operation's transaction starts, in a transaction of its
 * own, so the count stays whatever the operation answers. Never called from inside a
 * transaction: a request that waits for a second connection while it holds one can stop the
 * whole site, and the counter refuses to run there.
 */
@Component
public class StaffBudget implements org.apvgakasinay.shared.StaffWork {

    private final DonationThrottle throttle;

    StaffBudget(DonationThrottle throttle) {
        this.throttle = throttle;
    }

    /** Counts one staff read of the account; 429 with Retry-After when the minute's budget is spent. */
    @Override
    public void read(ApiCaller caller) {
        if (caller.signedIn()) {
            throttle.attempt(DonationThrottle.STAFF_READS_BY_ACCOUNT, String.valueOf(caller.accountId()));
        }
    }

    /** Counts one staff write of the account, the same way. */
    @Override
    public void write(ApiCaller caller) {
        if (caller.signedIn()) {
            throttle.attempt(DonationThrottle.STAFF_WRITES_BY_ACCOUNT, String.valueOf(caller.accountId()));
        }
    }

    /**
     * Counts one attempt against a counter of another module, keyed on the account, with the same
     * mechanism: 429 with Retry-After until the window ends. {@code scope} names the counter and
     * must not be one of the donations module's own.
     */
    public void attempt(String scope, Duration window, int max, ApiCaller caller) {
        if (scope.startsWith("staff.") || !scope.contains(".")) {
            throw new IllegalArgumentException("a counter of another module is named after that module");
        }
        if (caller.signedIn()) {
            throttle.attempt(new DonationThrottle.Limit(scope, window, max, null), String.valueOf(caller.accountId()));
        }
    }
}
