package org.apvgakasinay.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The arithmetic of contract/currencies.md 3.1, 4.3 and 4.4, on exact decimals. */
class RatesTest {

    private static BigDecimal rate(String text) {
        return Rates.parse(text).orElseThrow();
    }

    @Test
    void c3_1_aRateIsWrittenInItsShortestFormAndComparedAsANumber() {
        assertThat(Rates.written(rate("600.0000"))).isEqualTo("600");
        assertThat(Rates.written(rate("655.9570"))).isEqualTo("655.957");
        assertThat(Rates.written(rate("1000"))).isEqualTo("1000");
        assertThat(Rates.written(new BigDecimal("600.0000"))).isEqualTo("600");
        assertThat(Rates.same(rate("600"), rate("600.0000"))).isTrue();
        assertThat(Rates.same(rate("600"), rate("600.0001"))).isFalse();
    }

    @Test
    void c3_1_theFormAndTheBounds() {
        for (String wrong : List.of("600.12345", "655,957", "-600", "", " 600", "6e2", "12345678", ".5", "600.")) {
            assertThat(Rates.parse(wrong)).as(wrong).isEmpty();
        }
        for (String out : List.of("0", "99.9999", "10000.0001", "1234567")) {
            assertThat(Rates.withinBounds(rate(out))).as(out).isFalse();
        }
        for (String in : List.of("100", "600", "655.957", "10000", "10000.0000")) {
            assertThat(Rates.withinBounds(rate(in))).as(in).isTrue();
        }
    }

    @Test
    void c3_8_countingRoundsToTheNearestFrancHalvesUp() {
        assertThat(Rates.counted(8246, 2, rate("600"))).isEqualTo(49_476);
        assertThat(Rates.counted(1, 2, rate("600"))).isEqualTo(6);
        // 6.55957
        assertThat(Rates.counted(1, 2, rate("655.957"))).isEqualTo(7);
        // 6.5: halves go up
        assertThat(Rates.counted(1, 2, rate("650"))).isEqualTo(7);
        assertThat(Rates.counted(10_000, 2, rate("655.957"))).isEqualTo(65_596);
        // 19.67871
        assertThat(Rates.counted(3, 2, rate("655.957"))).isEqualTo(20);
        assertThat(Rates.counted(50_000, 0, BigDecimal.ONE)).isEqualTo(50_000);
    }

    @Test
    void c4_3_correctionsAreRoundedOnTheRunningTotal() {
        // €0.03 at 655.957 counts 20; one cent at a time removes 7, 6, 7.
        assertThat(removals(3, rate("655.957"))).containsExactly(7L, 6L, 7L);
    }

    @Test
    void c4_6_oneCentAtATimeRemovesExactlyWhatWasCountedAndAtLeastOneFrancEachTime() {
        for (String text : List.of("655.957", "600", "650", "100", "100.0001", "10000", "333.3333")) {
            BigDecimal rate = rate(text);
            for (long cents : List.of(1L, 2L, 3L, 16L, 20L, 99L, 101L, 1234L)) {
                List<Long> removed = removals(cents, rate);
                assertThat(removed).as(text + " " + cents).hasSize((int) cents).allMatch(each -> each >= 1);
                assertThat(removed.stream().mapToLong(Long::longValue).sum()).as(text + " " + cents).isEqualTo(Rates.counted(cents, 2, rate));
            }
        }
        // The two gifts of test 4.6.
        assertThat(Rates.counted(20, 2, rate("655.957"))).isEqualTo(131);
        assertThat(Rates.counted(16, 2, rate("655.957"))).isEqualTo(105);
    }

    @Test
    void c4_4_unevenCorrectionsNeverPassWhatWasCounted() {
        BigDecimal rate = rate("655.957");
        long gift = 8246;
        long corrected = 0;
        long removed = 0;
        for (long amount : List.of(1L, 999L, 3333L, 7L, 3906L)) {
            removed += Rates.removed(corrected, removed, amount, 2, rate);
            corrected += amount;
            assertThat(removed).isLessThanOrEqualTo(Rates.counted(gift, 2, rate));
        }
        assertThat(corrected).isEqualTo(gift);
        assertThat(removed).isEqualTo(Rates.counted(gift, 2, rate));
    }

    @Test
    void c8_convertedIntoWholeUnitsHalvesUp() {
        assertThat(Rates.converted(720_000, rate("600"))).isEqualTo(1_200);
        // 1097.62
        assertThat(Rates.converted(720_000, rate("655.957"))).isEqualTo(1_098);
        // 82.46, 82.50, 82.80 (test 5.5)
        assertThat(Rates.converted(50_000, rate("606.35"))).isEqualTo(82);
        assertThat(Rates.converted(50_000, rate("606.0606"))).isEqualTo(83);
        assertThat(Rates.converted(50_000, rate("603.8647"))).isEqualTo(83);
    }

    private static List<Long> removals(long cents, BigDecimal rate) {
        List<Long> removed = new ArrayList<>();
        long corrected = 0;
        long total = 0;
        for (long i = 0; i < cents; i++) {
            long now = Rates.removed(corrected, total, 1, 2, rate);
            removed.add(now);
            corrected += 1;
            total += now;
        }
        return removed;
    }
}
