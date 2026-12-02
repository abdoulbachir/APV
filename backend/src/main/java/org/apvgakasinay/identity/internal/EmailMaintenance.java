package org.apvgakasinay.identity.internal;

import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.apvgakasinay.audit.AuditService;
import org.apvgakasinay.identity.internal.email.EmailSettings;
import org.apvgakasinay.identity.internal.email.OutboxCipher;
import org.apvgakasinay.identity.internal.email.OutboxWorker;
import org.apvgakasinay.identity.internal.email.SmtpTransport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * The email worker and its housekeeping (contract/email.md 2.2, 2.3, 4.1).
 *
 * <p>The worker runs on a thread of its own, {@code apv-email}, never on the scheduler the other
 * jobs share (session cleanup, retention, the sweeps, the gift hold, the housekeeping below): a
 * mail server that accepts and never answers delays email and nothing else (E3 of the email
 * review). Each run first handles the sign-up, resend and reset requests waiting (E2), then sends
 * what is due, within its time budget. At shutdown it stops first, and waits for the request or
 * row under way, so it never works on after the database connections close.
 *
 * <p>Housekeeping stays on the shared scheduler; it never talks to the mail server: sent and
 * abandoned rows go after 30 days, pending sign-ups at their expiry, links 30 days after theirs,
 * and requests nobody handled within a day. Each run handles a bounded number of rows.
 */
@Configuration
@EnableScheduling
public class EmailMaintenance implements SmartLifecycle {

    private static final Logger LOG = LoggerFactory.getLogger(EmailMaintenance.class);
    static final int BATCH = 1000;
    /** How long a stop waits for the run in progress to finish what it is doing. */
    static final Duration STOP_WAIT = Duration.ofSeconds(5);

    private final EmailRows rows;
    private final IdentityClock clock;
    private final EmailFlows flows;
    private final Duration initialDelay;
    private final Duration interval;
    private OutboxWorker worker;
    private ScheduledExecutorService executor;

    public EmailMaintenance(EmailRows rows, IdentityClock clock, @Lazy EmailFlows flows,
                            @Value("${apv.email.worker-initial-delay:PT20S}") Duration initialDelay,
                            @Value("${apv.email.worker-interval:PT15S}") Duration interval) {
        this.rows = rows;
        this.clock = clock;
        this.flows = flows;
        this.initialDelay = initialDelay;
        this.interval = interval;
    }

    @Bean
    OutboxWorker outboxWorker(JdbcClient jdbc, PlatformTransactionManager transactions, OutboxCipher cipher, SmtpTransport transport,
                              EmailSettings settings, AuditService audit,
                              org.apvgakasinay.identity.GiftNames giftNames,
                              org.springframework.beans.factory.ObjectProvider<org.apvgakasinay.identity.EmailJobs> jobs,
                              org.springframework.beans.factory.ObjectProvider<org.apvgakasinay.identity.CaseMailChecks> checks) {
        worker = new OutboxWorker(jdbc, transactions, cipher, transport, settings, clock::now, audit, giftNames, () -> {
            flows.handleRequests(() -> worker.stopping());
            // Case email jobs that are due become outbox rows (contract/case-administration.md 12.9).
            jobs.forEach(work -> work.handleDue(() -> worker.stopping()));
        });
        worker.useCaseChecks(checks.getIfAvailable());
        return worker;
    }

    /**
     * Starts the email worker's own thread with the application context (last of all, so the
     * database and the mail settings are ready). As a lifecycle bean it also stops whenever the
     * context stops: at shutdown, first of all, and whenever a test framework pauses a cached
     * context, so an idle context never sends.
     */
    @Override
    public synchronized void start() {
        if (executor != null) {
            return;
        }
        worker.resume();
        executor = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "apv-email");
            thread.setDaemon(true);
            return thread;
        });
        executor.scheduleWithFixedDelay(this::send, initialDelay.toMillis(), interval.toMillis(), TimeUnit.MILLISECONDS);
    }

    /**
     * Stops taking work, at the start of shutdown, before the database connections close (R2 of
     * the re-check). A run in progress stops before its next request or row: the one under way is
     * finished in its own transaction. This waits for that, up to {@link #STOP_WAIT}; only a send
     * the mail server holds longer is left behind, and its row is tried again once its claim lapses.
     */
    @Override
    public synchronized void stop() {
        if (executor == null) {
            return;
        }
        worker.stop();
        executor.shutdown();
        try {
            if (!executor.awaitTermination(STOP_WAIT.toMillis(), TimeUnit.MILLISECONDS)) {
                LOG.info("Email: stopping while a send waits on the mail server; its row is tried again once its claim lapses");
                executor.shutdownNow();
            }
        } catch (InterruptedException interrupted) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
        executor = null;
    }

    @Override
    public synchronized boolean isRunning() {
        return executor != null;
    }

    /** One run of the email worker. */
    void send() {
        try {
            worker.sendDue();
        } catch (RuntimeException failure) {
            if (worker.stopping()) {
                // A send left behind by the stop, finishing after the database closed: not an error; the row is tried again.
                LOG.info("Email: the outbox worker stopped ({})", failure.getClass().getSimpleName());
                return;
            }
            // Never the exception's text: it may quote an address.
            LOG.error("Email: the outbox worker failed ({})", failure.getClass().getSimpleName());
        }
    }

    @Scheduled(initialDelayString = "${apv.email.cleanup-interval:PT10M}", fixedDelayString = "${apv.email.cleanup-interval:PT10M}")
    void cleanUp() {
        try {
            int outbox = worker.removeOld(BATCH);
            int pending = rows.removeExpiredPending(clock.now(), BATCH);
            int links = rows.removeOldLinks(clock.now(), BATCH);
            int requests = rows.removeStaleRequests(clock.now(), BATCH);
            if (outbox + pending + links + requests > 0) {
                LOG.info("Email housekeeping: {} old outbox rows, {} expired sign-ups, {} old links, {} stale requests removed",
                        outbox, pending, links, requests);
            }
        } catch (RuntimeException failure) {
            LOG.error("Email housekeeping failed ({})", failure.getClass().getSimpleName());
        }
    }
}
