package org.apvgakasinay.shared;

import java.text.Normalizer;

/**
 * The rule of a name (contract/donation-lifecycle.md 3.3), for a module that reads one outside
 * the donations module's request reader: a profile picture's description follows it
 * (contract/donor-accounts.md 6.2). Unicode NFC, no control character, no surrounding white space,
 * no character that changes the direction of text or shows as nothing ({@link NameCharacters}),
 * and never a payment card number, which is refused first and never echoed. A refused value is
 * never repaired.
 */
public final class TextRules {

    private TextRules() {
    }

    /**
     * Checks one name-like text value and returns it unchanged.
     *
     * @param field the field as the error names it, for example {@code description.text}
     */
    public static String name(String field, Object value, int min, int max) {
        if (value == null) {
            throw ApiException.invalid(field, "required", field + " is required");
        }
        if (!(value instanceof String text)) {
            throw ApiException.invalid(field, "invalid_type", field + " must be text");
        }
        if (isCardNumber(text.strip())) {
            throw ApiException.invalid(field, "card_number", field + " looks like a payment card number, which this site never accepts");
        }
        int length = text.codePointCount(0, text.length());
        if (length == 0) {
            throw ApiException.invalid(field, "required", field + " is required");
        }
        if (outerWhiteSpace(text) || !Normalizer.isNormalized(text, Normalizer.Form.NFC) || hasControl(text) || NameCharacters.refused(text)) {
            throw ApiException.invalid(field, "invalid_format", field + " has surrounding white space, control or invisible characters, or is not normalized");
        }
        if (length < min) {
            throw ApiException.invalid(field, "too_short", field + " is too short");
        }
        if (length > max) {
            throw ApiException.invalid(field, "too_long", field + " is too long");
        }
        return text;
    }

    private static boolean hasControl(String text) {
        return hasControl(text, false);
    }

    /**
     * Whether a text holds a control character (a line break allowed where {@code lines}), a line or
     * paragraph separator (U+2028, U+2029), a lone surrogate or a code point Unicode has not assigned.
     * The check of every text the donations module reads (DL 3.3), and of the operator's payment
     * methods, which are held to the same checks as the screens (contract 0.12.1).
     */
    public static boolean hasControl(String text, boolean lines) {
        return text.codePoints().anyMatch(point -> {
            if (lines && point == '\n') {
                return false;
            }
            int type = Character.getType(point);
            return type == Character.CONTROL || type == Character.LINE_SEPARATOR || type == Character.PARAGRAPH_SEPARATOR
                    || type == Character.SURROGATE || type == Character.UNASSIGNED;
        });
    }

    /**
     * The rule of a display name and of an identity check (contract 0.12.1: identity-and-security.md
     * 2.1, super-administration.md 4.7): no white space at either end, and no control character, a
     * line break and a tab included, nor the line and paragraph separators U+2028 and U+2029. A lone
     * surrogate is not text and cannot be stored, so it is refused too. Unlike {@link #name}, no
     * Unicode NFC and no card-number check: the contract gives neither to these two fields. From
     * contract 0.13.0 also the name rule (site-administration.md 6.1): no character that changes
     * the direction of text or shows as nothing ({@link NameCharacters}). The length is the
     * caller's to check.
     */
    public static boolean plainLine(String text) {
        if (text.isEmpty()) {
            return true;
        }
        if (outerWhiteSpace(text)) {
            return false;
        }
        if (NameCharacters.refused(text)) {
            return false;
        }
        return text.codePoints().noneMatch(point -> {
            int type = Character.getType(point);
            return type == Character.CONTROL || type == Character.LINE_SEPARATOR || type == Character.PARAGRAPH_SEPARATOR
                    || type == Character.SURROGATE;
        });
    }

    /**
     * Whether a text begins or ends with white space as Unicode counts it: the one test of every
     * "no white space at either end" rule (the M8 review's F4, the owner's decision of 2026-12-06).
     * Java's {@code String.strip()} misses the no-break spaces U+00A0, U+2007 and U+202F; this
     * counts them, with every other space separator, U+2028 and U+2029, and the white-space
     * control characters (a tab, a line break).
     */
    public static boolean outerWhiteSpace(String text) {
        return !text.isEmpty() && (whiteSpace(text.codePointAt(0)) || whiteSpace(text.codePointBefore(text.length())));
    }

    /** White space as Unicode counts it: Java's, and every space separator, the no-break spaces included. */
    private static boolean whiteSpace(int point) {
        return Character.isWhitespace(point) || Character.isSpaceChar(point);
    }

    /**
     * What an operator command keeps of a typed answer (contract 0.12.1, the backend review's R1):
     * the space characters at either end are removed, as the screens trim what is typed. A tab, a
     * NUL or any other character at an end stays, so a value that still breaks a rule is refused,
     * never repaired.
     */
    public static String trimSpaces(String typed) {
        int start = 0;
        int end = typed.length();
        while (start < end && Character.getType(typed.codePointAt(start)) == Character.SPACE_SEPARATOR) {
            start += Character.charCount(typed.codePointAt(start));
        }
        while (end > start && Character.getType(typed.codePointBefore(end)) == Character.SPACE_SEPARATOR) {
            end -= Character.charCount(typed.codePointBefore(end));
        }
        return typed.substring(start, end);
    }

    /** 13 to 19 digits once spaces and dashes are removed, with a valid check digit. */
    public static boolean isCardNumber(String text) {
        String digits = text.replace(" ", "").replace("-", "");
        if (digits.length() < 13 || digits.length() > 19) {
            return false;
        }
        int sum = 0;
        boolean twice = false;
        for (int i = digits.length() - 1; i >= 0; i--) {
            char c = digits.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
            int digit = c - '0';
            if (twice) {
                digit *= 2;
                if (digit > 9) {
                    digit -= 9;
                }
            }
            sum += digit;
            twice = !twice;
        }
        return sum % 10 == 0;
    }
}
