package org.apvgakasinay.shared;

import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.util.Set;

/**
 * The two failures that are not errors of this application: the database could not be had, or
 * went away while a request was using it.
 *
 * <ul>
 * <li><b>No connection in time.</b> No database connection could be had within the time a
 *     request may wait for one (spring.datasource.hikari.connection-timeout, application.yaml):
 *     every connection was in use, or the database could not be reached. A request waits that
 *     long once, never once for each thing it needs ({@link ConnectionWait}).
 * <li><b>Connection lost.</b> The connection a request was using stopped existing: the database
 *     was stopped or restarted, or the network between them failed. The transaction the request
 *     had open ended with the connection, uncommitted.
 * </ul>
 *
 * <p>A request that meets either before it has recorded anything is told so, 503
 * {@code unavailable} with {@code Retry-After}, which the contract defines for every operation,
 * and one warning line is logged. It is never left waiting, and never answered as an unexpected
 * error. That answer means "nothing was done, send it again", so a request that has already
 * committed work is not given it: it is answered 500 ({@link RequestWork}).
 *
 * <p>A lost connection is recognised only by what the database or its driver themselves say of
 * it, never by the kind of exception the framework made of it: the SQLSTATE of class 08
 * (connection exception) or one of the three of class 57 by which the server announces that it
 * is ending the session. These are the states for which the connection pool itself throws a
 * connection away. No statement, constraint or trigger of this application can raise them, so a
 * genuine fault is never mistaken for one: it still answers 500 and is logged as an error.
 * Two things are left out on purpose: 08P01, a protocol violation, which can be a defect of
 * the software on either side, and a connection lost while a transaction was being committed
 * ({@link CommitOutcomeUnknown}), after which nobody can say whether the work was recorded.
 */
public final class DatabaseUnavailable {

    /** How long a client is asked to wait before trying again, in seconds. */
    public static final String RETRY_AFTER = "5";

    /** admin_shutdown, crash_shutdown, cannot_connect_now: the server is stopping, has crashed or is starting. */
    private static final Set<String> SERVER_ENDING_THE_SESSION = Set.of("57P01", "57P02", "57P03");
    private static final String PROTOCOL_VIOLATION = "08P01";
    private static final int DEPTH = 16;

    private DatabaseUnavailable() {
    }

    /**
     * What to write in the log when the failure, or anything that caused it, is one of the two;
     * null when it is anything else. The text holds nothing of the request: a fixed sentence
     * and, for a lost connection, the five characters of the SQLSTATE.
     */
    public static String reason(Throwable failure) {
        if (noConnectionInTime(failure)) {
            return "No database connection in time";
        }
        String state = lostConnectionState(failure);
        return state == null ? null : "Database connection lost (SQLSTATE " + state + ")";
    }

    /**
     * The same, and also a connection lost while committing, which {@link #reason} leaves out
     * because nobody can then say whether the work was recorded. For the few writes whose loss
     * changes nothing either way, and for a log line that only has to say what happened.
     */
    public static String reasonEvenWhileCommitting(Throwable failure) {
        String reason = reason(failure);
        if (reason != null) {
            return reason;
        }
        Throwable cause = failure;
        for (int depth = 0; cause != null && depth < DEPTH; depth++) {
            if (cause instanceof CommitOutcomeUnknown) {
                String state = sqlState(cause);
                return "Database connection lost during commit" + (state == null ? "" : " (SQLSTATE " + state + ")");
            }
            cause = cause.getCause();
        }
        return null;
    }

    /**
     * What a failure is, for the one warning line of a scheduled task: the kind of exception,
     * and the SQLSTATE the database or its driver gave when there is one. Nothing else of the
     * failure: its message can quote a statement.
     */
    public static String describe(Throwable failure) {
        String state = sqlState(failure);
        return failure.getClass().getSimpleName() + (state == null ? "" : " (SQLSTATE " + state + ")");
    }

    /** The first SQLSTATE of five characters in the failure and what caused it, or null. */
    private static String sqlState(Throwable failure) {
        Throwable cause = failure;
        for (int depth = 0; cause != null && depth < DEPTH; depth++) {
            if (cause instanceof SQLException sql && sql.getSQLState() != null && sql.getSQLState().matches("[0-9A-Z]{5}")) {
                return sql.getSQLState();
            }
            cause = cause.getCause();
        }
        return null;
    }

    /**
     * True when the failure is, or was caused by, a connection lost while a transaction was
     * being committed: what that transaction wrote may be stored, or not.
     */
    public static boolean commitOutcomeUnknown(Throwable failure) {
        Throwable cause = failure;
        for (int depth = 0; cause != null && depth < DEPTH; depth++) {
            if (cause instanceof CommitOutcomeUnknown) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }

    /** True when the pool gave up on a connection: none came free, or none could be opened, in the time allowed. */
    public static boolean noConnectionInTime(Throwable failure) {
        Throwable cause = failure;
        for (int depth = 0; cause != null && depth < DEPTH; depth++) {
            if (cause instanceof SQLTransientConnectionException) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }

    /**
     * The SQLSTATE by which the database or its driver said the connection is gone, or null when
     * the failure is not that, or happened while committing.
     */
    public static String lostConnectionState(Throwable failure) {
        String found = null;
        Throwable cause = failure;
        for (int depth = 0; cause != null && depth < DEPTH; depth++) {
            if (cause instanceof CommitOutcomeUnknown) {
                return null;
            }
            if (found == null && cause instanceof SQLException sql && saysTheConnectionIsGone(sql.getSQLState())) {
                found = sql.getSQLState();
            }
            cause = cause.getCause();
        }
        return found;
    }

    static boolean saysTheConnectionIsGone(String state) {
        if (state == null || state.length() != 5) {
            return false;
        }
        return (state.startsWith("08") && !state.equals(PROTOCOL_VIOLATION)) || SERVER_ENDING_THE_SESSION.contains(state);
    }
}
