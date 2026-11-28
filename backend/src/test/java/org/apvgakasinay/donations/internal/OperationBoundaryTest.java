package org.apvgakasinay.donations.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The edge of a donation operation: work that needs a transaction of its own is never done
 * while the operation's transaction holds its connection (independent review of 2B, N1).
 */
class OperationBoundaryTest {

    private final OperationBoundary boundary = new OperationBoundary(null);
    private final List<String> done = new ArrayList<>();

    @AfterEach
    void noTransactionIsLeftMarked() {
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    /** Stands for the body of a transactional service method. */
    private <T> T inTransaction(java.util.function.Supplier<T> body) {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            return body.get();
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test
    void workLeftInsideATransactionIsDoneWhenTheTransactionHasEndedAndInOrder() {
        String answer = boundary.run(() -> inTransaction(() -> {
            boundary.afterwards(() -> done.add("first, transaction active: " + TransactionSynchronizationManager.isActualTransactionActive()));
            boundary.afterwards(() -> done.add("second"));
            done.add("the operation");
            return "answered";
        }));

        assertThat(answer).isEqualTo("answered");
        assertThat(done).containsExactly("the operation", "first, transaction active: false", "second");
    }

    @Test
    void workLeftByAnOperationThatIsRefusedIsStillDoneAndTheRefusalIsTheAnswer() {
        IllegalArgumentException refusal = new IllegalArgumentException("refused");

        assertThatThrownBy(() -> boundary.run(() -> inTransaction(() -> {
            boundary.afterwards(() -> done.add("the refusal is recorded"));
            throw refusal;
        }))).isSameAs(refusal);
        assertThat(done).containsExactly("the refusal is recorded");
    }

    @Test
    void anAnswerIsNotGivenWhenTheRecordThatGoesWithItCannotBeWritten() {
        IllegalStateException unrecorded = new IllegalStateException("the record failed");

        assertThatThrownBy(() -> boundary.run(() -> inTransaction(() -> {
            boundary.afterwards(() -> {
                throw unrecorded;
            });
            return "a screenshot";
        }))).isSameAs(unrecorded);

        IllegalArgumentException refusal = new IllegalArgumentException("refused");
        assertThatThrownBy(() -> boundary.run(() -> inTransaction(() -> {
            boundary.afterwards(() -> {
                throw unrecorded;
            });
            throw refusal;
        }))).isSameAs(unrecorded).satisfies(failure -> assertThat(failure.getSuppressed()).contains(refusal));
    }

    @Test
    void withNoTransactionTheWorkIsDoneAtOnce() {
        boundary.afterwards(() -> done.add("at once"));
        assertThat(done).containsExactly("at once");

        boundary.run(() -> {
            boundary.afterwards(() -> done.add("at once, inside an operation"));
            done.add("then the rest");
            return null;
        });
        assertThat(done).containsExactly("at once", "at once, inside an operation", "then the rest");
    }

    @Test
    void aTransactionThatWasNotStartedThroughAnOperationCannotLeaveWorkAndAnOperationNeverStartsInsideATransaction() {
        assertThatThrownBy(() -> inTransaction(() -> {
            boundary.afterwards(() -> done.add("never"));
            return null;
        })).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> inTransaction(() -> boundary.run(() -> "never"))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> boundary.run(() -> boundary.run(() -> "never"))).isInstanceOf(IllegalStateException.class);
        assertThat(done).isEmpty();

        // Nothing is left behind by a refused start: the next operation runs.
        assertThat(boundary.run(() -> "next")).isEqualTo("next");
    }
}
