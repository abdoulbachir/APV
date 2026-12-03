package org.apvgakasinay.donations.internal;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import org.apvgakasinay.cases.CaseStatusService;
import org.apvgakasinay.cases.CaseStatusService.StatusOutcome;
import org.apvgakasinay.cases.MoneyCases;
import org.apvgakasinay.cases.MoneyCases.MoneyCase;
import org.apvgakasinay.cases.WithdrawnNotice;
import org.apvgakasinay.donations.internal.MoneyRepository.CorrectionRow;
import org.apvgakasinay.donations.internal.MoneyRepository.Disbursement;
import org.apvgakasinay.donations.internal.MoneyRepository.DisbursementRow;
import org.apvgakasinay.donations.internal.MoneyRepository.Proof;
import org.apvgakasinay.donations.internal.MoneyRepository.ReversalRow;
import org.apvgakasinay.donations.internal.MoneyRepository.Transfer;
import org.apvgakasinay.identity.CaseMail;
import org.apvgakasinay.identity.StaffAccess;
import org.apvgakasinay.identity.StaffAccess.Actor;
import org.apvgakasinay.ledger.CaseFinancials;
import org.apvgakasinay.ledger.LedgerReadService;
import org.apvgakasinay.ledger.LedgerWriteService;
import org.apvgakasinay.ledger.LedgerWriteService.WrittenEntry;
import org.apvgakasinay.ledger.LedgerWriteService.WrittenTransfer;
import org.apvgakasinay.shared.ApiCaller;
import org.apvgakasinay.shared.ApiException;
import org.apvgakasinay.shared.Timestamps;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Money out (contract/money-out.md, "MO"): disbursements and their corrections, transfers and
 * their undoing, a case's money for staff, and the proof of a disbursement.
 *
 * <p>Each operation is one transaction, called through {@link OperationBoundary}, which has
 * counted it against the account first. It reads the account again (I&S 6.3), then decides in
 * the order of MO 11: the idempotency key (the same request is answered again from the entry as
 * it stands, another request with the key is refused), the case, disbursement or transfer exists
 * (404), the state allows it (409), the date is not before the case was published (400), the
 * money rules (409). The money rules are checked by the ledger under the lock of every case the
 * operation writes, taken in code order before the first entry (MO 13).
 *
 * <p>A note, a reason or a proof never reaches a log or an audit record: an audit record names
 * entries, codes, amounts, days and methods only (MO 12).
 */
@Service
@Transactional
public class MoneyService {

    static final String RECORD = "disbursements.record";
    static final String CORRECT = "disbursements.correct";
    static final String TRANSFER = "funds.transfer";

    private static final Logger LOG = LoggerFactory.getLogger(MoneyService.class);

    public record Disbursing(long amount, LocalDate deliveredOn, String method, String note) {

        @Override
        public String toString() {
            return "Disbursing[not shown]";
        }
    }

    public record Correcting(long amount, String reason, String note) {

        @Override
        public String toString() {
            return "Correcting[not shown]";
        }
    }

    public record Transferring(String fromCode, String toCode, long amount, LocalDate transferredOn, String reasonEn, String reasonFr) {

        @Override
        public String toString() {
            return "Transferring[" + fromCode + " to " + toCode + "]";
        }
    }

    public record Undoing(long amount, String reasonEn, String reasonFr) {

        @Override
        public String toString() {
            return "Undoing[not shown]";
        }
    }

    private final MoneyRepository money;
    private final MoneyCases cases;
    private final CaseStatusService caseStatus;
    private final LedgerWriteService ledger;
    private final LedgerReadService ledgerReads;
    private final StaffAccess staff;
    private final Idempotency idempotency;
    private final EvidenceStore store;
    private final OrganizationCalendar calendar;
    private final DonationAudit audit;
    private final DonationClock clock;
    private final CaseMail caseMail;

    MoneyService(MoneyRepository money, MoneyCases cases, CaseStatusService caseStatus, LedgerWriteService ledger, LedgerReadService ledgerReads,
                 StaffAccess staff, Idempotency idempotency, EvidenceStore store, OrganizationCalendar calendar, DonationAudit audit,
                 DonationClock clock, CaseMail caseMail) {
        this.money = money;
        this.cases = cases;
        this.caseStatus = caseStatus;
        this.ledger = ledger;
        this.ledgerReads = ledgerReads;
        this.staff = staff;
        this.idempotency = idempotency;
        this.store = store;
        this.calendar = calendar;
        this.audit = audit;
        this.clock = clock;
        this.caseMail = caseMail;
    }

    // ------------------------------------------------------------------ reads

    /** {@code GET /admin/cases/{code}/money} (MO 6), for a case or the fund. */
    public MoneyViews.CaseMoney caseMoney(String code, ApiCaller caller) {
        staff.require(caller, RECORD);
        MoneyCase found = cases.find(code).orElseThrow(ApiException::caseNotFound);
        return caseMoney(found);
    }

    /** The stored proof of a disbursement. Every read is written to the audit log, as for evidence (DL 4.4). */
    public MoneyViews.ProofFile proof(String entryId, ApiCaller caller) {
        Actor actor = staff.require(caller, RECORD);
        Disbursement disbursement = money.disbursement(entryId).orElseThrow(MoneyService::disbursementNotFound);
        Proof proof = money.standingProof(disbursement.entryId()).orElseThrow(MoneyService::proofNotFound);
        byte[] bytes = store.available() ? store.read(proof.storageKey()).orElse(null) : null;
        if (bytes == null) {
            LOG.error("The stored proof of disbursement {} is missing from the evidence directory", disbursement.publicId());
            throw proofNotFound();
        }
        audit.noted("money.proof_read", caller, actor.id(), DonationAudit.details().put("ledger_entry", disbursement.publicId()));
        return new MoneyViews.ProofFile(bytes, proof.format(), "proof-" + disbursement.publicId() + (proof.format().equals("jpeg") ? ".jpg" : ".png"));
    }

    // ------------------------------------------------------------------ disbursements (MO 3.1, 3.3)

    public MoneyViews.StaffDisbursement recordDisbursement(String code, Disbursing request, String idempotencyKey, byte[] body, ApiCaller caller) {
        Actor actor = staff.require(caller, RECORD);
        Instant now = clock.now();
        // Checked at step 7 already (dayNotInTheFuture); again here, where the day is recorded.
        notInTheFuture(request.deliveredOn(), "deliveredOn");
        Optional<MoneyViews.StaffDisbursement> earlier = repeated(actor, caller, "disburse", code, () -> code, idempotencyKey, body)
                .map(entryId -> disbursementView(entryId));
        if (earlier.isPresent()) {
            return earlier.get();
        }
        MoneyCase aidCase = cases.lock(code).orElseThrow(ApiException::caseNotFound);
        if (!aidCase.published() || aidCase.isFund()) {
            // The fund never disburses (MO 3.1); a draft or a case in review holds no money.
            throw refused("disburse", aidCase.code(), "case_state_conflict", caller, actor, stateConflict());
        }
        notBeforePublished(request.deliveredOn(), aidCase, "deliveredOn");
        WrittenEntry entry;
        try {
            entry = ledger.recordDisbursement(aidCase.id(), request.amount(), calendar.startOf(request.deliveredOn()));
        } catch (ApiException limit) {
            throw refused("disburse", aidCase.code(), limit.code(), caller, actor, limit);
        }
        // After a withdrawal no private note is kept (MO 3.4).
        money.insertDisbursement(entry.entryId(), request.deliveredOn(), request.method(), aidCase.withdrawn() ? null : request.note(), actor.id(), now);
        audit.changed("money.disbursement_recorded", caller, actor.id(), DonationAudit.details().put("case", aidCase.code())
                .put("ledger_entry", entry.publicId()).put("amount", request.amount()).put("delivered_on", request.deliveredOn())
                .put("method", request.method()));
        // No status change and no review flag: marking the case delivered stays CA 6.4 (MO 3.1, decision 4).
        if (!staff.isSuperAdministrator(actor.id())) {
            caseMail.queueDisbursementRecorded(new CaseMail.DisbursementNotice(aidCase.id(), aidCase.code(), aidCase.titleEn(), aidCase.titleFr(),
                    entry.entryId(), request.amount(), request.deliveredOn(), request.method(), actor.displayName()));
        }
        return answered(actor, idempotencyKey, 201, entry.entryId(), () -> disbursementView(entry.entryId()));
    }

    public MoneyViews.StaffDisbursement correctDisbursement(String entryId, Correcting request, String idempotencyKey, byte[] body, ApiCaller caller) {
        Actor actor = staff.require(caller, CORRECT);
        Instant now = clock.now();
        Optional<MoneyViews.StaffDisbursement> earlier = repeated(actor, caller, "correct", entryId, () -> disbursedOn(entryId), idempotencyKey, body)
                .map(id -> disbursementView(id));
        if (earlier.isPresent()) {
            return earlier.get();
        }
        // A correction is not a disbursement: correcting one is 404, a correction being final (MO 11, test 3.5).
        Disbursement disbursement = money.disbursement(entryId).orElseThrow(MoneyService::disbursementNotFound);
        MoneyCase aidCase = cases.lockById(disbursement.caseId()).orElseThrow();
        WrittenEntry correction;
        try {
            // Never refused for a shortfall: a correction is a real event (MO 3.3).
            correction = ledger.recordDisbursementCorrection(disbursement.entryId(), request.amount(), now);
        } catch (ApiException limit) {
            throw refused("correct", aidCase.code(), limit.code(), caller, actor, limit);
        }
        money.insertCorrection(correction.entryId(), request.reason(), aidCase.withdrawn() ? null : request.note(), actor.id(), now);
        audit.changed("money.disbursement_corrected", caller, actor.id(), DonationAudit.details().put("case", aidCase.code())
                .put("ledger_entry", disbursement.publicId()).put("correction_entry", correction.publicId()).put("amount", request.amount())
                .put("reason", request.reason()));
        // A correction kind flags a delivered or closed case for review (MO 3.1, FT 9).
        afterMoney(caseStatus.afterMoneyMoved(aidCase.id()), correction.publicId(), caller, actor);
        return answered(actor, idempotencyKey, 200, disbursement.entryId(), () -> disbursementView(disbursement.entryId()));
    }

    // ------------------------------------------------------------------ transfers (MO 5)

    public MoneyViews.StaffTransfer recordTransfer(Transferring request, String idempotencyKey, byte[] body, ApiCaller caller) {
        Actor actor = staff.require(caller, TRANSFER);
        Instant now = clock.now();
        // Checked at step 7 already (dayNotInTheFuture); again here, where the day is recorded.
        notInTheFuture(request.transferredOn(), "transferredOn");
        String codes = request.fromCode() + ">" + request.toCode();
        Optional<MoneyViews.StaffTransfer> earlier = repeated(actor, caller, "transfer", "transfers", () -> codes, idempotencyKey, body)
                .map(id -> transferView(id));
        if (earlier.isPresent()) {
            return earlier.get();
        }
        // Both cases, in code order, before the first entry (MO 13).
        Map<String, MoneyCase> locked = cases.lockInCodeOrder(List.of(request.fromCode(), request.toCode()));
        MoneyCase from = locked.get(request.fromCode());
        MoneyCase to = locked.get(request.toCode());
        if (from == null || to == null) {
            throw ApiException.caseNotFound();
        }
        if (!from.published() || !to.published() || to.withdrawn()) {
            // The source may be withdrawn, the destination may not (MO 5).
            throw refused("transfer", codes, "case_state_conflict", caller, actor, stateConflict());
        }
        notBeforePublished(request.transferredOn(), from, "transferredOn");
        notBeforePublished(request.transferredOn(), to, "transferredOn");
        boolean touchesWithdrawn = from.withdrawn() || to.withdrawn();
        WrittenTransfer entries;
        try {
            entries = ledger.recordTransfer(from.id(), to.id(), request.amount(), calendar.startOf(request.transferredOn()),
                    touchesWithdrawn ? WithdrawnNotice.TEXT_EN : request.reasonEn(), touchesWithdrawn ? WithdrawnNotice.TEXT_FR : request.reasonFr());
        } catch (ApiException limit) {
            throw refused("transfer", codes, limit.code(), caller, actor, limit);
        }
        money.insertTransfer(entries.out().entryId(), request.transferredOn(), actor.id(), now);
        audit.changed("money.transfer_recorded", caller, actor.id(), DonationAudit.details().put("from", from.code()).put("to", to.code())
                .put("ledger_entry", entries.out().publicId()).put("counterpart_entry", entries.in().publicId()).put("amount", request.amount())
                .put("transferred_on", request.transferredOn()));
        // A transfer moves active and funded with received, and never flags (MO 3.1, FT 9).
        afterMoney(caseStatus.afterTransfer(from.id()), entries.out().publicId(), caller, actor);
        afterMoney(caseStatus.afterTransfer(to.id()), entries.in().publicId(), caller, actor);
        return answered(actor, idempotencyKey, 201, entries.out().entryId(), () -> transferView(entries.out().entryId()));
    }

    public MoneyViews.StaffTransfer undoTransfer(String transferId, Undoing request, String idempotencyKey, byte[] body, ApiCaller caller) {
        Actor actor = staff.require(caller, TRANSFER);
        Instant now = clock.now();
        Optional<MoneyViews.StaffTransfer> earlier = repeated(actor, caller, "undo", transferId, () -> transferCodes(transferId), idempotencyKey, body)
                .map(id -> transferView(id));
        if (earlier.isPresent()) {
            return earlier.get();
        }
        Transfer transfer = money.transfer(transferId).orElseThrow(MoneyService::transferNotFound);
        String codes = transfer.fromCode() + ">" + transfer.toCode();
        Map<Long, MoneyCase> locked = cases.lockInCodeOrderById(List.of(transfer.fromCaseId(), transfer.toCaseId()));
        MoneyCase from = locked.get(transfer.fromCaseId());
        MoneyCase to = locked.get(transfer.toCaseId());
        boolean touchesWithdrawn = from.withdrawn() || to.withdrawn();
        WrittenTransfer entries;
        try {
            // The ledger locks the transfer's two entries: what still stands, then the destination's available (FT 6).
            entries = ledger.recordTransferReversal(transfer.outEntryId(), request.amount(), now,
                    touchesWithdrawn ? WithdrawnNotice.TEXT_EN : request.reasonEn(), touchesWithdrawn ? WithdrawnNotice.TEXT_FR : request.reasonFr());
        } catch (ApiException limit) {
            throw refused("undo", codes, limit.code(), caller, actor, limit);
        }
        money.insertTransfer(entries.out().entryId(), null, actor.id(), now);
        audit.changed("money.transfer_undone", caller, actor.id(), DonationAudit.details().put("from", from.code()).put("to", to.code())
                .put("ledger_entry", transfer.publicId()).put("reversal_entry", entries.out().publicId())
                .put("counterpart_entry", entries.in().publicId()).put("amount", request.amount()));
        // The reversal kinds are corrections: they flag a delivered or closed case (MO 3.1, FT 9).
        afterMoney(caseStatus.afterMoneyMoved(from.id()), entries.out().publicId(), caller, actor);
        afterMoney(caseStatus.afterMoneyMoved(to.id()), entries.in().publicId(), caller, actor);
        return answered(actor, idempotencyKey, 200, transfer.outEntryId(), () -> transferView(transfer.outEntryId()));
    }

    // ------------------------------------------------------------------ proof (MO 3.2)

    /** Before a proof is read from the request: the disbursement exists and its case is not withdrawn. Returns its entry. */
    Disbursement beforeProof(String entryId, ApiCaller caller) {
        Actor actor = staff.require(caller, RECORD);
        Disbursement disbursement = money.disbursement(entryId).orElseThrow(MoneyService::disbursementNotFound);
        MoneyCase aidCase = cases.byId(disbursement.caseId()).orElseThrow();
        if (aidCase.withdrawn()) {
            throw proofRefused(disbursement, "case_state_conflict", caller, actor.id(), stateConflict());
        }
        return disbursement;
    }

    /**
     * Stores a proof whose file is written already, under a shared lock on its case against a
     * withdrawal at the same moment (MO 13), and a lock on its disbursement against another upload
     * or a removal at the same moment. Returns the key of a proof it replaced, whose file goes once
     * this commits; empty when there was none.
     */
    Optional<String> attachProof(String entryId, String storageKey, EvidenceImages.Encoded picture, byte[] sha256, ApiCaller caller) {
        Actor actor = staff.require(caller, RECORD);
        Instant now = clock.now();
        Disbursement disbursement = money.disbursement(entryId).orElseThrow(MoneyService::disbursementNotFound);
        MoneyCase aidCase = cases.lockShared(disbursement.caseId()).orElseThrow();
        if (aidCase.withdrawn()) {
            throw proofRefused(disbursement, "case_state_conflict", caller, actor.id(), stateConflict());
        }
        // Two uploads at once for one disbursement: the second waits here for the first to commit, then replaces its proof (MO 3.2).
        ledger.lockDisbursement(disbursement.entryId());
        Optional<Proof> earlier = money.standingProof(disbursement.entryId());
        earlier.ifPresent(previous -> money.markGone(previous.id(), "replaced", now));
        money.insertProof(disbursement.entryId(), storageKey, picture.format(), picture.width(), picture.height(), picture.bytes().length, sha256,
                actor.id(), now);
        audit.changed(earlier.isPresent() ? "money.proof_replaced" : "money.proof_added", caller, actor.id(), DonationAudit.details()
                .put("case", aidCase.code()).put("ledger_entry", disbursement.publicId()).put("format", picture.format())
                .put("bytes", picture.bytes().length).put("sha256", java.util.HexFormat.of().formatHex(sha256)));
        return earlier.map(Proof::storageKey);
    }

    /** A proof refused for its content (MO 12), recorded whatever happens to the request. */
    ApiException proofContentRefused(String entryId, ApiCaller caller) {
        audit.refused("money.proof_refused", caller, caller.accountId(), DonationAudit.details().put("ledger_entry", entryId).put("reason", "content"));
        return ApiException.of(HttpStatus.BAD_REQUEST, "proof_invalid", "The picture cannot be used");
    }

    public MoneyViews.StaffDisbursement deleteProof(String entryId, ApiCaller caller) {
        Actor actor = staff.require(caller, RECORD);
        Instant now = clock.now();
        Disbursement disbursement = money.disbursement(entryId).orElseThrow(MoneyService::disbursementNotFound);
        MoneyCase aidCase = cases.lockShared(disbursement.caseId()).orElseThrow();
        // After an upload or a removal of the same proof at the same moment: the proof that stands then.
        ledger.lockDisbursement(disbursement.entryId());
        Proof proof = money.standingProof(disbursement.entryId()).orElseThrow(MoneyService::proofNotFound);
        money.markGone(proof.id(), "removed", now);
        audit.changed("money.proof_removed", caller, actor.id(), DonationAudit.details().put("case", aidCase.code())
                .put("ledger_entry", disbursement.publicId()).put("format", proof.format()).put("bytes", proof.bytes())
                .put("sha256", java.util.HexFormat.of().formatHex(proof.sha256())));
        ReviewService.deleteFileAfterCommit(store, proof.storageKey());
        return disbursementView(disbursement.entryId());
    }

    /** The entry of the disbursement with this public identifier. */
    long disbursementEntry(String entryId) {
        return money.disbursement(entryId).orElseThrow(MoneyService::disbursementNotFound).entryId();
    }

    /** The disbursement as it stands now, for the answer of an upload. */
    MoneyViews.StaffDisbursement disbursementView(long entryId) {
        DisbursementRow row = money.disbursementRow(entryId).orElseThrow();
        return disbursements(List.of(row)).get(0);
    }

    // ------------------------------------------------------------------ views

    private MoneyViews.CaseMoney caseMoney(MoneyCase aidCase) {
        CaseFinancials financials = ledgerReads.financials(aidCase.id());
        long received = financials.allocated();
        Long goal = aidCase.isFund() ? null : aidCase.goalCents();
        long surplus = goal != null && received > goal ? received - goal : 0;
        return new MoneyViews.CaseMoney(aidCase.code(), goal, received, financials.delivered(), financials.available(), financials.hasShortfall(),
                surplus, disbursements(money.disbursementsOf(aidCase.id())), transfers(money.transfersOf(aidCase.id())));
    }

    private List<MoneyViews.StaffDisbursement> disbursements(List<DisbursementRow> rows) {
        List<Long> ids = rows.stream().map(DisbursementRow::entryId).toList();
        Map<Long, List<CorrectionRow>> corrections = new HashMap<>();
        money.correctionsOf(ids).forEach(c -> corrections.computeIfAbsent(c.correctsId(), id -> new ArrayList<>()).add(c));
        Map<Long, Proof> proofs = new HashMap<>();
        money.standingProofs(ids).forEach(p -> proofs.put(p.entryId(), p));
        Set<Long> accounts = new HashSet<>();
        rows.forEach(r -> addIfSet(accounts, r.recordedBy()));
        corrections.values().forEach(list -> list.forEach(c -> addIfSet(accounts, c.recordedBy())));
        Map<Long, Actor> actors = staff.actors(accounts);
        List<MoneyViews.StaffDisbursement> views = new ArrayList<>();
        for (DisbursementRow row : rows) {
            List<CorrectionRow> own = corrections.getOrDefault(row.entryId(), List.of());
            long corrected = own.stream().mapToLong(CorrectionRow::amountCents).sum();
            Proof proof = proofs.get(row.entryId());
            views.add(new MoneyViews.StaffDisbursement(row.publicId(), row.caseCode(), row.amountCents(),
                    // From before 0.10.0: the ledger date's day in the organisation zone, and the ledger instant (MO 4).
                    (row.deliveredOn() != null ? row.deliveredOn() : calendar.dayOf(row.effectiveAt())).toString(), row.method(), row.note(),
                    Timestamps.format(row.recordedAt() != null ? row.recordedAt() : row.effectiveAt()), actor(actors, row.recordedBy()),
                    proof == null ? null : new MoneyViews.ProofInfo(proof.format(), proof.width(), proof.height(), proof.bytes(),
                            Timestamps.format(proof.uploadedAt())),
                    own.stream().map(c -> new MoneyViews.MoneyCorrection(c.publicId(), c.amountCents(), c.reason(), c.note(),
                            Timestamps.format(c.recordedAt() != null ? c.recordedAt() : c.effectiveAt()), actor(actors, c.recordedBy()))).toList(),
                    Math.max(0, row.amountCents() - corrected)));
        }
        return views;
    }

    private MoneyViews.StaffTransfer transferView(long outEntryId) {
        return transfers(List.of(money.transfer(outEntryId).orElseThrow())).get(0);
    }

    private List<MoneyViews.StaffTransfer> transfers(List<Transfer> rows) {
        Map<Long, List<ReversalRow>> reversals = new HashMap<>();
        money.reversalsOf(rows.stream().map(Transfer::outEntryId).toList())
                .forEach(r -> reversals.computeIfAbsent(r.correctsId(), id -> new ArrayList<>()).add(r));
        Set<Long> accounts = new HashSet<>();
        rows.forEach(t -> addIfSet(accounts, t.recordedBy()));
        reversals.values().forEach(list -> list.forEach(r -> addIfSet(accounts, r.recordedBy())));
        Map<Long, Actor> actors = staff.actors(accounts);
        List<MoneyViews.StaffTransfer> views = new ArrayList<>();
        for (Transfer t : rows) {
            List<ReversalRow> own = reversals.getOrDefault(t.outEntryId(), List.of());
            long undone = own.stream().mapToLong(ReversalRow::amountCents).sum();
            views.add(new MoneyViews.StaffTransfer(t.publicId(), t.fromCode(), t.toCode(), t.amountCents(),
                    (t.transferredOn() != null ? t.transferredOn() : calendar.dayOf(t.effectiveAt())).toString(),
                    t.hasReason() ? new MoneyViews.TransferReasons(t.reasonEn(), t.reasonFr()) : null,
                    Timestamps.format(t.recordedAt() != null ? t.recordedAt() : t.effectiveAt()), actor(actors, t.recordedBy()),
                    own.stream().map(r -> new MoneyViews.TransferReversal(r.publicId(), r.amountCents(),
                            r.hasReason() ? new MoneyViews.TransferReasons(r.reasonEn(), r.reasonFr()) : null,
                            Timestamps.format(r.recordedAt() != null ? r.recordedAt() : r.effectiveAt()), actor(actors, r.recordedBy()))).toList(),
                    Math.max(0, t.amountCents() - undone)));
        }
        return views;
    }

    private static void addIfSet(Set<Long> ids, Long id) {
        if (id != null) {
            ids.add(id);
        }
    }

    private static MoneyViews.StaffActor actor(Map<Long, Actor> actors, Long accountId) {
        Actor actor = accountId == null ? null : actors.get(accountId);
        // An account that no longer exists has no name to show: null, as for an entry from before 0.10.0.
        return actor == null || actor.displayName() == null ? null : new MoneyViews.StaffActor(actor.publicId(), actor.displayName());
    }

    // ------------------------------------------------------------------ what every operation shares

    /**
     * The entry of an earlier request with this key, when this is the same request again (MO 7.2).
     * Looked at before the state and money rules, so a resend is answered even after the first
     * request used up {@code available} (MO 11). A key used for another request is refused, and
     * recorded with the case code (MO 12): {@code caseCodes} is asked only then, since a correction
     * or an undo names an entry, whose case is read for the record alone.
     */
    private Optional<Long> repeated(Actor actor, ApiCaller caller, String action, String target, Supplier<String> caseCodes,
                                    String idempotencyKey, byte[] body) {
        try {
            return idempotency.claim(Idempotency.staffScope(actor.id()), Idempotency.STAFF_OPERATION, idempotencyKey,
                            idempotency.requestHash("money." + action, target, body), Idempotency.STAFF_WINDOW)
                    .map(Idempotency.Earlier::donationId);
        } catch (ApiException reused) {
            throw refused(action, caseCodes.get(), reused.code(), caller, actor, reused);
        }
    }

    /** The code of a disbursement's case, for a record; none when there is no such disbursement. */
    private String disbursedOn(String entryId) {
        return money.disbursement(entryId).flatMap(disbursement -> cases.byId(disbursement.caseId())).map(MoneyCase::code).orElse(null);
    }

    /** A transfer's two codes, written as a transfer's record writes them; none when there is no such transfer. */
    private String transferCodes(String transferId) {
        return money.transfer(transferId).map(transfer -> transfer.fromCode() + ">" + transfer.toCode()).orElse(null);
    }

    private <T> T answered(Actor actor, String idempotencyKey, int status, long entryId, java.util.function.Supplier<T> view) {
        idempotency.complete(Idempotency.staffScope(actor.id()), Idempotency.STAFF_OPERATION, idempotencyKey, status, entryId);
        return view.get();
    }

    /** The status of a case follows a transfer or a correction, in this transaction; what it did is recorded (DL 9.3). */
    private void afterMoney(StatusOutcome outcome, String ledgerEntry, ApiCaller caller, Actor actor) {
        if (outcome.changed()) {
            audit.changed("case.status_changed", caller, actor.id(), DonationAudit.details().put("case", outcome.caseCode())
                    .put("from", outcome.before()).put("to", outcome.after()).put("ledger_entry", ledgerEntry));
        } else if (outcome.reviewNeeded()) {
            audit.changed("case.review_needed", caller, actor.id(), DonationAudit.details().put("case", outcome.caseCode())
                    .put("status", outcome.after()).put("ledger_entry", ledgerEntry));
        }
    }

    /** A money operation refused by a rule is recorded, whatever happens to the request (MO 12). */
    private ApiException refused(String operation, String caseCodes, String rule, ApiCaller caller, Actor actor, ApiException refusal) {
        audit.refused("money.refused", caller, actor.id(), DonationAudit.details().put("operation", operation).put("case", caseCodes).put("rule", rule));
        return refusal;
    }

    private ApiException proofRefused(Disbursement disbursement, String rule, ApiCaller caller, Long actorId, ApiException refusal) {
        audit.refused("money.proof_refused", caller, actorId, DonationAudit.details().put("ledger_entry", disbursement.publicId()).put("reason", rule));
        return refusal;
    }

    /**
     * Step 7, called by the controller before the counters of step 8 (MO 11): a day the help was
     * handed over or the money moved is never in the future in the organisation's zone, so such a
     * request is answered 400 and uses up no write. The zone is a setting: it is read here in a
     * short read of its own, which has ended before the counters are taken.
     */
    @Transactional(readOnly = true)
    public void dayNotInTheFuture(LocalDate day, String field) {
        notInTheFuture(day, field);
    }

    /** A day the help was handed over or the money moved is never in the future in the organisation's zone (MO 3.1, 5). */
    private void notInTheFuture(LocalDate day, String field) {
        if (day.isAfter(calendar.today())) {
            throw ApiException.invalid(field, "out_of_range", field + " cannot be in the future");
        }
    }

    /** Step 8, after the state: never before the day the case was published, in the organisation's zone (MO 3.1, 5, 11). */
    private void notBeforePublished(LocalDate day, MoneyCase aidCase, String field) {
        if (aidCase.publishedAt() != null && day.isBefore(calendar.dayOf(aidCase.publishedAt()))) {
            throw ApiException.invalid(field, "out_of_range", field + " cannot be before the case was published");
        }
    }

    private static ApiException stateConflict() {
        return ApiException.of(HttpStatus.CONFLICT, "case_state_conflict", "The case does not allow this now");
    }

    static ApiException disbursementNotFound() {
        return ApiException.of(HttpStatus.NOT_FOUND, "disbursement_not_found", "Disbursement not found");
    }

    private static ApiException transferNotFound() {
        return ApiException.of(HttpStatus.NOT_FOUND, "transfer_not_found", "Transfer not found");
    }

    private static ApiException proofNotFound() {
        return ApiException.of(HttpStatus.NOT_FOUND, "proof_not_found", "Proof not found");
    }
}
