package org.apvgakasinay.donations.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import org.apvgakasinay.shared.ApiCaller;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The edge of a donation operation: the work that is done while it holds no database connection.
 *
 * <p>An operation holds one connection for the length of its transaction. A counter that must
 * keep an attempt that is then refused, and the audit record of a refusal, cannot be written
 * in that transaction: they must stay when it rolls back, so each needs a transaction, and a
 * connection, of its own. A request that waits for a second connection while it holds one can
 * wait for ever: when as many requests as the pool has connections reach that point together,
 * none of them can go on, and every other request of the site waits with them.
 *
 * <p>So nothing here ever asks for a second connection. What needs its own transaction is done
 * before the operation's transaction starts (the counters keyed on an account) or after it has
 * ended and its connection has been given back ({@link #afterwards}). The controllers call
 * every operation through this class; a service never opens a transaction inside another one.
 */
@Component
public class OperationBoundary {

    private static final ThreadLocal<List<Runnable>> AFTERWARDS = new ThreadLocal<>();

    private final DonationThrottle throttle;

    OperationBoundary(DonationThrottle throttle) {
        this.throttle = throttle;
    }

    /**
     * Runs one operation, then what it left for {@link #afterwards}, whether it returned or
     * refused. If that work fails the request fails: an answer is never given without the
     * record that had to be written with it.
     */
    public <T> T run(Supplier<T> operation) {
        if (TransactionSynchronizationManager.isActualTransactionActive() || AFTERWARDS.get() != null) {
            throw new IllegalStateException("an operation starts outside any transaction and outside any other operation");
        }
        List<Runnable> afterwards = new ArrayList<>();
        AFTERWARDS.set(afterwards);
        T result;
        try {
            result = operation.get();
        } catch (RuntimeException | Error refusal) {
            AFTERWARDS.remove();
            try {
                afterwards.forEach(Runnable::run);
            } catch (RuntimeException | Error unrecorded) {
                unrecorded.addSuppressed(refusal);
                throw unrecorded;
            }
            throw refusal;
        }
        AFTERWARDS.remove();
        afterwards.forEach(Runnable::run);
        return result;
    }

    /**
     * A staff read: counted against the account before the operation's transaction starts
     * (contract/donation-lifecycle.md, 12.2), so the count stays whatever the operation answers.
     */
    public <T> T staffRead(ApiCaller caller, Supplier<T> operation) {
        return counted(DonationThrottle.STAFF_READS_BY_ACCOUNT, caller, operation);
    }

    /** A staff write, counted the same way. */
    public <T> T staffWrite(ApiCaller caller, Supplier<T> operation) {
        return counted(DonationThrottle.STAFF_WRITES_BY_ACCOUNT, caller, operation);
    }

    private <T> T counted(DonationThrottle.Limit limit, ApiCaller caller, Supplier<T> operation) {
        // Step 6 has let this request through, so it has an account; the operation reads that
        // account again under a lock and answers 401 itself if it no longer stands.
        if (caller.signedIn()) {
            throttle.attempt(limit, String.valueOf(caller.accountId()));
        }
        return run(operation);
    }

    /**
     * Does a piece of work that needs a transaction of its own. Inside a transaction it is kept
     * until that transaction has committed or rolled back and its connection has been given
     * back; with no transaction it is done at once.
     */
    void afterwards(Runnable work) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            work.run();
            return;
        }
        List<Runnable> afterwards = AFTERWARDS.get();
        if (afterwards == null) {
            throw new IllegalStateException("a transaction that was not started through an operation has work to do after it");
        }
        afterwards.add(work);
    }
}
