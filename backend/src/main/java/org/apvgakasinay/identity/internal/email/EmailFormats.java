package org.apvgakasinay.identity.internal.email;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.Currency;
import java.util.Locale;
import org.apvgakasinay.shared.Language;

/**
 * Amounts, dates and the masked address of contract/email.md 2.5 and 7.2.
 *
 * <p>An amount is formatted in its own currency, for the message's language, the way the site
 * formats money (currency style for en-US and fr-FR, no fraction when the amount is whole, the
 * currency's own fraction otherwise). No currency is written into a template: it comes with the
 * amount. Arithmetic is on integers of the currency's smallest unit; nothing is computed in
 * floating point.
 */
public final class EmailFormats {

    private EmailFormats() {
    }

    static Locale locale(Language language) {
        return language == Language.FR ? Locale.FRANCE : Locale.US;
    }

    /**
     * @param minorUnits the amount in the currency's smallest unit (cents for dollars and euros, whole francs for F CFA)
     * @param currency   the ISO 4217 code of the gift's currency
     */
    public static String money(long minorUnits, String currency, Language language) {
        Currency unit = Currency.getInstance(currency);
        int digits = Math.max(0, unit.getDefaultFractionDigits());
        BigDecimal value = BigDecimal.valueOf(minorUnits, digits);
        NumberFormat format = NumberFormat.getCurrencyInstance(locale(language));
        format.setCurrency(unit);
        boolean whole = value.stripTrailingZeros().scale() <= 0;
        format.setMinimumFractionDigits(whole ? 0 : digits);
        format.setMaximumFractionDigits(whole ? 0 : digits);
        return spaced(format.format(value), unit.getSymbol(locale(language)));
    }

    /**
     * The space a browser puts between a symbol made of letters and the digits that follow it
     * ({@code F CFA 60,000}, CLDR currency spacing), which Java's formatter leaves out
     * ({@code F CFA60,000}): emails show money as the site does (contract/currencies.md 1).
     */
    static String spaced(String formatted, String symbol) {
        int at = formatted.indexOf(symbol);
        int after = at + symbol.length();
        if (at >= 0 && !symbol.isEmpty() && Character.isLetter(symbol.charAt(symbol.length() - 1))
                && after < formatted.length() && Character.isDigit(formatted.charAt(after))) {
            return formatted.substring(0, after) + '\u00A0' + formatted.substring(after);
        }
        return formatted;
    }

    /** A calendar day in the message's language: "December 1, 2026", "1 décembre 2026". */
    public static String date(LocalDate day, Language language) {
        return day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale(language)));
    }

    /**
     * An address with only its first characters shown (contract/email.md 7.2, approved): the first
     * character of the local part, the first of the domain, and the last label of the domain.
     * {@code nadia@example.org} becomes {@code n•••@e•••.org}.
     */
    public static String masked(String address) {
        int at = address.lastIndexOf('@');
        if (at < 1 || at == address.length() - 1) {
            return "•••";
        }
        String local = address.substring(0, at);
        String domain = address.substring(at + 1);
        int dot = domain.lastIndexOf('.');
        String top = dot > 0 ? domain.substring(dot) : "";
        return local.charAt(0) + "•••@" + domain.charAt(0) + "•••" + top;
    }
}
