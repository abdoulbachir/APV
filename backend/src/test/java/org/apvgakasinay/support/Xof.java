package org.apvgakasinay.support;

/**
 * An amount of FCFA as an English email writes it (contract/currencies.md 1, 0.11.1): the number
 * with its grouping, a no-break space, then FCFA in one word, as the site writes it.
 */
public final class Xof {

    private Xof() {
    }

    /** {@code en("4,500")} is "4,500 FCFA" with the no-break space an email has. */
    public static String en(String digits) {
        return digits + "\u00A0FCFA";
    }
}
