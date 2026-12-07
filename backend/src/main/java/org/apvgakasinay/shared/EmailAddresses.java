package org.apvgakasinay.shared;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The one address rule of the whole server (contract/identity-and-security.md 2.1, openapi.yaml
 * {@code EmailAddress}, contract 0.13.1): only an address mail can be sent to. Before the "@" a
 * dot-atom of at most 64 characters, so no dot first, last or two in a row; after it a domain
 * name of two or more labels of letters, digits and hyphens, each 1 to 63 characters with no
 * hyphen first or last, the last label not all digits. No quoted part, address literal or display
 * name; ASCII only; 6 to 254 characters in all, counted in code points. Nothing is trimmed or
 * repaired.
 *
 * <p>Every reader of an address uses it: the identity requests, a guest gift's address for
 * updates, the contact form, the audit log's person filter, {@code POST /admin/staff} and the
 * operator commands that create an account. Each reader asks {@link #refusal} and gives its code
 * on the field with a message of its own: the length first ({@code too_short}, {@code too_long}),
 * then the form ({@code invalid_format}). Every address it accepts is one the mail library takes
 * as a recipient or a Reply-To (test 1.4c): {@code contract/tests/email-addresses.json} is the
 * shared list.
 */
public final class EmailAddresses {

    /** The shortest address accepted, in code points. */
    public static final int MIN_LENGTH = 6;
    /** The longest address accepted, in code points. */
    public static final int MAX_LENGTH = 254;

    /** Why an address is refused: the field code every reader gives, in the order they are checked. */
    public enum Refusal {
        /** Under {@link #MIN_LENGTH} code points. */
        TOO_SHORT("too_short"),
        /** Over {@link #MAX_LENGTH} code points. */
        TOO_LONG("too_long"),
        /** A length in range, but not the rule's form. */
        INVALID_FORMAT("invalid_format");

        private final String code;

        Refusal(String code) {
            this.code = code;
        }

        /** The field code of the 400 answer. */
        public String code() {
            return code;
        }
    }

    /** The contract's pattern, character for character (a test compares it with openapi.yaml). */
    static final String PATTERN = "^(?=[^@]{1,64}@)[A-Za-z0-9!#$%&'*+/=?^_`{|}~-]+(\\.[A-Za-z0-9!#$%&'*+/=?^_`{|}~-]+)*"
            + "@([A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?\\.)+(?![0-9]+$)[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?$";
    // matches() is always used, so the "$" that Java also matches before a final line break never lets one through.
    private static final Pattern FORM = Pattern.compile(PATTERN);

    private EmailAddresses() {
    }

    /**
     * An address's length as the contract counts it: in Unicode code points (I&S 2.1 "6 to 254
     * characters"; openapi.yaml's minLength and maxLength are JSON Schema lengths). A character
     * outside the Basic Multilingual Plane counts once, not as its two UTF-16 units.
     */
    public static int length(String value) {
        return value.codePointCount(0, value.length());
    }

    /** Whether the value has the form of an address this site accepts; its length is checked apart. */
    public static boolean wellFormed(String value) {
        return value != null && FORM.matcher(value).matches();
    }

    /**
     * Why the address is refused, or empty when it is accepted: under 6 code points
     * {@code too_short}, over 254 {@code too_long}, then a value that breaks the rule
     * {@code invalid_format}. Absence and a value that is not text are the reader's to answer.
     */
    public static Optional<Refusal> refusal(String value) {
        int length = length(value);
        if (length < MIN_LENGTH) {
            return Optional.of(Refusal.TOO_SHORT);
        }
        if (length > MAX_LENGTH) {
            return Optional.of(Refusal.TOO_LONG);
        }
        return wellFormed(value) ? Optional.empty() : Optional.of(Refusal.INVALID_FORMAT);
    }

    /** Whether the value is an address this site accepts: its length and its form. */
    public static boolean accepted(String value) {
        return value != null && refusal(value).isEmpty();
    }
}
