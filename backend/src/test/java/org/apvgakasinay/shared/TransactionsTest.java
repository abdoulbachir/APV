package org.apvgakasinay.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The transaction manager when the connection of a transaction is lost (re-check of milestone
 * 2B, observation O2). No database is needed: the connection here is a stand-in that records
 * what is asked of it.
 */
class TransactionsTest {

    /** One connection, which can be closed under the transaction as the pool closes a broken one. */
    private static final class OneConnection extends AbstractDataSource {

        final List<String> calls = new ArrayList<>();
        boolean closed;
        SQLException onCommit;

        @Override
        public Connection getConnection() {
            return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[] {Connection.class}, (proxy, method, arguments) -> {
                switch (method.getName()) {
                    case "isClosed":
                        return closed;
                    case "getAutoCommit":
                        return true;
                    case "commit":
                        calls.add("commit");
                        if (onCommit != null) {
                            throw onCommit;
                        }
                        return null;
                    case "rollback":
                        calls.add("rollback");
                        if (closed) {
                            // What the pool answers on a connection it has thrown away.
                            throw new SQLException("Connection is closed");
                        }
                        return null;
                    case "setAutoCommit", "setReadOnly", "setTransactionIsolation", "close":
                        if (closed && !method.getName().equals("close")) {
                            throw new SQLException("Connection is closed");
                        }
                        return null;
                    case "hashCode":
                        return System.identityHashCode(proxy);
                    case "equals":
                        return proxy == arguments[0];
                    case "toString":
                        return "stand-in connection";
                    default:
                        Class<?> type = method.getReturnType();
                        return type == boolean.class ? Boolean.FALSE : type == int.class ? Integer.valueOf(0) : null;
                }
            });
        }

        @Override
        public Connection getConnection(String username, String password) {
            return getConnection();
        }
    }

    private final OneConnection database = new OneConnection();
    private final TransactionTemplate transaction = new TransactionTemplate(new Transactions.LossAware(database));

    @Test
    void whenTheConnectionIsGoneNothingIsRolledBackAndTheFailureThatSaidSoIsWhatComesOut() {
        DataAccessResourceFailureException lost = new DataAccessResourceFailureException("PreparedStatementCallback; ...",
                new SQLException("FATAL: terminating connection due to administrator command", "57P01"));

        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            // The statement fails and the pool closes the broken connection under the transaction.
            database.closed = true;
            throw lost;
        })).isSameAs(lost);

        assertThat(database.calls).doesNotContain("rollback", "commit");
        assertThat(DatabaseUnavailable.reason(lost)).isEqualTo("Database connection lost (SQLSTATE 57P01)");
    }

    @Test
    void aTransactionThatFailsOnALiveConnectionIsRolledBackAsAlways() {
        IllegalStateException defect = new IllegalStateException("a defect");
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            throw defect;
        })).isSameAs(defect);
        assertThat(database.calls).containsExactly("rollback");
    }

    @Test
    void aTransactionThatSucceedsIsCommittedAsAlways() {
        String result = transaction.execute(status -> "done");
        assertThat(result).isEqualTo("done");
        assertThat(database.calls).containsExactly("commit");
    }

    @Test
    void aConnectionLostWhileCommittingIsNamedSoAndIsNotARequestThatDidNothing() {
        database.onCommit = new SQLException("An I/O error occurred while sending to the backend.", "08006");
        assertThatThrownBy(() -> transaction.execute(status -> "done"))
                .isInstanceOf(CommitOutcomeUnknown.class)
                .hasRootCause(database.onCommit)
                .satisfies(failure -> assertThat(DatabaseUnavailable.reason(failure)).isNull());
    }

    @Test
    void aCommitRefusedByARuleOfTheDataIsPassedOnUnchanged() {
        // A deferred constraint speaks at commit; the code that expects it must still see it as it is.
        database.onCommit = new SQLException("ERROR: duplicate key value violates unique constraint", "23505");
        assertThatThrownBy(() -> transaction.execute(status -> "done"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .isNotInstanceOf(CommitOutcomeUnknown.class);
    }

    // What a request has recorded (independent check of the re-check branch, finding P1).

    @org.junit.jupiter.api.AfterEach
    void leaveNoRequestOpen() {
        RequestWork.endRequest();
    }

    @Test
    void aCommitOfARequestIsNotedAsRecordedWork() {
        RequestWork.beginRequest("request");
        transaction.execute(status -> "done");
        assertThat(RequestWork.anythingRecorded()).isTrue();
    }

    @Test
    void aTransactionThatRollsBackRecordsNothing() {
        RequestWork.beginRequest("request");
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            throw new IllegalStateException("refused");
        })).isInstanceOf(IllegalStateException.class);
        transaction.executeWithoutResult(status -> status.setRollbackOnly());
        assertThat(RequestWork.anythingRecorded()).isFalse();
    }

    @Test
    void aReadOnlyTransactionRecordsNothing() {
        RequestWork.beginRequest("request");
        TransactionTemplate reading = new TransactionTemplate(new Transactions.LossAware(database));
        reading.setReadOnly(true);
        reading.execute(status -> "read");
        assertThat(database.calls).containsExactly("commit");
        assertThat(RequestWork.anythingRecorded()).isFalse();
    }

    @Test
    void aTransactionThatOnlyCountsRecordsNothingAndTheNextOneDoes() {
        RequestWork.beginRequest("request");
        transaction.executeWithoutResult(status -> RequestWork.thisTransactionOnlyCounts());
        assertThat(RequestWork.anythingRecorded()).as("a counted attempt").isFalse();

        // It said so of itself only: the transaction after it is the request's work.
        transaction.execute(status -> "done");
        assertThat(RequestWork.anythingRecorded()).isTrue();
    }

    @Test
    void whatTheSessionStoreCommitsForItselfRecordsNothing() {
        RequestWork.beginRequest("request");
        RequestWork.notTheRequestsOwn(() -> transaction.execute(status -> "looked up"));
        assertThat(RequestWork.anythingRecorded()).isFalse();
    }

    @Test
    void aCommitWhoseOutcomeIsUnknownCountsAsRecorded() {
        RequestWork.beginRequest("request");
        database.onCommit = new SQLException("An I/O error occurred while sending to the backend.", "08006");
        assertThatThrownBy(() -> transaction.execute(status -> "done")).isInstanceOf(CommitOutcomeUnknown.class);
        assertThat(RequestWork.anythingRecorded()).isTrue();
    }

    @Test
    void aCommitTheDatabaseRefusedRecordsNothing() {
        RequestWork.beginRequest("request");
        database.onCommit = new SQLException("ERROR: duplicate key value violates unique constraint", "23505");
        assertThatThrownBy(() -> transaction.execute(status -> "done")).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(RequestWork.anythingRecorded()).isFalse();
    }

    @Test
    void outsideARequestACommitIsOnlyACommit() {
        transaction.execute(status -> "a scheduled task");
        assertThat(database.calls).containsExactly("commit");
        assertThat(RequestWork.anythingRecorded()).isFalse();
    }
}
