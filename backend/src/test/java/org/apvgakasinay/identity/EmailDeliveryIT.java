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
        return new OutboxWorker(jdbc, transactions, cipher, transport, settings, clock::now);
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
        assertThat(signUpRequest(browser(), ADDRESS, PASSWORD).status()).isEqualTo(202);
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
        signUpRequest(browser(), ADDRESS, PASSWORD);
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
        signUpRequest(browser(), ADDRESS, PASSWORD);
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
            signUpRequest(browser, "pace" + i + "@example.org", PASSWORD);
        }
        jdbc.sql("""
                insert into email_outbox (kind, category, locale, recipient_hash, message_id, created_at, not_before, sent_at)
                select 'filler', 'operator', 'en', decode(repeat('00', 32), 'hex'), 'filler-' || g, now(), now(), :now
                  from generate_series(1, :n) g
                """).param("now", java.sql.Timestamp.from(clock.now())).param("n", settings.maxPerHour() - 2).update();
        worker(server).sendDue();
        assertThat(server.sent).isEqualTo(2);
        assertThat(count("select count(*) from email_outbox where kind = 'signup' and sent_at is null and abandoned_at is null")).isEqualTo(2);
    }

    @Test
    void e8_1_aSignUpHeldBackByItsLimit_recordsNothing() {
        // A sign-up held back by the per-recipient limit records nothing: no pending sign-up, no link, no email.
        for (int i = 0; i < 4; i++) {
            Browser browser = browser();
            browser.address = "198.51.100." + (80 + i);
            signUpRequest(browser, ADDRESS, PASSWORD + i);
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

        assertThat(signUpRequest(browser(), ADDRESS, PASSWORD).status()).isEqualTo(202);
        MailCatcher.Mail mail = mailTo(ADDRESS);
        String token = mail.token("/auth/verify-email");
        Browser confirming = browser();
        confirming.csrf();
        assertThat(confirming.post("/api/auth/verify-email", json("token", token, "password", PASSWORD)).status()).isEqualTo(200);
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
        for (String secret : List.of("theobald", "quince", token, changeToken, resetToken, PASSWORD, "test-catcher-accepts-anything",
                "Confirm your email address", "verify-email#", "confirm-email#", "set-password#", "Sample Person")) {
            assertThat(log).as(secret).doesNotContain(secret);
        }
    }
}
