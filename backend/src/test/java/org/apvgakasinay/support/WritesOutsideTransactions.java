package org.apvgakasinay.support;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.regex.Pattern;
import org.apvgakasinay.shared.RequestWork;

/**
 * Watches every statement of every request in the integration tests: a statement that writes
 * while its connection is not in a transaction is noted, with where it happened, and
 * {@link ConnectionNestingCheck} fails the test during which it happened.
 *
 * <p>The application decides whether a request may still be answered "503, nothing was done"
 * by what the request has committed so far (shared/RequestWork), and it learns of a commit
 * where a transaction ends. A write that commits by itself, outside any transaction, would
 * pass unseen, and a request could then be told that nothing was done when something was. So
 * there is to be no such write in a request, and this is what finds one.
 *
 * <p>Only requests are watched: the scheduled tasks, the operator's commands and the tests' own
 * statements are answered to nobody. What a statement does is read from its first word, which
 * is enough for the statements this application writes; the watched connections are those
 * {@link ConnectionNesting} hands out.
 */
public final class WritesOutsideTransactions {

    private static final Queue<String> FOUND = new ConcurrentLinkedQueue<>();
    private static final Pattern WRITES = Pattern.compile("^\\s*(insert|update|delete|merge|truncate)\\b.*", Pattern.DOTALL);
    private static final Pattern WRITES_INSIDE = Pattern.compile(".*\\b(insert\\s+into|delete\\s+from|update\\s+\\S+\\s+set)\\b.*", Pattern.DOTALL);

    private WritesOutsideTransactions() {
    }

    /** Every write a request made outside a transaction since the last call, and forgets them. */
    public static List<String> drain() {
        List<String> found = new ArrayList<>();
        for (String one = FOUND.poll(); one != null; one = FOUND.poll()) {
            found.add(one);
        }
        return found;
    }

    /**
     * Looks at one call on a connection and returns its result, watched in turn when it is a
     * statement that will be given its text later.
     */
    static Object watched(Connection real, Method method, Object[] arguments, Object result) throws SQLException {
        String name = method.getName();
        if ((name.equals("prepareStatement") || name.equals("prepareCall")) && arguments != null && arguments[0] instanceof String sql) {
            note(real, sql);
            return result;
        }
        if (name.equals("createStatement") && result instanceof Statement statement) {
            InvocationHandler handler = (proxy, called, given) -> {
                if (given != null && given.length > 0 && given[0] instanceof String sql
                        && (called.getName().startsWith("execute") || called.getName().equals("addBatch"))) {
                    note(real, sql);
                }
                try {
                    return called.invoke(statement, given);
                } catch (InvocationTargetException failure) {
                    throw failure.getCause();
                }
            };
            return Proxy.newProxyInstance(Statement.class.getClassLoader(), new Class<?>[] {Statement.class}, handler);
        }
        return result;
    }

    private static void note(Connection real, String sql) throws SQLException {
        if (!RequestWork.inRequest() || !real.getAutoCommit() || !writes(sql)) {
            return;
        }
        StringBuilder frames = new StringBuilder();
        for (StackTraceElement frame : new Throwable().getStackTrace()) {
            String type = frame.getClassName();
            if (type.startsWith("org.apvgakasinay.") && !type.startsWith("org.apvgakasinay.support.")) {
                frames.append("\n      at ").append(type.replaceAll("\\$\\$SpringCGLIB\\$\\$\\d+", "")).append('.').append(frame.getMethodName())
                        .append(':').append(frame.getLineNumber());
            }
        }
        String first = sql.strip().replaceAll("\\s+", " ");
        FOUND.add("a request wrote outside any transaction: \"" + (first.length() > 60 ? first.substring(0, 60) + "..." : first) + "\"" + frames);
    }

    static boolean writes(String sql) {
        String text = sql.toLowerCase(Locale.ROOT);
        return WRITES.matcher(text).matches() || (text.stripLeading().startsWith("with") && WRITES_INSIDE.matcher(text).matches());
    }
}
