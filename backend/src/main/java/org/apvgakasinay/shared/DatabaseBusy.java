package org.apvgakasinay.shared;

import java.sql.SQLTransientConnectionException;

/**
 * The one failure that is not an error of this application: no database connection could be had
 * within the time a request may wait for one (spring.datasource.hikari.connection-timeout,
 * application.yaml). Every connection was in use, or the database could not be reached.
 *
 * <p>A request that meets it is told so at once, 503 {@code unavailable} with
 * {@code Retry-After}, which the contract defines for every operation. It did nothing: no
 * transaction had started. It is never left waiting, and never answered as an unexpected error.
 */
public final class DatabaseBusy {

    /** How long a client is asked to wait before trying again, in seconds. */
    public static final String RETRY_AFTER = "5";

    private DatabaseBusy() {
    }

    /** True when the failure, or anything that caused it, is the pool giving up on a connection. */
    public static boolean is(Throwable failure) {
        Throwable cause = failure;
        for (int depth = 0; cause != null && depth < 16; depth++) {
            if (cause instanceof SQLTransientConnectionException) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }
}
