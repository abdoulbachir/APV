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
        if (!text.equals(text.strip()) || !Normalizer.isNormalized(text, Normalizer.Form.NFC) || hasControl(text) || NameCharacters.refused(text)) {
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
        return text.codePoints().anyMatch(point -> {
            int type = Character.getType(point);
            return type == Character.CONTROL || type == Character.LINE_SEPARATOR || type == Character.PARAGRAPH_SEPARATOR
                    || type == Character.SURROGATE || type == Character.UNASSIGNED;
        });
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
