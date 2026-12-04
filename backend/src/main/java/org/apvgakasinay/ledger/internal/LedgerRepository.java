package org.apvgakasinay.ledger.internal;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import org.apvgakasinay.ledger.CaseFinancials;
import org.apvgakasinay.ledger.LedgerEntryResponse;
import org.apvgakasinay.ledger.PlatformTotals;
import org.apvgakasinay.ledger.PublicDonorResponse;
import org.apvgakasinay.ledger.RecentDonorResponse;
import org.apvgakasinay.media.MediaPath;
import org.apvgakasinay.shared.Language;
import org.apvgakasinay.shared.Localized;
import org.apvgakasinay.shared.PageRequest;
import org.apvgakasinay.shared.Timestamps;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** All SQL of the ledger's read side. Totals come back as numeric and are exact. */
@Repository
public class LedgerRepository {

    /**
     * A donor is listed when not hidden and something of the donation still stands. One rule for
     * a case's list and for the recent donors of all cases, so the two cannot disagree.
     */
    private static final String LISTED = """
               and l.visibility <> 'hidden'
               and d.amount_cents - d.corrected_cents > 0
            """;

    private static final String LISTED_DONORS = """
              from donation_listing l
              join ledger_entry_detail d on d.id = l.ledger_entry_id
              left join public_media avatar on avatar.id = l.avatar_media_id
              left join public_donor_picture account_picture on account_picture.ledger_entry_id = l.ledger_entry_id
             where d.case_id = :caseId
            """ + LISTED;

    private final JdbcClient jdbc;

    public LedgerRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public CaseFinancials financials(long caseId) {
        return jdbc.sql("select external_donations, transfers_in, transfers_out, delivered from case_balance where case_id = :caseId")
                .param("caseId", caseId)
                .query((rs, row) -> CaseFinancials.of(
                        exact(rs, "external_donations"), exact(rs, "transfers_in"), exact(rs, "transfers_out"), exact(rs, "delivered")))
                .single();
    }

    public PlatformTotals platformTotals() {
        return jdbc.sql("""
                        select coalesce(sum(b.external_donations), 0) as received,
                               coalesce(sum(b.delivered), 0) as delivered,
                               count(*) filter (where c.kind = 'case' and b.delivered > 0) as cases_helped
                          from case_balance b
                          join aid_case c on c.id = b.case_id
                        """)
                .query((rs, row) -> new PlatformTotals(exact(rs, "received"), exact(rs, "delivered"), rs.getLong("cases_helped")))
                .single();
    }

    public List<LedgerEntryResponse> entries(long caseId, Language language, PageRequest page) {
        return jdbc.sql("""
                        select d.public_id, d.kind, d.amount_cents, d.allocated_delta, d.delivered_delta, d.effective_at,
                               d.label_en, d.label_fr, d.corrects_public_id, d.corrected_by, d.corrected_cents, d.counterpart_code,
                               r.reason_en, r.reason_fr, p.currency as paid_currency, p.paid_minor, p.rate
                          from ledger_entry_detail d
                          left join ledger_entry_reason r on r.ledger_entry_id = d.id
                          left join ledger_entry_payment p on p.ledger_entry_id = d.id
                         where d.case_id = :caseId
                         order by d.effective_at desc, d.public_id desc
                         limit :limit offset :offset
                        """)
                .param("caseId", caseId)
                .param("limit", page.pageSize())
                .param("offset", page.offset())
                .query((rs, row) -> {
                    long amount = rs.getLong("amount_cents");
                    long corrected = exact(rs, "corrected_cents");
                    Localized reason = Localized.pick(language, rs.getString("reason_en"), rs.getString("reason_fr"));
                    return new LedgerEntryResponse(
                            rs.getString("public_id"),
                            rs.getString("kind"),
                            amount,
                            rs.getLong("allocated_delta"),
                            rs.getLong("delivered_delta"),
                            timestamp(rs, "effective_at"),
                            rs.getString(language == Language.EN ? "label_en" : "label_fr"),
                            rs.getString("corrects_public_id"),
                            strings(rs.getArray("corrected_by")),
                            corrected,
                            amount - corrected,
                            rs.getString("counterpart_code"),
                            // A transfer's public reason, localized like a case's title (MO 8).
                            reason.text(),
                            reason.language(),
                            // A movement of a gift in another currency (CU 7): what it was in it, and the gift's rate.
                            rs.getString("paid_currency") == null ? null
                                    : new LedgerEntryResponse.Paid(rs.getLong("paid_minor"), rs.getString("paid_currency")),
                            org.apvgakasinay.shared.Rates.written(rs.getBigDecimal("rate")));
                })
                .list();
    }

    public long countEntries(long caseId) {
        return jdbc.sql("select count(*) from ledger_entry_detail where case_id = :caseId")
                .param("caseId", caseId).query(Long.class).single();
    }

    /**
     * The name is selected only for a named donation, and the picture only for a named donation
     * whose donor agreed to show it: private values never leave the database. The picture of the
     * account a gift is linked to (contract/donor-accounts.md 6.3, the view public_donor_picture)
     * comes before a sample picture of the fixtures, and only it has a description.
     */
    public List<PublicDonorResponse> donors(long caseId, PageRequest page) {
        return jdbc.sql("""
                        select l.public_id,
                               case when l.visibility = 'named' then l.donor_name end as shown_name,
                               d.amount_cents - d.corrected_cents as net_cents,
                               d.effective_at,
                               case when l.visibility = 'named' and l.avatar_consent then avatar.token end as avatar_token,
                               avatar.format as avatar_format,
                               case when l.visibility = 'named' then account_picture.token end as account_token,
                               account_picture.format as account_format,
                               account_picture.description as account_alt,
                               account_picture.description_language as account_alt_language
                        """ + LISTED_DONORS + """
                         order by d.effective_at desc, l.public_id desc
                         limit :limit offset :offset
                        """)
                .param("caseId", caseId)
                .param("limit", page.pageSize())
                .param("offset", page.offset())
                .query((rs, row) -> {
                    String accountToken = rs.getString("account_token");
                    return accountToken != null
                            ? new PublicDonorResponse(rs.getString("public_id"), rs.getString("shown_name"), exact(rs, "net_cents"),
                                    timestamp(rs, "effective_at"),
                                    MediaPath.of(accountToken, rs.getString("account_format").equals("jpeg") ? "jpg" : "png", MediaPath.THUMBNAIL),
                                    rs.getString("account_alt"), rs.getString("account_alt_language"))
                            : new PublicDonorResponse(rs.getString("public_id"), rs.getString("shown_name"), exact(rs, "net_cents"),
                                    timestamp(rs, "effective_at"),
                                    MediaPath.of(rs.getString("avatar_token"), rs.getString("avatar_format"), MediaPath.THUMBNAIL), null, null);
                })
                .list();
    }

    /**
     * The newest listings of every case that is not a draft and of the fund: each one exactly as
     * its case's list shows it ({@link #donors}), with the case's code and title and without
     * amount or picture. The name is selected only for a named donation.
     */
    public List<RecentDonorResponse> recentDonors(Language language, int limit) {
        return jdbc.sql("""
                        select l.public_id,
                               case when l.visibility = 'named' then l.donor_name end as shown_name,
                               c.code,
                               case when :language = 'fr' then c.title_fr else c.title_en end as title,
                               d.effective_at
                          from donation_listing l
                          join ledger_entry_detail d on d.id = l.ledger_entry_id
                          join aid_case c on c.id = d.case_id
                         where c.status in ('active', 'funded', 'delivered', 'closed')
                        """ + LISTED + """
                         order by d.effective_at desc, l.public_id desc
                         limit :limit
                        """)
                .param("language", language.tag())
                .param("limit", limit)
                .query((rs, row) -> new RecentDonorResponse(
                        rs.getString("public_id"),
                        rs.getString("shown_name"),
                        rs.getString("code"),
                        rs.getString("title"),
                        timestamp(rs, "effective_at")))
                .list();
    }

    public long countDonors(long caseId) {
        return jdbc.sql("select count(*) " + LISTED_DONORS).param("caseId", caseId).query(Long.class).single();
    }

    private static long exact(ResultSet rs, String column) throws SQLException {
        return rs.getBigDecimal(column).longValueExact();
    }

    private static String timestamp(ResultSet rs, String column) throws SQLException {
        return Timestamps.format(rs.getObject(column, OffsetDateTime.class).toInstant());
    }

    private static List<String> strings(Array array) throws SQLException {
        return List.of((String[]) array.getArray());
    }
}
