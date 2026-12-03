package org.apvgakasinay.donations.internal;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.apvgakasinay.cases.CaseResolver;
import org.apvgakasinay.identity.GiftMail;
import org.apvgakasinay.site.SiteService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Gift emails, on the donations side (contract/email.md 6): what happened to a gift is recorded
 * in the transaction of the decision, held for 10 minutes, and then, if nothing later happened to
 * the same payment, handed to the identity module, which decides to whom and writes the outbox.
 *
 * <p>So a reversal followed by its re-entry sends one email, about the re-entry, and a rejection
 * reopened at once sends nothing (6.4). The recipient is decided when the hold ends: the account
 * linked to the gift then, or the guest address still on it.
 *
 * <p>An amount in a gift email is always one the super administrator confirmed or recorded,
 * never the amount a reporter typed (2.5). It is in the gift's own currency; a confirmed gift in
 * another currency than F CFA adds what it counted for in F CFA (contract/currencies.md 8).
 */
@Component
public class GiftEmails {

    private static final Logger LOG = LoggerFactory.getLogger(GiftEmails.class);
    static final Duration HOLD = Duration.ofMinutes(10);
    static final Duration LATER = Duration.ofHours(1);
    static final int BATCH = 100;

    private record Event(long id, long donationId, String kind, Long correctionId, Instant createdAt) {
    }

    private final JdbcClient jdbc;
    private final GiftMail mail;
    private final CaseResolver cases;
    private final SiteService site;
    private final DonationClock clock;
    private final TransactionTemplate transaction;

    GiftEmails(JdbcClient jdbc, GiftMail mail, CaseResolver cases, SiteService site, DonationClock clock, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.mail = mail;
        this.cases = cases;
        this.site = site;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactions);
    }

    /**
     * Records that something happened to a gift, in the caller's transaction.
     *
     * @param ledgerEntryId for a refund or a reversal, the ledger entry of the correction; otherwise null
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void happened(long donationId, String kind, Long ledgerEntryId, Instant now) {
        jdbc.sql("""
                        insert into gift_email_event (donation_id, kind, correction_id, created_at, due_at)
                        values (:donation, :kind, (select id from donation_correction where ledger_entry_id = :entry), :now, :due)
                        """)
                .param("donation", donationId).param("kind", kind).param("entry", ledgerEntryId)
                .param("now", Timestamp.from(now)).param("due", Timestamp.from(now.plus(HOLD))).update();
    }

    /** A re-entry takes over the original's guest address and report language with its tracking code (6.1, DL 8.3). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void reentered(long reentryId, long originalId) {
        jdbc.sql("""
                        update donation r set updates_email = o.updates_email, report_language = o.report_language
                          from donation o where r.id = :reentry and o.id = :original and r.account_id is null
                        """)
                .param("reentry", reentryId).param("original", originalId).update();
    }

    @Scheduled(initialDelayString = "${apv.email.gift-initial-delay:PT30S}", fixedDelayString = "${apv.email.gift-interval:PT30S}")
    void scheduled() {
        try {
            handleDue();
        } catch (RuntimeException failure) {
            LOG.error("Gift emails: the hold worker failed ({})", failure.getClass().getSimpleName());
        }
    }

    /** Handles every event whose hold has ended. Returns how many were handled. */
    public int handleDue() {
        int handled = 0;
        for (int i = 0; i < BATCH; i++) {
            Boolean one = transaction.execute(status -> one(clock.now()));
            if (!Boolean.TRUE.equals(one)) {
                break;
            }
            handled++;
        }
        return handled;
    }

    private boolean one(Instant now) {
        Event event = jdbc.sql("""
                        select id, donation_id, kind, correction_id, created_at from gift_email_event
                         where handled_at is null and due_at <= :now
                         order by due_at, id limit 1 for update skip locked
                        """)
                .param("now", Timestamp.from(now))
                .query((rs, row) -> new Event(rs.getLong("id"), rs.getLong("donation_id"), rs.getString("kind"),
                        rs.getObject("correction_id", Long.class), rs.getTimestamp("created_at").toInstant()))
                .optional().orElse(null);
        if (event == null) {
            return false;
        }
        // The gift's row lock, as every decision takes it, so the gift does not change under this.
        jdbc.sql("select id from donation where id = :id for update").param("id", event.donationId()).query(Long.class).single();
        if (event.kind().equals("reopened") || superseded(event)) {
            finish(event, "superseded", now);
            return true;
        }
        Map<String, Object> gift = jdbc.sql("""
                        select d.id, d.reference, d.state, d.account_id, d.updates_email, d.report_language, d.reported_case_code,
                               d.confirmed_case_code, d.confirmed_amount_cents, d.rejection_reason, d.decided_at, d.currency, d.counted_xof
                          from donation d where d.id = :id
                        """)
                .param("id", event.donationId()).query().singleRow();
        GiftMail.Gift message = message(event, gift);
        if (message == null) {
            finish(event, "superseded", now);
            return true;
        }
        Long account = (Long) gift.get("account_id");
        GiftMail.Outcome outcome = account != null
                ? mail.toAccount(account, message)
                : mail.toGuest((String) gift.get("updates_email"), (String) gift.get("report_language"), message);
        if (outcome == GiftMail.Outcome.LATER) {
            // The per-address limit holds (email.md 9): the event waits and is tried again.
            jdbc.sql("update gift_email_event set due_at = :due where id = :id").param("due", Timestamp.from(now.plus(LATER)))
                    .param("id", event.id()).update();
            return true;
        }
        finish(event, switch (outcome) {
            case QUEUED -> "queued";
            case NOT_WANTED -> "not_wanted";
            default -> "no_recipient";
        }, now);
        return true;
    }

    /**
     * True when a later event happened to the same payment: the gift, the gift it re-enters, or its
     * re-entry (6.4). "Later" is by the instant recorded and then by the order of recording, so two
     * actions in the same instant behave as two a moment apart (E7 of the email review).
     */
    private boolean superseded(Event event) {
        return jdbc.sql("""
                        select count(*) from gift_email_event e
                         where (e.created_at, e.id) > (:created, :id)
                           and e.donation_id in (select :gift union select reentry_of from donation where id = :gift and reentry_of is not null
                                                 union select id from donation where reentry_of = :gift)
                        """)
                .param("created", Timestamp.from(event.createdAt())).param("id", event.id()).param("gift", event.donationId())
                .query(Integer.class).single() > 0;
    }

    private GiftMail.Gift message(Event event, Map<String, Object> gift) {
        String reference = (String) gift.get("reference");
        String state = (String) gift.get("state");
        LocalDate day = LocalDate.ofInstant(clock.now(), ZoneId.of(site.site().timezone()));
        switch (event.kind()) {
            case "confirmed", "reentered" -> {
                if (!state.equals("confirmed")) {
                    return null;
                }
                String code = (String) gift.get("confirmed_case_code");
                Timestamp decided = (Timestamp) gift.get("decided_at");
                LocalDate decidedOn = decided == null ? day : LocalDate.ofInstant(decided.toInstant(), ZoneId.of(site.site().timezone()));
                String currency = (String) gift.get("currency");
                // What a gift in another currency counted for, in F CFA (contract/currencies.md 8).
                Long counted = org.apvgakasinay.shared.Rates.KEPT.equals(currency) ? null : ((Number) gift.get("counted_xof")).longValue();
                return gift(event, GiftMail.Kind.CONFIRMED, reference, code, ((Number) gift.get("confirmed_amount_cents")).longValue(), null, null,
                        null, decidedOn, currency, counted);
            }
            case "rejected" -> {
                if (!state.equals("rejected")) {
                    return null;
                }
                // No amount: the reported amount was typed by the reporter (2.5).
                return gift(event, GiftMail.Kind.REJECTED, reference, (String) gift.get("reported_case_code"), 0, null, null,
                        (String) gift.get("rejection_reason"), day, (String) gift.get("currency"), null);
            }
            case "refunded", "reversed" -> {
                if (event.correctionId() == null) {
                    return null;
                }
                Map<String, Object> correction = jdbc.sql("""
                                select c.amount_cents,
                                       d.confirmed_amount_cents - (select coalesce(sum(x.amount_cents), 0) from donation_correction x
                                                                    where x.donation_id = c.donation_id and x.id <= c.id) as net
                                  from donation_correction c join donation d on d.id = c.donation_id
                                 where c.id = :id
                                """)
                        .param("id", event.correctionId()).query().singleRow();
                long amount = ((Number) correction.get("amount_cents")).longValue();
                long net = ((Number) correction.get("net")).longValue();
                boolean refund = event.kind().equals("refunded");
                return gift(event, refund ? GiftMail.Kind.REFUNDED : GiftMail.Kind.REVERSED, reference, (String) gift.get("confirmed_case_code"),
                        ((Number) gift.get("confirmed_amount_cents")).longValue(), refund ? amount : null, net, null, day,
                        (String) gift.get("currency"), null);
            }
            default -> {
                return null;
            }
        }
    }

    private GiftMail.Gift gift(Event event, GiftMail.Kind kind, String reference, String caseCode, long amount, Long refunded, Long net,
                               String reason, LocalDate day, String currency, Long counted) {
        String titleEn = null;
        String titleFr = null;
        if (!"FUND".equals(caseCode)) {
            titleEn = cases.titles(List.of(caseCode), org.apvgakasinay.shared.Language.EN).getOrDefault(caseCode, caseCode);
            titleFr = cases.titles(List.of(caseCode), org.apvgakasinay.shared.Language.FR).getOrDefault(caseCode, caseCode);
        }
        // The case's identifier goes on the outbox row, so a withdrawal of the case finds a waiting gift email (CA 12.9, 3b).
        Long caseId = "FUND".equals(caseCode) ? null : jdbc.sql("select id from aid_case where code = :code and kind = 'case'")
                .param("code", caseCode).query(Long.class).optional().orElse(null);
        return new GiftMail.Gift(event.donationId(), kind, reference, caseCode, titleEn, titleFr, amount, refunded, net, currency, reason, day,
                caseId, counted);
    }

    private void finish(Event event, String outcome, Instant now) {
        jdbc.sql("update gift_email_event set handled_at = :now, outcome = :outcome where id = :id")
                .param("now", Timestamp.from(now)).param("outcome", outcome).param("id", event.id()).update();
    }

    /** For the tests and the operator: events waiting. */
    Optional<Integer> waiting() {
        return jdbc.sql("select count(*) from gift_email_event where handled_at is null").query(Integer.class).optional();
    }
}
