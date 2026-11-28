package org.apvgakasinay.support;

import java.sql.SQLTransientConnectionException;
import java.util.function.Supplier;

/**
 * Stages a database that cannot be had at one chosen place of the application: while the work
 * runs, a connection asked for from a method of the named class is refused the way a full pool
 * refuses one, and every other connection is given as usual. For the places a trigger cannot
 * reach ({@link ConnectionCut} needs a statement that writes).
 *
 * <p>The watched pool of the tests asks here before every connection ({@link ConnectionNesting}).
 */
public final class NoConnectionFor {

    private static volatile String refused;

    private NoConnectionFor() {
    }

    /** Runs the work with no connection to be had by the methods of the class of this name. */
    public static <T> T callsFrom(String typeName, Supplier<T> work) {
        refused = typeName;
        try {
            return work.get();
        } finally {
            refused = null;
        }
    }

    /** Called by the watched pool for every connection asked for, before the pool is asked. */
    static void aConnectionIsAskedFor() throws SQLTransientConnectionException {
        String type = refused;
        if (type == null) {
            return;
        }
        for (StackTraceElement frame : new Throwable().getStackTrace()) {
            if (frame.getClassName().equals(type)) {
                throw new SQLTransientConnectionException("staged by the test: no connection is to be had here");
            }
        }
    }
}
