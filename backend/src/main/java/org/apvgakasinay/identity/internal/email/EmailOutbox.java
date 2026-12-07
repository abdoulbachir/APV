package org.apvgakasinay.identity.internal.email;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.apvgakasinay.identity.internal.Keys;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The outbox of contract/email.md 2.2. A message is queued by a row written in the transaction of
 * the change it is about, so the two commit together or not at all; the worker sends it later.
 * The recipient and the rendered message are encrypted under the outbox key and erased as soon
 * as the row is sent or abandoned. The recipient is also kept as a keyed hash, never in clear,
 * for the per-recipient limits of section 9.
 */
@Component
public class EmailOutbox {

    private static final SecureRandom RANDOM = new SecureRandom();

    /** How the per-recipient limits count a message (email.md 9). */
    public enum Category {
        /** Asked for by someone not signed in as the recipient: sign-up, "already registered", reset, resend. */
        UNSOLICITED,
        GIFT,
        /** Security notices (section 8): no limit, no opt-out. */
        NOTICE,
        /** Asked for by the signed-in account itself: a change of address, a proof of the current one. */
        ACCOUNT,
        /**
         * The organisers' copy of a contact message (contract/site-administration.md 4.5): class 3
         * for the pace, outside the per-recipient limits of email.md 9.
         */
        CONTACT,
        OPERATOR,
        /** The three emails about cases to subscribers and donors (contract/case-administration.md 12): class 4. */
        ANNOUNCEMENT,
        /** The three emails to staff about review (CA 12.8): class 2, with gift emails. */
        STAFF;

        String stored() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /**
     * What to queue. {@code linkId} is the link the message carries; such a message is never sent
     * once its link is dead. {@code replyTo} is the message's own Reply-To, or null for the
     * configured one; a message with its own has no contact line in its footer (EM 2.5, 4.5).
     */
    public record Queued(String kind, Category category, String recipient, Long accountId, Long giftId, Long linkId,
                         EmailMessage message, String listUnsubscribe, Instant notBefore, Long caseId, Long pictureMediaId, String replyTo) {

        /** A message that is not about a case. */
        public Queued(String kind, Category category, String recipient, Long accountId, Long giftId, Long linkId,
                      EmailMessage message, String listUnsubscribe, Instant notBefore) {
            this(kind, category, recipient, accountId, giftId, linkId, message, listUnsubscribe, notBefore, null, null, null);
        }

        public Queued(String kind, Category category, String recipient, Long accountId, Long giftId, Long linkId,
                      EmailMessage message, String listUnsubscribe, Instant notBefore, Long caseId, Long pictureMediaId) {
            this(kind, category, recipient, accountId, giftId, linkId, message, listUnsubscribe, notBefore, caseId, pictureMediaId, null);
        }

        /** Never the recipient or the message. */
        @Override
        public String toString() {
            return "Queued[not shown]";
        }
    }

    /** The class of sign-up emails, the lowest, with a share of the hour of its own (0.8.4). */
    static final int SIGNUP_CLASS = 3;

    /** Class 4, announcements (CA 12.7): its two priorities, counted together. */
    static final int DONOR_PRIORITY = 4;
    static final int NEW_CASE_PRIORITY = 5;

    /**
     * The class of a message for the hourly pace (contract/email.md 2.3, 0.8.2): 1 account
     * security (reset links, address links, security notices), 2 gift emails, 3 sign-up emails
     * (the link, its resend, "already registered"). Each free place in the hour goes to the
     * oldest row of the highest class waiting.
     */
    static int priority(String kind, Category category) {
        if (kind.equals("signup") || kind.equals("already_registered") || category == Category.CONTACT) {
            return SIGNUP_CLASS;
        }
        if (category == Category.ANNOUNCEMENT) {
            // Class 4 (CA 12.7, 12.9): the two donor emails before new-case emails.
            return kind.equals("case_new") ? NEW_CASE_PRIORITY : DONOR_PRIORITY;
        }
        return category == Category.GIFT || category == Category.STAFF ? 2 : 1;
    }

    private final JdbcClient jdbc;
    private final OutboxCipher cipher;
    private final EmailSettings settings;
    private final byte[] addressKey;

    public EmailOutbox(JdbcClient jdbc, OutboxCipher cipher, EmailSettings settings, Keys keys) {
        this.jdbc = jdbc;
        this.cipher = cipher;
        this.settings = settings;
        // The keyed hash under which counters and the suppression list name an address, never in clear.
        this.addressKey = keys.derive("apv/email-address/v1");
    }

    /** The keyed hash of an address, as counters and the suppression list store it. */
    public byte[] addressHash(String address) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(addressKey, "HmacSHA256"));
            return mac.doFinal(address.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
        } catch (java.security.GeneralSecurityException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** Queues one message, in the caller's transaction. Rendering happens here, once. */
    @Transactional(propagation = Propagation.MANDATORY)
    public long queue(Queued queued, Instant now) {
        String origin = settings.publicOrigin();
        EmailMessage.Picture picture = queued.message().picture();
        // A message with its own Reply-To has no contact line: a reply goes to its sender (site-administration.md 4.5).
        String contactLine = queued.replyTo() == null ? settings.replyTo() : null;
        OutboxCipher.Rendered rendered = new OutboxCipher.Rendered(queued.message().language().tag(), queued.message().subject(),
                EmailLayout.text(queued.message(), origin, contactLine), EmailLayout.html(queued.message(), origin, contactLine),
                queued.listUnsubscribe() == null ? "" : queued.listUnsubscribe(), picture == null ? null : picture.bytes(),
                picture == null ? null : picture.contentType(), queued.replyTo());
        if (!rendered.listUnsubscribe().isEmpty() && !rendered.listUnsubscribe().startsWith(origin + "/")) {
            throw new IllegalStateException("a List-Unsubscribe address does not start with the configured public origin");
        }
        return jdbc.sql("""
                        insert into email_outbox (kind, category, priority, locale, recipient_hash, account_id, gift_id, link_id, link_required,
                                                  message_id, key_id, recipient_sealed, message_sealed, created_at, not_before, case_id,
                                                  picture_media_id)
                        values (:kind, :category, :priority, :locale, :recipientHash, :accountId, :giftId, :linkId, :linkRequired,
                                :messageId, :keyId, :recipient, :message, :now, :notBefore, :caseId, :pictureMediaId)
                        returning id
                        """)
                .param("kind", queued.kind()).param("category", queued.category().stored())
                .param("priority", priority(queued.kind(), queued.category())).param("locale", rendered.language())
                .param("recipientHash", addressHash(queued.recipient())).param("accountId", queued.accountId()).param("giftId", queued.giftId())
                .param("linkId", queued.linkId()).param("linkRequired", queued.linkId() != null)
                .param("messageId", messageId()).param("keyId", cipher.currentKeyId())
                .param("recipient", cipher.sealText(queued.recipient())).param("message", cipher.sealMessage(rendered))
                .param("now", Timestamp.from(now)).param("notBefore", Timestamp.from(queued.notBefore() == null ? now : queued.notBefore()))
                .param("caseId", queued.caseId()).param("pictureMediaId", queued.pictureMediaId())
                .query(Long.class).single();
    }

    /** A Message-ID on the sender's domain, stable for the row, so a duplicate delivery can be recognised. */
    private String messageId() {
        byte[] random = new byte[18];
        RANDOM.nextBytes(random);
        String from = settings.fromAddress();
        String domain = from.contains("@") ? from.substring(from.lastIndexOf('@') + 1) : "localhost";
        return "<" + Base64.getUrlEncoder().withoutPadding().encodeToString(random) + "@" + domain + ">";
    }

    /** How many messages of these categories were queued for an address since an instant (the per-recipient limits). */
    public int queuedFor(String address, List<Category> categories, Instant since) {
        return jdbc.sql("""
                        select count(*) from email_outbox
                         where recipient_hash = :hash and category in (:categories) and created_at >= :since
                        """)
                .param("hash", addressHash(address)).param("categories", categories.stream().map(Category::stored).toList())
                .param("since", Timestamp.from(since)).query(Integer.class).single();
    }

    /** True when the per-recipient limit of unsolicited emails holds: 3 in an hour, 6 in a day (email.md 9). */
    public boolean unsolicitedLimitHolds(String address, Instant now, int perHour, int perDay) {
        List<Category> unsolicited = List.of(Category.UNSOLICITED);
        return queuedFor(address, unsolicited, now.minus(Duration.ofHours(1))) >= perHour
                || queuedFor(address, unsolicited, now.minus(Duration.ofDays(1))) >= perDay;
    }

    /** Abandons every message of an account not sent yet, except the kinds named: used when its links all die. */
    @Transactional(propagation = Propagation.MANDATORY)
    public int abandonFor(long accountId, List<String> exceptKinds, String reason, Instant now) {
        return jdbc.sql("""
                        update email_outbox set abandoned_at = :now, abandon_reason = :reason, recipient_sealed = null, message_sealed = null
                         where account_id = :account and sent_at is null and abandoned_at is null and not (kind in (:except))
                        """)
                .param("now", Timestamp.from(now)).param("reason", reason).param("account", accountId)
                .param("except", exceptKinds.isEmpty() ? List.of("-") : exceptKinds).update();
    }

    /** For the operator: counts by kind and state, and the age of the oldest unsent row. Never an address. */
    public record Status(List<String> lines, Optional<Duration> oldestUnsent) {
    }

    public Status status(Instant now) {
        List<String> lines = jdbc.sql("""
                        select kind, case when sent_at is not null then 'sent' when abandoned_at is not null then 'abandoned:' || abandon_reason
                                          else 'waiting' end as state, count(*) as n
                          from email_outbox group by 1, 2 order by 1, 2
                        """)
                .query((rs, row) -> rs.getString("kind") + " " + rs.getString("state") + " " + rs.getLong("n")).list();
        Optional<Instant> oldest = jdbc.sql("select min(created_at) from email_outbox where sent_at is null and abandoned_at is null")
                .query((rs, row) -> rs.getTimestamp(1) == null ? null : rs.getTimestamp(1).toInstant()).optional();
        return new Status(lines, oldest.map(instant -> Duration.between(instant, now)));
    }

    /** A short identifier of a key for printing: its fingerprint, already harmless. */
    static String shortId(byte[] value) {
        return HexFormat.of().formatHex(value, 0, Math.min(4, value.length));
    }
}
