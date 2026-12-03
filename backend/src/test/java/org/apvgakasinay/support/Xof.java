package org.apvgakasinay.support;

/**
 * An amount of F CFA as an email writes it (contract/currencies.md 1): in English
 * {@code F CFA 4,500}, the symbol's own narrow no-break space and a no-break space before the
 * digits, as a browser's {@code Intl.NumberFormat} gives it.
 */
public final class Xof {

    private Xof() {
    }

    /** {@code en("4,500")} is "F CFA 4,500" with the spaces an email has. */
    public static String en(String digits) {
        return "F\u202FCFA\u00A0" + digits;
    }
}
