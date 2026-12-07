package org.apvgakasinay.shared;

import java.util.regex.Pattern;

/**
 * The one address rule of the whole server (contract/identity-and-security.md 2.1, openapi.yaml
 * {@code EmailAddress}, contract 0.13.1): only an address mail can be sent to. Before the "@" a
 * dot-atom of at most 64 characters, so no dot first, last or two in a row; after it a domain
 * name of two or more labels of letters, digits and hyphens, each 1 to 63 characters with no
 * hyphen first or last, the last label not all digits. No quoted part, address literal or display
 * name; ASCII only; 6 to 254 characters in all. Nothing is trimmed or repaired.
 *
 * <p>Every reader of an address uses it: the identity requests, a guest gift's address for
 * updates, the contact form, the audit log's person filter, {@code POST /admin/staff} and the
 * operator commands that create an account. Each reader checks the length first with its own
 * field code ({@code too_short}, {@code too_long}), then {@link #wellFormed}, refused with
 * {@code invalid_format}. Every address it accepts is one the mail library takes as a recipient
 * or a Reply-To (test 1.4c): {@code contract/tests/email-addresses.json} is the shared list.
 */
public final class EmailAddresses {

    /** The shortest address accepted. */
    public static final int MIN_LENGTH = 6;
    /** The longest address accepted. */
    public static final int MAX_LENGTH = 254;

    /** The contract's pattern, character for character (a test compares it with openapi.yaml). */
    static final String PATTERN = "^(?=[^@]{1,64}@)[A-Za-z0-9!#$%&'*+/=?^_`{|}~-]+(\\.[A-Za-z0-9!#$%&'*+/=?^_`{|}~-]+)*"
            + "@([A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?\\.)+(?![0-9]+$)[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?$";
    // matches() is always used, so the "$" that Java also matches before a final line break never lets one through.
    private static final Pattern FORM = Pattern.compile(PATTERN);

    private EmailAddresses() {
    }

    /** Whether the value has the form of an address this site accepts; its length is checked apart. */
    public static boolean wellFormed(String value) {
        return value != null && FORM.matcher(value).matches();
    }

    /** Whether the value is an address this site accepts: its length and its form. */
    public static boolean accepted(String value) {
        return value != null && value.length() >= MIN_LENGTH && value.length() <= MAX_LENGTH && wellFormed(value);
    }
}
