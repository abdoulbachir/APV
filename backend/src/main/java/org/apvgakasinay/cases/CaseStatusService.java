package org.apvgakasinay.cases;

import org.apvgakasinay.cases.internal.CaseRepository;
import org.apvgakasinay.cases.internal.CaseRepository.StatusRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The status transitions that money causes (contract/financial-terms.md, section 9;
 * contract/donation-lifecycle.md, 9.3). The donations module calls this in the transaction that
 * has just written a ledger entry on a case, so the entry and the status change commit together.
 *
 * <ul>
 *   <li>{@code received} reaching the goal: {@code active} becomes {@code funded}.</li>
 *   <li>{@code received} falling below the goal: {@code funded} returns to {@code active}.</li>
 *   <li>A {@code delivered} or {@code closed} case never changes by itself: it is reported back
 *       as needing review, which the caller records in the audit log.</li>
 *   <li>The general fund has no goal and its status never changes.</li>
 * </ul>
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class CaseStatusService {

    /** What a money movement did to a case's status. {@code before} equals {@code after} when nothing changed. */
    public record StatusOutcome(String caseCode, String before, String after, boolean reviewNeeded) {

        public boolean changed() {
            return !before.equals(after);
        }
    }

    private final CaseRepository repository;

    public CaseStatusService(CaseRepository repository) {
        this.repository = repository;
    }

    public StatusOutcome afterMoneyMoved(long caseId) {
        StatusRow row = repository.lockForStatus(caseId).orElseThrow(() -> new IllegalStateException("no case " + caseId));
        String status = row.status();
        if (status.equals("delivered") || status.equals("closed")) {
            // Flagged for review in the staff list until cleared (CA 6.5).
            repository.flagForReview(caseId);
            return new StatusOutcome(row.code(), status, status, true);
        }
        return recompute(caseId, row);
    }

    /**
     * After a transfer in or out (contract/money-out.md 3.1, 5): {@code active} and {@code funded}
     * follow {@code received} as for a gift (FT 9), and a transfer never raises the review flag,
     * whatever the case's status. Its undoing is a correction, and goes through
     * {@link #afterMoneyMoved}.
     */
    public StatusOutcome afterTransfer(long caseId) {
        StatusRow row = repository.lockForStatus(caseId).orElseThrow(() -> new IllegalStateException("no case " + caseId));
        return recompute(caseId, row);
    }

    /**
     * After a goal was changed by staff (CA 6.1): {@code active} and {@code funded} follow the goal
     * and {@code received} (FT 9). A delivered or closed case does not change.
     */
    public StatusOutcome afterGoalChanged(long caseId) {
        StatusRow row = repository.lockForStatus(caseId).orElseThrow(() -> new IllegalStateException("no case " + caseId));
        return recompute(caseId, row);
    }

    private StatusOutcome recompute(long caseId, StatusRow row) {
        String status = row.status();
        if (!status.equals("active") && !status.equals("funded")) {
            return new StatusOutcome(row.code(), status, status, false);
        }
        if (!row.kind().equals("case")) {
            return new StatusOutcome(row.code(), status, status, false);
        }
        if (row.goalCents() == null) {
            // Removing the goal makes a funded case active (CA 6.1).
            if (status.equals("funded")) {
                repository.setStatus(caseId, "active");
                return new StatusOutcome(row.code(), status, "active", false);
            }
            return new StatusOutcome(row.code(), status, status, false);
        }
        String next = status;
        if (status.equals("active") && row.received() >= row.goalCents()) {
            next = "funded";
        } else if (status.equals("funded") && row.received() < row.goalCents()) {
            next = "active";
        }
        if (!next.equals(status)) {
            repository.setStatus(caseId, next);
        }
        return new StatusOutcome(row.code(), status, next, false);
    }
}
