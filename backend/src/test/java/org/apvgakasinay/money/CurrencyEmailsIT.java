package org.apvgakasinay.money;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.apvgakasinay.identity.Browser;
import org.apvgakasinay.support.MailCatcher;
import org.junit.jupiter.api.Test;

/**
 * Currencies 7.2 to 7.5 (contract/tests/currency-acceptance.md; contract/currencies.md 8): the
 * amount handed over in "help delivered" is in FCFA, followed, for a reader whose latest
 * standing gift to the case was in another currency, by about as much in that currency at the
 * current rate; "Your gifts" is what stands of what the reader paid, in each currency, then the
 * FCFA in brackets. USD at 600, EUR at 655.957. Every email read here is also checked for the
 * spelling of FCFA (7.6, {@link MailCatcher}).
 */
class CurrencyEmailsIT extends MoneyIntegration {

    private String dollars;
    private String euros;

    private void rates() {
        Browser.Answer set = setRate(theOwner(), "USD", "600");
        assertThat(set.status()).as(set.body()).isEqualTo(200);
        dollars = method("wave", 2, "USD");
        euros = method("paypal", 3, "EUR");
    }

    /** A guest's gift by a method, confirmed at the method currency's rate; its identifier is returned. */
    private String gift(String code, String details, long amount, String expectedRate, String address) {
        return gift(code, details, amount, expectedRate, address, "en");
    }

    /** The same, reported in a language: the language of the gift's emails (contract/email.md 2.5). */
    private String gift(String code, String details, long amount, String expectedRate, String address, String language) {
        Browser guest = browser();
        guest.extraHeaders.put("Accept-Language", language);
        guest.csrf();
        Map<String, Object> report = new java.util.LinkedHashMap<>(reportOf(code, amount, details));
        report.put("updatesEmail", address);
        Reported gift = reported(post(guest, "/api/donations", body(report), key()));
        Map<String, Object> confirmation = new java.util.LinkedHashMap<>(confirmationOf(code, amount));
        if (expectedRate != null) {
            confirmation.put("expectedRate", expectedRate);
        }
        Browser.Answer answer = post(theOwner().browser(), "/api/admin/donations/" + giftId(gift.reference()) + "/confirm", body(confirmation),
                key());
        assertThat(answer.status()).as(answer.body()).isEqualTo(200);
        return answer.json().get("id").asText();
    }

    private void delivered(String code, long amount) {
        disbursed(theOwner(), code, amount);
        Browser.Answer delivered = theOwner().browser().post("/api/admin/cases/" + code + "/deliver",
                body(map("handoverText", null, "useHandoverPhoto", false, "handoverPhotoAlt", null)));
        assertThat(delivered.status()).as(delivered.body()).isEqualTo(200);
    }

    private void refunded(String giftId, long amount) {
        Browser.Answer refund = post(theOwner().browser(), "/api/admin/donations/" + giftId + "/refunds",
                body(map("amount", amount, "refundedOn", TODAY, "note", "The donor asked for part of it back.")), key());
        assertThat(refund.status()).as(refund.body()).isEqualTo(200);
    }

    /** The "help delivered" email to an address, its spaces made plain. */
    private String helpDelivered(String address) {
        return mail(address, "reached the family", "est arrivée à la famille");
    }

    /** The "collection ended" email to an address, its spaces made plain. */
    private String collectionEnded(String address) {
        return mail(address, "collection for", "reached its goal", "collecte pour", "a atteint son objectif");
    }

    /** The one email to an address whose subject has one of these, its spaces made plain. */
    private String mail(String address, String... subjects) {
        outboxWorker.sendDue();
        for (int attempt = 0; attempt < 50; attempt++) {
            List<MailCatcher.Mail> found = MailCatcher.to(address).stream()
                    .filter(mail -> java.util.Arrays.stream(subjects).anyMatch(mail.subject()::contains)).toList();
            if (!found.isEmpty()) {
                assertThat(found).hasSize(1);
                return found.get(0).text().replace('\u00A0', ' ').replace('\u202F', ' ');
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(interrupted);
            }
        }
        throw new AssertionError("no email about " + String.join(" or ", subjects) + " to " + address);
    }

    /** The line of an email's text that starts with a label. */
    private static String line(String text, String label) {
        return text.lines().map(String::strip).filter(line -> line.startsWith(label)).findFirst()
                .orElseThrow(() -> new AssertionError("no \"" + label + "\" in the email"));
    }

    @Test
    void cu7_2_cu7_3_aDonorInDollarsReadsAboutAsMuchInDollars_aDonorInFCfaReadsFCfaOnly() {
        MailCatcher.clear();
        rates();
        String code = published(false);
        // $1,200 at 600: 720,000 FCFA.
        gift(code, dollars, 120_000, "600", "dollar.guest@example.org");
        gift(code, details(), 1_000, null, "franc.guest@example.org");
        delivered(code, 720_000);
        advance(Duration.ofMinutes(31));
        assertThat(helpDelivered("dollar.guest@example.org")).contains("720,000 FCFA, about $1,200, was handed over to the family.");
        assertThat(helpDelivered("franc.guest@example.org")).contains("720,000 FCFA was handed over to the family.").doesNotContain("about");
    }

    @Test
    void cu7_4_theCurrencyIsTheLatestStandingGifts() {
        MailCatcher.clear();
        rates();
        // Dollars, then euros: euros. 720,000 ÷ 655.957 = 1,097.63.
        String both = published(false);
        gift(both, dollars, 120_000, "600", "both.guest@example.org");
        advance(Duration.ofSeconds(5));
        gift(both, euros, 1_000, "655.957", "both.guest@example.org");
        delivered(both, 720_000);
        // Dollars, then euros refunded in full: dollars again.
        String refunded = published(false);
        gift(refunded, dollars, 120_000, "600", "refunded.guest@example.org");
        advance(Duration.ofSeconds(5));
        String euroGift = gift(refunded, euros, 1_000, "655.957", "refunded.guest@example.org");
        Browser.Answer refund = post(theOwner().browser(), "/api/admin/donations/" + euroGift + "/refunds",
                body(map("amount", 1_000, "refundedOn", TODAY, "note", "The donor asked for it back.")), key());
        assertThat(refund.status()).as(refund.body()).isEqualTo(200);
        delivered(refunded, 720_000);
        advance(Duration.ofMinutes(31));
        assertThat(helpDelivered("both.guest@example.org")).contains("720,000 FCFA, about €1,098, was handed over to the family.");
        assertThat(helpDelivered("refunded.guest@example.org")).contains("720,000 FCFA, about $1,200, was handed over to the family.");
    }

    /**
     * 7.5, in English and French, in "collection ended" and "help delivered": $82.46 at 600 less $20
     * refunded is $62.46, counting 49,476 - 12,000 = 37,476 FCFA; with 50,000 FCFA beside it,
     * 87,476 FCFA; FCFA alone has no brackets.
     */
    @Test
    void cu7_5_yourGifts_inEachCurrencyPaid_thenTheFcfaInBrackets() {
        MailCatcher.clear();
        rates();
        String code = published(false);
        for (String language : List.of("en", "fr")) {
            refunded(gift(code, dollars, 8_246, "600", "dollar." + language + "@example.org", language), 2_000);
            refunded(gift(code, dollars, 8_246, "600", "both." + language + "@example.org", language), 2_000);
            gift(code, details(), 50_000, null, "both." + language + "@example.org", language);
            gift(code, details(), 50_000, null, "franc." + language + "@example.org", language);
        }
        Browser.Answer ended = postEmpty(theOwner(), "/api/admin/cases/" + code + "/end-collection");
        assertThat(ended.status()).as(ended.body()).isEqualTo(200);
        advance(Duration.ofMinutes(31));
        assertYourGifts(this::collectionEnded);
        delivered(code, 100_000);
        advance(Duration.ofMinutes(31));
        assertYourGifts(this::helpDelivered);
    }

    private void assertYourGifts(java.util.function.Function<String, String> email) {
        assertThat(line(email.apply("dollar.en@example.org"), "Your gifts")).isEqualTo("Your gifts: $62.46 (37,476 FCFA)");
        assertThat(line(email.apply("both.en@example.org"), "Your gifts")).isEqualTo("Your gifts: 50,000 FCFA and $62.46 (87,476 FCFA)");
        assertThat(line(email.apply("franc.en@example.org"), "Your gifts")).isEqualTo("Your gifts: 50,000 FCFA");
        assertThat(line(email.apply("dollar.fr@example.org"), "Vos dons")).isEqualTo("Vos dons : 62,46 $US (37 476 FCFA)");
        assertThat(line(email.apply("both.fr@example.org"), "Vos dons")).isEqualTo("Vos dons : 50 000 FCFA et 62,46 $US (87 476 FCFA)");
        assertThat(line(email.apply("franc.fr@example.org"), "Vos dons")).isEqualTo("Vos dons : 50 000 FCFA");
    }
}
