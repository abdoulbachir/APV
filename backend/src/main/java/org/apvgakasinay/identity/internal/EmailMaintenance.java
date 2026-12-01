package org.apvgakasinay.identity.internal;

import org.apvgakasinay.identity.internal.email.EmailSettings;
import org.apvgakasinay.identity.internal.email.OutboxCipher;
import org.apvgakasinay.identity.internal.email.OutboxWorker;
import org.apvgakasinay.identity.internal.email.SmtpTransport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * The email worker and its housekeeping, run by the web application on a timer
 * (contract/email.md 2.2, 2.3, 4.1): sending what the outbox holds; removing sent and abandoned
 * rows after 30 days, pending sign-ups at their expiry, and links 30 days after theirs. Each run
 * handles a bounded number of rows.
 */
@Configuration
@EnableScheduling
public class EmailMaintenance {

    private static final Logger LOG = LoggerFactory.getLogger(EmailMaintenance.class);
    static final int BATCH = 1000;

    private final EmailRows rows;
    private final IdentityClock clock;
    private OutboxWorker worker;

    public EmailMaintenance(EmailRows rows, IdentityClock clock) {
        this.rows = rows;
        this.clock = clock;
    }

    @Bean
    OutboxWorker outboxWorker(JdbcClient jdbc, PlatformTransactionManager transactions, OutboxCipher cipher, SmtpTransport transport,
                              EmailSettings settings) {
        worker = new OutboxWorker(jdbc, transactions, cipher, transport, settings, clock::now);
        return worker;
    }

    @Scheduled(initialDelayString = "${apv.email.worker-initial-delay:PT20S}", fixedDelayString = "${apv.email.worker-interval:PT15S}")
    void send() {
        try {
            worker.sendDue();
        } catch (RuntimeException failure) {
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
            if (outbox + pending + links > 0) {
                LOG.info("Email housekeeping: {} old outbox rows, {} expired sign-ups, {} old links removed", outbox, pending, links);
            }
        } catch (RuntimeException failure) {
            LOG.error("Email housekeeping failed ({})", failure.getClass().getSimpleName());
        }
    }
}
