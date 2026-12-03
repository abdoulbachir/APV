package org.apvgakasinay.donations.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The staff-only data of money out (contract/money-out.md 13): who recorded a disbursement or a
 * transfer, how help was handed over, private notes, proofs. The ledger entries themselves are
 * written by the ledger module. Nothing read here is ever logged: every row prints as its
 * identifier only.
 */
@Repository
class MoneyRepository {

    private final JdbcClient jdbc;

    MoneyRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // ------------------------------------------------------------------ writes

    void insertDisbursement(long entryId, LocalDate deliveredOn, String method, String note, long accountId, Instant at) {
        jdbc.sql("""
                        insert into disbursement_detail (ledger_entry_id, delivered_on, method, note, recorded_by_account_id, recorded_at)
                        values (:entry, :day, :method, :note, :by, :at)
                        """)
                .param("entry", entryId).param("day", deliveredOn).param("method", method).param("note", note).param("by", accountId)
                .param("at", Timestamp.from(at)).update();
    }

    void insertCorrection(long correctionEntryId, String reason, String note, long accountId, Instant at) {
        jdbc.sql("""
                        insert into ledger_correction_detail (ledger_entry_id, reason, note, recorded_by_account_id, recorded_at)
                        values (:entry, :reason, :note, :by, :at)
                        """)
                .param("entry", correctionEntryId).param("reason", reason).param("note", note).param("by", accountId)
                .param("at", Timestamp.from(at)).update();
    }

    void insertTransfer(long outSideEntryId, LocalDate transferredOn, long accountId, Instant at) {
        jdbc.sql("""
                        insert into transfer_detail (ledger_entry_id, transferred_on, recorded_by_account_id, recorded_at)
                        values (:entry, :day, :by, :at)
                        """)
                .param("entry", outSideEntryId).param("day", transferredOn).param("by", accountId).param("at", Timestamp.from(at)).update();
    }

    /** Erases the private notes of a case's disbursements and of their corrections (MO 3.4). Returns how many. */
    int eraseNotes(long caseId) {
        int disbursements = jdbc.sql("""
                        update disbursement_detail d set note = null
                         where d.note is not null and d.ledger_entry_id in (select id from ledger_entry where case_id = :caseId)
                        """).param("caseId", caseId).update();
        int corrections = jdbc.sql("""
                        update ledger_correction_detail d set note = null
                         where d.note is not null and d.ledger_entry_id in (select id from ledger_entry where case_id = :caseId)
                        """).param("caseId", caseId).update();
        return disbursements + corrections;
    }

    // ------------------------------------------------------------------ disbursements

    /** A disbursement entry, and its case. */
    record Disbursement(long entryId, String publicId, long caseId, String caseCode, long amountCents, Instant effectiveAt) {

        @Override
        public String toString() {
            return "Disbursement[" + publicId + "]";
        }
    }

    private static final String DISBURSEMENTS = """
            select e.id, e.public_id, e.case_id, c.code, e.amount_cents, e.effective_at
              from ledger_entry e join aid_case c on c.id = e.case_id
             where e.kind = 'disbursement'
            """;

    /** The disbursement with this public identifier; a correction or any other entry is not one (MO 11). */
    Optional<Disbursement> disbursement(String publicId) {
        return jdbc.sql(DISBURSEMENTS + " and e.public_id = :id").param("id", publicId).query(MoneyRepository::disbursement).optional();
    }

    Optional<Disbursement> disbursement(long entryId) {
        return jdbc.sql(DISBURSEMENTS + " and e.id = :id").param("id", entryId).query(MoneyRepository::disbursement).optional();
    }

    private static Disbursement disbursement(ResultSet rs, int row) throws SQLException {
        return new Disbursement(rs.getLong("id"), rs.getString("public_id"), rs.getLong("case_id"), rs.getString("code"), rs.getLong("amount_cents"),
                instant(rs, "effective_at"));
    }

    /** A disbursement as staff see it, from its entry and, from 0.10.0 on, its detail. */
    record DisbursementRow(long entryId, String publicId, String caseCode, long amountCents, Instant effectiveAt, LocalDate deliveredOn,
                           String method, String note, Long recordedBy, Instant recordedAt) {

        @Override
        public String toString() {
            return "DisbursementRow[" + publicId + "]";
        }
    }

    private static final String DISBURSEMENT_ROWS = """
            select e.id, e.public_id, c.code, e.amount_cents, e.effective_at, d.delivered_on, d.method, d.note,
                   d.recorded_by_account_id, d.recorded_at
              from ledger_entry e
              join aid_case c on c.id = e.case_id
              left join disbursement_detail d on d.ledger_entry_id = e.id
             where e.kind = 'disbursement'
            """;

    /** The case's disbursements, newest first (MO 6). */
    List<DisbursementRow> disbursementsOf(long caseId) {
        return jdbc.sql(DISBURSEMENT_ROWS + " and e.case_id = :caseId order by e.effective_at desc, e.id desc")
                .param("caseId", caseId).query(MoneyRepository::disbursementRow).list();
    }

    Optional<DisbursementRow> disbursementRow(long entryId) {
        return jdbc.sql(DISBURSEMENT_ROWS + " and e.id = :id").param("id", entryId).query(MoneyRepository::disbursementRow).optional();
    }

    private static DisbursementRow disbursementRow(ResultSet rs, int row) throws SQLException {
        return new DisbursementRow(rs.getLong("id"), rs.getString("public_id"), rs.getString("code"), rs.getLong("amount_cents"),
                instant(rs, "effective_at"), rs.getObject("delivered_on", LocalDate.class), rs.getString("method"), rs.getString("note"),
                rs.getObject("recorded_by_account_id", Long.class), instant(rs, "recorded_at"));
    }

    /** A correction of a disbursement. */
    record CorrectionRow(long correctsId, String publicId, long amountCents, Instant effectiveAt, String reason, String note, Long recordedBy,
                         Instant recordedAt) {

        @Override
        public String toString() {
            return "CorrectionRow[" + publicId + "]";
        }
    }

    /** The corrections of these disbursements, oldest first. */
    List<CorrectionRow> correctionsOf(List<Long> disbursementIds) {
        if (disbursementIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                        select e.corrects_id, e.public_id, e.amount_cents, e.effective_at, d.reason, d.note, d.recorded_by_account_id, d.recorded_at
                          from ledger_entry e left join ledger_correction_detail d on d.ledger_entry_id = e.id
                         where e.kind = 'disbursement_reversal' and e.corrects_id in (:ids)
                         order by e.effective_at, e.id
                        """)
                .param("ids", disbursementIds)
                .query((rs, row) -> new CorrectionRow(rs.getLong("corrects_id"), rs.getString("public_id"), rs.getLong("amount_cents"),
                        instant(rs, "effective_at"), rs.getString("reason"), rs.getString("note"), rs.getObject("recorded_by_account_id", Long.class),
                        instant(rs, "recorded_at")))
                .list();
    }

    // ------------------------------------------------------------------ proofs

    /** The stored proof of a disbursement. The storage key never leaves the server. */
    record Proof(long id, long entryId, String storageKey, String format, int width, int height, long bytes, byte[] sha256, Instant uploadedAt) {

        @Override
        public String toString() {
            return "Proof[" + id + "]";
        }
    }

    private static final String PROOFS = """
            select id, ledger_entry_id, storage_key, format, width, height, bytes, sha256, uploaded_at from disbursement_proof
             where gone_at is null
            """;

    Optional<Proof> standingProof(long entryId) {
        return jdbc.sql(PROOFS + " and ledger_entry_id = :entry").param("entry", entryId).query(MoneyRepository::proof).optional();
    }

    /** The standing proofs of these disbursements. */
    List<Proof> standingProofs(List<Long> entryIds) {
        if (entryIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql(PROOFS + " and ledger_entry_id in (:entries)").param("entries", entryIds).query(MoneyRepository::proof).list();
    }

    /** The standing proofs of a case's disbursements. */
    List<Proof> standingProofsOfCase(long caseId) {
        return jdbc.sql(PROOFS + " and ledger_entry_id in (select id from ledger_entry where case_id = :caseId and kind = 'disbursement')")
                .param("caseId", caseId).query(MoneyRepository::proof).list();
    }

    private static Proof proof(ResultSet rs, int row) throws SQLException {
        return new Proof(rs.getLong("id"), rs.getLong("ledger_entry_id"), rs.getString("storage_key"), rs.getString("format"), rs.getInt("width"),
                rs.getInt("height"), rs.getLong("bytes"), rs.getBytes("sha256"), instant(rs, "uploaded_at"));
    }

    void insertProof(long entryId, String storageKey, String format, int width, int height, long bytes, byte[] sha256, long accountId, Instant at) {
        jdbc.sql("""
                        insert into disbursement_proof (ledger_entry_id, storage_key, format, width, height, bytes, sha256, uploaded_by_account_id,
                                                        uploaded_at)
                        values (:entry, :key, :format, :width, :height, :bytes, :sha256, :by, :at)
                        """)
                .param("entry", entryId).param("key", storageKey).param("format", format).param("width", width).param("height", height)
                .param("bytes", bytes).param("sha256", sha256).param("by", accountId).param("at", Timestamp.from(at)).update();
    }

    /** Marks a proof gone: replaced, removed or withdrawn. The evidence sweep then deletes its file if it is still there. */
    void markGone(long proofId, String reason, Instant at) {
        jdbc.sql("update disbursement_proof set gone_at = :at, gone_reason = :reason where id = :id and gone_at is null")
                .param("at", Timestamp.from(at)).param("reason", reason).param("id", proofId).update();
    }

    // ------------------------------------------------------------------ transfers

    /** A transfer, by its {@code transfer_out} entry, and the case it went to. */
    record Transfer(long outEntryId, String publicId, long fromCaseId, String fromCode, long toCaseId, String toCode, long amountCents,
                    Instant effectiveAt, LocalDate transferredOn, Long recordedBy, Instant recordedAt, String reasonEn, String reasonFr,
                    boolean hasReason) {

        @Override
        public String toString() {
            return "Transfer[" + publicId + "]";
        }
    }

    private static final String TRANSFERS = """
            select o.id, o.public_id, o.case_id as from_id, fc.code as from_code, i.case_id as to_id, tc.code as to_code, o.amount_cents,
                   o.effective_at, d.transferred_on, d.recorded_by_account_id, d.recorded_at, r.reason_en, r.reason_fr,
                   r.ledger_entry_id is not null as has_reason
              from ledger_entry o
              join ledger_entry i on i.pair_id = o.pair_id and i.kind = 'transfer_in'
              join aid_case fc on fc.id = o.case_id
              join aid_case tc on tc.id = i.case_id
              left join transfer_detail d on d.ledger_entry_id = o.id
              left join transfer_reason r on r.ledger_entry_id = o.id
             where o.kind = 'transfer_out'
            """;

    Optional<Transfer> transfer(String publicId) {
        return jdbc.sql(TRANSFERS + " and o.public_id = :id").param("id", publicId).query(MoneyRepository::transfer).optional();
    }

    Optional<Transfer> transfer(long outEntryId) {
        return jdbc.sql(TRANSFERS + " and o.id = :id").param("id", outEntryId).query(MoneyRepository::transfer).optional();
    }

    /** The transfers out of the case and into it, newest first (MO 6). */
    List<Transfer> transfersOf(long caseId) {
        return jdbc.sql(TRANSFERS + " and (o.case_id = :caseId or i.case_id = :caseId) order by o.effective_at desc, o.id desc")
                .param("caseId", caseId).query(MoneyRepository::transfer).list();
    }

    private static Transfer transfer(ResultSet rs, int row) throws SQLException {
        return new Transfer(rs.getLong("id"), rs.getString("public_id"), rs.getLong("from_id"), rs.getString("from_code"), rs.getLong("to_id"),
                rs.getString("to_code"), rs.getLong("amount_cents"), instant(rs, "effective_at"), rs.getObject("transferred_on", LocalDate.class),
                rs.getObject("recorded_by_account_id", Long.class), instant(rs, "recorded_at"), rs.getString("reason_en"), rs.getString("reason_fr"),
                rs.getBoolean("has_reason"));
    }

    /** The undoing of a transfer: its {@code transfer_out_reversal} entry. */
    record ReversalRow(long correctsId, String publicId, long amountCents, Instant effectiveAt, Long recordedBy, Instant recordedAt, String reasonEn,
                       String reasonFr, boolean hasReason) {

        @Override
        public String toString() {
            return "ReversalRow[" + publicId + "]";
        }
    }

    List<ReversalRow> reversalsOf(List<Long> transferOutIds) {
        if (transferOutIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                        select e.corrects_id, e.public_id, e.amount_cents, e.effective_at, d.recorded_by_account_id, d.recorded_at,
                               r.reason_en, r.reason_fr, r.ledger_entry_id is not null as has_reason
                          from ledger_entry e
                          left join transfer_detail d on d.ledger_entry_id = e.id
                          left join transfer_reason r on r.ledger_entry_id = e.id
                         where e.kind = 'transfer_out_reversal' and e.corrects_id in (:ids)
                         order by e.effective_at, e.id
                        """)
                .param("ids", transferOutIds)
                .query((rs, row) -> new ReversalRow(rs.getLong("corrects_id"), rs.getString("public_id"), rs.getLong("amount_cents"),
                        instant(rs, "effective_at"), rs.getObject("recorded_by_account_id", Long.class), instant(rs, "recorded_at"),
                        rs.getString("reason_en"), rs.getString("reason_fr"), rs.getBoolean("has_reason")))
                .list();
    }

    // ------------------------------------------------------------------ staff emails

    /** What the staff email about a disbursement shows, read again for a withdrawal (MO 9.2). */
    record NoticeRow(long entryId, long caseId, String caseCode, long amountCents, LocalDate deliveredOn, String method, Long recordedBy) {

        @Override
        public String toString() {
            return "NoticeRow[" + entryId + "]";
        }
    }

    Optional<NoticeRow> notice(long entryId) {
        return jdbc.sql("""
                        select e.id, e.case_id, c.code, e.amount_cents, d.delivered_on, d.method, d.recorded_by_account_id
                          from ledger_entry e join aid_case c on c.id = e.case_id join disbursement_detail d on d.ledger_entry_id = e.id
                         where e.id = :id
                        """)
                .param("id", entryId)
                .query((rs, row) -> new NoticeRow(rs.getLong("id"), rs.getLong("case_id"), rs.getString("code"), rs.getLong("amount_cents"),
                        rs.getObject("delivered_on", LocalDate.class), rs.getString("method"), rs.getObject("recorded_by_account_id", Long.class)))
                .optional();
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
