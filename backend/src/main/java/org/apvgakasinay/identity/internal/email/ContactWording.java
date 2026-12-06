package org.apvgakasinay.identity.internal.email;

import java.util.List;
import org.apvgakasinay.identity.ContactMail;
import org.apvgakasinay.shared.Language;

/**
 * The organisers' copy of a contact message, worded as contract/site-administration.md 11 gives
 * it: a subject, an opening sentence, the message as a block of its own with its line breaks, and
 * a closing line with a link to the messages screen. Every value is plain text; the layout escapes
 * it (EM 2.5). The footer has no contact line: the outbox leaves it out for a message with its own
 * Reply-To (4.5).
 */
public final class ContactWording {

    private final String origin;

    public ContactWording(String origin) {
        this.origin = origin;
    }

    private static boolean fr(Language language) {
        return language == Language.FR;
    }

    /** "a gift", "a case", "giving another way" or "something else" (section 11). */
    static String topic(Language language, String topic) {
        return switch (topic) {
            case "gift" -> fr(language) ? "un don" : "a gift";
            case "case" -> fr(language) ? "un cas" : "a case";
            case "giving" -> fr(language) ? "donner autrement" : "giving another way";
            default -> fr(language) ? "autre chose" : "something else";
        };
    }

    /** The page's language, in words. */
    static String language(Language language, String tag) {
        boolean french = "fr".equals(tag);
        return fr(language) ? (french ? "français" : "anglais") : (french ? "French" : "English");
    }

    /**
     * A name as a subject line may carry it: without any control character, line or paragraph
     * separator (4.5). The contact form already refuses them; this holds whatever reaches it.
     */
    static String oneLine(String text) {
        StringBuilder out = new StringBuilder(text.length());
        text.codePoints().forEach(point -> {
            int type = Character.getType(point);
            if (type != Character.CONTROL && type != Character.LINE_SEPARATOR && type != Character.PARAGRAPH_SEPARATOR
                    && type != Character.FORMAT) {
                out.appendCodePoint(point);
            }
        });
        return out.toString().strip();
    }

    public EmailMessage organisersCopy(Language language, ContactMail.Copy copy) {
        String topic = topic(language, copy.topic());
        String subject = fr(language)
                ? "Formulaire de contact : " + topic + ", de " + oneLine(copy.name())
                : "Contact form: " + topic + ", from " + oneLine(copy.name());
        StringBuilder opening = new StringBuilder();
        if (fr(language)) {
            opening.append(copy.name()).append(" (").append(copy.email()).append(") a écrit par le formulaire de contact au sujet de ").append(topic);
            if (copy.giftReference() != null) {
                opening.append(", référence du don ").append(copy.giftReference());
            }
            if (copy.account() != null) {
                opening.append(", connecté en tant que ").append(copy.account());
            }
            opening.append(", en ").append(language(language, copy.locale())).append(" :");
        } else {
            opening.append(copy.name()).append(" (").append(copy.email()).append(") wrote through the contact form about ").append(topic);
            if (copy.giftReference() != null) {
                opening.append(", gift reference ").append(copy.giftReference());
            }
            if (copy.account() != null) {
                opening.append(", while signed in as ").append(copy.account());
            }
            opening.append(", in ").append(language(language, copy.locale())).append(':');
        }
        String closing = fr(language) ? "Répondez à cet e-mail pour lui répondre." : "Reply to this email to answer them.";
        EmailMessage.Action onTheSite = new EmailMessage.Action(fr(language) ? "Le message est aussi sur le site" : "The message is also on the site",
                origin + "/admin/messages");
        String heading = fr(language) ? "Formulaire de contact" : "Contact form";
        return new EmailMessage(language, subject, subject, EmailMessage.Mark.NONE, heading, List.of(opening.toString(), closing), List.of(),
                null, onTheSite, null, null, null, null, null, null, copy.message());
    }
}
