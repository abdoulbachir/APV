package org.apvgakasinay.identity.internal;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.apvgakasinay.identity.CaseMail;
import org.apvgakasinay.identity.internal.email.CaseWording;
import org.apvgakasinay.identity.internal.email.EmailMessage;
import org.apvgakasinay.identity.internal.email.EmailOutbox;
import org.apvgakasinay.identity.internal.email.EmailOutbox.Category;
import org.apvgakasinay.identity.internal.email.EmailSettings;
import org.apvgakasinay.shared.Language;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The identity module's side of the emails about cases (contract/case-administration.md 12): who
 * among its accounts receives each, in which language, rendered in its frame and written to its
 * outbox with the case and the picture on the row (12.9), and what case administration may give
 * up. Runs in the caller's transaction: the email worker's, handling a case email job.
 *
 * <p>"Once per case and person" (12.9, 5) applies to the new-case, collection-ended and
 * help-delivered emails only: a person already sent one (recorded when the mail server accepted
 * it) or with one waiting is skipped, an account by its identifier and a guest by the keyed hash of
 * the address. Staff review emails are sent each time their event happens.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class CaseMailService implements CaseMail {

    private final JdbcClient jdbc;
    private final IdentityClock clock;
    private final EmailOutbox outbox;
    private final EmailRows rows;
    private final EmailSettings settings;

    CaseMailService(JdbcClient jdbc, IdentityClock clock, EmailOutbox outbox, EmailRows rows, EmailSettings settings) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.outbox = outbox;
        this.rows = rows;
        this.settings = settings;
    }

    private CaseWording wording() {
        return new CaseWording(settings.publicOrigin());
    }

    private static Language language(String tag) {
        return "fr".equals(tag) ? Language.FR : Language.EN;
    }

    /** An account that may receive email: a proved address, enabled, not deleted. */
    private record Reader(long id, String email, String name, String locale, boolean giftEmails) {

        @Override
        public String toString() {
            return "Reader[" + id + "]";
        }
    }

    private static final String READERS = """
            select id, email, display_name, locale, gift_emails from account
             where email is not null and email_verified and enabled and deleted_at is null
            """;

    /** A staff account: its address was set by the operator, not proved by a link (I&S 1.3); staff emails are always sent (CA 12.8). */
    private static final String STAFF_READERS = """
            select id, email, display_name, locale, gift_emails from account
             where email is not null and enabled and deleted_at is null and role in ('admin', 'super_admin')
            """;

    private static Reader reader(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new Reader(rs.getLong("id"), rs.getString("email"), rs.getString("display_name"), rs.getString("locale"),
                rs.getBoolean("gift_emails"));
    }

    // ------------------------------------------------------------------ once per case and person

    /** Whether this account already has, or is waiting for, this case's email of this kind. */
    private boolean accountHasOne(long caseId, String kind, long accountId) {
        return jdbc.sql("""
                        select exists (select 1 from case_email_sent where case_id = :caseId and kind = :kind and account_id = :account)
                            or exists (select 1 from email_outbox where case_id = :caseId and kind = :kind and account_id = :account
                                         and sent_at is null and abandoned_at is null)
                        """)
                .param("caseId", caseId).param("kind", kind).param("account", accountId).query(Boolean.class).single();
    }

    private boolean guestHasOne(long caseId, String kind, byte[] hash) {
        return jdbc.sql("""
                        select exists (select 1 from case_email_sent where case_id = :caseId and kind = :kind and address_hash = :hash)
                            or exists (select 1 from email_outbox where case_id = :caseId and kind = :kind and account_id is null
                                         and recipient_hash = :hash and sent_at is null and abandoned_at is null)
                        """)
                .param("caseId", caseId).param("kind", kind).param("hash", hash).query(Boolean.class).single();
    }

    // ------------------------------------------------------------------ 12.2 a new case

    @Override
    public int queueNewCase(CaseCard card, Picture picture) {
        if (!settings.enabled()) {
            return 0;
        }
        Instant now = clock.now();
        int queued = 0;
        for (Reader reader : jdbc.sql(READERS + " and new_case_emails order by id").query(CaseMailService::reader).list()) {
            if (accountHasOne(card.caseId(), "case_new", reader.id())) {
                continue;
            }
            EmailMessage message = wording().newCase(language(reader.locale()), reader.name(), card, picture);
            outbox.queue(new EmailOutbox.Queued("case_new", Category.ANNOUNCEMENT, reader.email(), reader.id(), null, null, message,
                    settings.publicOrigin() + "/account", now, card.caseId(), picture == null ? null : picture.mediaId()), now);
            queued++;
        }
        return queued;
    }

    // ------------------------------------------------------------------ 12.3, 12.4 the donors

    /**
     * A person among the donors: an account, or a guest address, with their standing gifts to the
     * case: what they show as "Your gifts", and the latest, whose currency their "help delivered"
     * email adds (contract/currencies.md 8).
     */
    private record Person(Reader account, String guestAddress, String guestLanguage, Long guestGiftId, List<Donor> gifts) {

        Donor latest() {
            return gifts.stream().reduce(null, CaseMailService::later);
        }

        /** What still stands of what they paid, by currency, and the FCFA it counts for. */
        CaseWording.Gifts own() {
            long counted = 0;
            Map<String, Long> paid = new LinkedHashMap<>();
            for (Donor gift : gifts) {
                counted = Math.addExact(counted, gift.ownCents());
                paid.merge(gift.currency() == null ? org.apvgakasinay.shared.Rates.KEPT : gift.currency(), gift.paidMinor(), Math::addExact);
            }
            return new CaseWording.Gifts(counted, paid);
        }

        @Override
        public String toString() {
            return "Person[not shown]";
        }
    }

    /**
     * The donors as people (12.4.1): accounts with gift emails on, and guest addresses not opted out;
     * one per address, the account's when an account and a guest address are the same, with the gifts
     * of both; a guest address of an account whose gift emails are off gets nothing.
     */
    private List<Person> people(List<Donor> donors) {
        Map<Long, List<Donor>> byAccount = new LinkedHashMap<>();
        Map<String, List<Donor>> byGuest = new LinkedHashMap<>();
        for (Donor donor : donors) {
            if (donor.accountId() != null) {
                byAccount.computeIfAbsent(donor.accountId(), id -> new ArrayList<>()).add(donor);
            } else if (donor.guestAddress() != null) {
                byGuest.computeIfAbsent(donor.guestAddress().toLowerCase(Locale.ROOT), key -> new ArrayList<>()).add(donor);
            }
        }
        Map<String, Person> accounts = new LinkedHashMap<>();
        for (Map.Entry<Long, List<Donor>> entry : byAccount.entrySet()) {
            Reader reader = jdbc.sql(READERS + " and id = :id").param("id", entry.getKey()).query(CaseMailService::reader).optional().orElse(null);
            if (reader == null || !reader.giftEmails()) {
                continue;
            }
            accounts.put(reader.email().toLowerCase(Locale.ROOT), new Person(reader, null, null, null, entry.getValue()));
        }
        List<Person> guests = new ArrayList<>();
        for (Map.Entry<String, List<Donor>> entry : byGuest.entrySet()) {
            String address = entry.getKey();
            Person account = accounts.get(address);
            if (account != null) {
                // One email per address, the account's, with the gifts of both (12.4.1).
                List<Donor> both = new ArrayList<>(account.gifts());
                both.addAll(entry.getValue());
                accounts.put(address, new Person(account.account(), null, null, null, both));
                continue;
            }
            Boolean ownersChoice = jdbc.sql("select gift_emails from account where email_normalized = :address and deleted_at is null")
                    .param("address", address).query(Boolean.class).optional().orElse(null);
            if (Boolean.FALSE.equals(ownersChoice)) {
                // An account's choice covers its own address (12.4.1).
                continue;
            }
            if (rows.suppressed(outbox.addressHash(address))) {
                continue;
            }
            Donor latest = entry.getValue().stream().reduce(null, CaseMailService::later);
            guests.add(new Person(null, latest.guestAddress(), latest.guestLanguage(), latest.guestGiftId(), entry.getValue()));
        }
        List<Person> people = new ArrayList<>(accounts.values());
        people.addAll(guests);
        return people;
    }

    /** Of two standing gifts, the one confirmed later; the later recorded when they were confirmed at the same instant. */
    private static Donor later(Donor one, Donor other) {
        if (one == null || other == null) {
            return one == null ? other : one;
        }
        int order = java.util.Comparator.comparing(Donor::confirmedAt, java.util.Comparator.nullsFirst(java.util.Comparator.naturalOrder()))
                .thenComparing(Donor::guestGiftId, java.util.Comparator.nullsFirst(java.util.Comparator.naturalOrder())).compare(one, other);
        return order >= 0 ? one : other;
    }

    private interface Render {
        EmailMessage render(Language language, String name, CaseWording.Gifts own, CaseWording.Footer footer, Donor latest);
    }

    private int queueDonors(String kind, CaseCard card, Picture picture, List<Donor> donors, Render render) {
        if (!settings.enabled()) {
            return 0;
        }
        Instant now = clock.now();
        int queued = 0;
        for (Person person : people(donors)) {
            if (person.account() != null) {
                Reader reader = person.account();
                if (accountHasOne(card.caseId(), kind, reader.id())) {
                    continue;
                }
                EmailMessage message = render.render(language(reader.locale()), reader.name(), person.own(), new CaseWording.Footer(true, null),
                        person.latest());
                outbox.queue(new EmailOutbox.Queued(kind, Category.ANNOUNCEMENT, reader.email(), reader.id(), null, null, message,
                        settings.publicOrigin() + "/account", now, card.caseId(), picture == null ? null : picture.mediaId()), now);
            } else {
                byte[] hash = outbox.addressHash(person.guestAddress());
                if (guestHasOne(card.caseId(), kind, hash)) {
                    continue;
                }
                // The guest's way out is the opt-out of gift emails, as on every gift email to them (E 6.3).
                EmailRows.Issued optOut = rows.issue("opt_out", null, null, person.guestGiftId(), hash, null, now, null);
                String optOutUrl = settings.publicOrigin() + "/email/opt-out#" + optOut.token();
                EmailMessage message = render.render(language(person.guestLanguage()), null, person.own(), new CaseWording.Footer(false, optOutUrl),
                        person.latest());
                outbox.queue(new EmailOutbox.Queued(kind, Category.ANNOUNCEMENT, person.guestAddress(), null, person.guestGiftId(), null, message,
                        optOutUrl, now, card.caseId(), picture == null ? null : picture.mediaId()), now);
            }
            queued++;
        }
        return queued;
    }

    @Override
    public int queueCollectionEnded(CaseCard card, boolean goalReached, List<Donor> donors) {
        // A newer ending replaces a waiting one (12.9, 3): its email has the latest version and amounts.
        jdbc.sql("""
                        update email_outbox set abandoned_at = :now, abandon_reason = 'superseded', recipient_sealed = null, message_sealed = null,
                                                sending_until = null
                         where case_id = :caseId and kind = 'case_collection_ended' and sent_at is null and abandoned_at is null
                        """)
                .param("now", Timestamp.from(clock.now())).param("caseId", card.caseId()).update();
        return queueDonors("case_collection_ended", card, null, donors,
                (language, name, own, footer, latest) -> wording().collectionEnded(language, name, card, goalReached, own, footer));
    }

    @Override
    public int queueHelpDelivered(CaseCard card, String handoverEn, String handoverFr, Picture picture, List<Donor> donors, long deliveredCents) {
        return queueHelpDelivered(card, handoverEn, handoverFr, picture, donors, deliveredCents, Map.of());
    }

    @Override
    public int queueHelpDelivered(CaseCard card, String handoverEn, String handoverFr, Picture picture, List<Donor> donors, long deliveredCents,
                                  Map<String, java.math.BigDecimal> rates) {
        return queueDonors("case_help_delivered", card, picture, donors,
                (language, name, own, footer, latest) -> wording().helpDelivered(language, name, card, own, handoverEn, handoverFr, picture, footer,
                        deliveredCents, about(deliveredCents, latest, rates)));
    }

    /**
     * The amount handed over in the currency of the recipient's latest standing gift, at the
     * current rate, rounded to whole units; null when that gift is in FCFA or the currency has no
     * rate (contract/currencies.md 8).
     */
    private static CaseWording.About about(long deliveredXof, Donor latest, Map<String, java.math.BigDecimal> rates) {
        if (deliveredXof <= 0 || latest == null || latest.currency() == null || org.apvgakasinay.shared.Rates.KEPT.equals(latest.currency())) {
            return null;
        }
        java.math.BigDecimal rate = rates.get(latest.currency());
        return rate == null ? null : new CaseWording.About(latest.currency(), org.apvgakasinay.shared.Rates.converted(deliveredXof, rate));
    }

    // ------------------------------------------------------------------ 12.8 staff

    @Override
    public int queueReviewWaiting(CaseCard card, Long authorAccountId, Long actorAccountId) {
        if (!settings.enabled()) {
            return 0;
        }
        String author = authorAccountId == null ? null
                : jdbc.sql("select display_name from account where id = :id").param("id", authorAccountId).query(String.class).optional().orElse(null);
        Instant now = clock.now();
        int queued = 0;
        for (Reader reader : jdbc.sql(STAFF_READERS + " and role = 'super_admin' order by id").query(CaseMailService::reader).list()) {
            if (actorAccountId != null && reader.id() == actorAccountId) {
                continue;
            }
            outbox.queue(new EmailOutbox.Queued("case_review_waiting", Category.STAFF, reader.email(), reader.id(), null, null,
                    wording().reviewWaiting(language(reader.locale()), card, author), null, now, card.caseId(), null), now);
            queued++;
        }
        return queued;
    }

    @Override
    public int queueToAuthor(String kind, CaseCard card, long authorAccountId, String comment) {
        if (!settings.enabled()) {
            return 0;
        }
        Reader reader = jdbc.sql(STAFF_READERS + " and id = :id").param("id", authorAccountId).query(CaseMailService::reader).optional().orElse(null);
        if (reader == null) {
            return 0;
        }
        Language language = language(reader.locale());
        EmailMessage message = kind.equals("case_review_sent_back") ? wording().reviewSentBack(language, card, comment)
                : wording().reviewApproved(language, card);
        Instant now = clock.now();
        outbox.queue(new EmailOutbox.Queued(kind, Category.STAFF, reader.email(), reader.id(), null, null, message, null, now, card.caseId(), null), now);
        return 1;
    }

    // ------------------------------------------------------------------ money out (contract/money-out.md 9.2)

    static final String DISBURSEMENT_RECORDED = "disbursement_recorded";

    @Override
    public int queueDisbursementRecorded(DisbursementNotice notice) {
        if (!settings.enabled()) {
            return 0;
        }
        return queueNotice(notice, jdbc.sql(STAFF_READERS + " and role = 'super_admin' order by id").query(CaseMailService::reader).list());
    }

    @Override
    public int queueDisbursementRecordedTo(DisbursementNotice notice, Collection<Long> accountIds) {
        if (!settings.enabled() || accountIds.isEmpty()) {
            return 0;
        }
        return queueNotice(notice, jdbc.sql(STAFF_READERS + " and role = 'super_admin' and id in (:ids) order by id").param("ids", accountIds)
                .query(CaseMailService::reader).list());
    }

    private int queueNotice(DisbursementNotice notice, List<Reader> readers) {
        Instant now = clock.now();
        for (Reader reader : readers) {
            long row = outbox.queue(new EmailOutbox.Queued(DISBURSEMENT_RECORDED, Category.STAFF, reader.email(), reader.id(), null, null,
                    wording().disbursementRecorded(language(reader.locale()), notice), null, now, notice.caseId(), null), now);
            jdbc.sql("update email_outbox set ledger_entry_id = :entry where id = :id").param("entry", notice.ledgerEntryId()).param("id", row).update();
        }
        return readers.size();
    }

    @Override
    public Map<Long, List<Long>> abandonDisbursementNotices(long caseId) {
        Map<Long, List<Long>> byEntry = new java.util.TreeMap<>();
        jdbc.sql("""
                        update email_outbox set abandoned_at = :now, abandon_reason = 'case_withdrawn', recipient_sealed = null,
                                                message_sealed = null, sending_until = null
                         where case_id = :caseId and kind = :kind and sent_at is null and abandoned_at is null
                        returning ledger_entry_id, account_id
                        """)
                .param("now", Timestamp.from(clock.now())).param("caseId", caseId).param("kind", DISBURSEMENT_RECORDED)
                .query((rs, row) -> byEntry.computeIfAbsent(rs.getLong("ledger_entry_id"), entry -> new ArrayList<>()).add(rs.getLong("account_id")))
                .list();
        return byEntry;
    }

    // ------------------------------------------------------------------ giving up

    @Override
    public Map<String, Integer> abandonCaseEmails(long caseId, String kind, String reason) {
        return byKind(jdbc.sql("""
                        update email_outbox set abandoned_at = :now, abandon_reason = :reason, recipient_sealed = null, message_sealed = null,
                                                sending_until = null
                         where case_id = :caseId and (cast(:kind as text) is null or kind = :kind) and sent_at is null and abandoned_at is null
                        returning kind
                        """)
                .param("now", Timestamp.from(clock.now())).param("reason", reason).param("caseId", caseId).param("kind", kind)
                .query(String.class).list());
    }

    private static Map<String, Integer> byKind(List<String> kinds) {
        Map<String, Integer> counts = new java.util.TreeMap<>();
        kinds.forEach(k -> counts.merge(k, 1, Integer::sum));
        return counts;
    }

    @Override
    public List<Long> abandonGiftEmails(long caseId) {
        return jdbc.sql("""
                        update email_outbox set abandoned_at = :now, abandon_reason = 'case_withdrawn', recipient_sealed = null,
                                                message_sealed = null, sending_until = null
                         where case_id = :caseId and category = 'gift' and sent_at is null and abandoned_at is null
                        returning gift_id
                        """)
                .param("now", Timestamp.from(clock.now())).param("caseId", caseId).query(Long.class).list().stream().distinct().toList();
    }

    @Override
    public Map<String, Integer> abandonEmailsWithPictures(long caseId, Collection<Long> pictureMediaIds) {
        return byKind(jdbc.sql("""
                        update email_outbox set abandoned_at = :now, abandon_reason = 'picture_not_covered', recipient_sealed = null,
                                                message_sealed = null, sending_until = null
                         where case_id = :caseId and picture_media_id in (:media) and sent_at is null and abandoned_at is null
                        returning kind
                        """)
                .param("now", Timestamp.from(clock.now())).param("caseId", caseId).param("media", pictureMediaIds).query(String.class).list());
    }
}
