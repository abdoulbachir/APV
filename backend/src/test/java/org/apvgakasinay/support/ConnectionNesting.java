package org.apvgakasinay.support;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.stereotype.Component;

/**
 * Watches the connection pool in every integration test: a thread that asks for a connection
 * while it already holds one is noted, with where it happened.
 *
 * <p>That is the pattern that can stop the whole site. A request that holds one connection and
 * waits for a second one cannot go on until some other request gives one back; when as many
 * requests as the pool has connections reach that point together, none ever does. It only
 * shows under load, so no ordinary test would see it. Seen from here it shows on the first
 * request that does it, alone: {@link ConnectionNestingCheck} fails any test during which it
 * happened, so every path a test exercises is checked.
 *
 * <p>Every connection handed out is also watched for a second thing, a write a request makes
 * outside any transaction ({@link WritesOutsideTransactions}), and every connection asked for
 * for a third, a request that still needs the database after its answer has started
 * ({@link AfterTheAnswerStarted}).
 *
 * <p>This class is in the test tree and is found by the application's component scan there; the
 * application itself has no such thing.
 */
@Component
public class ConnectionNesting implements BeanPostProcessor {

    private static final ThreadLocal<AtomicInteger> HELD = ThreadLocal.withInitial(AtomicInteger::new);
    private static final ThreadLocal<Boolean> ALLOWED = ThreadLocal.withInitial(() -> false);
    private static final Queue<String> FOUND = new ConcurrentLinkedQueue<>();

    /** Every place a thread asked for a second connection since the last call, and forgets them. */
    public static List<String> drain() {
        List<String> found = new ArrayList<>();
        for (String one = FOUND.poll(); one != null; one = FOUND.poll()) {
            found.add(one);
        }
        return found;
    }

    /** For a test that takes several connections on purpose, on its own thread. */
    public static <T> T allowed(Supplier<T> work) {
        ALLOWED.set(true);
        try {
            return work.get();
        } finally {
            ALLOWED.set(false);
        }
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
        return bean instanceof DataSource pool && !(bean instanceof Watched) ? new Watched(pool) : bean;
    }

    private static final class Watched extends DelegatingDataSource {

        Watched(DataSource pool) {
            super(pool);
        }

        @Override
        public Connection getConnection() throws SQLException {
            AfterTheAnswerStarted.aConnectionIsAskedFor();
            NoConnectionFor.aConnectionIsAskedFor();
            // Noted before the pool is asked: when the pattern does its harm, the pool never answers.
            AtomicInteger held = note();
            return counted(super.getConnection(), held);
        }

        @Override
        public Connection getConnection(String username, String password) throws SQLException {
            AfterTheAnswerStarted.aConnectionIsAskedFor();
            NoConnectionFor.aConnectionIsAskedFor();
            AtomicInteger held = note();
            return counted(super.getConnection(username, password), held);
        }

        private static AtomicInteger note() {
            AtomicInteger held = HELD.get();
            if (held.get() > 0 && !ALLOWED.get()) {
                String where = where();
                if (where != null) {
                    FOUND.add(where);
                }
            }
            return held;
        }

        /**
         * The application's own frames of the call, or null for the two places that are known and
         * are not requests:
         *
         * <ul>
         * <li>the database migration tool, which uses two connections while the application starts;
         * <li>the operator's staff commands (identity's StaffAdministration, accepted in milestone 1),
         *     which write their audit record in a transaction of its own from inside the command's
         *     transaction. A command is typed at the server's terminal and runs alone, in a process
         *     and with a pool of its own, never over the network (identity-and-security.md, 8.1): it
         *     uses two of that pool's connections and nothing else is waiting for one.
         * </ul>
         */
        private static String where() {
            StringBuilder frames = new StringBuilder();
            for (StackTraceElement frame : new Throwable().getStackTrace()) {
                String name = frame.getClassName();
                if (name.startsWith("org.flywaydb.") || name.startsWith("org.apvgakasinay.identity.internal.StaffAdministration")) {
                    return null;
                }
                if (name.startsWith("org.apvgakasinay.") && !name.startsWith(ConnectionNesting.class.getName())) {
                    frames.append("\n      at ").append(name.replaceAll("\\$\\$SpringCGLIB\\$\\$\\d+", "")).append('.').append(frame.getMethodName())
                            .append(':').append(frame.getLineNumber());
                }
            }
            return "a second connection was asked for while one was held (thread " + Thread.currentThread().getName() + ")" + frames;
        }

        private static Connection counted(Connection real, AtomicInteger held) {
            held.incrementAndGet();
            AtomicBoolean open = new AtomicBoolean(true);
            InvocationHandler handler = (proxy, method, arguments) -> {
                if (method.getName().equals("close") && open.compareAndSet(true, false)) {
                    held.decrementAndGet();
                }
                try {
                    return WritesOutsideTransactions.watched(real, method, arguments, method.invoke(real, arguments));
                } catch (InvocationTargetException failure) {
                    throw failure.getCause();
                }
            };
            return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[] {Connection.class}, handler);
        }
    }
}
