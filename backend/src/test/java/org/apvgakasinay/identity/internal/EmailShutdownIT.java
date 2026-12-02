package org.apvgakasinay.identity.internal;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.mail.internet.MimeMessage;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.apvgakasinay.audit.AuditService;
import org.apvgakasinay.identity.GiftNames;
import org.apvgakasinay.identity.IdentityIntegration;
import org.apvgakasinay.identity.internal.email.EmailSettings;
import org.apvgakasinay.identity.internal.email.OutboxCipher;
import org.apvgakasinay.identity.internal.email.SmtpTransport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * R2 of the email re-check: when the application stops while the email thread is handling
 * requests, the thread stops first, at the start of shutdown, and while the database is still
 * there. The request under way is finished in its own transaction; the rest wait for the next
 * start. Nothing is logged as an error and no request is charged a failed attempt.
 *
 * <p>The email worker here is one of its own, started at once, so the shared context's (which
 * waits a day in tests) is not disturbed. To stop it at a known point, its first request is held
 * on a table lock that the test releases while the stop waits.
 */
@ExtendWith(OutputCaptureExtension.class)
class EmailShutdownIT extends IdentityIntegration {

    private static final int REQUESTS = 600;

    @Autowired
    private EmailRows rows;

    @Autowired
    private IdentityClock identityClock;

    @Autowired
    private OutboxCipher cipher;

    @Autowired
    private EmailSettings settings;

    @Autowired
    private AuditService audit;

    @Autowired
    private GiftNames giftNames;

    /** Case email jobs and checks have no part in these tests. */
    private final org.springframework.beans.factory.ObjectProvider<org.apvgakasinay.identity.EmailJobs> noJobs =
            new org.springframework.beans.factory.support.StaticListableBeanFactory().getBeanProvider(org.apvgakasinay.identity.EmailJobs.class);
    private final org.springframework.beans.factory.ObjectProvider<org.apvgakasinay.identity.CaseMailChecks> noChecks =
            new org.springframework.beans.factory.support.StaticListableBeanFactory().getBeanProvider(org.apvgakasinay.identity.CaseMailChecks.class);

    private int requestsLeft() {
        return jdbc.sql("select count(*) from email_request").query(Integer.class).single();
    }

    @Test
    void r2_aStopWhileRequestsAreHandled_finishesTheOneUnderWay_andLogsNoError(CapturedOutput output) throws Exception {
        for (int i = 0; i < REQUESTS; i++) {
            emailFlows.register("leaving" + i + "@example.org", "en", new Caller("203.0.113.9", "req-shutdown-" + i));
        }
        assertThat(requestsLeft()).isEqualTo(REQUESTS);
        SmtpTransport accepting = new SmtpTransport(settings) {
            @Override
            public Result send(MimeMessage message) {
                return Result.SENT;
            }
        };
        EmailMaintenance maintenance = new EmailMaintenance(rows, identityClock, emailFlows, Duration.ZERO, Duration.ofHours(1));
        maintenance.outboxWorker(jdbc, transactions, cipher, accepting, settings, audit, giftNames, noJobs, noChecks);
        int errorsBefore = errorLines(output);

        // A transaction of the test's holds the table every sign-up writes to: the worker's first request waits on it.
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = new Thread(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.sql("lock table pending_signup in exclusive mode").update();
            locked.countDown();
            try {
                release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }), "lock-holder");
        holder.start();
        assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
        maintenance.start();
        waitFor("the email worker waits on its first request", () -> jdbc.sql("""
                select count(*) from pg_stat_activity
                 where datname = current_database() and wait_event_type = 'Lock' and query like '%pending_signup%'
                """).query(Integer.class).single() == 1);

        // Shutdown starts: the stop waits for the request under way.
        Thread stopper = new Thread(maintenance::stop, "stopper");
        long start = System.nanoTime();
        stopper.start();
        stopper.join(300);
        assertThat(stopper.isAlive()).as("the stop waits for the request under way").isTrue();
        release.countDown();
        stopper.join(Duration.ofSeconds(10).toMillis());
        assertThat(stopper.isAlive()).isFalse();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(EmailMaintenance.STOP_WAIT);
        holder.join(5_000);
        assertThat(maintenance.isRunning()).isFalse();

        // The request under way was finished, whole: removed, its sign-up and its audit record written. No other was started.
        assertThat(requestsLeft()).isEqualTo(REQUESTS - 1);
        assertThat(count("select count(*) from pending_signup")).isEqualTo(1);
        assertThat(count("select count(*) from audit_event where event_type = 'account.sign_up'")).isEqualTo(1);
        assertThat(count("select count(*) from email_request where attempts > 0")).as("no failure charged").isZero();
        assertThat(count("select count(*) from email_outbox")).as("nothing sent after the stop").isEqualTo(1);
        assertThat(count("select count(*) from email_outbox where sent_at is not null")).isZero();
        Thread.sleep(300);
        assertThat(requestsLeft()).as("the thread does nothing more").isEqualTo(REQUESTS - 1);
        assertThat(errorLines(output)).as("no ERROR line").isEqualTo(errorsBefore);
    }

    @Test
    void r2_anIdleWorkerStopsAtOnce_andStartsAgain() throws Exception {
        EmailMaintenance maintenance = new EmailMaintenance(rows, identityClock, emailFlows, Duration.ofHours(1), Duration.ofHours(1));
        maintenance.outboxWorker(jdbc, transactions, cipher, new SmtpTransport(settings), settings, audit, giftNames, noJobs, noChecks);
        maintenance.start();
        assertThat(maintenance.isRunning()).isTrue();
        long start = System.nanoTime();
        maintenance.stop();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(1));
        assertThat(maintenance.isRunning()).isFalse();
        // A paused test context starts again: the worker works again.
        maintenance.start();
        assertThat(maintenance.isRunning()).isTrue();
        maintenance.stop();
    }

    private static int errorLines(CapturedOutput output) {
        return (int) output.getAll().lines().filter(line -> line.contains(" ERROR ") && line.contains("Email")).count();
    }

    private static void waitFor(String what, java.util.function.BooleanSupplier condition) throws InterruptedException {
        long until = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime() < until).as(what).isTrue();
            Thread.sleep(20);
        }
    }
}
