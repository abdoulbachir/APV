package org.apvgakasinay.identity;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.mail.internet.MimeMessage;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import org.apvgakasinay.identity.internal.email.EmailSettings;
import org.apvgakasinay.identity.internal.email.OutboxCipher;
import org.apvgakasinay.identity.internal.email.OutboxWorker;
import org.apvgakasinay.identity.internal.email.SmtpTransport;
import org.apvgakasinay.support.MailCatcher;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * Section 1 of contract/tests/email-acceptance.md with a mail server that fails on purpose: the
 * outbox waits, retries on its schedule, abandons what can no longer be sent, and never sends a
 * dead link or a row whose key is gone. And section 12: nothing private in any log, at TRACE.
 */
@ExtendWith({org.apvgakasinay.support.RestoreLogLevels.class, OutputCaptureExtension.class})
class EmailDeliveryIT extends IdentityIntegration {

    private static final String ADDRESS = "theobald.quince@example.org";

    @Autowired
    private OutboxCipher cipher;

    @Autowired
    private EmailSettings settings;

    @Autowired
    private org.apvgakasinay.audit.AuditService audit;

    @Autowired
    private GiftNames giftNames;

    /** A mail server that answers what the test scripts, then accepts. */
    private static final class Scripted extends SmtpTransport {
        final Deque<Result> answers = new ArrayDeque<>();
        int sent;

        Scripted(EmailSettings settings, Result... answers) {
            super(settings);
            this.answers.addAll(List.of(answers));
        }

        @Override
        public Result send(MimeMessage message) {
            Result result = answers.isEmpty() ? Result.SENT : answers.poll();
            if (result == Result.SENT) {
                sent++;
            }
            return result;
        }
    }

    private OutboxWorker worker(Scripted transport) {
        return new OutboxWorker(jdbc, transactions, cipher, transport, settings, clock::now, audit, giftNames, emailFlows::handleRequests);
    }

    private Browser.Answer reset() {
        Browser browser = browser();
        browser.csrf();
        return browser.post("/api/auth/password-reset", json("email", ADDRESS));
    }

    @Test
    void e1_1_e1_4_aDownServerChangesNoAnswer_theRowWaitsAndIsRetriedOnSchedule() {
        Scripted down = new Scripted(settings, SmtpTransport.Result.CONNECTION, SmtpTransport.Result.TEMPORARY, SmtpTransport.Result.TIMEOUT);
        OutboxWorker worker = worker(down);
        // The request answers as usual while the server is down.
        assertThat(signUpRequest(browser(), ADDRESS).status()).isEqualTo(202);
        worker.sendDue();
        assertThat(count("select attempts from email_outbox")).isEqualTo(1);
        assertThat(jdbc.sql("select last_failure from email_outbox").query(String.class).single()).isEqualTo("connection");
        // Not before a minute has passed.
        worker.sendDue();
        assertThat(count("select attempts from email_outbox")).isEqualTo(1);
        advance(Duration.ofMinutes(1));
        worker.sendDue();
        assertThat(count("select attempts from email_outbox")).isEqualTo(2);
        advance(Duration.ofMinutes(2));
        worker.sendDue();
        assertThat(count("select attempts from email_outbox")).isEqualTo(3);
        advance(Duration.ofMinutes(4));
        worker.sendDue();
        assertThat(down.sent).isEqualTo(1);
        assertThat(count("select count(*) from email_outbox where sent_at is not null and recipient_sealed is null and message_sealed is null"))
                .isEqualTo(1);
    }

    @Test
    void e1_5_aPermanentRefusalIsAbandonedAtOnce() {
        OutboxWorker worker = worker(new Scripted(settings, SmtpTransport.Result.PERMANENT));
        signUpRequest(browser(), ADDRESS);
        worker.sendDue();
        assertThat(count("select count(*) from email_outbox where abandon_reason = 'permanent_failure' and recipient_sealed is null")).isEqualTo(1);
    }

    @Test
    void e1_6_aResetLinkWhoseThirtyMinutesPassWhileTheServerIsDown_isNeverSent() {
        register(browser(), ADDRESS, PASSWORD);
        Scripted down = new Scripted(settings, SmtpTransport.Result.CONNECTION, SmtpTransport.Result.CONNECTION, SmtpTransport.Result.CONNECTION,
                SmtpTransport.Result.CONNECTION, SmtpTransport.Result.CONNECTION, SmtpTransport.Result.CONNECTION);
        OutboxWorker worker = worker(down);
        assertThat(reset().status()).isEqualTo(202);
        for (int minute = 0; minute < 40; minute++) {
            worker.sendDue();
            advance(Duration.ofMinutes(1));
        }
        assertThat(down.sent).isZero();
        assertThat(count("select count(*) from email_outbox where kind = 'reset' and abandon_reason = 'link_dead'")).isEqualTo(1);
    }

    @Test
    void e1_6_aMessageSeventyTwoHoursOldIsAbandoned() {
        Scripted down = new Scripted(settings);
        for (int i = 0; i < 200; i++) {
            down.answers.add(SmtpTransport.Result.CONNECTION);
        }
        OutboxWorker worker = worker(down);
        register(browser(), ADDRESS, PASSWORD);
        Browser browser = browser();
        Browser.Answer login = browser.login(ADDRESS, PASSWORD);
        assertThat(login.status()).isEqualTo(200);
        browser.csrf();
        jdbc.sql("delete from email_outbox").update();
        browser.post("/api/auth/change-password", json("currentPassword", PASSWORD, "newPassword", OTHER_PASSWORD));
        worker.sendDue();
        advance(Duration.ofHours(72).plusMinutes(1));
        worker.sendDue();
        assertThat(count("select count(*) from email_outbox where abandon_reason = 'too_old'")).isEqualTo(1);
    }

    @Test
    void e1_17_aRowWhoseKeyIsNoLongerConfigured_isAbandoned_neverSent() {
        Scripted server = new Scripted(settings);
        signUpRequest(browser(), ADDRESS);
        jdbc.sql("update email_outbox set key_id = '0000000000000000'").update();
        worker(server).sendDue();
        assertThat(server.sent).isZero();
        assertThat(count("select count(*) from email_outbox where abandon_reason = 'key_missing' and message_sealed is null")).isEqualTo(1);
    }

    @Test
    void e1_10_theSiteWidePace_theRestWait() {
        Scripted server = new Scripted(settings);
        for (int i = 0; i < 4; i++) {
            Browser browser = browser();
            browser.address = "198.51.100." + (60 + i);
            signUpRequest(browser, "pace" + i + "@example.org");
        }
        jdbc.sql("""
                insert into email_outbox (kind, category, priority, locale, recipient_hash, message_id, created_at, not_before, sent_at)
                select 'filler', 'operator', 1, 'en', decode(repeat('00', 32), 'hex'), 'filler-' || g, now(), now(), :now
                  from generate_series(1, :n) g
                """).param("now", java.sql.Timestamp.from(clock.now())).param("n", settings.maxPerHour() - 2).update();
        worker(server).sendDue();
        assertThat(server.sent).isEqualTo(2);
        assertThat(count("select count(*) from email_outbox where kind = 'signup' and sent_at is null and abandoned_at is null")).isEqualTo(2);
    }

    /**
     * E4 of the email review, contract 0.8.2 (2.3): the hour is full and sign-up emails wait, older
     * than a donor's reset. The first free place goes to the reset, well within its 30 minutes.
     */
    @Test
    void e1_10a_theHourlyPaceSendsInPriorityOrder_aResetOvertakesOlderSignUps() {
        register(browser(), ADDRESS, PASSWORD);
        jdbc.sql("delete from email_outbox").update();
        java.sql.Timestamp now = java.sql.Timestamp.from(clock.now());
        java.sql.Timestamp earlier = java.sql.Timestamp.from(clock.now().minus(Duration.ofMinutes(50)));
        jdbc.sql("""
                insert into email_outbox (kind, category, priority, locale, recipient_hash, message_id, created_at, not_before, sent_at)
                select 'filler', 'operator', 1, 'en', decode(repeat('00', 32), 'hex'), 'filler-' || g, cast(:at as timestamptz),
                       cast(:at as timestamptz), case when g = 1 then cast(:earlier as timestamptz) else cast(:at as timestamptz) end
                  from generate_series(1, :n) g
                """).param("at", now).param("earlier", earlier).param("n", settings.maxPerHour()).update();
        for (int i = 0; i < 3; i++) {
            Browser browser = browser();
            browser.address = "198.51.100." + (40 + i);
            signUpRequest(browser, "hopeful" + i + "@example.org");
        }
        advance(Duration.ofMinutes(1));
        Scripted server = new Scripted(settings);
        OutboxWorker worker = worker(server);
        assertThat(reset().status()).isEqualTo(202);
        worker.sendDue();
        assertThat(server.sent).as("the hour is full").isZero();
        assertThat(count("select count(*) from email_outbox where sent_at is null and abandoned_at is null")).isEqualTo(4);

        // Ten minutes later one place is free: the oldest filler is more than an hour old.
        advance(Duration.ofMinutes(10));
        worker.sendDue();
        assertThat(server.sent).isEqualTo(1);
        assertThat(count("select count(*) from email_outbox where kind = 'reset' and sent_at is not null")).isEqualTo(1);
        assertThat(count("select count(*) from email_outbox where kind = 'signup' and sent_at is null and abandoned_at is null")).isEqualTo(3);
        assertThat(jdbc.sql("select priority from email_outbox where kind in ('signup', 'reset') order by priority").query(Integer.class).list())
                .containsExactly(1, 3, 3, 3);
    }

    @Autowired
    private org.springframework.core.env.ConfigurableEnvironment environment;

    /** The test's email settings, at another hourly pace. */
    private EmailSettings atPace(int perHour) {
        org.springframework.core.env.StandardEnvironment copy = new org.springframework.core.env.StandardEnvironment();
        copy.merge(environment);
        copy.getPropertySources().addFirst(new org.springframework.core.env.MapPropertySource("pace",
                java.util.Map.of("apv.email.max-per-hour", String.valueOf(perHour))));
        return new EmailSettings(copy);
    }

    /**
     * R1 of the re-check (contract 0.8.4, 2.3), the reviewer's case at 5 an hour: sign-up emails
     * sent earlier in the hour cannot use up the hour. They have a share of 2; over it they wait
     * even though the hour has room, and a reset and a gift email requested later both go out.
     */
    @Test
    void e1_10b_signUpEmailsUseAtMostHalfOfTheHour_aResetAndAGiftStillGoOut() {
        register(browser(), ADDRESS, PASSWORD);
        jdbc.sql("delete from email_outbox").update();
        EmailSettings five = atPace(5);
        assertThat(five.signupShare()).isEqualTo(2);
        Scripted server = new Scripted(five);
        OutboxWorker worker = new OutboxWorker(jdbc, transactions, cipher, server, five, clock::now, audit, giftNames,
                emailFlows::handleRequests);

        // A burst of sign-ups: two are sent, the share; the other three wait, though the hour has room for three more.
        for (int i = 0; i < 5; i++) {
            Browser browser = browser();
            browser.address = "198.51.100." + (60 + i);
            signUpRequest(browser, "burst" + i + "@example.org");
        }
        worker.sendDue();
        assertThat(server.sent).isEqualTo(2);
        advance(Duration.ofMinutes(5));
        worker.sendDue();
        assertThat(server.sent).as("over their share, sign-up emails wait").isEqualTo(2);
        assertThat(count("select count(*) from email_outbox where kind = 'signup' and sent_at is null and abandoned_at is null")).isEqualTo(3);

        // A reset and a gift email, requested after the burst, go out at the next run.
        advance(Duration.ofMinutes(5));
        assertThat(reset().status()).isEqualTo(202);
        long account = jdbc.sql("select id from account where email_normalized = :email").param("email", ADDRESS).query(Long.class).single();
        GiftMail.Gift gift = new GiftMail.Gift(1, GiftMail.Kind.CONFIRMED, "7K4M-2QXD", "FUND", null, null, 5000, null, null, "USD", null,
                java.time.LocalDate.of(2026, 12, 1));
        GiftMail.Outcome queued = new org.springframework.transaction.support.TransactionTemplate(transactions)
                .execute(status -> emailFlows.toAccount(account, gift));
        assertThat(queued).isEqualTo(GiftMail.Outcome.QUEUED);
        worker.sendDue();
        assertThat(server.sent).isEqualTo(4);
        assertThat(jdbc.sql("select kind from email_outbox where sent_at is not null and kind not like 'signup' order by kind").query(String.class).list())
                .containsExactly("gift_confirmed", "reset");

        // The hour still has a place, kept for account security and gift emails: the sign-ups go on waiting.
        worker.sendDue();
        assertThat(server.sent).isEqualTo(4);

        // Once the first two are an hour old, two more sign-ups go.
        advance(Duration.ofMinutes(51));
        worker.sendDue();
        assertThat(server.sent).isEqualTo(6);
        assertThat(count("select count(*) from email_outbox where kind = 'signup' and sent_at is null and abandoned_at is null")).isEqualTo(1);
    }

    /** A mail server that accepts the connection and never writes a byte (E3 of the email review). */
    private static final class Silent implements AutoCloseable {
        final java.net.ServerSocket server;
        final List<java.net.Socket> accepted = new java.util.concurrent.CopyOnWriteArrayList<>();

        Silent() throws java.io.IOException {
            server = new java.net.ServerSocket(0, 50, java.net.InetAddress.getLoopbackAddress());
            Thread thread = new Thread(() -> {
                while (!server.isClosed()) {
                    try {
                        accepted.add(server.accept());
                    } catch (java.io.IOException closed) {
                        return;
                    }
                }
            }, "silent-smtp");
            thread.setDaemon(true);
            thread.start();
        }

        @Override
        public void close() throws java.io.IOException {
            server.close();
            for (java.net.Socket socket : accepted) {
                socket.close();
            }
        }
    }

    /** Settings that send to a local port with short timeouts and a short run budget, the rest as configured. */
    private EmailSettings settingsFor(int port, String budget, int timeoutMillis) {
        org.springframework.mock.env.MockEnvironment environment = new org.springframework.mock.env.MockEnvironment()
                .withProperty("apv.email.enabled", "true").withProperty("apv.email.smtp.host", "127.0.0.1")
                .withProperty("apv.email.smtp.port", String.valueOf(port)).withProperty("apv.email.smtp.username", "test")
                .withProperty("apv.email.smtp.token", "test-catcher-accepts-anything")
                .withProperty("apv.email.smtp.connect-timeout-millis", String.valueOf(timeoutMillis))
                .withProperty("apv.email.smtp.read-timeout-millis", String.valueOf(timeoutMillis))
                .withProperty("apv.email.from-address", settings.fromAddress()).withProperty("apv.email.reply-to", settings.replyTo())
                .withProperty("apv.email.public-origin", settings.publicOrigin()).withProperty("apv.email.worker-run-budget", budget);
        environment.setActiveProfiles("test");
        return new EmailSettings(environment);
    }

    /**
     * E3 of the email review: against a server that accepts and never answers, a run stops taking
     * rows once its budget has passed, and while a send waits no transaction is open, no row is
     * locked and no database connection is held: the row is claimed and the claim committed.
     */
    @Test
    void e1_18_aServerThatNeverAnswers_holdsNoTransaction_andARunIsBoundedByItsBudget() throws Exception {
        for (int i = 0; i < 5; i++) {
            Browser browser = browser();
            browser.address = "198.51.100." + (20 + i);
            signUpRequest(browser, "patient" + i + "@example.org");
        }
        try (Silent silent = new Silent()) {
            EmailSettings hanging = settingsFor(silent.server.getLocalPort(), "PT2S", 1500);
            OutboxWorker worker = new OutboxWorker(jdbc, transactions, cipher, new SmtpTransport(hanging), hanging, clock::now, audit, giftNames, null);
            long start = System.nanoTime();
            Thread run = new Thread(worker::sendDue, "test-email-run");
            run.start();
            long waitUntil = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (silent.accepted.isEmpty() && System.nanoTime() < waitUntil) {
                Thread.sleep(20);
            }
            assertThat(silent.accepted).as("the worker is talking to the silent server").isNotEmpty();
            // Mid-send: the row is claimed, the claim is committed, nothing is locked, no transaction is left open.
            assertThat(count("select count(*) from email_outbox where sending_until is not null")).isEqualTo(1);
            assertThat(count("""
                    select count(*) from pg_stat_activity
                     where datname = current_database() and state like 'idle in transaction%'
                    """)).isZero();
            assertThat(count("select count(*) from pg_locks l join pg_class c on c.oid = l.relation where c.relname = 'email_outbox' and l.mode = 'RowShareLock'"))
                    .isZero();
            Long locked = new org.springframework.transaction.support.TransactionTemplate(transactions).execute(status -> jdbc.sql(
                    "select id from email_outbox where sending_until is not null for update nowait").query(Long.class).single());
            assertThat(locked).isNotNull();
            run.join(Duration.ofSeconds(20).toMillis());
            long elapsed = Duration.ofNanos(System.nanoTime() - start).toMillis();
            assertThat(run.isAlive()).isFalse();
            // Budget 2 s; each attempt waits out 1.5 s: two attempts at most, then the run stops.
            assertThat(elapsed).as("run time in ms").isLessThan(6_000);
            assertThat(count("select count(*) from email_outbox where attempts > 0")).isBetween(1L, 2L);
            assertThat(count("select count(*) from email_outbox where attempts > 0 and last_failure = 'timeout' and sending_until is null"))
                    .isEqualTo(count("select count(*) from email_outbox where attempts > 0"));
            assertThat(count("select count(*) from email_outbox where attempts = 0 and sent_at is null")).isGreaterThanOrEqualTo(3);
        }
    }

    /**
     * E2 of the email review: sign-up, resend and reset do the same work before they answer for
     * an address with an account, a pending sign-up, or nothing: one request row, sealed, and
     * nothing else. What the address calls for is decided by the email worker.
     */
    @Test
    void e1_19_theRequestsDoTheSameWorkForEveryAddress_oneSealedRowAndNothingElse() {
        register(browser(), ADDRESS, PASSWORD);
        signUpRequest(browser(), "waiting.signup@example.org");
        String tables = """
                select (select count(*) from pending_signup) || '/' || (select count(*) from email_link) || '/'
                    || (select count(*) from email_outbox) || '/' || (select count(*) from audit_event) || '/'
                    || (select count(*) from account)
                """;
        String before = jdbc.sql(tables).query(String.class).single();
        int client = 0;
        for (String path : List.of("/api/auth/register", "/api/auth/verify-email/resend", "/api/auth/password-reset")) {
            for (String address : List.of(ADDRESS, "waiting.signup@example.org", "nobody.at.all@example.org")) {
                Browser browser = browser();
                browser.address = "198.51.100." + (100 + client++);
                browser.csrf();
                String body = path.endsWith("register") ? json("email", address, "locale", "en") : json("email", address);
                Browser.Answer answer = browser.post(path, body);
                assertThat(answer.status()).as(path).isEqualTo(202);
                assertThat(answer.body()).isEqualTo("{\"status\":\"accepted\"}");
            }
        }
        assertThat(jdbc.sql(tables).query(String.class).single()).as("nothing but the requests was written").isEqualTo(before);
        assertThat(count("select count(*) from email_request")).isEqualTo(9);
        assertThat(count("select count(*) from email_request where address_sealed is not null and position('example' in encode(address_sealed, 'escape')) = 0"))
                .isEqualTo(9);
        handleEmailRequests();
        assertThat(count("select count(*) from email_request")).isZero();
        // Then the worker did what each address called for, in the order asked: for the account an "already registered"
        // and a reset; for the pending sign-up a second one and a new link; for the unknown address a sign-up, which its
        // resend then renewed; no reset for an address without an account. Four new sign-up links beside the first one.
        assertThat(jdbc.sql("select kind from email_outbox where sent_at is null order by kind").query(String.class).list())
                .containsExactly("already_registered", "reset", "signup", "signup", "signup", "signup", "signup");
    }

    @Test
    void e8_1_aSignUpHeldBackByItsLimit_recordsNothing() {
        // A sign-up held back by the per-recipient limit records nothing: no pending sign-up, no link, no email.
        for (int i = 0; i < 4; i++) {
            Browser browser = browser();
            browser.address = "198.51.100." + (80 + i);
            signUpRequest(browser, ADDRESS);
        }
        assertThat(count("select count(*) from email_outbox")).isEqualTo(3);
        assertThat(count("select count(*) from pending_signup")).isEqualTo(3);
    }

    @Test
    void e12_1_nothingPrivateInAnyLog_atTrace(CapturedOutput output) {
        LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());
        for (String name : List.of("org.apvgakasinay", "org.springframework.web", "org.springframework.http", "org.springframework.security",
                "org.springframework.jdbc", "org.springframework.transaction", "org.apache.coyote", "org.apache.catalina", "org.postgresql",
                "org.eclipse.angus", "jakarta.mail")) {
            logging.setLogLevel(name, LogLevel.TRACE);
        }
        int from = output.getAll().length();

        assertThat(signUpRequest(browser(), ADDRESS).status()).isEqualTo(202);
        MailCatcher.Mail mail = mailTo(ADDRESS);
        String token = mail.token("/auth/verify-email");
        // E1 of the email review: the link check answers the address; its answer is never written to the log.
        Browser checking = browser();
        checking.csrf();
        Browser.Answer checked = checking.post("/api/auth/verify-email/check", json("token", token));
        assertThat(checked.body()).contains(ADDRESS);
        Browser confirming = browser();
        confirming.csrf();
        assertThat(confirming.post("/api/auth/verify-email", json("token", token, "displayName", "Theobald Q.", "password", PASSWORD)).status()).isEqualTo(200);
        confirming.csrf();
        assertThat(confirming.post("/api/me/email/change", json("currentPassword", PASSWORD, "newEmail", "theobald.next@example.org")).status())
                .isEqualTo(202);
        MailCatcher.Mail change = mailTo("theobald.next@example.org");
        String changeToken = change.token("/auth/confirm-email");
        Browser other = browser();
        other.csrf();
        assertThat(other.post("/api/auth/email-change/confirm", json("token", changeToken)).status()).isEqualTo(204);
        Browser resetting = browser();
        resetting.csrf();
        assertThat(resetting.post("/api/auth/password-reset", json("email", "theobald.next@example.org")).status()).isEqualTo(202);
        String resetToken = mailTo("theobald.next@example.org").token("/auth/set-password");
        outboxWorker.sendDue();

        String log = output.getAll().substring(from);
        assertThat(log).as("the capture is working").contains("Email: outbox row");
        // The answers were written to the log at DEBUG and TRACE, and the safeguard was at work: the record, never its address.
        assertThat(log).as("the link check's answer reached the log").contains("LinkCheck[not shown]");
        for (String level : List.of("DEBUG", "TRACE")) {
            assertThat(org.apvgakasinay.support.Logs.records(log, level)).as(level + " records").isNotEmpty()
                    .noneMatch(line -> line.toLowerCase(java.util.Locale.ROOT).contains("@example.org"));
        }
        for (String secret : List.of("theobald", "quince", token, changeToken, resetToken, PASSWORD, "test-catcher-accepts-anything",
                "Welcome to APV", "Theobald Q.", "verify-email#", "confirm-email#", "set-password#", "Sample Person")) {
            assertThat(log).as(secret).doesNotContain(secret);
        }
    }
}
