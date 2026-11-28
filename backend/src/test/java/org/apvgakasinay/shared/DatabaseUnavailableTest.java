package org.apvgakasinay.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;

/**
 * What is answered 503 {@code unavailable} and what stays an unexpected error: only what the
 * database or its driver themselves say of a connection that is gone, and the pool giving up.
 */
class DatabaseUnavailableTest {

    private static Throwable wrapped(SQLException cause) {
        return new IllegalStateException("outer", new DataAccessResourceFailureException("PreparedStatementCallback; ...", cause));
    }

    @Test
    void thePoolGivingUpIsRecognisedHoweverDeeplyItIsWrapped() {
        Throwable failure = new CannotCreateTransactionException("Could not open JDBC Connection for transaction",
                new CannotGetJdbcConnectionException("Failed to obtain JDBC Connection",
                        new SQLTransientConnectionException("HikariPool-1 - Connection is not available, request timed out after 2000ms")));
        assertThat(DatabaseUnavailable.noConnectionInTime(failure)).isTrue();
        assertThat(DatabaseUnavailable.reason(failure)).isEqualTo("No database connection in time");
    }

    @Test
    void aConnectionTheServerEndedOrThatFailedIsRecognisedByItsSqlState() {
        for (String state : new String[] {"57P01", "57P02", "57P03", "08006", "08003", "08000", "08001", "08004", "08007"}) {
            Throwable failure = wrapped(new SQLException("FATAL: terminating connection due to administrator command", state));
            assertThat(DatabaseUnavailable.lostConnectionState(failure)).as(state).isEqualTo(state);
            assertThat(DatabaseUnavailable.reason(failure)).as(state).isEqualTo("Database connection lost (SQLSTATE " + state + ")");
        }
    }

    @Test
    void aGenuineFaultIsNeverTakenForALostConnection() {
        // A protocol violation, a cancelled or timed-out statement, the server's limits, a rule of
        // the data, a conflict between transactions, a statement that is wrong: none says the connection is gone.
        for (String state : new String[] {"08P01", "57014", "57000", "57P04", "57P05", "53300", "53100", "54000", "58000", "23505", "23514", "23001",
                "40001", "40P01", "42601", "22023", "0A000", "25P02", "XX000", "", "08", "08006x"}) {
            Throwable failure = wrapped(new SQLException("something else", state));
            assertThat(DatabaseUnavailable.reason(failure)).as(state).isNull();
        }
        assertThat(DatabaseUnavailable.reason(wrapped(new SQLException("no state at all")))).isNull();
        assertThat(DatabaseUnavailable.reason(new DuplicateKeyException("duplicate"))).isNull();
        assertThat(DatabaseUnavailable.reason(new IllegalStateException("a defect"))).isNull();
        assertThat(DatabaseUnavailable.reason(new NullPointerException())).isNull();
        // What the pool says of a connection the application closed and went on using: no state, so not this.
        assertThat(DatabaseUnavailable.reason(new TransactionSystemException("JDBC rollback failed", new SQLException("Connection is closed")))).isNull();
    }

    @Test
    void aConnectionLostWhileCommittingIsNotARequestThatDidNothing() {
        Throwable duringCommit = new IllegalStateException("outer",
                new CommitOutcomeUnknown(new DataAccessResourceFailureException("JDBC commit", new SQLException("An I/O error occurred", "08006"))));
        assertThat(DatabaseUnavailable.lostConnectionState(duringCommit)).isNull();
        assertThat(DatabaseUnavailable.reason(duringCommit)).isNull();
    }

    @Test
    void theLogTextHoldsNothingButAFixedSentenceAndTheState() {
        Throwable failure = wrapped(new SQLException("ERROR: a message that quotes a value: secret-value", "08006"));
        assertThat(DatabaseUnavailable.reason(failure)).isEqualTo("Database connection lost (SQLSTATE 08006)").doesNotContain("secret");
    }

    @Test
    void aWriteWhoseLossChangesNothingCanAskAboutACommitToo() {
        TransactionSystemException atCommit = new CommitOutcomeUnknown(
                new DataAccessResourceFailureException("commit", new SQLException("An I/O error occurred while sending to the backend.", "08006")));
        assertThat(DatabaseUnavailable.reason(atCommit)).isNull();
        assertThat(DatabaseUnavailable.reasonEvenWhileCommitting(atCommit)).isEqualTo("Database connection lost during commit (SQLSTATE 08006)");
        // Everything else is answered as before.
        assertThat(DatabaseUnavailable.reasonEvenWhileCommitting(new DataAccessResourceFailureException("statement",
                new SQLException("FATAL: terminating connection due to administrator command", "57P01"))))
                .isEqualTo("Database connection lost (SQLSTATE 57P01)");
        assertThat(DatabaseUnavailable.reasonEvenWhileCommitting(new DuplicateKeyException("duplicate",
                new SQLException("ERROR: duplicate key value", "23505")))).isNull();
    }

    @Test
    void aScheduledTaskSaysWhatFailedAndTheSqlStateWhenThereIsOne() {
        // Note N3 of the independent check: with the pool's own line silenced, the state was written nowhere.
        assertThat(DatabaseUnavailable.describe(new DataAccessResourceFailureException("PreparedStatementCallback; SQL [delete from ...]",
                new SQLException("FATAL: terminating connection due to administrator command", "57P01"))))
                .isEqualTo("DataAccessResourceFailureException (SQLSTATE 57P01)");
        assertThat(DatabaseUnavailable.describe(new DuplicateKeyException("duplicate", new SQLException("ERROR: duplicate key value", "23505"))))
                .isEqualTo("DuplicateKeyException (SQLSTATE 23505)");
        // The pool giving up has no state of the database to report, and nothing of a message is ever quoted.
        assertThat(DatabaseUnavailable.describe(new CannotCreateTransactionException("Could not open JDBC Connection for transaction",
                new SQLTransientConnectionException("HikariPool-1 - Connection is not available, request timed out after 2000ms"))))
                .isEqualTo("CannotCreateTransactionException");
        assertThat(DatabaseUnavailable.describe(new IllegalStateException("a secret in a message"))).isEqualTo("IllegalStateException");
    }
}
