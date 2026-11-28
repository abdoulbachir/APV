package org.apvgakasinay.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.AbstractDataSource;

/**
 * A request waits in vain for a database connection once at most (re-check of milestone 2B,
 * observation O1): after the pool has refused it once, its later demands fail at once and never
 * reach the pool.
 */
class ConnectionWaitTest {

    /** A pool that counts what reaches it and answers as it is told. */
    private static final class Pool extends AbstractDataSource {

        final AtomicInteger asked = new AtomicInteger();
        SQLException failure;

        @Override
        public Connection getConnection() throws SQLException {
            asked.incrementAndGet();
            if (failure != null) {
                throw failure;
            }
            return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[] {Connection.class}, (proxy, method, arguments) -> null);
        }

        @Override
        public Connection getConnection(String username, String password) throws SQLException {
            return getConnection();
        }
    }

    private final Pool pool = new Pool();
    private final DataSource watched = (DataSource) new ConnectionWait().postProcessAfterInitialization(pool, "dataSource");

    @AfterEach
    void leaveNoRequestOpen() {
        ConnectionWait.endRequest();
    }

    private static SQLException exhausted() {
        return new SQLTransientConnectionException("HikariPool-1 - Connection is not available, request timed out after 2000ms");
    }

    @Test
    void afterOneWaitInVainARequestIsRefusedAtOnceAndThePoolIsNotAskedAgain() {
        pool.failure = exhausted();
        ConnectionWait.beginRequest();

        assertThatThrownBy(watched::getConnection).isSameAs(pool.failure);
        assertThat(pool.asked).hasValue(1);

        // The session being saved, the user being named for a failed request: none of them waits again.
        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(watched::getConnection).isInstanceOf(SQLTransientConnectionException.class).isNotSameAs(pool.failure);
            assertThatThrownBy(() -> watched.getConnection("user", "password")).isInstanceOf(SQLTransientConnectionException.class);
        }
        assertThat(pool.asked).hasValue(1);
        // And what they get is what is answered 503.
        try {
            watched.getConnection();
        } catch (SQLException refused) {
            assertThat(DatabaseUnavailable.reason(refused)).isEqualTo("No database connection in time");
        }
    }

    @Test
    void theNextRequestOnTheSameThreadStartsAfresh() throws SQLException {
        pool.failure = exhausted();
        ConnectionWait.beginRequest();
        assertThatThrownBy(watched::getConnection).isInstanceOf(SQLTransientConnectionException.class);
        ConnectionWait.endRequest();

        pool.failure = null;
        ConnectionWait.beginRequest();
        assertThat(watched.getConnection()).isNotNull();
        assertThat(pool.asked).hasValue(2);
    }

    @Test
    void aRequestThatIsGivenItsConnectionsIsNeverRefused() throws SQLException {
        ConnectionWait.beginRequest();
        for (int i = 0; i < 5; i++) {
            assertThat(watched.getConnection()).isNotNull();
        }
        assertThat(pool.asked).hasValue(5);
    }

    @Test
    void anotherFailureOfTheDatabaseDoesNotStopLaterDemands() throws SQLException {
        ConnectionWait.beginRequest();
        pool.failure = new SQLException("something else", "XX000");
        assertThatThrownBy(watched::getConnection).isSameAs(pool.failure);
        pool.failure = null;
        assertThat(watched.getConnection()).isNotNull();
        assertThat(pool.asked).hasValue(2);
    }

    @Test
    void workThatBelongsToNoRequestWaitsEachTimeAsBefore() {
        pool.failure = exhausted();
        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(watched::getConnection).isSameAs(pool.failure);
        }
        assertThat(pool.asked).hasValue(3);
    }

    @Test
    void aPoolIsWrappedOnceAndNothingElseIsTouched() {
        ConnectionWait wait = new ConnectionWait();
        assertThat(wait.postProcessAfterInitialization(watched, "dataSource")).isSameAs(watched);
        Object other = new Object();
        assertThat(wait.postProcessAfterInitialization(other, "other")).isSameAs(other);
    }
}
