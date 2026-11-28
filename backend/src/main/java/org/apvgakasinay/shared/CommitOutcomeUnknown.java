package org.apvgakasinay.shared;

import org.springframework.transaction.TransactionSystemException;

/**
 * The database connection was lost while a transaction was being committed. Whether the work
 * was recorded cannot be known from here: the database may have committed it just before the
 * connection went, or not at all.
 *
 * <p>This is never answered as "temporarily unavailable, try again": it stays an unexpected
 * error, 500, logged as an error, because someone may have to look ({@link DatabaseUnavailable}).
 * A request that carries an idempotency key can be repeated with it safely either way.
 */
public class CommitOutcomeUnknown extends TransactionSystemException {

    public CommitOutcomeUnknown(Throwable cause) {
        super("The database connection was lost during commit: the outcome is unknown", cause);
    }
}
