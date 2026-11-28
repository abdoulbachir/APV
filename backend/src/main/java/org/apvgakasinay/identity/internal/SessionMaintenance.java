package org.apvgakasinay.identity.internal;

import org.apvgakasinay.shared.DatabaseUnavailable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.session.config.SessionRepositoryCustomizer;
import org.springframework.session.jdbc.JdbcIndexedSessionRepository;

/**
 * Removes the stored sessions that have expired, as part of the web application: a minute after
 * it starts and then a minute after each run has ended, so two runs never overlap.
 *
 * <p>Spring Session has a timer of its own for this. It is switched off here and the same work
 * is run from the application's scheduler instead, for one reason: when that work fails (the
 * database is busy or away) the framework's timer logs an error with a full stack trace, every
 * minute for as long as it lasts. Like the other housekeeping ({@link IdentityMaintenance}),
 * a run that fails is one warning line, and the next run tries again. Nothing depends on a
 * run: a session past its deadline does not exist whether or not its row has been removed
 * (identity-and-security.md, 4.3).
 */
@Configuration(proxyBeanMethods = false)
public class SessionMaintenance {

    private static final Logger LOG = LoggerFactory.getLogger(SessionMaintenance.class);

    private final JdbcIndexedSessionRepository sessions;

    SessionMaintenance(JdbcIndexedSessionRepository sessions) {
        this.sessions = sessions;
    }

    /**
     * Applied after the framework's own settings, so whatever spring.session.jdbc.cleanup-cron
     * says, the session store starts no timer of its own.
     */
    @Bean
    static SessionRepositoryCustomizer<JdbcIndexedSessionRepository> noSessionTimerOfItsOwn() {
        return repository -> repository.setCleanupCron(Scheduled.CRON_DISABLED);
    }

    @Scheduled(initialDelayString = "${apv.identity.session-cleanup-interval:PT1M}", fixedDelayString = "${apv.identity.session-cleanup-interval:PT1M}")
    void scheduled() {
        try {
            sessions.cleanUpExpiredSessions();
        } catch (RuntimeException failure) {
            // Housekeeping never takes the application down; the next run tries again.
            LOG.warn("Session clean-up failed: {}", DatabaseUnavailable.describe(failure));
        }
    }
}
