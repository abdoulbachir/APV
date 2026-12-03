package org.apvgakasinay.identity.internal.email;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.apvgakasinay.shared.Language;
import org.junit.jupiter.api.Test;

/** Amounts, dates and masked addresses of contract/email.md 2.5 and 7.2. */
class EmailFormatsTest {

    @Test
    void usDollarsAsTheSiteFormatsThem() {
        assertThat(EmailFormats.money(5000, "USD", Language.EN)).isEqualTo("$50");
        assertThat(EmailFormats.money(5050, "USD", Language.EN)).isEqualTo("$50.50");
        assertThat(EmailFormats.money(123456789, "USD", Language.EN)).isEqualTo("$1,234,567.89");
        // French: the amount, a no-break space, the symbol, as Intl writes it for fr-FR.
        assertThat(EmailFormats.money(5000, "USD", Language.FR)).matches("50[\\u00a0\\u202f]\\$US");
        assertThat(EmailFormats.money(5050, "USD", Language.FR)).matches("50,50[\\u00a0\\u202f]\\$US");
    }

    @Test
    void noCurrencyIsWrittenIntoATemplate_anotherOneFormatsByItsOwnRules() {
        // XOF has no minor unit: 25000 is 25,000 francs.
        assertThat(EmailFormats.money(25000, "XOF", Language.EN)).contains("25,000").doesNotContain("$");
        assertThat(EmailFormats.money(25000, "XOF", Language.FR)).matches("25[\\u00a0\\u202f]000.*").doesNotContain("$");
    }

    /** contract/currencies.md 1: "F CFA 60,000" / "60 000 F CFA", as Intl.NumberFormat writes them, spaces included. */
    @Test
    void fCfaAsTheSiteFormatsIt_withASpaceBetweenTheSymbolAndTheDigits() {
        assertThat(EmailFormats.money(60000, "XOF", Language.EN)).isEqualTo("F\u202FCFA\u00A060,000");
        assertThat(EmailFormats.money(60000, "XOF", Language.FR)).isEqualTo("60\u202F000\u00A0F\u202FCFA");
        assertThat(EmailFormats.money(49476, "XOF", Language.EN)).isEqualTo("F\u202FCFA\u00A049,476");
        // A symbol of signs keeps touching the digits; one after them is untouched.
        assertThat(EmailFormats.money(8246, "USD", Language.EN)).isEqualTo("$82.46");
        assertThat(EmailFormats.money(7500, "EUR", Language.EN)).isEqualTo("€75");
        assertThat(EmailFormats.money(7500, "EUR", Language.FR)).isEqualTo("75\u00A0€");
        assertThat(EmailFormats.spaced("F CFA60,000", "F CFA")).isEqualTo("F CFA\u00A060,000");
        assertThat(EmailFormats.spaced("60 000 F CFA", "F CFA")).isEqualTo("60 000 F CFA");
        assertThat(EmailFormats.spaced("$50", "$")).isEqualTo("$50");
    }

    @Test
    void datesInTheMessagesLanguage() {
        assertThat(EmailFormats.date(LocalDate.of(2026, 12, 1), Language.EN)).isEqualTo("December 1, 2026");
        assertThat(EmailFormats.date(LocalDate.of(2026, 12, 1), Language.FR)).isEqualTo("1 décembre 2026");
    }

    @Test
    void theMaskedAddressShowsTwoLettersAndTheTopLevelDomain() {
        assertThat(EmailFormats.masked("nadia@example.org")).isEqualTo("n•••@e•••.org");
        assertThat(EmailFormats.masked("x@mail.example.co.uk")).isEqualTo("x•••@m•••.uk");
        assertThat(EmailFormats.masked("broken")).isEqualTo("•••");
    }
}
