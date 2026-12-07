package org.apvgakasinay.identity.internal.email;

import java.util.List;
import org.apvgakasinay.shared.Language;

/**
 * What one email says, in the parts of the shared frame of contract/email.md 2.5. Every part but
 * the header and the footer is optional. Values are plain text: the layout escapes them, and
 * nothing here is ever inserted as markup.
 *
 * @param subject     the subject line, in the message's language
 * @param preview     the short preview text most mail clients show beside the subject
 * @param mark        the status mark above the heading
 * @param heading     the heading
 * @param paragraphs  the message: one or two short paragraphs
 * @param panel       the information panel's rows, or empty
 * @param primary     the button, or null
 * @param secondary   the text link under it, or null
 * @param notice      discreet small text, or null
 * @param footerLink  the footer's link for this recipient (preferences or opt-out), or null
 * @param actionNote  a short line under the button, or null (the sign-up email's "this link expires in 24 hours")
 * @param picture     a case picture attached inline above the panel (contract/case-administration.md 12.5), or null
 * @param footerNote  why the email came, in the footer (CA 12.2), or null
 * @param footerExtra a second footer link, or null
 * @param quote       someone's own words, shown as a block of their own after the first paragraph
 *                    with their line breaks (the organisers' copy of a contact message,
 *                    contract/site-administration.md 11), or null
 */
public record EmailMessage(Language language, String subject, String preview, Mark mark, String heading, List<String> paragraphs,
                           List<Row> panel, Action primary, Action secondary, String notice, Action footerLink, String actionNote,
                           Picture picture, String footerNote, Action footerExtra, String quote) {

    /** A message with no quoted block. */
    public EmailMessage(Language language, String subject, String preview, Mark mark, String heading, List<String> paragraphs,
                        List<Row> panel, Action primary, Action secondary, String notice, Action footerLink, String actionNote,
                        Picture picture, String footerNote, Action footerExtra) {
        this(language, subject, preview, mark, heading, paragraphs, panel, primary, secondary, notice, footerLink, actionNote, picture, footerNote,
                footerExtra, null);
    }

    /** A message with no case picture and no footer note. */
    public EmailMessage(Language language, String subject, String preview, Mark mark, String heading, List<String> paragraphs,
                        List<Row> panel, Action primary, Action secondary, String notice, Action footerLink, String actionNote) {
        this(language, subject, preview, mark, heading, paragraphs, panel, primary, secondary, notice, footerLink, actionNote, null, null, null, null);
    }

    public EmailMessage {
        paragraphs = List.copyOf(paragraphs);
        panel = List.copyOf(panel);
    }

    /** A message with no line under the button. */
    public EmailMessage(Language language, String subject, String preview, Mark mark, String heading, List<String> paragraphs,
                        List<Row> panel, Action primary, Action secondary, String notice, Action footerLink) {
        this(language, subject, preview, mark, heading, paragraphs, panel, primary, secondary, notice, footerLink, null);
    }

    /** Never the words or the links of a message: a link carries a token (2.6). */
    @Override
    public String toString() {
        return "EmailMessage[not shown]";
    }

    /**
     * A case picture sent inside the message, its thumbnail, never a link to the site (CA 12.5).
     *
     * @param contentType {@code image/jpeg} or {@code image/png}
     */
    public record Picture(byte[] bytes, String contentType, String alt, int width, int height) {

        @Override
        public String toString() {
            return "Picture[not shown]";
        }
    }

    /** The mark above the heading. */
    public enum Mark {
        /** A check in a pale green circle. */
        SUCCESS,
        /** An envelope in a pale green circle: the sign-up email only (owner decision of 2026-12-01). */
        ENVELOPE,
        /** A neutral sign in a pale grey circle, for notices and refusals. */
        NEUTRAL,
        /** A heart in a pale yellow circle: the new-case email (owner's sample, M4A-review.md). */
        HEART,
        NONE
    }

    /** One label and value of the information panel. {@code prominent} sets the value large, in the site's green (an amount). */
    public record Row(String label, String value, boolean prominent) {

        @Override
        public String toString() {
            return "Row[not shown]";
        }
    }

    /** A labelled link. The address is always one the layout checks against the configured public origin. */
    public record Action(String label, String url) {

        @Override
        public String toString() {
            return "Action[not shown]";
        }
    }
}
