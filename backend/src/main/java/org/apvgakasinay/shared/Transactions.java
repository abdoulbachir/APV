package org.apvgakasinay.shared;

import java.sql.Connection;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.transaction.autoconfigure.TransactionManagerCustomizers;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.JdbcTransactionObjectSupport;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

/**
 * The transaction manager of the web application: the framework's own, with two corrections for
 * a database connection that is lost while a transaction is open ({@link DatabaseUnavailable}).
 *
 * <p><b>Rolling back on a connection that no longer exists.</b> When a statement fails because
 * the connection is gone, the pool throws the connection away at once. The framework then tries
 * to roll the transaction back on it, fails, logs the first failure as an error with its stack
 * trace and reports the failed rollback in its place, which says nothing of what happened. But
 * there is nothing to roll back: the database ended the transaction when the connection ended.
 * Here a rollback on a closed connection does nothing, and the failure that caused it goes on
 * to whoever answers the request.
 *
 * <p><b>Losing the connection while committing.</b> That failure is given a name of its own,
 * {@link CommitOutcomeUnknown}, so that it is never taken for a request that did nothing. A
 * commit that fails for any other reason (a deferred constraint, for one) is passed on unchanged.
 *
 * <p>It is also where a request's commits are noted ({@link RequestWork}): once a request has
 * committed work, a database lost later in it is never answered "nothing was done".
 */
@Configuration(proxyBeanMethods = false)
class Transactions {

    @Bean
    JdbcTransactionManager transactionManager(DataSource dataSource, ObjectProvider<TransactionManagerCustomizers> customizers) {
        JdbcTransactionManager manager = new LossAware(dataSource);
        customizers.ifAvailable(all -> all.customize(manager));
        return manager;
    }

    static final class LossAware extends JdbcTransactionManager {

        LossAware(DataSource dataSource) {
            super(dataSource);
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            if (connectionClosed(status)) {
                if (logger.isDebugEnabled()) {
                    logger.debug("Nothing to roll back: the connection of this transaction is closed");
                }
                return;
            }
            super.doRollback(status);
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            // Asked before the commit: what the transaction says of itself goes with it.
            boolean workOfARequest = !status.isReadOnly() && RequestWork.countsCommits();
            try {
                super.doCommit(status);
            } catch (RuntimeException failure) {
                if (DatabaseUnavailable.lostConnectionState(failure) != null) {
                    if (workOfARequest) {
                        // It may have been recorded: nothing that follows may say it was not.
                        RequestWork.recorded();
                    }
                    throw new CommitOutcomeUnknown(failure);
                }
                throw failure;
            }
            if (workOfARequest) {
                RequestWork.recorded();
            }
        }

        private static boolean connectionClosed(DefaultTransactionStatus status) {
            if (!(status.getTransaction() instanceof JdbcTransactionObjectSupport transaction) || !transaction.hasConnectionHolder()) {
                return false;
            }
            Connection connection = transaction.getConnectionHolder().getConnection();
            try {
                // Answered by the pool from what it already knows; nothing is sent to the database.
                return connection.isClosed();
            } catch (SQLException unknown) {
                return false;
            }
        }
    }
}
