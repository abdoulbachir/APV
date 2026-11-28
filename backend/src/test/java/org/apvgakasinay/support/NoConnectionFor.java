package org.apvgakasinay.support;

import java.sql.SQLException;
import java.util.function.Supplier;

/**
 * Stages a database that cannot be reached at one chosen place of the application: while the
 * work runs, a connection asked for from a method of the named class is refused with the
 * SQLSTATE of a connection that could not be made (08006), and every other connection is given
 * as usual. For the places a trigger cannot reach ({@link ConnectionCut} needs a statement
 * that writes).
 *
 * <p>Not as a full pool refuses one: a request that has waited in vain for a connection is
 * given no second one (shared/ConnectionWait), which would also keep its session from being
 * written and hide what the test is about.
 *
 * <p>The watched pool of the tests asks here before every connection ({@link ConnectionNesting}).
 */
public final class NoConnectionFor {

    private static volatile String refused;

    private NoConnectionFor() {
    }

    /** Runs the work with the database out of reach of the methods of the class of this name. */
    public static <T> T callsFrom(String typeName, Supplier<T> work) {
        refused = typeName;
        try {
            return work.get();
        } finally {
            refused = null;
        }
    }

    /** Called by the watched pool for every connection asked for, before the pool is asked. */
    static void aConnectionIsAskedFor() throws SQLException {
        String type = refused;
        if (type == null) {
            return;
        }
        for (StackTraceElement frame : new Throwable().getStackTrace()) {
            if (frame.getClassName().equals(type)) {
                throw new SQLException("staged by the test: the database cannot be reached from here", "08006");
            }
        }
    }
}
