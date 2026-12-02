package org.apvgakasinay.identity.internal;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.apvgakasinay.identity.internal.email.OutboxCipher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The tables of contract/email.md 13 that the identity module owns: pending sign-ups, emailed
 * links, the suppression list, and the account's email columns.
 *
 * <p>A link's token is never stored: only HMAC-SHA-256 of it, under a key derived for this use
 * alone from the hashing key, label {@code apv/email-link/v1} (section 3). A database copy alone
 * cannot produce a working link.
 */
@Component
public class EmailRows {

    public static final String LINK_KEY_LABEL = "apv/email-link/v1";

    /** A pending sign-up (4.1). */
    public record Pending(long id, String email, String normalized, String locale, Instant createdAt, Instant expiresAt) {

        /** Never the address. */
        @Override
        public String toString() {
            return "Pending[not shown]";
        }
    }

    /** An emailed link, as stored. */
    public record Link(long id, String purpose, Long pendingSignupId, Long accountId, Long giftId, byte[] addressHash, String newEmail,
                       String newEmailNormalized, Instant expiresAt, Instant usedAt, Instant invalidatedAt) {

        /** Neither used, invalidated nor expired. An opt-out link has no expiry and may be used again. */
        public boolean alive(Instant now) {
            return invalidatedAt == null && (purpose.equals("opt_out") || usedAt == null) && (expiresAt == null || now.isBefore(expiresAt));
        }

        /** Never the new address or the address hash. */
        @Override
        public String toString() {
            return "Link[not shown]";
        }
    }

    /** A link just made: its row and the token, which exists only in the message that carries it. */
    public record Issued(long id, String token) {

        /** Never the token. */
        @Override
        public String toString() {
            return "Issued[not shown]";
        }
    }

    /** A sign-up, resend or reset request waiting for the email worker (E2). The address is sealed. */
    record Request(long id, String kind, String locale, String keyId, byte[] addressSealed, String clientAddress, String requestId,
                   Instant createdAt) {

        @Override
        public String toString() {
            return "Request[not shown]";
        }
    }

    private final JdbcClient jdbc;
    private final byte[] linkKey;
    private final OutboxCipher cipher;

    public EmailRows(JdbcClient jdbc, Keys keys, OutboxCipher cipher) {
        this.jdbc = jdbc;
        this.linkKey = keys.derive(LINK_KEY_LABEL);
        this.cipher = cipher;
    }

    byte[] tokenHash(String token) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(linkKey, "HmacSHA256"));
            return mac.doFinal(token.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    // ------------------------------------------------------------------ requests (E2 of the email review)

    /**
     * Records a sign-up, resend or reset request: one row, whatever the address. The same
     * statement, the same sealing, for an address with an account, a pending sign-up or nothing.
     */
    void insertRequest(String kind, String address, String locale, Caller caller, Instant now) {
        jdbc.sql("""
                        insert into email_request (kind, locale, key_id, address_sealed, client_address, request_id, created_at)
                        values (:kind, :locale, :keyId, :address, :client, :requestId, :now)
                        """)
                .param("kind", kind).param("locale", locale).param("keyId", cipher.currentKeyId()).param("address", cipher.sealText(address))
                .param("client", caller == null ? null : caller.address()).param("requestId", caller == null ? null : caller.requestId())
                .param("now", Timestamp.from(now)).update();
    }

    /** Takes the oldest request waiting and removes it, in the caller's transaction. Empty when none waits. */
    Optional<Request> takeRequest() {
        Optional<Request> request = jdbc.sql("""
                        select * from email_request where attempts < :most order by id limit 1 for update skip locked
                        """)
                .param("most", REQUEST_ATTEMPTS)
                .query((rs, n) -> new Request(rs.getLong("id"), rs.getString("kind"), rs.getString("locale"), rs.getString("key_id"),
                        rs.getBytes("address_sealed"), rs.getString("client_address"), rs.getString("request_id"),
                        rs.getTimestamp("created_at").toInstant()))
                .optional();
        request.ifPresent(found -> jdbc.sql("delete from email_request where id = :id").param("id", found.id()).update());
        return request;
    }

    static final int REQUEST_ATTEMPTS = 5;

    /** Counts a failed attempt at handling a request, in a transaction of its own. */
    void requestFailed(long id) {
        jdbc.sql("update email_request set attempts = attempts + 1 where id = :id").param("id", id).update();
    }

    /** The address of a request. {@link OutboxCipher.KeyMissing} when its key is no longer configured. */
    String address(Request request) {
        return cipher.openText(request.keyId(), request.addressSealed());
    }

    /** Removes requests nobody handled within a day (email off since, or its key gone). */
    public int removeStaleRequests(Instant now, int atMost) {
        return jdbc.sql("delete from email_request where id in (select id from email_request where created_at < :before limit :atMost)")
                .param("before", Timestamp.from(now.minus(java.time.Duration.ofDays(1)))).param("atMost", atMost).update();
    }

    // ------------------------------------------------------------------ pending sign-ups

    private static Pending pending(ResultSet rs, int row) throws SQLException {
        return new Pending(rs.getLong("id"), rs.getString("email"), rs.getString("email_normalized"), rs.getString("locale"),
                rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("expires_at").toInstant());
    }

    /**
     * Records a pending sign-up. At most three per address: a fourth replaces the oldest, which
     * takes its links with it. One sign-up per address at a time does this, under an advisory lock.
     *
     * @return the new row and whether an older one was replaced
     */
    public record Recorded(long id, boolean replaced) {
    }

    Recorded insertPending(String email, String normalized, String locale, Instant now, Instant expiresAt) {
        jdbc.sql("select pg_advisory_xact_lock(hashtext('pending_signup|' || :address))").param("address", normalized).query((rs, n) -> 0).list();
        List<Long> existing = jdbc.sql("select id from pending_signup where email_normalized = :address and expires_at > :now order by created_at, id")
                .param("address", normalized).param("now", Timestamp.from(now)).query(Long.class).list();
        boolean replaced = false;
        for (int i = 0; i <= existing.size() - 3; i++) {
            jdbc.sql("delete from pending_signup where id = :id").param("id", existing.get(i)).update();
            replaced = true;
        }
        long id = jdbc.sql("""
                        insert into pending_signup (email, email_normalized, locale, created_at, expires_at)
                        values (:email, :normalized, :locale, :now, :expires)
                        returning id
                        """)
                .param("email", email).param("normalized", normalized).param("locale", locale)
                .param("now", Timestamp.from(now)).param("expires", Timestamp.from(expiresAt))
                .query(Long.class).single();
        return new Recorded(id, replaced);
    }

    Optional<Pending> pending(long id) {
        return jdbc.sql("select * from pending_signup where id = :id").param("id", id).query(EmailRows::pending).optional();
    }

    Optional<Pending> lockPending(long id) {
        return jdbc.sql("select * from pending_signup where id = :id for update").param("id", id).query(EmailRows::pending).optional();
    }

    Optional<Pending> newestPending(String normalized, Instant now) {
        return jdbc.sql("""
                        select * from pending_signup where email_normalized = :address and expires_at > :now
                         order by created_at desc, id desc limit 1 for update
                        """)
                .param("address", normalized).param("now", Timestamp.from(now)).query(EmailRows::pending).optional();
    }

    void extendPending(long id, Instant expiresAt) {
        jdbc.sql("update pending_signup set expires_at = :expires where id = :id").param("expires", Timestamp.from(expiresAt)).param("id", id).update();
    }

    /** Removes every pending sign-up of an address, and with them their links. */
    int deletePendingFor(String normalized) {
        return jdbc.sql("delete from pending_signup where email_normalized = :address").param("address", normalized).update();
    }

    /** Removes pending sign-ups past their expiry, a bounded number. Nothing of them outlives 24 hours (4.1). */
    public int removeExpiredPending(Instant now, int atMost) {
        return jdbc.sql("delete from pending_signup where id in (select id from pending_signup where expires_at <= :now limit :atMost)")
                .param("now", Timestamp.from(now)).param("atMost", atMost).update();
    }

    // ------------------------------------------------------------------ links

    private static Link link(ResultSet rs, int row) throws SQLException {
        return new Link(rs.getLong("id"), rs.getString("purpose"), (Long) rs.getObject("pending_signup_id"), (Long) rs.getObject("account_id"),
                (Long) rs.getObject("gift_id"), rs.getBytes("address_hash"), rs.getString("new_email"), rs.getString("new_email_normalized"),
                instant(rs, "expires_at"), instant(rs, "used_at"), instant(rs, "invalidated_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    Issued issue(String purpose, Long pendingSignupId, Long accountId, Long giftId, byte[] addressHash, String newEmail, Instant now,
                 Instant expiresAt) {
        String token = Keys.oneTimeCredential();
        long id = jdbc.sql("""
                        insert into email_link (token_hash, key_label, purpose, pending_signup_id, account_id, gift_id, address_hash,
                                                new_email, new_email_normalized, created_at, expires_at)
                        values (:hash, :label, :purpose, :pending, :account, :gift, :addressHash, :newEmail, :newNormalized, :now, :expires)
                        returning id
                        """)
                .param("hash", tokenHash(token)).param("label", LINK_KEY_LABEL).param("purpose", purpose).param("pending", pendingSignupId)
                .param("account", accountId).param("gift", giftId).param("addressHash", addressHash).param("newEmail", newEmail)
                .param("newNormalized", newEmail == null ? null : newEmail.toLowerCase(java.util.Locale.ROOT))
                .param("now", Timestamp.from(now)).param("expires", expiresAt == null ? null : Timestamp.from(expiresAt))
                .query(Long.class).single();
        return new Issued(id, token);
    }

    /** The link a token names, whatever its state. Empty for any text that names none. */
    Optional<Link> find(String token) {
        return jdbc.sql("select * from email_link where token_hash = :hash").param("hash", tokenHash(token)).query(EmailRows::link).optional();
    }

    /** Uses a link once: of two simultaneous uses exactly one changes the row. */
    boolean use(long id, Instant now) {
        return jdbc.sql("""
                        update email_link set used_at = :now
                         where id = :id and used_at is null and invalidated_at is null and (expires_at is null or expires_at > :now)
                        """)
                .param("now", Timestamp.from(now)).param("id", id).update() == 1;
    }

    /** Ends the live links of an account of the purposes named. */
    int invalidateAccountLinks(long accountId, List<String> purposes, Instant now) {
        return jdbc.sql("""
                        update email_link set invalidated_at = :now
                         where account_id = :account and purpose in (:purposes) and used_at is null and invalidated_at is null
                        """)
                .param("now", Timestamp.from(now)).param("account", accountId).param("purposes", purposes).update();
    }

    /** Ends the live links of a pending sign-up: a newer one replaces them. */
    int invalidatePendingLinks(long pendingId, Instant now) {
        return jdbc.sql("update email_link set invalidated_at = :now where pending_signup_id = :pending and used_at is null and invalidated_at is null")
                .param("now", Timestamp.from(now)).param("pending", pendingId).update();
    }

    /** Ends the opt-out links of a gift whose private details were erased. */
    int retireOptOut(long giftId, Instant now) {
        return jdbc.sql("update email_link set invalidated_at = :now where gift_id = :gift and purpose = 'opt_out' and invalidated_at is null")
                .param("now", Timestamp.from(now)).param("gift", giftId).update();
    }

    /** Removes links that expired more than 30 days ago. Opt-out links are kept while their gift may be emailed about. */
    public int removeOldLinks(Instant now, int atMost) {
        return jdbc.sql("""
                        delete from email_link where id in (
                            select id from email_link where purpose <> 'opt_out' and expires_at < :before limit :atMost)
                        """)
                .param("before", Timestamp.from(now.minus(java.time.Duration.ofDays(30)))).param("atMost", atMost).update();
    }

    // ------------------------------------------------------------------ suppression

    void suppress(byte[] addressHash, Instant now) {
        jdbc.sql("insert into email_suppression (address_hash, since) values (:hash, :now) on conflict do nothing")
                .param("hash", addressHash).param("now", Timestamp.from(now)).update();
    }

    boolean suppressed(byte[] addressHash) {
        return jdbc.sql("select count(*) from email_suppression where address_hash = :hash").param("hash", addressHash).query(Integer.class).single() > 0;
    }

    // ------------------------------------------------------------------ the account

    /** Creates a donor account whose address was proved, unless the address is taken. */
    Optional<Long> insertVerifiedDonor(String publicId, String email, String normalized, String displayName, String locale, Instant now) {
        return jdbc.sql("""
                        insert into account (public_id, email, email_normalized, display_name, locale, role, activated, email_verified, created_at)
                        values (:publicId, :email, :normalized, :displayName, :locale, 'donor', true, true, :now)
                        on conflict (email_normalized) do nothing
                        returning id
                        """)
                .param("publicId", publicId).param("email", email).param("normalized", normalized).param("displayName", displayName)
                .param("locale", locale).param("now", Timestamp.from(now)).query(Long.class).optional();
    }

    void replaceEmail(long accountId, String email) {
        jdbc.sql("update account set email = :email, email_normalized = :normalized, email_verified = true where id = :id")
                .param("email", email).param("normalized", email.toLowerCase(java.util.Locale.ROOT)).param("id", accountId).update();
    }

    void markVerified(long accountId) {
        jdbc.sql("update account set email_verified = true where id = :id and not email_verified").param("id", accountId).update();
    }

    boolean giftEmails(long accountId) {
        return jdbc.sql("select gift_emails from account where id = :id").param("id", accountId).query(Boolean.class).optional().orElse(false);
    }

    void setGiftEmails(long accountId, boolean on) {
        jdbc.sql("update account set gift_emails = :on where id = :id").param("on", on).param("id", accountId).update();
    }

    /** New-case emails, an opt-in (contract/case-administration.md 12.1). */
    boolean newCaseEmails(long accountId) {
        return jdbc.sql("select new_case_emails from account where id = :id").param("id", accountId).query(Boolean.class).optional().orElse(false);
    }

    void setNewCaseEmails(long accountId, boolean on) {
        jdbc.sql("update account set new_case_emails = :on where id = :id").param("on", on).param("id", accountId).update();
    }

    /** The account's locale follows the language of its last signed-in use (2.5). Only a change is written. */
    boolean setLocale(long accountId, String locale) {
        return jdbc.sql("update account set locale = :locale where id = :id and deleted_at is null and locale is distinct from :locale")
                .param("locale", locale).param("id", accountId).update() == 1;
    }
}
