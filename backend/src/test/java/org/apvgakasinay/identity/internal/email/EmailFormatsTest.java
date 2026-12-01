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
        // XOF has no minor unit: 25000 is 25,000 francs. Ready for the payment-screens milestone; not in the contract yet.
        assertThat(EmailFormats.money(25000, "XOF", Language.EN)).contains("25,000").doesNotContain("$");
        assertThat(EmailFormats.money(25000, "XOF", Language.FR)).matches("25[\\u00a0\\u202f]000.*").doesNotContain("$");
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
