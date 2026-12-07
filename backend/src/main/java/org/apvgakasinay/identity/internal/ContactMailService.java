package org.apvgakasinay.identity.internal;

import java.time.Instant;
import org.apvgakasinay.identity.ContactMail;
import org.apvgakasinay.identity.internal.email.ContactWording;
import org.apvgakasinay.identity.internal.email.EmailOutbox;
import org.apvgakasinay.identity.internal.email.EmailOutbox.Category;
import org.apvgakasinay.identity.internal.email.EmailSettings;
import org.apvgakasinay.shared.Language;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Queues the organisers' copy of a contact message (contract/site-administration.md 4.5): to
 * {@code apv.contact.to-address}, by default the value of {@code apv.email.reply-to}; from the
 * site's address; with the sender's address as the row's own Reply-To, sealed with the rest; in
 * English, the site's default language; as an outbox category of its own, paced in class 3 and
 * outside the per-recipient limits of email.md 9. Nothing when this server does not send email.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class ContactMailService implements ContactMail {

    /** The site's default language (section 4.5). */
    private static final Language DEFAULT_LANGUAGE = Language.EN;

    private final EmailOutbox outbox;
    private final EmailSettings settings;
    private final IdentityClock clock;
    private final String toAddress;

    public ContactMailService(EmailOutbox outbox, EmailSettings settings, IdentityClock clock, Environment environment) {
        this.outbox = outbox;
        this.settings = settings;
        this.clock = clock;
        String configured = environment.getProperty("apv.contact.to-address", "").strip();
        this.toAddress = configured.isEmpty() ? settings.replyTo() : configured;
        if (settings.enabled() && toAddress.isEmpty()) {
            throw new IllegalStateException("apv.contact.to-address (or apv.email.reply-to) must be set when the server sends email.");
        }
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS, readOnly = true)
    public boolean sending() {
        return settings.enabled();
    }

    @Override
    public boolean organisersCopy(Copy copy) {
        if (!settings.enabled()) {
            return false;
        }
        Instant now = clock.now();
        outbox.queue(new EmailOutbox.Queued("contact_message", Category.CONTACT, toAddress, null, null, null,
                new ContactWording(settings.publicOrigin()).organisersCopy(DEFAULT_LANGUAGE, copy), null, now, null, null, copy.email()), now);
        return true;
    }
}
