package org.apvgakasinay.shared;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import javax.sql.DataSource;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.stereotype.Component;

/**
 * One wait for a database connection per request, at most.
 *
 * <p>A request asks the pool for a connection several times, one after the other: for its
 * session, for a counter, for its own work, for the session again when the answer is sent. Each
 * of those may wait as long as the pool allows (spring.datasource.hikari.connection-timeout).
 * When no connection is to be had, the first of them fails after that time; but the framework
 * then asks again on the way out (to save the session, to name the user of a request that
 * failed), and each of those waited the same time again before the request was answered 503.
 *
 * <p>So the pool is watched from here. Once a request has waited in vain for a connection, every
 * later demand it makes fails at once, with the same failure, and the request is answered
 * {@link DatabaseUnavailable 503} after the one wait. {@link RequestIdFilter}, the outermost
 * filter, opens and closes the request. Work that belongs to no request (the scheduled tasks,
 * the start of the application) is not touched: each of its demands waits as before.
 */
@Component
public class ConnectionWait implements BeanPostProcessor {

    /** True once this thread's request has been refused a connection; no value outside a request. */
    private static final ThreadLocal<boolean[]> REQUEST = new ThreadLocal<>();

    /** Called where a request enters. */
    static void beginRequest() {
        REQUEST.set(new boolean[1]);
    }

    /** Called where that request leaves, whatever happened. */
    static void endRequest() {
        REQUEST.remove();
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
        return bean instanceof DataSource pool && !(bean instanceof OneWait) ? new OneWait(pool) : bean;
    }

    static final class OneWait extends DelegatingDataSource {

        OneWait(DataSource pool) {
            super(pool);
        }

        @Override
        public Connection getConnection() throws SQLException {
            boolean[] refused = REQUEST.get();
            refuseAtOnce(refused);
            try {
                return super.getConnection();
            } catch (SQLTransientConnectionException none) {
                noted(refused);
                throw none;
            }
        }

        @Override
        public Connection getConnection(String username, String password) throws SQLException {
            boolean[] refused = REQUEST.get();
            refuseAtOnce(refused);
            try {
                return super.getConnection(username, password);
            } catch (SQLTransientConnectionException none) {
                noted(refused);
                throw none;
            }
        }

        private static void refuseAtOnce(boolean[] refused) throws SQLTransientConnectionException {
            if (refused != null && refused[0]) {
                throw new SQLTransientConnectionException("No connection: this request has already waited for one in vain");
            }
        }

        private static void noted(boolean[] refused) {
            if (refused != null) {
                refused[0] = true;
            }
        }
    }
}
