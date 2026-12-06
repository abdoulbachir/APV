package org.apvgakasinay.identity.internal.email;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.apvgakasinay.audit.AuditService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sends what the outbox holds (contract/email.md 2.2, 2.3).
 *
 * <p>A send is three steps, so that no transaction and no database connection is held while the
 * mail server is talked to (E3 of the email review):
 *
 * <ol>
 *   <li>In a short transaction, the next due row is taken with {@code for update skip locked},
 *       checked (its link alive, younger than 72 hours, its key configured), opened, and
 *       <em>claimed</em>: marked as being sent until a lease runs out. The transaction commits.</li>
 *   <li>The message goes to the mail server, outside any transaction.</li>
 *   <li>In another short transaction, the outcome is written and the claim cleared.</li>
 * </ol>
 *
 * <ul>
 *   <li>Accepted: marked sent; recipient and message erased.</li>
 *   <li>A temporary failure: tried again after 1, 2, 4, 8, 16, 32 and 60 minutes, then every hour.</li>
 *   <li>A permanent refusal: abandoned at once, and for a gift email an audit record (10).</li>
 *   <li>Its link dead (used, invalidated, expired, removed), 72 hours old, or its key no longer
 *       configured: abandoned, never sent.</li>
 * </ul>
 *
 * <p>At most {@code apv.email.max-per-hour} messages are handed to the mail server per hour; the
 * rest wait. Each free place goes to the oldest row of the highest class waiting (2.3, 0.8.2):
 * account security, then gift emails, then sign-up emails. Sign-up emails handed over in the last
 * hour have a share of their own, {@link EmailSettings#signupShare()} (0.8.4): over it, sign-up rows
 * wait even when the hour has room, which is kept for the other two classes. One run takes at most {@link #BATCH}
 * rows and stops taking more once {@code apv.email.worker-run-budget} has passed, so a mail server
 * that hangs costs one run that much and one attempt's timeouts.
 *
 * <p>A log line names a row's identifier, its kind and the outcome class, never an address, a
 * link or a body; each change between sending and failing writes one line, with counts.
 */
public class OutboxWorker {

    private static final Logger LOG = LoggerFactory.getLogger(OutboxWorker.class);
    /** The worker's name in the audit records it writes (site-administration.md 3.1). */
    static final String TASK = "email-outbox";

    static final Duration TOO_OLD = Duration.ofHours(72);
    /** A class 4 row waits up to 14 days, so a large announcement is delivered over several days (CA 12.9, 4). */
    static final Duration ANNOUNCEMENT_TOO_OLD = Duration.ofDays(14);
    static final java.util.Set<String> ANNOUNCEMENTS = java.util.Set.of("case_new", "case_collection_ended", "case_help_delivered");
    static final int BATCH = 50;
    private static final long[] BACKOFF_MINUTES = {1, 2, 4, 8, 16, 32, 60};

    private record Row(long id, String kind, String keyId, byte[] recipient, byte[] message, String messageId, Instant createdAt,
                       int attempts, Long linkId, boolean linkRequired, Long accountId, Long giftId, int priority, Long caseId,
                       Long pictureMediaId, byte[] recipientHash) {

        /** A case email to a subscriber or a donor: "once per case and person" and the checks at hand-over (CA 12.9). */
        boolean announcement() {
            return caseId != null && ANNOUNCEMENTS.contains(kind);
        }

        @Override
        public String toString() {
            return "Row[not shown]";
        }
    }

    /** A row claimed for its send, opened. Lives only in memory, for the send. */
    private record Claimed(Row row, String recipient, OutboxCipher.Rendered rendered) {

        @Override
        public String toString() {
            return "Claimed[not shown]";
        }
    }

    /** What the first step found: a row to send, a row dealt with without sending, or none due. */
    private record Taken(Claimed claimed, boolean handled) {
        static final Taken NONE = new Taken(null, false);
        static final Taken DEALT_WITH = new Taken(null, true);

        @Override
        public String toString() {
            return "Taken[not shown]";
        }
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final OutboxCipher cipher;
    private final SmtpTransport transport;
    private final EmailSettings settings;
    private final Supplier<Instant> clock;
    private final AuditService audit;
    private volatile org.apvgakasinay.identity.CaseMailChecks caseChecks;
    private final org.apvgakasinay.identity.GiftNames giftNames;
    private final Runnable beforeEachRun;
    private final AtomicBoolean failing = new AtomicBoolean(false);
    private volatile boolean stopping;

    public OutboxWorker(JdbcClient jdbc, PlatformTransactionManager transactions, OutboxCipher cipher, SmtpTransport transport,
                        EmailSettings settings, Supplier<Instant> clock) {
        this(jdbc, transactions, cipher, transport, settings, clock, null, null, null);
    }

    /**
     * @param audit         where an abandoned gift email is recorded; null records nothing (tests of the sending alone)
     * @param giftNames     the gift's public identifier for that record (R3 of the re-check); needed when audit is given
     * @param beforeEachRun what the email worker does before it sends: handling the requests waiting (E2); may be null
     */
    public OutboxWorker(JdbcClient jdbc, PlatformTransactionManager transactions, OutboxCipher cipher, SmtpTransport transport,
                        EmailSettings settings, Supplier<Instant> clock, AuditService audit, org.apvgakasinay.identity.GiftNames giftNames,
                        Runnable beforeEachRun) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactions);
        this.cipher = cipher;
        this.transport = transport;
        this.settings = settings;
        this.clock = clock;
        this.audit = audit;
        this.giftNames = giftNames;
        this.beforeEachRun = beforeEachRun;
    }

    /**
     * Asks a run in progress to stop before its next request or row (the application is shutting
     * down); a row already claimed is sent and recorded, or, if the database is gone first, tried
     * again once its claim lapses. Until {@link #resume()}, a run does nothing.
     */
    public void stop() {
        stopping = true;
    }

    /** The checks of case emails at hand-over, given by case administration (CA 12.9); none in a test of the sending alone. */
    public void useCaseChecks(org.apvgakasinay.identity.CaseMailChecks checks) {
        this.caseChecks = checks;
    }

    /** Lets runs work again after {@link #stop()}. */
    public void resume() {
        stopping = false;
    }

    /** True from {@link #stop()} to {@link #resume()}. */
    public boolean stopping() {
        return stopping;
    }

    /** Handles the requests waiting, then sends every row that is due, within the hourly pace and the run's budget. Returns how many rows were handled. */
    public int sendDue() {
        if (!settings.enabled() || stopping) {
            return 0;
        }
        if (beforeEachRun != null) {
            beforeEachRun.run();
        }
        long deadline = System.nanoTime() + settings.runBudget().toNanos();
        int handled = 0;
        int sent = 0;
        int failed = 0;
        for (int i = 0; i < BATCH && System.nanoTime() - deadline < 0 && !stopping && !Thread.currentThread().isInterrupted(); i++) {
            Instant now = clock.get();
            int lowest = lowestClassAllowed(now);
            if (lowest == 0) {
                // The hour or the day is full: the rest wait, they are not dropped.
                break;
            }
            Taken taken = transaction.execute(status -> take(now, lowest));
            if (taken == null || (taken.claimed() == null && !taken.handled())) {
                break;
            }
            handled++;
            if (taken.claimed() == null) {
                continue;
            }
            // Outside any transaction: the mail server may take as long as its timeouts allow.
            SmtpTransport.Result result = deliver(taken.claimed(), now);
            Instant after = clock.get();
            transaction.executeWithoutResult(status -> record(taken.claimed().row(), result, after));
            if (result == SmtpTransport.Result.SENT) {
                sent++;
            } else if (!result.permanent()) {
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

    /**
     * The pace (email.md 2.3; contract/case-administration.md 12.7), counted over the last hour and
     * the last 24 hours, sends in progress included (another worker's too): every class together
     * within {@code apv.email.max-per-hour} and {@code apv.email.max-per-day}; classes 3 (sign-up)
     * and 4 (announcements) together within half of each, rounded down, never below one; class 4
     * alone within half of that. Returns the lowest priority that may be taken now, or 0 for none.
     * Account security and gift emails are never held back by classes 3 and 4.
     */
    private int lowestClassAllowed(Instant now) {
        int[] hour = used(now, now.minus(Duration.ofHours(1)));
        int[] day = used(now, now.minus(Duration.ofDays(1)));
        if (hour[0] >= settings.maxPerHour() || day[0] >= settings.maxPerDay()) {
            return 0;
        }
        boolean shared = hour[1] < EmailSettings.sharedHalf(settings.maxPerHour()) && day[1] < EmailSettings.sharedHalf(settings.maxPerDay());
        if (!shared) {
            return EmailOutbox.SIGNUP_CLASS - 1;
        }
        boolean announcements = hour[2] < EmailSettings.announcementQuarter(settings.maxPerHour())
                && day[2] < EmailSettings.announcementQuarter(settings.maxPerDay());
        return announcements ? EmailOutbox.NEW_CASE_PRIORITY : EmailOutbox.SIGNUP_CLASS;
    }

    /** Handed over since {@code since}, or claimed now: every class, classes 3 and 4, class 4. */
    private int[] used(Instant now, Instant since) {
        return jdbc.sql("""
                        select count(*), count(*) filter (where priority >= :signup), count(*) filter (where priority >= :donor)
                          from email_outbox
                         where sent_at >= :since or sending_until > :now
                        """)
                .param("signup", EmailOutbox.SIGNUP_CLASS).param("donor", EmailOutbox.DONOR_PRIORITY)
                .param("since", Timestamp.from(since)).param("now", Timestamp.from(now))
                .query((rs, n) -> new int[] {rs.getInt(1), rs.getInt(2), rs.getInt(3)}).single();
    }

    /** Step 1: takes the next due row of class {@code lowest} or higher under its lock, deals with it if it must not be sent, or claims it. */
    private Taken take(Instant now, int lowest) {
        Row row = jdbc.sql("""
                        select id, kind, key_id, recipient_sealed, message_sealed, message_id, created_at, attempts, link_id, link_required,
                               account_id, gift_id, priority, case_id, picture_media_id, recipient_hash
                          from email_outbox
                         where sent_at is null and abandoned_at is null and not_before <= :now
                           and (sending_until is null or sending_until <= :now) and priority <= :lowest
                         order by priority, created_at, id
                         limit 1
                           for update skip locked
                        """)
                .param("now", Timestamp.from(now)).param("lowest", lowest)
                .query((rs, n) -> new Row(rs.getLong("id"), rs.getString("kind"), rs.getString("key_id"), rs.getBytes("recipient_sealed"),
                        rs.getBytes("message_sealed"), rs.getString("message_id"), rs.getTimestamp("created_at").toInstant(), rs.getInt("attempts"),
                        (Long) rs.getObject("link_id"), rs.getBoolean("link_required"), (Long) rs.getObject("account_id"),
                        (Long) rs.getObject("gift_id"), rs.getInt("priority"), (Long) rs.getObject("case_id"),
                        (Long) rs.getObject("picture_media_id"), rs.getBytes("recipient_hash")))
                .optional().orElse(null);
        if (row == null) {
            return Taken.NONE;
        }
        Duration age = row.priority() >= EmailOutbox.DONOR_PRIORITY ? ANNOUNCEMENT_TOO_OLD : TOO_OLD;
        if (row.createdAt().isBefore(now.minus(age))) {
            abandon(row, "too_old", now);
            return Taken.DEALT_WITH;
        }
        if (row.announcement() && caseChecks != null) {
            // At hand-over (CA 12.9, 3): a withdrawn case, a picture no longer covered, a collection open again, a person already sent one.
            String refusal = caseChecks.refusal(row.caseId(), row.kind(), row.pictureMediaId(), row.accountId(), row.recipientHash());
            if (refusal != null) {
                abandon(row, refusal, now);
                return Taken.DEALT_WITH;
            }
        }
        if (row.linkRequired() && !linkAlive(row.linkId(), now)) {
            // A dead link is never sent.
            abandon(row, "link_dead", now);
            return Taken.DEALT_WITH;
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
            return Taken.DEALT_WITH;
        }
        jdbc.sql("update email_outbox set sending_until = :until where id = :id")
                .param("until", Timestamp.from(now.plus(settings.sendingLease()))).param("id", row.id()).update();
        return new Taken(new Claimed(row, recipient, rendered), true);
    }

    /** Step 2: the SMTP conversation. No transaction is open and no connection is held. */
    private SmtpTransport.Result deliver(Claimed claimed, Instant now) {
        try {
            MimeMessage message = transport.build(claimed.recipient(), claimed.row().messageId(), claimed.rendered(), now);
            return transport.send(message);
        } catch (MessagingException failure) {
            return SmtpTransport.Result.PERMANENT;
        } catch (RuntimeException failure) {
            // Never the exception's text: it may quote an address. The row is tried again on the usual schedule.
            LOG.error("Email: outbox row {} ({}) could not be handed over ({})", claimed.row().id(), claimed.row().kind(),
                    failure.getClass().getSimpleName());
            return SmtpTransport.Result.OTHER;
        }
    }

    /** Step 3: the outcome, and the claim cleared. A row abandoned meanwhile (its account deleted) stays as it is. */
    private void record(Row row, SmtpTransport.Result result, Instant now) {
        if (result == SmtpTransport.Result.SENT) {
            jdbc.sql("""
                            update email_outbox set sent_at = :now, attempts = attempts + 1, last_attempt_at = :now, sending_until = null,
                                                    recipient_sealed = null, message_sealed = null
                             where id = :id and sent_at is null and abandoned_at is null
                            """)
                    .param("now", Timestamp.from(now)).param("id", row.id()).update();
            if (row.announcement() && caseChecks != null) {
                // Once per case and person, recorded when the mail server accepts the message (CA 12.9, 5).
                caseChecks.sent(row.caseId(), row.kind(), row.accountId(), row.recipientHash(), now);
            }
            LOG.info("Email: outbox row {} ({}) sent", row.id(), row.kind());
        } else if (result.permanent()) {
            jdbc.sql("""
                            update email_outbox set last_failure = 'permanent', attempts = attempts + 1, last_attempt_at = :now, sending_until = null
                             where id = :id
                            """)
                    .param("now", Timestamp.from(now)).param("id", row.id()).update();
            if (abandon(row, "permanent_failure", now)) {
                recordAbandoned(row);
            }
            LOG.info("Email: outbox row {} ({}) refused permanently, abandoned", row.id(), row.kind());
        } else {
            long wait = BACKOFF_MINUTES[Math.min(row.attempts(), BACKOFF_MINUTES.length - 1)];
            jdbc.sql("""
                            update email_outbox set attempts = attempts + 1, last_attempt_at = :now, last_failure = :failure, not_before = :next,
                                                    sending_until = null
                             where id = :id and sent_at is null and abandoned_at is null
                            """)
                    .param("now", Timestamp.from(now)).param("failure", result.stored())
                    .param("next", Timestamp.from(now.plus(Duration.ofMinutes(wait)))).param("id", row.id()).update();
            LOG.info("Email: outbox row {} ({}) failed: {}; next try in {} minutes", row.id(), row.kind(), result.stored(), wait);
        }
    }

    /**
     * Contract/email.md 10: "Gift email abandoned for a permanent failure: gift or account, kind".
     * In the transaction that abandons it. Never the address.
     */
    private void recordAbandoned(Row row) {
        if (audit == null || !row.kind().startsWith("gift_")) {
            return;
        }
        Map<String, String> details = new LinkedHashMap<>();
        details.put("kind", row.kind());
        details.put("reason", "permanent_failure");
        if (row.giftId() != null) {
            // The public identifier, as every gift audit record has it (R3); never the database number.
            String name = giftNames.publicId(row.giftId());
            if (name != null) {
                details.put("gift", name);
            }
        }
        // The worker is a scheduled task: no actor, its name as the task detail (site-administration.md 3.1, R2).
        AuditService.AuditEvent event = AuditService.AuditEvent.of("email.abandoned", AuditService.Outcome.FAILURE).details(details).task(TASK);
        if (row.accountId() != null) {
            event = event.target(row.accountId());
        }
        audit.recordWithin(event);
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

    /** True when this abandoned the row; false when it was sent or abandoned already. */
    private boolean abandon(Row row, String reason, Instant now) {
        return jdbc.sql("""
                        update email_outbox set abandoned_at = :now, abandon_reason = :reason, recipient_sealed = null, message_sealed = null,
                                                sending_until = null
                         where id = :id and sent_at is null and abandoned_at is null
                        """)
                .param("now", Timestamp.from(now)).param("reason", reason).param("id", row.id()).update() == 1;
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
