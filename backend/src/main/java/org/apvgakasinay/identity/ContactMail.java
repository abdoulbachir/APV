package org.apvgakasinay.identity;

/**
 * The organisers' copy of a contact message (contract/site-administration.md 4.5), published by
 * the identity module, which sends every email, for the site administration module, which stores
 * the message. Queued in the caller's transaction, the one that stores the message, to the
 * organisers' address ({@code apv.contact.to-address}), in the site's default language, with the
 * sender's address as Reply-To. Nothing is ever sent to the sender (4.6).
 */
public interface ContactMail {

    /**
     * What the copy says (section 11). {@code account} is the display name of the account that was
     * fully signed in when the message was sent, or null; {@code giftReference} may be null.
     */
    record Copy(String name, String email, String topic, String giftReference, String message, String locale, String account) {

        @Override
        public String toString() {
            return "Copy[not shown]";
        }
    }

    /** True when this server sends email (EM 2.4); otherwise nothing is ever queued. */
    boolean sending();

    /** Queues the copy; false, and nothing queued, when this server does not send email. */
    boolean organisersCopy(Copy copy);
}
