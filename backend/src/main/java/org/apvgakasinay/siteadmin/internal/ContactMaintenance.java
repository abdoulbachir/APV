package org.apvgakasinay.siteadmin.internal;

import org.apvgakasinay.shared.DatabaseUnavailable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The daily task of the contact form (contract/site-administration.md 5.4, 4.3): messages older
 * than the configured number of days are deleted, then the per-address counter rows not counted for 25
 * hours. It says what it did in one audit record when it deleted any message.
 */
@Component
public class ContactMaintenance {

    private static final Logger LOG = LoggerFactory.getLogger(ContactMaintenance.class);

    private final ContactMessages messages;
    private final ContactLimiter limiter;

    ContactMaintenance(ContactMessages messages, ContactLimiter limiter) {
        this.messages = messages;
        this.limiter = limiter;
    }

    @Scheduled(initialDelayString = "${apv.contact.expiry-initial-delay:PT10M}", fixedDelayString = "${apv.contact.expiry-interval:PT24H}")
    public void daily() {
        try {
            int expired = messages.expire();
            int removed = 0;
            for (int batch = limiter.removeExpired(1000); batch > 0; batch = limiter.removeExpired(1000)) {
                removed += batch;
            }
            LOG.info("Contact task: {} message(s) expired, {} counter row(s) removed", expired, removed);
        } catch (RuntimeException failure) {
            LOG.warn("Contact task failed: {}", DatabaseUnavailable.describe(failure));
        }
    }
}
