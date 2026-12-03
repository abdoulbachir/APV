package org.apvgakasinay.ledger.internal;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The write side of the ledger: the only code that inserts {@code ledger_entry} rows and the
 * {@code donation_listing} that accompanies a confirmed gift (ADR 0001). Every statement runs
 * in the caller's transaction; the database triggers of migration V1/V2 remain the final guard
 * on the append-only rule, the correction limit, the discretionary bound and the platform bound.
 */
@Repository
public class LedgerWriteRepository {

    /** The platform-wide movement bound of {@code ledger_platform_total_within_bound} (10^15 cents). */
    public static final long PLATFORM_BOUND_CENTS = 1_000_000_000_000_000L;

    /** The name of the check constraint that enforces the platform bound, matched to map its violation. */
    public static final String PLATFORM_BOUND_CONSTRAINT = "ledger_platform_total_within_bound";

    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient jdbc;

    public LedgerWriteRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Digits and upper-case letters in their byte order, so identifiers sort the way they were made. */
    private static final char[] SYMBOLS = "0123456789ABCDEFGHJKMNPQRSTVWXYZ".toCharArray();
    private static long lastMillis;

    /**
     * A new public identifier: a short prefix, ten symbols for the millisecond it was made in and
     * twelve random symbols (sixty bits).
     *
     * <p>Entries are dated to the second, and the public record breaks ties by identifier. An
     * identifier that follows the clock keeps entries of one second in the order they were
     * written, so a correction is never listed before the entry it corrects and a page already
     * read never gains an entry in its past (contract/donation-lifecycle.md, 9.1). It says
     * nothing the entry's public date does not, and nothing about the gift behind it.
     */
    public static String publicId(String prefix) {
        long millis = nextMillis();
        StringBuilder id = new StringBuilder(prefix);
        for (int shift = 45; shift >= 0; shift -= 5) {
            id.append(SYMBOLS[(int) ((millis >> shift) & 0x1f)]);
        }
        for (int i = 0; i < 12; i++) {
            id.append(SYMBOLS[RANDOM.nextInt(SYMBOLS.length)]);
        }
        return id.toString();
    }

    /** The current millisecond, never the same twice and never going back within this process. */
    private static synchronized long nextMillis() {
        long now = System.currentTimeMillis();
        lastMillis = now > lastMillis ? now : lastMillis + 1;
        return lastMillis;
    }

    /** The current platform-wide gross total, read without a lock for a pre-insert check. */
    public long platformGross() {
        return jdbc.sql("select gross_cents from ledger_platform_total").query(Long.class).single();
    }

    public long insertDonation(long caseId, long amountCents, Instant effectiveAt, String publicId) {
        return jdbc.sql("""
                        insert into ledger_entry (public_id, case_id, kind, amount_cents, effective_at)
                        values (:publicId, :caseId, 'donation', :amount, :effectiveAt)
                        returning id
                        """)
                .param("publicId", publicId)
                .param("caseId", caseId)
                .param("amount", amountCents)
                .param("effectiveAt", OffsetDateTime.ofInstant(effectiveAt, ZoneOffset.UTC))
                .query(Long.class)
                .single();
    }

    /** What a gift's movement was in its own currency, and the gift's rate (contract/currencies.md 7). */
    public void insertPayment(long entryId, String currency, long paidMinor, java.math.BigDecimal rate) {
        jdbc.sql("insert into ledger_entry_payment (ledger_entry_id, currency, paid_minor, rate) values (:entry, :currency, :paid, :rate)")
                .param("entry", entryId).param("currency", currency).param("paid", paidMinor).param("rate", rate).update();
    }

    public void insertListing(long entryId, String publicId, String visibility, String donorName) {
        jdbc.sql("""
                 insert into donation_listing (ledger_entry_id, public_id, visibility, donor_name, avatar_media_id, avatar_consent)
                 values (:entry, :publicId, :visibility, :name, null, false)
                 """)
                .param("entry", entryId)
                .param("publicId", publicId)
                .param("visibility", visibility)
                .param("name", donorName)
                .update();
    }

    /**
     * Locks a {@code donation} entry for the duration of the transaction and returns the case it
     * is on and its amount. The lock is what the correction limit of 8.2 is checked under.
     */
    public LockedDonation lockDonation(long entryId) {
        return jdbc.sql("select case_id, amount_cents from ledger_entry where id = :id and kind = 'donation' for update")
                .param("id", entryId)
                .query((rs, row) -> new LockedDonation(rs.getLong("case_id"), rs.getLong("amount_cents")))
                .optional()
                .orElseThrow(() -> new IllegalStateException("no donation ledger entry " + entryId));
    }

    /** The cents already corrected against a donation entry (reversals and refunds together). */
    public long correctionsTotal(long donationEntryId) {
        return jdbc.sql("select coalesce(sum(amount_cents), 0) from ledger_entry where corrects_id = :id")
                .param("id", donationEntryId)
                .query(Long.class)
                .single();
    }

    public long insertCorrection(long caseId, long donationEntryId, String kind, long amountCents, Instant effectiveAt, String publicId) {
        return jdbc.sql("""
                        insert into ledger_entry (public_id, case_id, kind, amount_cents, effective_at, corrects_id)
                        values (:publicId, :caseId, :kind, :amount, :effectiveAt, :corrects)
                        returning id
                        """)
                .param("publicId", publicId)
                .param("caseId", caseId)
                .param("kind", kind)
                .param("amount", amountCents)
                .param("effectiveAt", OffsetDateTime.ofInstant(effectiveAt, ZoneOffset.UTC))
                .param("corrects", donationEntryId)
                .query(Long.class)
                .single();
    }

    /**
     * Lowers a listing's visibility to {@code anonymous} or {@code hidden} and drops the name: the
     * caller only ever restricts (8.4), so the name is never shown again from the next request.
     */
    public void restrictListing(long donationEntryId, String visibility) {
        jdbc.sql("update donation_listing set visibility = :visibility, donor_name = null where ledger_entry_id = :entry")
                .param("visibility", visibility)
                .param("entry", donationEntryId)
                .update();
    }

    // ------------------------------------------------------------------ money out (contract/money-out.md)

    /** An entry locked for the rest of the transaction: its case, amount, instant and pair. */
    public record LockedEntry(long id, String publicId, long caseId, String kind, long amountCents, Instant effectiveAt, String pairId) {
    }

    /** What a case holds now: received less delivered (financial-terms.md 3), from every entry on it. */
    public long available(long caseId) {
        return jdbc.sql("select allocated - delivered from case_balance where case_id = :caseId")
                .param("caseId", caseId).query(java.math.BigDecimal.class).optional().map(java.math.BigDecimal::longValueExact).orElse(0L);
    }

    public long insertEntry(long caseId, String kind, long amountCents, Instant effectiveAt, String publicId, Long correctsId, String pairId) {
        return jdbc.sql("""
                        insert into ledger_entry (public_id, case_id, kind, amount_cents, effective_at, corrects_id, pair_id)
                        values (:publicId, :caseId, :kind, :amount, :effectiveAt, :corrects, :pair)
                        returning id
                        """)
                .param("publicId", publicId)
                .param("caseId", caseId)
                .param("kind", kind)
                .param("amount", amountCents)
                .param("effectiveAt", OffsetDateTime.ofInstant(effectiveAt, ZoneOffset.UTC))
                .param("corrects", correctsId)
                .param("pair", pairId)
                .query(Long.class)
                .single();
    }

    /** Locks an entry of this kind, or answers empty when there is none. */
    public java.util.Optional<LockedEntry> lockEntry(long entryId, String kind) {
        return jdbc.sql("select id, public_id, case_id, kind, amount_cents, effective_at, pair_id from ledger_entry where id = :id and kind = :kind for update")
                .param("id", entryId).param("kind", kind)
                .query(LedgerWriteRepository::lockedEntry)
                .optional();
    }

    /** Locks the other entry of a transfer pair. */
    public java.util.Optional<LockedEntry> lockPartner(String pairId, long entryId) {
        return jdbc.sql("""
                        select id, public_id, case_id, kind, amount_cents, effective_at, pair_id from ledger_entry
                         where pair_id = :pair and id <> :id for update
                        """)
                .param("pair", pairId).param("id", entryId)
                .query(LedgerWriteRepository::lockedEntry)
                .optional();
    }

    private static LockedEntry lockedEntry(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new LockedEntry(rs.getLong("id"), rs.getString("public_id"), rs.getLong("case_id"), rs.getString("kind"), rs.getLong("amount_cents"),
                rs.getObject("effective_at", OffsetDateTime.class).toInstant(), rs.getString("pair_id"));
    }

    public void insertReason(long transferOutSideEntryId, String reasonEn, String reasonFr) {
        jdbc.sql("insert into transfer_reason (ledger_entry_id, reason_en, reason_fr) values (:entry, :en, :fr)")
                .param("entry", transferOutSideEntryId).param("en", reasonEn).param("fr", reasonFr).update();
    }

    /**
     * Writes the neutral notice over the reason of every transfer and transfer undoing that
     * touches the case, on either side (MO 3.4). Returns how many reasons were overwritten.
     */
    public int overwriteReasons(long caseId, String noticeEn, String noticeFr) {
        return jdbc.sql("""
                        update transfer_reason r set reason_en = :en, reason_fr = :fr
                         where r.ledger_entry_id in (
                                select o.id from ledger_entry o
                                 where o.kind in ('transfer_out', 'transfer_out_reversal')
                                   and (o.case_id = :caseId
                                        or exists (select 1 from ledger_entry p where p.pair_id = o.pair_id and p.id <> o.id and p.case_id = :caseId)))
                           and (r.reason_en is distinct from :en or r.reason_fr is distinct from :fr)
                        """)
                .param("caseId", caseId).param("en", noticeEn).param("fr", noticeFr).update();
    }

    /** The case and amount of a locked donation entry. */
    public record LockedDonation(long caseId, long amountCents) {
    }
}
