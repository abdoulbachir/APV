package org.apvgakasinay.siteadmin.internal;

import java.util.regex.Pattern;
import org.apvgakasinay.shared.TextRules;

/**
 * What a contact message may not contain (contract/site-administration.md 4.1, D10, D11): a
 * payment card number, and a whole tracking code, the secret that shows a gift's status (DL 5).
 * The rules err toward refusing; the page says why and how to write a long number (4.2). Neither
 * is ever stored, logged or echoed.
 */
public final class ContactText {

    /**
     * A tracking code: five groups of four characters of the code's alphabet (DL 5), case ignored,
     * separated by a dash, a space or nothing, standing alone: not preceded or followed by a
     * letter or a digit, so a longer number or token is not one.
     */
    private static final String SYMBOL = "[0-9A-HJKMNP-TV-Za-hjkmnp-tv-z]";
    private static final Pattern TRACKING_CODE = Pattern.compile(
            "(?<![\\p{L}\\p{N}])" + SYMBOL + "{4}(?:[- ]?" + SYMBOL + "{4}){4}(?![\\p{L}\\p{N}])");

    private ContactText() {
    }

    /** Whether the text holds a whole tracking code anywhere. */
    public static boolean holdsTrackingCode(String text) {
        return TRACKING_CODE.matcher(text).find();
    }

    /**
     * Whether the text holds a payment card number anywhere: any 13 to 19 digits in a row, single
     * spaces or dashes between digits ignored, with a valid check digit, looked for from every
     * starting digit and at every length.
     */
    public static boolean holdsCardNumber(String text) {
        StringBuilder run = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= '0' && c <= '9') {
                run.append(c);
                continue;
            }
            boolean joins = (c == ' ' || c == '-') && run.length() > 0 && i + 1 < text.length()
                    && text.charAt(i + 1) >= '0' && text.charAt(i + 1) <= '9';
            if (joins) {
                continue;
            }
            if (cardIn(run)) {
                return true;
            }
            run.setLength(0);
        }
        return cardIn(run);
    }

    private static boolean cardIn(CharSequence digits) {
        for (int start = 0; start + 13 <= digits.length(); start++) {
            for (int length = 13; length <= 19 && start + length <= digits.length(); length++) {
                if (TextRules.isCardNumber(digits.subSequence(start, start + length).toString())) {
                    return true;
                }
            }
        }
        return false;
    }
}
