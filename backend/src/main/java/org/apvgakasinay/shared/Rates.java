package org.apvgakasinay.shared;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Exchange rates and counting in F CFA (contract/currencies.md 3.1, 4.3, 4.4). A rate is how
 * many F CFA one unit of a currency counts for, an exact decimal: never a floating-point number.
 * Every amount is an integer of its currency's minor unit; F CFA has none.
 */
public final class Rates {

    /** The kept currency (CU 2). */
    public static final String KEPT = "XOF";

    /** The form of a rate in a request: at most 7 digits before the point and 4 after it (CU 3.1). */
    private static final Pattern FORM = Pattern.compile("^[0-9]{1,7}(\\.[0-9]{1,4})?$");

    private static final BigDecimal LOWEST = BigDecimal.valueOf(100);
    private static final BigDecimal HIGHEST = BigDecimal.valueOf(10_000);

    private Rates() {
    }

    /** The minor unit of one of the three currencies: none for F CFA, cents for the other two (CU 1). */
    public static int minorUnit(String currency) {
        return KEPT.equals(currency) ? 0 : 2;
    }

    /** A rate as a request writes it, or empty when its form is wrong. Bounds are not checked here. */
    public static Optional<BigDecimal> parse(String text) {
        if (text == null || !FORM.matcher(text).matches()) {
            return Optional.empty();
        }
        return Optional.of(new BigDecimal(text));
    }

    /** From 100 to 10,000 inclusive (CU 3.1): one cent then always counts at least one franc. */
    public static boolean withinBounds(BigDecimal rate) {
        return rate.compareTo(LOWEST) >= 0 && rate.compareTo(HIGHEST) <= 0;
    }

    /** Two rates are the same when they are the same number: "600" equals "600.0000" (CU 3.1). */
    public static boolean same(BigDecimal one, BigDecimal other) {
        return one.compareTo(other) == 0;
    }

    /** The shortest form, as the server always writes a rate: "655.957", "600" (CU 3.1). */
    public static String written(BigDecimal rate) {
        if (rate == null) {
            return null;
        }
        BigDecimal shortest = rate.stripTrailingZeros();
        return (shortest.scale() < 0 ? shortest.setScale(0) : shortest).toPlainString();
    }

    /**
     * What an amount of a currency counts for in F CFA: {@code minor ÷ 10^minorUnit × rate},
     * rounded to the nearest whole franc, halves up (CU 4.3). $82.46 at 600 counts 49,476.
     */
    public static long counted(long minor, int minorUnit, BigDecimal rate) {
        return BigDecimal.valueOf(minor).movePointLeft(minorUnit).multiply(rate).setScale(0, RoundingMode.HALF_UP).longValueExact();
    }

    /**
     * What a correction removes in F CFA (CU 4.4): the running total rounded, less what the
     * earlier corrections removed. With the bounds of 3.1 this is at least 1, and over all the
     * corrections of a gift it never exceeds what the gift counted for.
     *
     * @param correctedBefore the gift's corrections before this one, in its own currency
     * @param removedBefore   what they removed in F CFA
     * @param amount          this correction, in the gift's currency
     */
    public static long removed(long correctedBefore, long removedBefore, long amount, int minorUnit, BigDecimal rate) {
        return counted(correctedBefore + amount, minorUnit, rate) - removedBefore;
    }

    /** An amount of F CFA in whole units of another currency, rounded halves up: what "about $1,200" says (CU 6.2, 8). */
    public static long converted(long xof, BigDecimal rate) {
        return BigDecimal.valueOf(xof).divide(rate, 0, RoundingMode.HALF_UP).longValueExact();
    }
}
