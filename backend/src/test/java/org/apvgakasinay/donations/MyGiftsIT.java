package org.apvgakasinay.donations;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apvgakasinay.identity.Browser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * Sections 1 and 2 of contract/tests/account-acceptance.md: a signed-in person's own gifts
 * (contract/donor-accounts.md 2) and claiming a guest gift with its tracking code (3). Test names
 * start with the scenario they cover ({@code m1_4_...} is scenario 1.4).
 */
@ExtendWith(OutputCaptureExtension.class)
class MyGiftsIT extends DonationIntegration {

    private static final String MINE = "/api/me/donations";
    private static final String CLAIM = "/api/me/donations/claim";

    /** A donor signed in in their own browser reports a gift, which is linked to the account. */
    private Reported reportAs(Browser donor, String caseCode, long amount, String details, Map<String, Object> display) {
        Map<String, Object> report = reportOf(caseCode, amount, details);
        if (display != null) {
            report.put("display", display);
        }
        return reported(post(donor, "/api/donations", body(report), key()));
    }

    private Browser.Answer claim(Browser browser, String trackingCode) {
        return browser.post(CLAIM, body(map("trackingCode", trackingCode)));
    }

    private Browser.Answer mine(Browser browser) {
        return browser.get(MINE);
    }

    private List<String> references(Browser.Answer answer) {
        List<String> references = new ArrayList<>();
        answer.json().get("items").forEach(item -> references.add(item.get("reference").asText()));
        return references;
    }

    // ------------------------------------------------------------------ 1. my gifts

    @Test
    void m1_1_m1_2_theGiftsReportedWhileSignedInNewestFirstAndNoOneElses() {
        String details = zelle();
        Browser donor = donor("sample.donor@example.org");
        Reported first = reportAs(donor, "HELP-901", 2500, details, null);
        advance(java.time.Duration.ofMinutes(5));
        Reported second = reportAs(donor, "FUND", 4000, details, null);
        Reported guest = report("HELP-901", 1000, details);
        Browser other = donor("other.donor@example.org");
        Reported others = reportAs(other, "HELP-901", 700, details, null);

        Browser.Answer answer = mine(donor);
        assertThat(answer.status()).as(answer.body()).isEqualTo(200);
        assertValid("MyDonationPage", answer);
        assertThat(references(answer)).containsExactly(second.reference(), first.reference());
        assertThat(answer.json().at("/items/0/linkedBy").asText()).isEqualTo("report");
        assertThat(answer.json().at("/items/0/state").asText()).isEqualTo("reported");
        assertThat(answer.json().get("totalItems").asLong()).isEqualTo(2);
        assertThat(references(mine(other))).containsExactly(others.reference());
        assertThat(answer.body()).doesNotContain(guest.reference()).doesNotContain(others.reference());
    }

    @Test
    void m1_3_m1_5_eachStateWithItsCorrectionsAndHowItIsListed() {
        String details = zelle();
        Staff owner = owner();
        Browser donor = donor("sample.donor@example.org");
        Reported confirmed = reportAs(donor, "HELP-901", 5000, details, map("mode", "named", "publicName", "Sample Shown"));
        advance(java.time.Duration.ofMinutes(1));
        Reported rejected = reportAs(donor, "HELP-904", 3000, details, null);
        String confirmedId = confirm(owner, confirmed, "HELP-901", 5000).get("id").asText();
        assertThat(post(owner.browser(), "/api/admin/donations/" + confirmedId + "/refunds",
                body(map("amount", 2000, "refundedOn", TODAY, "note", "The donor asked for it back.")), key()).status()).isEqualTo(200);
        assertThat(owner.browser().post("/api/admin/donations/" + giftId(rejected.reference()) + "/reject",
                body(map("reason", "not_received"))).status()).isEqualTo(200);

        JsonNode items = mine(donor).json().get("items");
        JsonNode rejectedItem = items.get(0);
        assertThat(rejectedItem.get("state").asText()).isEqualTo("rejected");
        assertThat(rejectedItem.get("rejectionReason").asText()).isEqualTo("not_received");
        assertThat(rejectedItem.get("listing").isNull()).isTrue();
        JsonNode confirmedItem = items.get(1);
        assertThat(confirmedItem.get("state").asText()).isEqualTo("confirmed");
        assertThat(confirmedItem.get("confirmedAmount").asLong()).isEqualTo(5000);
        assertThat(confirmedItem.get("confirmedCaseCode").asText()).isEqualTo("HELP-901");
        assertThat(confirmedItem.get("netAmount").asLong()).isEqualTo(3000);
        assertThat(confirmedItem.at("/corrections/0/kind").asText()).isEqualTo("refund");
        assertThat(confirmedItem.at("/corrections/0/amount").asLong()).isEqualTo(2000);
        assertThat(confirmedItem.get("listing").asText()).isEqualTo("named");

        // "Show less" (DL 8.4) is what the list shows afterwards.
        assertThat(owner.browser().post("/api/admin/donations/" + confirmedId + "/listing", body(map("listing", "anonymous"))).status())
                .isEqualTo(200);
        assertThat(mine(donor).json().at("/items/1/listing").asText()).isEqualTo("anonymous");
    }

    @Test
    void m1_4_nothingAboutAPersonOrTheStaff(CapturedOutput output) {
        String details = zelle();
        Staff owner = owner();
        Browser donor = donor("sample.donor@example.org");
        Map<String, Object> report = reportOf("HELP-901", 5000, details);
        report.put("payerName", "Zephyrine Payerquist");
        report.put("contact", "zephyrine.contact@example.org");
        report.put("paymentReference", "ZL-77441199");
        report.put("display", map("mode", "named", "publicName", "Zephyrine Shownname"));
        Reported gift = reported(post(donor, "/api/donations", body(report), key()));
        confirm(owner, gift, "HELP-901", 5000);

        Browser.Answer answer = mine(donor);
        assertValid("MyDonationPage", answer);
        for (String secret : List.of("Payerquist", "zephyrine.contact", "ZL-77441199", "Shownname", gift.trackingCode(),
                "Sample Staff", "acc_", "don_")) {
            assertThat(answer.body()).as(secret).doesNotContain(secret);
        }
        assertThat(output.getAll()).doesNotContain(gift.trackingCode());
    }

    @Test
    void m1_6_titlesInTheLanguageAskedForAndTheFundsOwn() {
        String details = zelle();
        Browser donor = donor("sample.donor@example.org");
        reportAs(donor, "FUND", 1000, details, null);
        advance(java.time.Duration.ofMinutes(1));
        reportAs(donor, "HELP-901", 1000, details, null);
        donor.extraHeaders.put("Accept-Language", "fr");
        Browser.Answer french = mine(donor);
        donor.extraHeaders.put("Accept-Language", "en");
        Browser.Answer english = mine(donor);
        donor.extraHeaders.remove("Accept-Language");
        assertThat(french.header("Content-Language")).isEqualTo("fr");
        assertThat(french.header("Vary")).contains("Accept-Language");
        assertThat(english.header("Content-Language")).isEqualTo("en");
        String titleEn = publicCase("HELP-901").at("/case/title").asText();
        assertThat(english.json().at("/items/0/caseTitle").asText()).isEqualTo(titleEn);
        assertThat(english.json().at("/items/1/caseTitle").asText()).isEqualTo("General fund");
        assertThat(french.json().at("/items/1/caseTitle").asText()).isEqualTo("Fonds général");
        assertThat(french.json().at("/items/0/caseTitle").asText()).isNotEqualTo(titleEn);
    }

    @Test
    void m1_7_m1_8_m1_9_pagesTheWrongStatesAndNeverStored() {
        Browser donor = donor("sample.donor@example.org");
        for (String query : List.of("?pageSize=0", "?pageSize=49", "?page=0")) {
            Browser.Answer answer = donor.get(MINE + query);
            assertError(answer, 400, "validation_error");
            assertThat(answer.fieldCode()).isEqualTo("out_of_range");
        }
        assertThat(donor.get(MINE + "?pageSize=abc").fieldCode()).isEqualTo("invalid_type");
        Browser.Answer empty = mine(donor);
        assertThat(empty.json().get("items")).isEmpty();
        assertThat(empty.json().get("totalPages").asLong()).isEqualTo(1);
        assertThat(empty.header("ETag")).isNull();
        assertError(browser().get(MINE), 401, "unauthenticated");
        assertError(visitor().get(MINE), 401, "unauthenticated");
        assertError(pending(owner()).get(MINE), 401, "mfa_required");
        // HEAD as GET, no other method.
        assertThat(donor.send("PUT", MINE, null, null, donor.token).status()).isEqualTo(405);
    }

    // ------------------------------------------------------------------ 2. claiming a guest gift

    @Test
    void m2_1_m2_2_m2_9_aGuestGiftClaimedWithItsCodeAndTheCodeStillWorks() {
        String details = zelle();
        Reported gift = report("HELP-901", 2500, details);
        Browser statusPage = visitor();
        Browser.Answer before = status(statusPage, gift.trackingCode());

        Browser donor = donor("sample.donor@example.org");
        Browser.Answer claimed = claim(donor, gift.trackingCode());
        assertThat(claimed.status()).as(claimed.body()).isEqualTo(200);
        assertValid("MyDonation", claimed);
        assertThat(claimed.json().get("reference").asText()).isEqualTo(gift.reference());
        assertThat(claimed.json().get("linkedBy").asText()).isEqualTo("claim");
        assertThat(references(mine(donor))).containsExactly(gift.reference());

        Browser.Answer again = claim(donor, gift.trackingCode());
        assertThat(again.status()).isEqualTo(200);
        assertThat(again.body()).isEqualTo(claimed.body());
        assertThat(count("select count(*) from audit_event where event_type = 'donation.claimed'")).isEqualTo(1);

        Browser.Answer after = status(statusPage, gift.trackingCode());
        assertThat(after.status()).isEqualTo(200);
        assertThat(after.body()).isEqualTo(before.body());
    }

    @Test
    void m2_3_m2_4_aGiftLinkedToAnotherAccountIsRefusedWithoutSayingWhose() {
        String details = zelle();
        Reported guest = report("HELP-901", 2500, details);
        Browser first = donor("first.donor@example.org");
        assertThat(claim(first, guest.trackingCode()).status()).isEqualTo(200);
        Browser second = donor("second.donor@example.org");
        Browser.Answer refused = claim(second, guest.trackingCode());
        assertError(refused, 409, "donation_already_linked");
        assertThat(refused.body()).doesNotContain("first.donor").doesNotContain("acc_");
        assertThat(references(mine(first))).containsExactly(guest.reference());
        assertThat(mine(second).json().get("items")).isEmpty();

        Reported reportedSignedIn = reportAs(first, "FUND", 1000, details, null);
        assertError(claim(second, reportedSignedIn.trackingCode()), 409, "donation_already_linked");
        assertThat(count("select count(*) from audit_event where event_type = 'donation.claim_refused'")).isEqualTo(2);
    }

    @Test
    void m2_5_aWrongAMalformedAndAnUnknownCodeAreAnsweredAsTheStatusPageAnswersThem() {
        String details = zelle();
        Reported gift = report("HELP-901", 2500, details);
        Browser donor = donor("sample.donor@example.org");
        String wrong = gift.trackingCode().substring(0, 10) + (gift.trackingCode().charAt(10) == 'A' ? 'B' : 'A') + gift.trackingCode().substring(11);
        for (String code : List.of(wrong, "7K4M-2QXD", "ZZZZ-ZZZZ-ZZZZ-ZZZZ-ZZZZ", "not a code at all")) {
            assertError(claim(donor, code), 404, "donation_not_found");
            // The same answer as the status page gives the same code.
            assertError(status(visitor(), code), 404, "donation_not_found");
        }
        assertThat(mine(donor).json().get("items")).isEmpty();
        assertFieldError(claim(donor, null), "trackingCode", "required");
        assertFieldError(donor.post(CLAIM, body(map("trackingCode", gift.trackingCode(), "accountId", "acc_7Yk2mQ9xT1bLw4RmN8cYp3"))),
                "accountId", "unknown_field");
    }

    @Test
    void m2_6_nothingIsLinkedBecauseANameOrAnAddressMatches() {
        String details = zelle();
        Map<String, Object> report = reportOf("HELP-901", 2500, details);
        report.put("payerName", "Sample Person");
        report.put("contact", "sample.donor@example.org");
        report.put("display", map("mode", "named", "publicName", "Sample Person"));
        Browser guest = visitor();
        reported(post(guest, "/api/donations", body(report), key()));
        Browser donor = donor("sample.donor@example.org");
        assertThat(mine(donor).json().get("items")).isEmpty();
    }

    @Test
    void m2_7_twoAccountsClaimingAtOnceOneWins() {
        String details = zelle();
        Reported gift = report("HELP-901", 2500, details);
        Browser first = donor("first.donor@example.org");
        Browser second = donor("second.donor@example.org");
        List<Integer> statuses = together(List.of(() -> claim(first, gift.trackingCode()).status(), () -> claim(second, gift.trackingCode()).status()));
        assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        assertThat(count("select count(*) from donation where account_id is not null")).isEqualTo(1);
    }

    @Test
    void m2_8_aReversedGiftAndItsReentryAreClaimedTogether() {
        String details = zelle();
        Staff owner = owner();
        Reported gift = report("HELP-904", 5000, details);
        String original = confirm(owner, gift, "HELP-904", 5000).get("id").asText();
        assertThat(post(owner.browser(), "/api/admin/donations/" + original + "/reversals",
                body(map("amount", 5000, "reason", "wrong_case", "note", "Wrong case.")), key()).status()).isEqualTo(200);
        Map<String, Object> entry = map("caseCode", "FUND", "amount", 5000, "receivedOn", TODAY, "method", map("id", "zelle"),
                "payerName", "Sample Donor", "display", map("mode", "anonymous"), "note", "Replaces the wrong case.", "reentryOf", original);
        Browser.Answer entered = post(owner.browser(), "/api/admin/donations", body(entry), key());
        assertThat(entered.status()).as(entered.body()).isEqualTo(201);

        Browser donor = donor("sample.donor@example.org");
        Browser.Answer claimed = claim(donor, gift.trackingCode());
        assertThat(claimed.status()).as(claimed.body()).isEqualTo(200);
        // The payment as it stands now: the re-entry, for the fund.
        assertThat(claimed.json().get("reentryOf").asText()).isEqualTo(gift.reference());
        assertThat(claimed.json().get("caseCode").asText()).isEqualTo("FUND");
        assertThat(claimed.json().get("reportedAmount").isNull()).isTrue();
        Browser.Answer list = mine(donor);
        assertThat(list.json().get("totalItems").asLong()).isEqualTo(2);
        assertThat(count("select count(*) from donation where linked_by = 'claim'")).isEqualTo(2);
    }

    @Test
    void m2_10_m2_12_wrongCodesAreCountedPerReferenceWithStatusLookupsAndPerAccount() {
        String details = zelle();
        Reported gift = report("HELP-901", 2500, details);
        String wrong = gift.reference() + "-ZZZZ-ZZZZ-ZZZZ";
        Browser donor = donor("sample.donor@example.org");
        // Ten wrong codes for the reference, by status lookups and claims from many addresses: the eleventh is refused.
        for (int i = 0; i < 10; i++) {
            Browser.Answer answer = i % 2 == 0 ? status(visitor(), wrong) : claimFromNewAddress(donor, wrong);
            assertThat(answer.status()).as(answer.body()).isEqualTo(404);
        }
        Browser.Answer limited = claimFromNewAddress(donor, gift.trackingCode());
        assertError(limited, 429, "rate_limited");
        assertThat(limited.header("Retry-After")).isNotBlank();

        // Per account: ten wrong claims on ten different references, each from its own address.
        Browser other = donor("other.donor@example.org");
        for (int i = 0; i < 10; i++) {
            Reported someone = report("HELP-901", 100 + i, details);
            assertThat(claimFromNewAddress(other, someone.reference() + "-ZZZZ-ZZZZ-ZZZZ").status()).isEqualTo(404);
        }
        Reported fresh = report("FUND", 900, details);
        assertError(claimFromNewAddress(other, fresh.trackingCode()), 429, "rate_limited");
    }

    private Browser.Answer claimFromNewAddress(Browser donor, String code) {
        String address = donor.address;
        donor.address = "10.200." + (int) (Math.random() * 250) + "." + (int) (Math.random() * 250);
        try {
            return claim(donor, code);
        } finally {
            donor.address = address;
        }
    }

    @Test
    void m2_11_claimsShareTheStatusLookupsCounterOfTheAddress() {
        String details = zelle();
        Reported gift = report("HELP-901", 2500, details);
        Browser donor = donor("sample.donor@example.org");
        for (int i = 0; i < 10; i++) {
            Browser lookup = visitor();
            lookup.address = donor.address;
            assertThat(status(lookup, gift.trackingCode()).status()).isEqualTo(200);
        }
        assertError(claim(donor, gift.trackingCode()), 429, "rate_limited");
        assertThat(count("select count(*) from donation where account_id is not null")).isZero();
    }

    @Test
    void m2_13_aPendingSessionAStaleTokenAndAnotherOrigin() {
        String details = zelle();
        Reported gift = report("HELP-901", 2500, details);
        assertError(pending(owner()).post(CLAIM, body(map("trackingCode", gift.trackingCode()))), 401, "mfa_required");
        Browser donor = donor("sample.donor@example.org");
        assertError(donor.post(CLAIM, body(map("trackingCode", gift.trackingCode())), "stale-token-of-nothing-at-all"), 403, "csrf_invalid");
        donor.extraHeaders.put("Origin", "https://elsewhere.example");
        assertError(claim(donor, gift.trackingCode()), 403, "forbidden");
        donor.extraHeaders.remove("Origin");
        assertThat(count("select count(*) from donation where account_id is not null")).isZero();
    }

    @Test
    void m2_14_neitherTheCodeNorTheBodyReachesTheLogOrTheAuditLog(CapturedOutput output) {
        String details = zelle();
        Reported gift = report("HELP-901", 2500, details);
        Browser donor = donor("sample.donor@example.org");
        assertThat(claim(donor, gift.trackingCode()).status()).isEqualTo(200);
        assertThat(claim(donor, gift.reference() + "-ZZZZ-ZZZZ-ZZZZ").status()).isEqualTo(404);
        assertThat(output.getAll()).doesNotContain(gift.trackingCode()).doesNotContain(donor.storedSessionId());
        String tail = gift.trackingCode().substring(10);
        assertThat(count("select count(*) from audit_event where details::text like '%" + tail + "%'")).isZero();
    }
}
