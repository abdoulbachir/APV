package org.apvgakasinay.siteadmin.internal;

import java.util.OptionalLong;
import org.apvgakasinay.shared.ApiCaller;
import org.apvgakasinay.shared.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Step 8 of {@code POST /contact} (contract/site-administration.md 4, 8): the message is stored
 * under the site bound in a transaction of its own; when the bound holds, nothing is stored, the
 * first refusal of the clock hour is recorded once that transaction is over, and the answer is 503
 * {@code contact_paused} with {@code Retry-After} until the oldest message of the last 60 minutes
 * is 60 minutes old. Never inside a transaction: a request that waits for a second connection
 * while it holds one can stop the whole site.
 */
@Component
public class ContactForm {

    private final ContactMessages messages;
    private final ContactLimiter limiter;
    private final SiteAdminAudit audit;
    private final ContactSettings settings;

    ContactForm(ContactMessages messages, ContactLimiter limiter, SiteAdminAudit audit, ContactSettings settings) {
        this.messages = messages;
        this.limiter = limiter;
        this.audit = audit;
        this.settings = settings;
    }

    public void send(ContactMessages.Sent sent, ApiCaller caller) {
        OptionalLong wait = messages.store(sent, caller);
        if (wait.isEmpty()) {
            return;
        }
        if (limiter.firstPauseOfTheHour()) {
            audit.paused(caller, settings.sitePerHour());
        }
        throw ApiException.of(HttpStatus.SERVICE_UNAVAILABLE, "contact_paused", "The contact form is closed for the moment")
                .header("Retry-After", String.valueOf(Math.max(1, Math.min(3600, wait.getAsLong()))));
    }
}
