package org.apvgakasinay.money;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.apvgakasinay.identity.Browser;
import org.apvgakasinay.support.MailCatcher;
import org.junit.jupiter.api.Test;

/**
 * Currencies 7.2 to 7.4 (contract/tests/currency-acceptance.md; contract/currencies.md 8): the
 * amount handed over in "help delivered" is in F CFA, followed, for a reader whose latest
 * standing gift to the case was in another currency, by about as much in that currency at the
 * current rate. USD at 600, EUR at 655.957.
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
        Map<String, Object> report = new java.util.LinkedHashMap<>(reportOf(code, amount, details));
        report.put("updatesEmail", address);
        Reported gift = reported(post(visitor(), "/api/donations", body(report), key()));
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

    /** The "help delivered" email to an address, its spaces made plain. */
    private String helpDelivered(String address) {
        outboxWorker.sendDue();
        for (int attempt = 0; attempt < 50; attempt++) {
            List<MailCatcher.Mail> found = MailCatcher.to(address).stream().filter(mail -> mail.subject().contains("reached the family")).toList();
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
        throw new AssertionError("no help-delivered email to " + address);
    }

    @Test
    void cu7_2_cu7_3_aDonorInDollarsReadsAboutAsMuchInDollars_aDonorInFCfaReadsFCfaOnly() {
        MailCatcher.clear();
        rates();
        String code = published(false);
        // $1,200 at 600: 720,000 F CFA.
        gift(code, dollars, 120_000, "600", "dollar.guest@example.org");
        gift(code, details(), 1_000, null, "franc.guest@example.org");
        delivered(code, 720_000);
        advance(Duration.ofMinutes(31));
        assertThat(helpDelivered("dollar.guest@example.org")).contains("F CFA 720,000, about $1,200, was handed over to the family.");
        assertThat(helpDelivered("franc.guest@example.org")).contains("F CFA 720,000 was handed over to the family.").doesNotContain("about");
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
        assertThat(helpDelivered("both.guest@example.org")).contains("F CFA 720,000, about €1,098, was handed over to the family.");
        assertThat(helpDelivered("refunded.guest@example.org")).contains("F CFA 720,000, about $1,200, was handed over to the family.");
    }
}
