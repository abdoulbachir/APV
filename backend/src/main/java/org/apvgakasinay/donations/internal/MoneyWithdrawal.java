package org.apvgakasinay.donations.internal;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.apvgakasinay.cases.WithdrawnNotice;
import org.apvgakasinay.donations.MoneyOnWithdrawal;
import org.apvgakasinay.donations.internal.MoneyRepository.NoticeRow;
import org.apvgakasinay.donations.internal.MoneyRepository.Proof;
import org.apvgakasinay.identity.CaseMail;
import org.apvgakasinay.identity.StaffAccess;
import org.apvgakasinay.ledger.LedgerWriteService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** {@link MoneyOnWithdrawal}, in the withdrawal's transaction (contract/money-out.md 3.4, 9.2). */
@Service
@Transactional(propagation = Propagation.MANDATORY)
class MoneyWithdrawal implements MoneyOnWithdrawal {

    private final MoneyRepository money;
    private final LedgerWriteService ledger;
    private final EvidenceStore store;
    private final CaseMail caseMail;
    private final StaffAccess staff;
    private final DonationClock clock;

    MoneyWithdrawal(MoneyRepository money, LedgerWriteService ledger, EvidenceStore store, CaseMail caseMail, StaffAccess staff, DonationClock clock) {
        this.money = money;
        this.ledger = ledger;
        this.store = store;
        this.caseMail = caseMail;
        this.staff = staff;
        this.clock = clock;
    }

    @Override
    public Withdrawn withdrawing(long caseId) {
        Instant now = clock.now();
        int notes = money.eraseNotes(caseId);
        List<Proof> proofs = money.standingProofsOfCase(caseId);
        for (Proof proof : proofs) {
            money.markGone(proof.id(), "withdrawn", now);
            ReviewService.deleteFileAfterCommit(store, proof.storageKey());
        }
        // The sentence of the notice, not its title (MO 3.4): it explains itself on the other case's ledger.
        int reasons = ledger.overwriteTransferReasons(caseId, WithdrawnNotice.TEXT_EN, WithdrawnNotice.TEXT_FR);
        Map<Long, List<Long>> notices = caseMail.abandonDisbursementNotices(caseId);
        return new Withdrawn(notes, proofs.size(), reasons, notices);
    }

    @Override
    public int queueAgain(long caseId, Withdrawn withdrawn) {
        int queued = 0;
        for (Map.Entry<Long, List<Long>> waiting : withdrawn.notices().entrySet()) {
            NoticeRow row = money.notice(waiting.getKey()).orElse(null);
            if (row == null || row.caseId() != caseId) {
                continue;
            }
            String recorder = row.recordedBy() == null ? null : staff.actors(List.of(row.recordedBy())).values().stream()
                    .map(StaffAccess.Actor::displayName).findFirst().orElse(null);
            queued += caseMail.queueDisbursementRecordedTo(new CaseMail.DisbursementNotice(caseId, row.caseCode(), WithdrawnNotice.TITLE_EN,
                    WithdrawnNotice.TITLE_FR, row.entryId(), row.amountCents(), row.deliveredOn(), row.method(), recorder), waiting.getValue());
        }
        return queued;
    }
}
