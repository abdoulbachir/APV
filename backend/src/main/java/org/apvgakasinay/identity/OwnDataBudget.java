package org.apvgakasinay.identity;

import java.time.Duration;
import org.apvgakasinay.identity.internal.Throttle;
import org.apvgakasinay.shared.ApiCaller;
import org.springframework.stereotype.Component;

/**
 * The budget of one account's own-data requests (contract/donor-accounts.md 6.4): 120 reads and
 * 30 writes a minute, one budget for the gift list and the picture, whichever module serves them.
 * Counted before the operation's transaction starts, in a transaction of its own, so the count
 * stays whatever the operation answers; never from inside a transaction.
 */
@Component
public class OwnDataBudget {

    public static final Throttle.Limit READS = new Throttle.Limit("own.read.account", Duration.ofMinutes(1), 120, null);
    public static final Throttle.Limit WRITES = new Throttle.Limit("own.write.account", Duration.ofMinutes(1), 30, null);
    /** Picture uploads, per account: 10 in an hour (owner question 5c, approved). */
    public static final Throttle.Limit UPLOADS = new Throttle.Limit("picture.upload.account", Duration.ofHours(1), 10, null);

    private final Throttle throttle;

    OwnDataBudget(Throttle throttle) {
        this.throttle = throttle;
    }

    /** Counts one read of the account's own data; 429 with Retry-After when the minute's budget is spent. */
    public void read(ApiCaller caller) {
        if (caller.signedIn()) {
            throttle.attempt(READS, String.valueOf(caller.accountId()));
        }
    }

    /** Counts one write of the account's own data, the same way. */
    public void write(ApiCaller caller) {
        if (caller.signedIn()) {
            throttle.attempt(WRITES, String.valueOf(caller.accountId()));
        }
    }

    /** Counts one picture upload of the account. */
    public void upload(ApiCaller caller) {
        if (caller.signedIn()) {
            throttle.attempt(UPLOADS, String.valueOf(caller.accountId()));
        }
    }
}
