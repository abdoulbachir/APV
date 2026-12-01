package org.apvgakasinay.identity.internal.email;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sends what the outbox holds (contract/email.md 2.2, 2.3). Each row is taken with
 * {@code select … for update skip locked} in a transaction of its own, so two workers never send
 * the same row and a slow send blocks nobody else.
 *
 * <ul>
 *   <li>Accepted: marked sent; recipient and message erased.</li>
 *   <li>A temporary failure: tried again after 1, 2, 4, 8, 16, 32 and 60 minutes, then every hour.</li>
 *   <li>A permanent refusal: abandoned at once.</li>
 *   <li>Its link dead (used, invalidated, expired, removed), 72 hours old, or its key no longer
 *       configured: abandoned, never sent.</li>
 * </ul>
 *
 * <p>At most {@code apv.email.max-per-hour} messages are handed to the mail server per hour; the
 * rest wait. A log line names a row's identifier, its kind and the outcome class, never an
 * address, a link or a body; each change between sending and failing writes one line, with counts.
 */
public class OutboxWorker {

    private static final Logger LOG = LoggerFactory.getLogger(OutboxWorker.class);
    static final Duration TOO_OLD = Duration.ofHours(72);
    static final int BATCH = 50;
    private static final long[] BACKOFF_MINUTES = {1, 2, 4, 8, 16, 32, 60};

    private record Row(long id, String kind, String keyId, byte[] recipient, byte[] message, String messageId, Instant createdAt,
                       int attempts, Long linkId, boolean linkRequired) {
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final OutboxCipher cipher;
    private final SmtpTransport transport;
    private final EmailSettings settings;
    private final Supplier<Instant> clock;
    private final AtomicBoolean failing = new AtomicBoolean(false);

    public OutboxWorker(JdbcClient jdbc, PlatformTransactionManager transactions, OutboxCipher cipher, SmtpTransport transport,
                        EmailSettings settings, Supplier<Instant> clock) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactions);
        this.cipher = cipher;
        this.transport = transport;
        this.settings = settings;
        this.clock = clock;
    }

    /** Sends every row that is due, within the hourly pace. Returns how many rows were handled (sent or not). */
    public int sendDue() {
        if (!settings.enabled()) {
            return 0;
        }
        int handled = 0;
        int sent = 0;
        int failed = 0;
        for (int i = 0; i < BATCH; i++) {
            Instant now = clock.get();
            int sentLastHour = jdbc.sql("select count(*) from email_outbox where sent_at >= :since")
                    .param("since", Timestamp.from(now.minus(Duration.ofHours(1)))).query(Integer.class).single();
            if (sentLastHour >= settings.maxPerHour()) {
                // The site-wide pace (2.3): the rest wait, they are not dropped.
                break;
            }
            Optional<SmtpTransport.Result> outcome = transaction.execute(status -> one(now));
            if (outcome == null || outcome.isEmpty()) {
                break;
            }
            handled++;
            if (outcome.get() == SmtpTransport.Result.SENT) {
                sent++;
            } else if (!outcome.get().permanent()) {
                failed++;
            }
        }
        boolean nowFailing = failed > 0 && sent == 0;
        if (handled > 0 && failing.getAndSet(nowFailing) != nowFailing) {
            LOG.warn(nowFailing ? "Email: failing; {} handled, {} sent, {} failed temporarily" : "Email: sending again; {} handled, {} sent, {} failed temporarily",
                    handled, sent, failed);
        }
        return handled;
    }

    /** Takes one due row under its lock and deals with it. Empty when there is none. */
    private Optional<SmtpTransport.Result> one(Instant now) {
        Row row = jdbc.sql("""
                        select id, kind, key_id, recipient_sealed, message_sealed, message_id, created_at, attempts, link_id, link_required
                          from email_outbox
                         where sent_at is null and abandoned_at is null and not_before <= :now
                         order by not_before, id
                         limit 1
                           for update skip locked
                        """)
                .param("now", Timestamp.from(now))
                .query((rs, n) -> new Row(rs.getLong("id"), rs.getString("kind"), rs.getString("key_id"), rs.getBytes("recipient_sealed"),
                        rs.getBytes("message_sealed"), rs.getString("message_id"), rs.getTimestamp("created_at").toInstant(), rs.getInt("attempts"),
                        (Long) rs.getObject("link_id"), rs.getBoolean("link_required")))
                .optional().orElse(null);
        if (row == null) {
            return Optional.empty();
        }
        if (row.createdAt().isBefore(now.minus(TOO_OLD))) {
            abandon(row, "too_old", now);
            return Optional.of(SmtpTransport.Result.PERMANENT);
        }
        if (row.linkRequired() && !linkAlive(row.linkId(), now)) {
            // A dead link is never sent.
            abandon(row, "link_dead", now);
            return Optional.of(SmtpTransport.Result.PERMANENT);
        }
        String recipient;
        OutboxCipher.Rendered rendered;
        try {
            recipient = cipher.openText(row.keyId(), row.recipient());
            rendered = cipher.openMessage(row.keyId(), row.message());
        } catch (OutboxCipher.KeyMissing missing) {
            // The key this row was sealed with is no longer configured (rotation, 2.2): never sent any other way.
            abandon(row, "key_missing", now);
            LOG.warn("Email: outbox row {} ({}) abandoned, its key is not configured", row.id(), row.kind());
            return Optional.of(SmtpTransport.Result.PERMANENT);
        }
        SmtpTransport.Result result;
        try {
            MimeMessage message = transport.build(recipient, row.messageId(), rendered, now);
            result = transport.send(message);
        } catch (MessagingException failure) {
            result = SmtpTransport.Result.PERMANENT;
        }
        if (result == SmtpTransport.Result.SENT) {
            jdbc.sql("""
                            update email_outbox set sent_at = :now, attempts = attempts + 1, last_attempt_at = :now,
                                                    recipient_sealed = null, message_sealed = null
                             where id = :id
                            """)
                    .param("now", Timestamp.from(now)).param("id", row.id()).update();
            LOG.info("Email: outbox row {} ({}) sent", row.id(), row.kind());
        } else if (result.permanent()) {
            jdbc.sql("update email_outbox set last_failure = 'permanent', attempts = attempts + 1, last_attempt_at = :now where id = :id")
                    .param("now", Timestamp.from(now)).param("id", row.id()).update();
            abandon(row, "permanent_failure", now);
            LOG.info("Email: outbox row {} ({}) refused permanently, abandoned", row.id(), row.kind());
        } else {
            long wait = BACKOFF_MINUTES[Math.min(row.attempts(), BACKOFF_MINUTES.length - 1)];
            jdbc.sql("""
                            update email_outbox set attempts = attempts + 1, last_attempt_at = :now, last_failure = :failure, not_before = :next
                             where id = :id
                            """)
                    .param("now", Timestamp.from(now)).param("failure", result.stored())
                    .param("next", Timestamp.from(now.plus(Duration.ofMinutes(wait)))).param("id", row.id()).update();
            LOG.info("Email: outbox row {} ({}) failed: {}; next try in {} minutes", row.id(), row.kind(), result.stored(), wait);
        }
        return Optional.of(result);
    }

    private boolean linkAlive(Long linkId, Instant now) {
        if (linkId == null) {
            return false;
        }
        return jdbc.sql("""
                        select count(*) from email_link
                         where id = :id and used_at is null and invalidated_at is null and (expires_at is null or expires_at > :now)
                        """)
                .param("id", linkId).param("now", Timestamp.from(now)).query(Integer.class).single() == 1;
    }

    private void abandon(Row row, String reason, Instant now) {
        jdbc.sql("""
                        update email_outbox set abandoned_at = :now, abandon_reason = :reason, recipient_sealed = null, message_sealed = null
                         where id = :id and sent_at is null and abandoned_at is null
                        """)
                .param("now", Timestamp.from(now)).param("reason", reason).param("id", row.id()).update();
    }

    /** Removes rows sent or abandoned more than 30 days ago (2.2), a bounded number per call. */
    public int removeOld(int atMost) {
        Instant before = clock.get().minus(Duration.ofDays(30));
        return jdbc.sql("""
                        delete from email_outbox where id in (
                            select id from email_outbox where coalesce(sent_at, abandoned_at) < :before limit :atMost)
                        """)
                .param("before", Timestamp.from(before)).param("atMost", atMost).update();
    }

    /** The kinds of message no worker run may drop on the floor. */
    static List<String> noticeKinds() {
        return List.of("account_deleted");
    }
}
