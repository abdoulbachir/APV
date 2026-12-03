package org.apvgakasinay.donations;

import java.util.List;
import java.util.Map;

/**
 * What withdrawing a case does to its money out (contract/money-out.md 3.4, 9.2), in the
 * withdrawal's transaction: case administration calls it, the donations module does it.
 *
 * <ol>
 *   <li>{@link #withdrawing}, once the case's texts carry the neutral notice and before its
 *       outbox rows are given up: the private notes of its disbursements and of their
 *       corrections are erased, its proofs are marked gone (their files are deleted once the
 *       withdrawal commits, the evidence sweep being the backstop), the public reason of every
 *       transfer and transfer undoing touching it becomes the notice's sentence on both sides,
 *       and the staff emails about its disbursements still waiting are given up.</li>
 *   <li>{@link #queueAgain}, once the case's outbox rows are given up: those staff emails are
 *       queued again, with the neutral title, to the accounts they were for that are still
 *       super administrators.</li>
 * </ol>
 *
 * Every amount, date, method and ledger entry stays.
 */
public interface MoneyOnWithdrawal {

    /** What {@link #withdrawing} did, for the withdrawal's audit record, and the staff emails to queue again. */
    record Withdrawn(int notesErased, int proofsDeleted, int reasonsOverwritten, Map<Long, List<Long>> notices) {

        @Override
        public String toString() {
            return "Withdrawn[" + notesErased + ", " + proofsDeleted + ", " + reasonsOverwritten + "]";
        }
    }

    Withdrawn withdrawing(long caseId);

    /** Returns how many staff emails were queued again. */
    int queueAgain(long caseId, Withdrawn withdrawn);
}
