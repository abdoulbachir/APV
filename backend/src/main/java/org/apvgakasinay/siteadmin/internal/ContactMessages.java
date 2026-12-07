package org.apvgakasinay.siteadmin.internal;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apvgakasinay.identity.AccountDirectory;
import org.apvgakasinay.identity.ContactMail;
import org.apvgakasinay.identity.StaffAccess;
import org.apvgakasinay.shared.ApiCaller;
import org.apvgakasinay.shared.ApiException;
import org.apvgakasinay.shared.Timestamps;
import org.apvgakasinay.siteadmin.internal.SiteAdminViews.ContactMessage;
import org.apvgakasinay.siteadmin.internal.SiteAdminViews.ContactMessagePage;
import org.apvgakasinay.siteadmin.internal.SiteAdminViews.Counts;
import org.apvgakasinay.siteadmin.internal.SiteAdminViews.Who;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Contact messages (contract/site-administration.md 4, 5): stored by the form under the site
 * bound, with the organisers' copy queued in the same transaction; read, marked answered or open
 * again, and deleted by the super administrator ({@code contact_messages.read}, D14); deleted by
 * the daily task after the configured number of days. A message is its own record, never an
 * audit event: no audit record holds its text, its sender's name or address.
 */
@Service
@Transactional
public class ContactMessages {

    static final String PERMISSION = "contact_messages.read";
    static final int PAGE = 50;

    /** One message as the form sent it, checked at step 7. */
    public record Sent(String name, String email, String topic, String giftReference, String message, String locale) {

        @Override
        public String toString() {
            return "Sent[not shown]";
        }
    }

    private record Row(long id, String publicId, Instant receivedAt, String name, String email, String topic, String giftReference, String message,
                       String locale, Long accountId, Instant answeredAt, Long answeredBy) {
    }

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String ALPHANUMERIC = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    /** Where the last message shown sits: its arrival in epoch seconds and microseconds, and its row. */
    private static final Pattern CURSOR = Pattern.compile("^([0-9]{1,12})\\.([0-9]{6}):([1-9][0-9]{0,17})$");
    /** The site bound's lock: one storing transaction at a time counts the last hour's messages (4.3). */
    private static final long SITE_BOUND_LOCK = 0x6170_7663_6f6e_7461L;

    private final JdbcClient jdbc;
    private final SiteAdminClock clock;
    private final ContactSettings settings;
    private final ContactMail mail;
    private final AccountDirectory directory;
    private final StaffAccess staff;
    private final SiteAdminAudit audit;

    ContactMessages(JdbcClient jdbc, SiteAdminClock clock, ContactSettings settings, ContactMail mail, AccountDirectory directory,
                    StaffAccess staff, SiteAdminAudit audit) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.settings = settings;
        this.mail = mail;
        this.directory = directory;
        this.staff = staff;
        this.audit = audit;
    }

    // ------------------------------------------------------------------ the form (4)

    /**
     * Stores one message, under the site bound: under one site-wide lock, the messages stored in
     * the last 60 minutes are counted in this transaction; at the bound nothing is stored and the
     * seconds until the oldest of them is 60 minutes old are returned. Otherwise the message is
     * stored with the account that is fully signed in, if any, and the organisers' copy is
     * queued with it, when this server sends email.
     */
    public OptionalLong store(Sent sent, ApiCaller caller) {
        jdbc.sql("select pg_advisory_xact_lock(:lock)").param("lock", SITE_BOUND_LOCK).query((rs, row) -> 0).list();
        Instant now = clock.now();
        Instant since = now.minus(Duration.ofHours(1));
        List<Instant> recent = jdbc.sql("select received_at from contact_message where received_at > :since order by received_at limit :bound")
                .param("since", Timestamp.from(since)).param("bound", settings.sitePerHour())
                .query((rs, row) -> rs.getTimestamp("received_at").toInstant()).list();
        if (recent.size() >= settings.sitePerHour()) {
            long wait = Duration.between(now, recent.get(0).plus(Duration.ofHours(1))).toSeconds();
            return OptionalLong.of(Math.max(1, wait));
        }
        Long account = caller.signedIn() ? caller.accountId() : null;
        String accountName = null;
        if (account != null) {
            AccountDirectory.View view = directory.view(account);
            accountName = view.deleted() ? null : view.displayName();
        }
        jdbc.sql("""
                        insert into contact_message (public_id, received_at, name, email, topic, gift_reference, message, locale, account_id)
                        values (:publicId, :now, :name, :email, :topic, :giftReference, :message, :locale, :account)
                        """)
                .param("publicId", "cmsg_" + random(22)).param("now", Timestamp.from(now)).param("name", sent.name()).param("email", sent.email())
                .param("topic", sent.topic()).param("giftReference", sent.giftReference()).param("message", sent.message())
                .param("locale", sent.locale()).param("account", account).update();
        mail.organisersCopy(new ContactMail.Copy(sent.name(), sent.email(), sent.topic(), sent.giftReference(), sent.message(), sent.locale(),
                accountName));
        return OptionalLong.empty();
    }

    // ------------------------------------------------------------------ the screen (5)

    /** 5.1: newest first, 50 at a time; {@code state} open, answered or all. Not audited. */
    public ContactMessagePage list(ApiCaller caller, String state, String before) {
        staff.require(caller, PERMISSION);
        Instant afterAt = null;
        Long afterId = null;
        if (before != null) {
            Matcher position = position(before);
            afterAt = Instant.ofEpochSecond(Long.parseLong(position.group(1)), Long.parseLong(position.group(2)) * 1_000);
            afterId = Long.parseLong(position.group(3));
        }
        String where = switch (state) {
            case "answered" -> "answered_at is not null";
            case "all" -> "true";
            default -> "answered_at is null";
        };
        List<Row> rows = jdbc.sql("select * from contact_message where " + where
                        + " and (cast(:afterAt as timestamptz) is null or (received_at, id) < (cast(:afterAt as timestamptz), :afterId))"
                        + " order by received_at desc, id desc limit :limit")
                .param("afterAt", afterAt == null ? null : Timestamp.from(afterAt)).param("afterId", afterId == null ? 0L : afterId)
                .param("limit", PAGE + 1).query((rs, row) -> row(rs)).list();
        List<Row> shown = rows.size() > PAGE ? rows.subList(0, PAGE) : rows;
        String next = rows.size() > PAGE ? cursor(shown.get(shown.size() - 1)) : null;
        Counts counts = jdbc.sql("""
                        select count(*) filter (where answered_at is null) as open, count(*) filter (where answered_at is not null) as answered
                          from contact_message
                        """)
                .query((rs, row) -> new Counts(rs.getLong("open"), rs.getLong("answered"))).single();
        return new ContactMessagePage(views(shown), next, counts);
    }

    /** 5.2: marked answered, or open again; the value it already has is 409. */
    public ContactMessage answered(ApiCaller caller, String publicId, boolean answered) {
        StaffAccess.Actor actor = staff.require(caller, PERMISSION);
        Row row = locked(publicId);
        if ((row.answeredAt() != null) == answered) {
            throw ApiException.of(HttpStatus.CONFLICT, "contact_message_state_conflict", "The message is already marked so");
        }
        jdbc.sql("update contact_message set answered_at = :at, answered_by_account_id = :by where id = :id")
                .param("at", answered ? Timestamp.from(clock.now()) : null).param("by", answered ? actor.id() : null).param("id", row.id()).update();
        audit.changed(answered ? "contact_message.answered" : "contact_message.reopened", caller, actor.id(),
                SiteAdminAudit.details("message", publicId));
        return views(List.of(locked(publicId))).get(0);
    }

    /** 5.3: deleted at once; audited without the message, its identifier, topic and arrival only. */
    public void delete(ApiCaller caller, String publicId) {
        StaffAccess.Actor actor = staff.require(caller, PERMISSION);
        Row row = locked(publicId);
        jdbc.sql("delete from contact_message where id = :id").param("id", row.id()).update();
        audit.changed("contact_message.deleted", caller, actor.id(), SiteAdminAudit.details("message", publicId, "topic", row.topic(),
                "received_at", Timestamps.format(row.receivedAt())));
    }

    /**
     * 5.4: deletes every message received more than the configured number of days before; a run
     * that deletes any writes one audit record with the count, actor {@code system}, the task named.
     */
    public int expire() {
        int deleted = jdbc.sql("delete from contact_message where received_at < :before")
                .param("before", Timestamp.from(clock.now().minus(settings.retention()))).update();
        if (deleted > 0) {
            audit.byTheTask("contact_message.expired", SiteAdminAudit.details("count", String.valueOf(deleted)));
        }
        return deleted;
    }

    // ------------------------------------------------------------------ rows and views

    /** A message's row, taken for the change (8.1); 404 when there is none. */
    private Row locked(String publicId) {
        return jdbc.sql("select * from contact_message where public_id = :id for update").param("id", publicId).query((rs, row) -> row(rs))
                .optional().orElseThrow(() -> ApiException.of(HttpStatus.NOT_FOUND, "contact_message_not_found", "Message not found"));
    }

    private static Row row(ResultSet rs) throws SQLException {
        Timestamp answeredAt = rs.getTimestamp("answered_at");
        return new Row(rs.getLong("id"), rs.getString("public_id"), rs.getTimestamp("received_at").toInstant(), rs.getString("name"),
                rs.getString("email"), rs.getString("topic"), rs.getString("gift_reference"), rs.getString("message"), rs.getString("locale"),
                (Long) rs.getObject("account_id"), answeredAt == null ? null : answeredAt.toInstant(), (Long) rs.getObject("answered_by_account_id"));
    }

    private List<ContactMessage> views(List<Row> rows) {
        Set<Long> ids = new HashSet<>();
        for (Row row : rows) {
            if (row.accountId() != null) {
                ids.add(row.accountId());
            }
            if (row.answeredBy() != null) {
                ids.add(row.answeredBy());
            }
        }
        Map<Long, AccountDirectory.View> accounts = directory.views(ids);
        List<ContactMessage> views = new ArrayList<>();
        for (Row row : rows) {
            AccountDirectory.View by = row.answeredBy() == null ? null : accounts.get(row.answeredBy());
            views.add(new ContactMessage(row.publicId(), Timestamps.format(row.receivedAt()), row.name(), row.email(), row.topic(),
                    row.giftReference(), row.message(), row.locale(), row.accountId() == null ? null : Who.of(accounts.get(row.accountId())),
                    row.answeredAt() == null ? null : Timestamps.format(row.answeredAt()), by == null || by.deleted() ? null : by.displayName(),
                    Timestamps.format(row.receivedAt().plus(settings.retention()))));
        }
        return views;
    }

    /**
     * "Older" (5.1): an opaque value, since the identifiers are random: where the last message shown
     * sits, its arrival at the precision it is stored with (microseconds), so a message received
     * later in the same second is still found older than it (the M8 review's F5).
     */
    private static String cursor(Row last) {
        Instant at = last.receivedAt();
        String position = at.getEpochSecond() + "." + String.format(java.util.Locale.ROOT, "%06d", at.getNano() / 1_000) + ":" + last.id();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(position.getBytes(StandardCharsets.UTF_8));
    }

    /** Step 7: a cursor this list could have given, or 400 on {@code before}. */
    public static void checkCursor(String cursor) {
        position(cursor);
    }

    /** The position a cursor names, or 400 on {@code before}. */
    private static Matcher position(String cursor) {
        String text;
        try {
            text = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException notBase64) {
            throw invalidCursor();
        }
        Matcher position = CURSOR.matcher(text);
        if (!position.matches()) {
            throw invalidCursor();
        }
        return position;
    }

    private static ApiException invalidCursor() {
        return ApiException.invalid("before", "invalid_value", "before is not the next of an earlier page");
    }

    private static String random(int length) {
        StringBuilder out = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            out.append(ALPHANUMERIC.charAt(RANDOM.nextInt(ALPHANUMERIC.length())));
        }
        return out.toString();
    }
}
