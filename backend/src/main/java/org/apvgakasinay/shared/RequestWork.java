package org.apvgakasinay.shared;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Whether a request has recorded anything yet. One answer depends on it: 503 {@code unavailable}
 * says "nothing was done, send it again", so it is given only while that is true.
 *
 * <p>A request does its work in one transaction or in several, one after the other, and more
 * is written once the last of them has committed: the audit record of what was decided, the
 * session. When the database is lost at one of those later writes
 * ({@link DatabaseUnavailable}), something of the request is already recorded, and saying
 * "nothing was done" would be false. So every commit is noted here, and from the first one on
 * the request is answered as any unexpected failure is, 500, whatever goes wrong afterwards.
 *
 * <p>The rule is applied where transactions commit ({@link Transactions}), not operation by
 * operation: a transaction that is not declared read-only counts, whoever opened it. Three
 * things do not count, each because it says so itself:
 *
 * <ul>
 * <li>a transaction that only keeps count of requests ({@link #thisTransactionOnlyCounts}): an
 *     attempt is counted whatever the request is then answered, refusals included, so a
 *     counted attempt is not something the request did;
 * <li>what the session store does for itself ({@link #notTheRequestsOwn}): looking a session
 *     up, removing one that has expired, noting when it was last used. What the store writes
 *     because the request changed the session is noted by the store ({@link #recorded});
 * <li>a transaction declared read-only.
 * </ul>
 *
 * <p>A write made outside any transaction would not be seen. There is none in a request: the
 * integration tests check every statement of every request for that
 * ({@code support/WritesOutsideTransactions} in the test tree).
 *
 * <p>{@link RequestIdFilter} opens and closes the request. Outside a request (the scheduled
 * tasks, the operator's commands) nothing is noted and nothing is asked.
 */
public final class RequestWork {

    private static final ThreadLocal<State> REQUEST = new ThreadLocal<>();

    /** Noted when the request is being answered as an unexpected failure. */
    private static final Object FAILED = new Object();

    /** Carried by a transaction that only keeps count; it does nothing itself. */
    private static final TransactionSynchronization ONLY_COUNTS = new TransactionSynchronization() {
    };

    private static final class State {
        private final String requestId;
        private boolean recorded;
        private int notItsOwn;
        private Set<Object> notes;
        private Map<Object, Object> kept;

        private State(String requestId) {
            this.requestId = requestId;
        }
    }

    private RequestWork() {
    }

    /** Called where a request enters, with the identifier it was just given. */
    static void beginRequest(String requestId) {
        REQUEST.set(new State(requestId));
    }

    /** Called where that request leaves, whatever happened. */
    static void endRequest() {
        REQUEST.remove();
    }

    /** True on the thread of a request, from its first filter to its last. */
    public static boolean inRequest() {
        return REQUEST.get() != null;
    }

    /** The identifier of this thread's request, for a log line written where the request itself is out of reach; null outside one. */
    public static String requestId() {
        State state = REQUEST.get();
        return state == null ? null : state.requestId;
    }

    /** Something this request did is recorded, or may be: it can no longer be answered "nothing was done". */
    public static void recorded() {
        State state = REQUEST.get();
        if (state != null) {
            state.recorded = true;
        }
    }

    /** True once anything this request did is recorded, or may be. */
    public static boolean anythingRecorded() {
        State state = REQUEST.get();
        return state != null && state.recorded;
    }

    /**
     * Says of the transaction this is called in that it only keeps count of requests. Called
     * by a counter, inside the transaction it opened for itself and for nothing else.
     */
    public static void thisTransactionOnlyCounts() {
        if (!TransactionSynchronizationManager.isActualTransactionActive() || !TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException("a counter says so inside its own transaction");
        }
        if (!TransactionSynchronizationManager.getSynchronizations().contains(ONLY_COUNTS)) {
            TransactionSynchronizationManager.registerSynchronization(ONLY_COUNTS);
        }
    }

    /** Runs what the session store does for itself: the transactions it commits meanwhile are not work of the request. */
    public static <T> T notTheRequestsOwn(Supplier<T> storeWork) {
        State state = REQUEST.get();
        if (state == null) {
            return storeWork.get();
        }
        state.notItsOwn++;
        try {
            return storeWork.get();
        } finally {
            state.notItsOwn--;
        }
    }

    /** For {@link Transactions}: would the transaction now committing, if it is not read-only, be work of a request? */
    static boolean countsCommits() {
        State state = REQUEST.get();
        if (state == null || state.notItsOwn > 0) {
            return false;
        }
        return !(TransactionSynchronizationManager.isSynchronizationActive()
                && TransactionSynchronizationManager.getSynchronizations().contains(ONLY_COUNTS));
    }

    /**
     * Keeps a fact about this request until it ends, for whoever needs to hand one from one of
     * its steps to a later one. Outside a request nothing is kept.
     */
    public static void note(Object fact) {
        State state = REQUEST.get();
        if (state != null) {
            if (state.notes == null) {
                state.notes = new HashSet<>();
            }
            state.notes.add(fact);
        }
    }

    /** True when {@link #note} was called with this fact earlier in the same request. */
    public static boolean noted(Object fact) {
        State state = REQUEST.get();
        return state != null && state.notes != null && state.notes.contains(fact);
    }

    /**
     * Keeps something of this request under a key until the request ends, and returns it; what
     * was kept under that key before is returned instead when there is any. Outside a request
     * nothing is kept and null is returned.
     */
    @SuppressWarnings("unchecked")
    public static <T> T keep(Object key, Supplier<T> first) {
        State state = REQUEST.get();
        if (state == null) {
            return null;
        }
        if (state.kept == null) {
            state.kept = new HashMap<>();
        }
        return (T) state.kept.computeIfAbsent(key, absent -> first.get());
    }

    /**
     * Says that this request is being answered as an unexpected failure, 500 or 503. Whoever
     * was about to store something on the strength of the request's success reads it
     * ({@link #answeredAsFailure}) and does not: a session that the request had changed, for
     * one, is left as it was stored.
     */
    public static void answersAsFailure() {
        note(FAILED);
    }

    /** True once {@link #answersAsFailure} was called in this request. */
    public static boolean answeredAsFailure() {
        return noted(FAILED);
    }
}
