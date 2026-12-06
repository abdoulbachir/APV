package org.apvgakasinay.identity.internal.email;

import org.apvgakasinay.shared.Language;

/**
 * The one frame every email shares (contract/email.md 2.5), written as an HTML part and a plain
 * text part that carry the same words in the same order.
 *
 * <p>The HTML is what mail clients render reliably: nested tables, styles inline, a system font
 * stack, nothing loaded from outside the message. The logo is the PNG attached inside the
 * message and named by {@code cid:}; the status mark is a character, not an image, so it shows
 * with images blocked. Every value is escaped; every link is checked to start with the
 * configured public origin before anything is written.
 */
public final class EmailLayout {

    /** The Content-ID of the logo attached to every message. */
    public static final String LOGO_CONTENT_ID = "apv-logo@apv-gakasinay";

    /** The Content-ID of a case picture attached to a case email (contract/case-administration.md 12.5). */
    public static final String PICTURE_CONTENT_ID = "case-picture@apv-gakasinay";
    public static final String SLOGAN = "SOLIDARITÉ · ENTRAIDE · IMPACT";
    public static final String NAME = "APV-GAKASINAY";

    // The logo's own colours and the site's green win over every other suggestion (2.5).
    static final String BLUE = "#0f6e99";
    static final String GOLD = "#f8a80f";
    static final String LEAF = "#55a52a";
    static final String NAVY = "#042747";
    static final String GREEN = "#087f5b";
    // Neutral greys, the implementation's choice, each readable on its background (contrast of at least 4.5 to 1).
    static final String PAGE = "#f5f6f3";
    static final String BORDER = "#e1e5e8";
    static final String PANEL = "#f3f5f7";
    static final String SECONDARY = "#4b5b69";
    static final String SUCCESS_BACKGROUND = "#e4f2e9";
    static final String NEUTRAL_BACKGROUND = "#e9edf1";
    static final String HEART_BACKGROUND = "#fdf3d8";
    static final String HEART = "#8a5a00";
    static final String FONT = "-apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, Helvetica, Arial, sans-serif";

    private EmailLayout() {
    }

    /** The footer's mission line (approved wording). */
    static String mission(Language language) {
        return language == Language.FR
                ? "Ensemble, soutenons les parents vulnérables et leurs familles au Niger."
                : "Together, supporting vulnerable parents and their families in Niger.";
    }

    /** The footer's contact line (approved wording), naming the configured Reply-To address. */
    static String contact(Language language, String replyTo) {
        return language == Language.FR
                ? "Des questions ? Répondez à cet e-mail ou contactez-nous à l'adresse " + replyTo + "."
                : "Questions? Reply to this email or write to " + replyTo + ".";
    }

    /** The plain text part. */
    public static String text(EmailMessage message, String origin, String replyTo) {
        checkLinks(message, origin);
        StringBuilder out = new StringBuilder();
        out.append(NAME).append("\n\n");
        out.append(message.heading()).append("\n\n");
        for (int i = 0; i < message.paragraphs().size(); i++) {
            out.append(message.paragraphs().get(i)).append("\n\n");
            if (i == 0 && message.quote() != null) {
                // Someone's own words, with their line breaks, set apart (site-administration.md 11).
                for (String line : message.quote().split("\n", -1)) {
                    out.append("> ").append(line).append('\n');
                }
                out.append('\n');
            }
        }
        for (EmailMessage.Row row : message.panel()) {
            out.append(row.label()).append(separator(message.language())).append(row.value()).append('\n');
        }
        if (!message.panel().isEmpty()) {
            out.append('\n');
        }
        if (message.primary() != null) {
            out.append(message.primary().label()).append(separator(message.language())).append(message.primary().url()).append('\n');
        }
        if (message.actionNote() != null) {
            out.append(message.actionNote()).append('\n');
        }
        if (message.secondary() != null) {
            out.append(message.secondary().label()).append(separator(message.language())).append(message.secondary().url()).append('\n');
        }
        if (message.primary() != null || message.secondary() != null) {
            out.append('\n');
        }
        if (message.notice() != null) {
            out.append(message.notice()).append("\n\n");
        }
        out.append("--\n");
        out.append(SLOGAN).append('\n');
        out.append(NAME).append('\n');
        out.append(mission(message.language())).append('\n');
        if (replyTo != null) {
            out.append(contact(message.language(), replyTo)).append('\n');
        }
        if (message.footerNote() != null) {
            out.append(message.footerNote()).append('\n');
        }
        if (message.footerLink() != null) {
            out.append(message.footerLink().label()).append(separator(message.language())).append(message.footerLink().url()).append('\n');
        }
        if (message.footerExtra() != null) {
            out.append(message.footerExtra().label()).append(separator(message.language())).append(message.footerExtra().url()).append('\n');
        }
        return out.toString();
    }

    /** ": " in English, " : " in French, as French typography writes it. */
    static String separator(Language language) {
        return language == Language.FR ? " : " : ": ";
    }

    /** The HTML part. */
    public static String html(EmailMessage message, String origin, String replyTo) {
        checkLinks(message, origin);
        Language language = message.language();
        StringBuilder out = new StringBuilder(8192);
        out.append("<!DOCTYPE html>\n<html lang=\"").append(language.tag()).append("\" xmlns=\"http://www.w3.org/1999/xhtml\">\n<head>\n")
                .append("<meta charset=\"UTF-8\">\n")
                .append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n")
                .append("<meta name=\"x-apple-disable-message-reformatting\">\n")
                // The message is designed light, with a logo on white; clients that darken messages are asked not to.
                .append("<meta name=\"color-scheme\" content=\"light\">\n<meta name=\"supported-color-schemes\" content=\"light\">\n")
                .append("<title>").append(escape(message.subject())).append("</title>\n")
                // Only what is not essential: a narrower padding on small screens. Everything essential is inline.
                .append("<style>@media only screen and (max-width:620px){.apv-pad{padding-left:20px!important;padding-right:20px!important}"
                        + ".apv-heading{font-size:22px!important}}</style>\n")
                .append("</head>\n<body style=\"margin:0;padding:0;background-color:").append(PAGE).append(";\">\n");
        // The preview text: shown by mail clients beside the subject, hidden in the message.
        out.append("<div style=\"display:none;font-size:1px;line-height:1px;max-height:0;max-width:0;opacity:0;overflow:hidden;mso-hide:all;\">")
                .append(escape(message.preview())).append("</div>\n");
        out.append("<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" style=\"background-color:")
                .append(PAGE).append(";\"><tr><td align=\"center\" style=\"padding:24px 12px;\">\n");
        out.append("<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" style=\"max-width:600px;background-color:#ffffff;border:1px solid ")
                .append(BORDER).append(";border-radius:12px;\">\n");

        // Header: the logo, centred, with white space around it, and the three-colour divider beneath.
        out.append("<tr><td align=\"center\" style=\"padding:28px 24px 22px 24px;\">")
                .append("<img src=\"cid:").append(LOGO_CONTENT_ID).append("\" width=\"300\" height=\"100\" alt=\"").append(NAME)
                // 300 pixels wide at most and narrower when the screen is (E5 of the email review): a percentage width lets the
                // table cell shrink below the image's own width. Clients that ignore CSS (Outlook for Windows) use width="300".
                .append("\" style=\"display:block;width:100%;max-width:300px;height:auto;margin:0 auto;border:0;outline:none;text-decoration:none;\">")
                .append("</td></tr>\n");
        out.append("<tr><td style=\"padding:0;\"><table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\"><tr>")
                .append(segment(BLUE)).append(segment(GOLD)).append(segment(LEAF)).append("</tr></table></td></tr>\n");

        out.append("<tr><td class=\"apv-pad\" style=\"padding:32px 40px 8px 40px;font-family:").append(FONT).append(";\">\n");
        if (message.mark() != EmailMessage.Mark.NONE) {
            // The sign-up email's envelope (owner decision of 2026-12-01) shares the success mark's pale green circle.
            boolean success = message.mark() == EmailMessage.Mark.SUCCESS || message.mark() == EmailMessage.Mark.ENVELOPE;
            boolean heart = message.mark() == EmailMessage.Mark.HEART;
            String symbol = switch (message.mark()) {
                case SUCCESS -> "&#10003;";
                // U+2665 with U+FE0E: the text presentation, in a warm brown on pale yellow (contrast above 4.5 to 1).
                case HEART -> "&#9829;&#65038;";
                // U+2709 with U+FE0E: the text presentation, drawn in the circle's green rather than as a coloured emoji.
                case ENVELOPE -> "&#9993;&#65038;";
                default -> "i";
            };
            out.append("<table role=\"presentation\" align=\"center\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" style=\"margin:0 auto 18px auto;\"><tr>")
                    .append("<td width=\"56\" height=\"56\" align=\"center\" valign=\"middle\" style=\"width:56px;height:56px;border-radius:28px;background-color:")
                    .append(heart ? HEART_BACKGROUND : success ? SUCCESS_BACKGROUND : NEUTRAL_BACKGROUND).append(";color:")
                    .append(heart ? HEART : success ? GREEN : NAVY)
                    .append(";font-size:28px;line-height:56px;font-weight:bold;font-family:").append(FONT).append(";\" aria-hidden=\"true\">")
                    .append(symbol).append("</td></tr></table>\n");
        }
        out.append("<h1 class=\"apv-heading\" style=\"margin:0 0 16px 0;text-align:center;color:").append(NAVY)
                .append(";font-size:26px;line-height:1.3;font-weight:700;font-family:").append(FONT).append(";\">")
                .append(escape(message.heading())).append("</h1>\n");
        for (int i = 0; i < message.paragraphs().size(); i++) {
            out.append("<p style=\"margin:0 0 14px 0;text-align:center;color:").append(NAVY)
                    .append(";font-size:16px;line-height:1.6;font-family:").append(FONT).append(";\">")
                    .append(escape(message.paragraphs().get(i))).append("</p>\n");
            if (i == 0 && message.quote() != null) {
                // Someone's own words as a block of their own: escaped line by line, never markup, the line breaks kept.
                out.append("<div style=\"margin:0 0 18px 0;padding:14px 18px;text-align:left;background-color:").append(PANEL)
                        .append(";border-radius:8px;color:").append(NAVY).append(";font-size:15px;line-height:1.6;font-family:").append(FONT)
                        .append(";word-break:break-word;overflow-wrap:anywhere;\">");
                String[] lines = message.quote().split("\n", -1);
                for (int line = 0; line < lines.length; line++) {
                    if (line > 0) {
                        out.append("<br>");
                    }
                    out.append(escape(lines[line]));
                }
                out.append("</div>\n");
            }
        }

        if (message.picture() != null) {
            // The case picture, attached and named by cid:, with its description; it narrows with the screen as the logo does.
            out.append("<p style=\"margin:4px 0 16px 0;text-align:center;\"><img src=\"cid:").append(PICTURE_CONTENT_ID).append("\" width=\"")
                    .append(message.picture().width()).append("\" alt=\"").append(escape(message.picture().alt()))
                    .append("\" style=\"display:block;width:100%;max-width:").append(message.picture().width())
                    .append("px;height:auto;margin:0 auto;border:0;border-radius:8px;outline:none;text-decoration:none;\"></p>\n");
        }
        if (!message.panel().isEmpty()) {
            out.append("<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" style=\"margin:12px 0 20px 0;background-color:")
                    .append(PANEL).append(";border-radius:8px;\">\n");
            boolean first = true;
            for (EmailMessage.Row row : message.panel()) {
                String top = first ? "16px" : "6px";
                out.append("<tr><td valign=\"top\" style=\"padding:").append(top).append(" 12px 6px 20px;color:").append(SECONDARY)
                        .append(";font-size:14px;line-height:1.5;font-family:").append(FONT).append(";white-space:nowrap;\">")
                        .append(escape(row.label())).append("</td>")
                        .append("<td valign=\"top\" style=\"padding:").append(top).append(" 20px 6px 0;text-align:right;color:")
                        .append(row.prominent() ? GREEN : NAVY).append(";font-size:").append(row.prominent() ? "20px" : "14px")
                        .append(";line-height:1.5;font-weight:").append(row.prominent() ? "700" : "600")
                        .append(";font-family:").append(FONT).append(";word-break:break-word;overflow-wrap:anywhere;\">")
                        .append(escape(row.value())).append("</td></tr>\n");
                first = false;
            }
            out.append("<tr><td colspan=\"2\" style=\"height:10px;line-height:10px;font-size:10px;\">&nbsp;</td></tr>\n</table>\n");
        }

        if (message.primary() != null) {
            out.append("<table role=\"presentation\" align=\"center\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" style=\"margin:8px auto 14px auto;\"><tr>")
                    .append("<td align=\"center\" style=\"border-radius:8px;background-color:").append(GREEN).append(";\">")
                    .append("<a href=\"").append(escape(message.primary().url())).append("\" style=\"display:inline-block;padding:14px 28px;")
                    .append("font-family:").append(FONT).append(";font-size:16px;font-weight:700;line-height:1.2;color:#ffffff;text-decoration:none;border-radius:8px;\">")
                    .append(escape(message.primary().label())).append("</a></td></tr></table>\n");
        }
        if (message.actionNote() != null) {
            out.append("<p style=\"margin:0 0 18px 0;text-align:center;color:").append(SECONDARY)
                    .append(";font-size:13px;line-height:1.5;font-family:").append(FONT).append(";\">")
                    .append(escape(message.actionNote())).append("</p>\n");
        }
        if (message.secondary() != null) {
            out.append("<p style=\"margin:0 0 20px 0;text-align:center;font-size:15px;line-height:1.5;font-family:").append(FONT).append(";\">")
                    .append("<a href=\"").append(escape(message.secondary().url())).append("\" style=\"color:").append(BLUE)
                    .append(";text-decoration:underline;\">").append(escape(message.secondary().label())).append("</a></p>\n");
        }
        if (message.notice() != null) {
            out.append("<p style=\"margin:8px 0 20px 0;text-align:center;color:").append(SECONDARY)
                    .append(";font-size:13px;line-height:1.5;font-family:").append(FONT).append(";\">")
                    .append(escape(message.notice())).append("</p>\n");
        }
        out.append("</td></tr>\n");

        // Footer, separated by a subtle rule.
        out.append("<tr><td class=\"apv-pad\" style=\"padding:0 40px;\"><table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\">")
                .append("<tr><td style=\"border-top:1px solid ").append(BORDER).append(";font-size:1px;line-height:1px;\">&nbsp;</td></tr></table></td></tr>\n");
        out.append("<tr><td class=\"apv-pad\" align=\"center\" style=\"padding:20px 40px 28px 40px;font-family:").append(FONT).append(";\">\n")
                .append("<p style=\"margin:0 0 8px 0;color:").append(NAVY).append(";font-size:12px;letter-spacing:2px;font-weight:700;\">")
                .append(escape(SLOGAN)).append("</p>\n")
                .append("<p style=\"margin:0 0 4px 0;color:").append(NAVY).append(";font-size:14px;font-weight:700;\">").append(NAME).append("</p>\n")
                .append("<p style=\"margin:0 0 10px 0;color:").append(SECONDARY).append(";font-size:13px;line-height:1.5;\">")
                .append(escape(mission(language))).append("</p>\n");
        if (replyTo != null) {
            out.append("<p style=\"margin:0 0 10px 0;color:").append(SECONDARY).append(";font-size:13px;line-height:1.5;\">")
                    .append(escape(contact(language, replyTo))).append("</p>\n");
        }
        if (message.footerNote() != null) {
            out.append("<p style=\"margin:0 0 6px 0;color:").append(SECONDARY).append(";font-size:13px;line-height:1.5;\">")
                    .append(escape(message.footerNote())).append("</p>\n");
        }
        if (message.footerLink() != null) {
            out.append("<p style=\"margin:0;font-size:13px;line-height:1.5;\"><a href=\"").append(escape(message.footerLink().url()))
                    .append("\" style=\"color:").append(SECONDARY).append(";text-decoration:underline;\">")
                    .append(escape(message.footerLink().label())).append("</a>");
            if (message.footerExtra() != null) {
                out.append(" &middot; <a href=\"").append(escape(message.footerExtra().url())).append("\" style=\"color:").append(SECONDARY)
                        .append(";text-decoration:underline;\">").append(escape(message.footerExtra().label())).append("</a>");
            }
            out.append("</p>\n");
        }
        out.append("</td></tr>\n</table>\n</td></tr></table>\n</body>\n</html>\n");
        return out.toString();
    }

    private static String segment(String colour) {
        return "<td width=\"33%\" height=\"4\" style=\"height:4px;line-height:4px;font-size:4px;background-color:" + colour + ";\">&nbsp;</td>";
    }

    /** Every link of a message starts with the configured public origin followed by a path (2.5). */
    static void checkLinks(EmailMessage message, String origin) {
        for (EmailMessage.Action action : new EmailMessage.Action[] {message.primary(), message.secondary(), message.footerLink(), message.footerExtra()}) {
            if (action != null && !action.url().startsWith(origin + "/")) {
                throw new IllegalStateException("a link of an email does not start with the configured public origin");
            }
        }
    }

    /** Escapes text for HTML content and attribute values. */
    public static String escape(String value) {
        StringBuilder out = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                case '\'' -> out.append("&#39;");
                default -> out.append(c);
            }
        }
        return out.toString();
    }
}
