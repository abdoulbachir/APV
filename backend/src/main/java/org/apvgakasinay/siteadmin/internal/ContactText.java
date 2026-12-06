package org.apvgakasinay.siteadmin.internal;

import java.util.regex.Matcher;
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
     * A candidate tracking code: five groups of four characters of the code's alphabet (DL 5),
     * case ignored, separated by a dash, a space or nothing. From a given start there is at most
     * one way to read it.
     */
    private static final String SYMBOL = "[0-9A-HJKMNP-TV-Za-hjkmnp-tv-z]";
    private static final Pattern TRACKING_CODE = Pattern.compile(SYMBOL + "{4}(?:[- ]?" + SYMBOL + "{4}){4}");

    /** A letter or a digit, whichever plane it is in. */
    private static final Pattern LETTER_OR_DIGIT = Pattern.compile("[\\p{L}\\p{N}]");

    private ContactText() {
    }

    /**
     * Whether the text holds a whole tracking code anywhere: a candidate standing alone, with no
     * letter or digit right before or right after it (SI 4.1, D11), so a longer number or token is
     * not one. The characters around it are read as whole code points: a regular expression's
     * lookbehind sees one UTF-16 unit, half of a letter outside the Basic Multilingual Plane (the
     * M8 re-check's R1). Every start is tried, so a candidate that does not stand alone never hides
     * a code that starts inside it or after it.
     */
    public static boolean holdsTrackingCode(String text) {
        Matcher candidate = TRACKING_CODE.matcher(text);
        int from = 0;
        while (candidate.find(from)) {
            if (standsAlone(text, candidate.start(), candidate.end())) {
                return true;
            }
            from = candidate.start() + 1;
        }
        return false;
    }

    private static boolean standsAlone(String text, int start, int end) {
        return (start == 0 || !letterOrDigit(text.codePointBefore(start)))
                && (end == text.length() || !letterOrDigit(text.codePointAt(end)));
    }

    /** A lone surrogate is its own code point here, neither a letter nor a digit. */
    private static boolean letterOrDigit(int point) {
        return LETTER_OR_DIGIT.matcher(Character.toString(point)).matches();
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
