package org.apvgakasinay.donations;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apvgakasinay.identity.Browser;
import org.apvgakasinay.support.MailCatcher;
import org.junit.jupiter.api.Test;

/**
 * Currencies (contract/currencies.md, "CU"; contract/tests/currency-acceptance.md): the rates, the
 * methods' currencies, counting in F CFA at confirmation and manual entry, corrections rounded on
 * the running total, the new fields and the confirmation email. Test names start with the
 * identifier of the scenario they cover, {@code cu3_1_...} for 3.1. Unless a test says otherwise,
 * USD is at 600 and EUR at 655.957, as the acceptance list assumes.
 */
class CurrencyIT extends DonationIntegration {

    private static final String CURRENCIES = "/api/currencies";
    private static final String GIFTS = "/api/admin/donations";
    private static final String GUEST = "currency.guest@example.org";

    @org.springframework.beans.factory.annotation.Autowired
    private org.apvgakasinay.donations.internal.GiftEmails giftEmails;

    private Staff owner;

    private Staff theOwner() {
        if (owner == null) {
            owner = owner();
        }
        return owner;
    }

    /** USD at a rate, set by the owner. */
    private void usd(String rate) {
        Browser.Answer answer = setRate(theOwner(), "USD", rate);
        assertThat(answer.status()).as(answer.body()).isEqualTo(200);
    }

    private String dollars() {
        return method("zelle", 1, "USD");
    }

    private JsonNode currencies() {
        Browser.Answer answer = browser().get(CURRENCIES);
        assertThat(answer.status()).as(answer.body()).isEqualTo(200);
        assertThat(answer.header("Cache-Control")).isEqualTo("no-store");
        assertThat(answer.header("ETag")).isNull();
        assertValid("CurrencyList", answer);
        return answer.json();
    }

    private static JsonNode currency(JsonNode list, String code) {
        for (JsonNode currency : list.get("currencies")) {
            if (currency.get("code").asText().equals(code)) {
                return currency;
            }
        }
        throw new AssertionError("no " + code + " in " + list);
    }

    private Browser.Answer confirmAnswer(Reported gift, String caseCode, long amount, String expectedRate) {
        Map<String, Object> confirmation = confirmationOf(caseCode, amount);
        if (expectedRate != null) {
            confirmation.put("expectedRate", expectedRate);
        }
        return post(theOwner().browser(), GIFTS + "/" + giftId(gift.reference()) + "/confirm", body(confirmation), key());
    }

    private JsonNode confirmedAt(Reported gift, String caseCode, long amount, String expectedRate) {
        Browser.Answer answer = confirmAnswer(gift, caseCode, amount, expectedRate);
        assertThat(answer.status()).as(answer.body()).isEqualTo(200);
        assertValid("DonationDetail", answer);
        return answer.json();
    }

    private static Map<String, Object> cash(String caseCode, long amount, String currency, String expectedRate) {
        Map<String, Object> entry = map("caseCode", caseCode, "amount", amount, "receivedOn", TODAY, "method", map("description", "Cash, in person"),
                "payerName", "Sample Donor", "display", map("mode", "anonymous"), "note", "Handed over at the family gathering.");
        if (currency != null) {
            entry.put("currency", currency);
        }
        if (expectedRate != null) {
            entry.put("expectedRate", expectedRate);
        }
        return entry;
    }

    private Browser.Answer enter(Map<String, Object> entry) {
        return post(theOwner().browser(), GIFTS, body(entry), key());
    }

    private JsonNode entered(Map<String, Object> entry) {
        Browser.Answer answer = enter(entry);
        assertThat(answer.status()).as(answer.body()).isEqualTo(201);
        assertValid("DonationDetail", answer);
        return answer.json();
    }

    private Browser.Answer refund(String id, long amount) {
        return post(theOwner().browser(), GIFTS + "/" + id + "/refunds",
                body(map("amount", amount, "refundedOn", TODAY, "note", "The donor asked for it back.")), key());
    }

    private Browser.Answer reverse(String id, long amount, String reason) {
        return post(theOwner().browser(), GIFTS + "/" + id + "/reversals", body(map("amount", amount, "reason", reason, "note", "Entered wrongly.")),
                key());
    }

    private JsonNode detail(String id) {
        Browser.Answer answer = theOwner().browser().get(GIFTS + "/" + id);
        assertThat(answer.status()).as(answer.body()).isEqualTo(200);
        return answer.json();
    }

    private JsonNode ledger(String code) {
        Browser.Answer answer = browser().get("/api/cases/" + code + "/ledger?pageSize=48");
        assertThat(answer.status()).as(answer.body()).isEqualTo(200);
        assertValid("LedgerEntryPage", answer);
        return answer.json();
    }

    private static JsonNode entry(JsonNode ledger, String id) {
        for (JsonNode item : ledger.get("items")) {
            if (item.get("id").asText().equals(id)) {
                return item;
            }
        }
        throw new AssertionError("no entry " + id + " in " + ledger);
    }

    private long ledgerAmount(String entryId) {
        return count("select amount_cents from ledger_entry where public_id = '" + entryId + "'");
    }

    private long writesCounted() {
        return count("select coalesce(sum(attempts), 0) from donation_throttle where scope = 'staff.write.account'");
    }

    /** Sixty counted writes of the owner, the limit of a minute: each one a currency that does not exist (404 after the counter). */
    private void spendTheWriteCounter() {
        for (int i = 0; i < 60 && writesCounted() < 60; i++) {
            assertError(setRate(theOwner(), "GBP", "600"), 404, "currency_not_found");
        }
        assertThat(writesCounted()).isEqualTo(60);
        assertError(setRate(theOwner(), "GBP", "600"), 429, "rate_limited");
    }

    private String audits(String type) {
        return jdbc.sql("select coalesce(string_agg(details::text, ' ' order by id), '') from audit_event where event_type = :type").param("type", type)
                .query(String.class).single();
    }

    // ------------------------------------------------------------------ 1. rates

    @Test
    void cu1_1_aFreshDatabase_listsTheThreeCurrencies_withOnlyTheEurosRate() {
        JsonNode list = currencies();
        assertThat(list.get("kept").asText()).isEqualTo("XOF");
        List<String> codes = new ArrayList<>();
        list.get("currencies").forEach(currency -> codes.add(currency.get("code").asText()));
        assertThat(codes).containsExactly("XOF", "USD", "EUR");
        assertThat(currency(list, "XOF").get("minorUnit").asInt()).isZero();
        assertThat(currency(list, "XOF").get("xofPerUnit").isNull()).isTrue();
        assertThat(currency(list, "XOF").get("setAt").isNull()).isTrue();
        assertThat(currency(list, "USD").get("minorUnit").asInt()).isEqualTo(2);
        assertThat(currency(list, "USD").get("xofPerUnit").isNull()).isTrue();
        assertThat(currency(list, "EUR").get("xofPerUnit").asText()).isEqualTo("655.957");
        assertThat(currency(list, "EUR").get("setAt").asText()).isEqualTo("2026-11-01T00:00:00Z");
    }

    @Test
    void cu1_2_theOwnerSetsUsd_andItIsListedWithWhenItWasSet_andAuditedWithThePreviousRate() {
        Browser.Answer set = setRate(theOwner(), "USD", "600");
        assertThat(set.status()).as(set.body()).isEqualTo(200);
        assertThat(set.json().get("code").asText()).isEqualTo("USD");
        assertThat(set.json().get("minorUnit").asInt()).isEqualTo(2);
        assertThat(set.json().get("xofPerUnit").asText()).isEqualTo("600");
        // Set now, in whole seconds.
        String setAt = set.json().get("setAt").asText();
        assertThat(java.time.Instant.parse(setAt)).isEqualTo(clock.instant().truncatedTo(java.time.temporal.ChronoUnit.SECONDS));
        assertThat(currency(currencies(), "USD").get("xofPerUnit").asText()).isEqualTo("600");
        assertThat(currency(currencies(), "USD").get("setAt").asText()).isEqualTo(setAt);

        assertThat(setRate(theOwner(), "EUR", "656").status()).isEqualTo(200);
        assertThat(count("select count(*) from audit_event where event_type = 'exchange_rate.set'")).isEqualTo(2);
        assertThat(audits("exchange_rate.set")).contains("\"currency\": \"USD\"").contains("\"previous\": \"none\"").contains("\"new\": \"600\"")
                .contains("\"currency\": \"EUR\"").contains("\"previous\": \"655.957\"").contains("\"new\": \"656\"");
        assertThat(count("select count(*) from audit_event where event_type = 'exchange_rate.set' and actor_account_id is null")).isZero();
        // The history keeps every rate; the current one is the latest.
        assertThat(count("select count(*) from exchange_rate where currency = 'EUR'")).isEqualTo(2);
        assertThat(currency(currencies(), "EUR").get("xofPerUnit").asText()).isEqualTo("656");
    }

    @Test
    void cu1_3_anAdministratorAndADonorAreForbidden_andASignedOutVisitorIsNotSignedIn() {
        Staff admin = staff("sample.admin@example.org", "admin");
        assertError(setRate(admin, "USD", "600"), 403, "forbidden");
        Browser donor = donor("sample.donor@example.org");
        assertError(donor.post("/api/admin/exchange-rates/USD", body(map("xofPerUnit", "600"))), 403, "forbidden");
        assertError(visitor().post("/api/admin/exchange-rates/USD", body(map("xofPerUnit", "600"))), 401, "unauthenticated");
        assertThat(count("select count(*) from exchange_rate where currency = 'USD'")).isZero();
    }

    @Test
    void cu1_4_fCfaAndAnyOtherCodeAreNotFound_andALowerCaseCodeIsRefusedAtStep7() {
        assertError(setRate(theOwner(), "XOF", "600"), 404, "currency_not_found");
        assertError(setRate(theOwner(), "GBP", "600"), 404, "currency_not_found");
        long counted = writesCounted();
        assertFieldError(setRate(theOwner(), "usd", "600"), "currency", "invalid_format");
        assertThat(writesCounted()).as("step 7 comes before the counters").isEqualTo(counted);
        assertThat(count("select count(*) from exchange_rate")).isEqualTo(1);
    }

    @Test
    void cu1_5_aRateOutOfBoundsOrNotInItsFormIsRefused() {
        assertFieldError(setRate(theOwner(), "USD", "0"), "xofPerUnit", "out_of_range");
        assertFieldError(setRate(theOwner(), "USD", "99.9999"), "xofPerUnit", "out_of_range");
        assertFieldError(setRate(theOwner(), "USD", "10000.0001"), "xofPerUnit", "out_of_range");
        assertFieldError(setRate(theOwner(), "USD", "600.12345"), "xofPerUnit", "invalid_format");
        assertFieldError(setRate(theOwner(), "USD", "655,957"), "xofPerUnit", "invalid_format");
        assertFieldError(setRate(theOwner(), "USD", 600), "xofPerUnit", "invalid_type");
        assertFieldError(setRate(theOwner(), "USD", "-600"), "xofPerUnit", "invalid_format");
        assertFieldError(theOwner().browser().post("/api/admin/exchange-rates/USD", body(map())), "xofPerUnit", "required");
        assertError(theOwner().browser().post("/api/admin/exchange-rates/USD", body(map("xofPerUnit", "600", "currency", "USD"))), 400,
                "validation_error");
        // The bounds themselves are rates.
        assertThat(setRate(theOwner(), "USD", "100").status()).isEqualTo(200);
        assertThat(setRate(theOwner(), "USD", "10000").status()).isEqualTo(200);
        assertThat(count("select count(*) from exchange_rate where currency = 'USD'")).isEqualTo(2);
    }

    @Test
    void cu1_7_aConfirmedGiftKeepsItsRate_whenTheRateChanges_andThePublicTotalsDoNotMove() {
        usd("600");
        Reported gift = report("HELP-904", 8246, dollars());
        String id = confirmedAt(gift, "HELP-904", 8246, "600").get("id").asText();
        JsonNode before = publicCase("HELP-904");
        usd("650");
        JsonNode after = detail(id);
        assertThat(after.get("rate").asText()).isEqualTo("600");
        assertThat(after.get("counted").asLong()).isEqualTo(49_476);
        assertThat(publicCase("HELP-904").get("financials")).isEqualTo(before.get("financials"));
    }

    @Test
    void cu1_8_theCurrencies_haveTheirOwnCounterOf600AMinutePerAddress() {
        method("orange_money", 1);
        // One visitor, one address.
        Browser visitor = browser();
        for (int i = 0; i < 600; i++) {
            Browser.Answer answer = visitor.get(CURRENCIES);
            assertThat(answer.status()).as("read " + (i + 1)).isEqualTo(200);
        }
        Browser.Answer limited = visitor.get(CURRENCIES);
        assertError(limited, 429, "rate_limited");
        assertThat(Integer.parseInt(limited.header("Retry-After"))).isBetween(1, 60);
        assertThat(limited.header("Cache-Control")).isEqualTo("no-store");
        // The methods list, from the same address, has a counter of its own.
        Browser.Answer methods = visitor.get("/api/giving/methods");
        assertThat(methods.status()).as(methods.body()).isEqualTo(200);
        // Another address has its own count.
        assertThat(browser().get(CURRENCIES).status()).isEqualTo(200);
    }

    @Test
    void cu1_9_aRateIsWrittenBackInItsShortestForm_andComparedAsANumber() {
        Browser.Answer set = setRate(theOwner(), "USD", "600.0000");
        assertThat(set.json().get("xofPerUnit").asText()).isEqualTo("600");
        assertThat(currency(currencies(), "USD").get("xofPerUnit").asText()).isEqualTo("600");
        Reported gift = report("HELP-904", 8246, dollars());
        assertThat(confirmedAt(gift, "HELP-904", 8246, "600.00").get("counted").asLong()).isEqualTo(49_476);
    }

    // ------------------------------------------------------------------ 2. methods and reports

    @Test
    void cu2_1_aMethodInUsdSaysSo_andAMethodInFCfaSaysNothing() {
        usd("600");
        dollars();
        method("orange_money", 2);
        Browser.Answer answer = browser().get("/api/giving/methods");
        assertThat(answer.status()).isEqualTo(200);
        JsonNode methods = answer.json().get("methods");
        assertThat(methods.get(0).get("id").asText()).isEqualTo("zelle");
        assertThat(methods.get(0).get("currency").asText()).isEqualTo("USD");
        assertThat(methods.get(1).get("id").asText()).isEqualTo("orange_money");
        assertThat(methods.get(1).has("currency")).isFalse();
    }

    @Test
    void cu2_2_withoutAUsdRate_theUsdMethodIsNotListed_andAReportNamingItIsRefused() {
        String details = dollars();
        method("paypal", 2, "EUR");
        method("orange_money", 3);
        JsonNode methods = browser().get("/api/giving/methods").json().get("methods");
        List<String> ids = new ArrayList<>();
        methods.forEach(method -> ids.add(method.get("id").asText()));
        assertThat(ids).containsExactly("paypal", "orange_money");
        Browser guest = visitor();
        assertError(post(guest, "/api/donations", body(reportOf("HELP-904", 8246, details)), key()), 409, "exchange_rate_missing");
        assertThat(count("select count(*) from donation")).isZero();
    }

    @Test
    void cu2_3_cu2_4_aReportIsInItsMethodsCurrency() {
        usd("600");
        Reported dollars = report("HELP-904", 8246, dollars());
        assertThat(dollars.receipt().get("amount").asLong()).isEqualTo(8246);
        assertThat(dollars.receipt().get("currency").asText()).isEqualTo("USD");
        JsonNode status = status(visitor(), dollars.trackingCode()).json();
        assertThat(status.get("currency").asText()).isEqualTo("USD");
        assertThat(status.get("reportedAmount").asLong()).isEqualTo(8246);
        // Before confirmation: present, and null.
        assertThat(status.get("counted").isNull()).isTrue();
        assertThat(status.get("rate").isNull()).isTrue();
        assertThat(status.get("netCounted").isNull()).isTrue();
        JsonNode listed = theOwner().browser().get(GIFTS).json().get("items").get(0);
        assertThat(listed.get("currency").asText()).isEqualTo("USD");
        assertThat(listed.get("counted").isNull()).isTrue();

        Reported francs = report("HELP-904", 50_000, method("orange_money", 2));
        assertThat(francs.receipt().has("currency")).isFalse();
        JsonNode francStatus = status(visitor(), francs.trackingCode()).json();
        assertThat(francStatus.has("currency")).isFalse();
        assertThat(francStatus.has("counted")).isFalse();
        assertThat(francStatus.has("rate")).isFalse();
        assertThat(francStatus.has("netCounted")).isFalse();
        assertThat(count("select count(*) from donation where currency = 'USD'")).isEqualTo(1);
        assertThat(count("select count(*) from donation where currency = 'XOF'")).isEqualTo(1);
    }

    @Test
    void aPossibleDuplicateInDollars_saysItsCurrency() {
        usd("600");
        String details = dollars();
        Reported first = report("HELP-904", 8246, details);
        report("HELP-904", 8246, details);
        JsonNode hint = detail(giftId(first.reference())).get("possibleDuplicates").get(0);
        assertThat(hint.get("currency").asText()).isEqualTo("USD");
        assertThat(hint.get("amount").asLong()).isEqualTo(8246);
    }

    // ------------------------------------------------------------------ 3. confirmation and manual entry

    @Test
    void cu3_1_cu5_9_aUsdGiftIsCountedInFCfaAtTheCurrentRate_andTheLedgerSaysWhatWasPaid() {
        usd("600");
        Reported gift = report("HELP-904", 8246, dollars());
        JsonNode confirmed = confirmedAt(gift, "HELP-904", 8246, "600");
        assertThat(confirmed.get("currency").asText()).isEqualTo("USD");
        assertThat(confirmed.get("counted").asLong()).isEqualTo(49_476);
        assertThat(confirmed.get("rate").asText()).isEqualTo("600");
        assertThat(confirmed.get("netAmount").asLong()).isEqualTo(8246);
        assertThat(confirmed.get("netCounted").asLong()).isEqualTo(49_476);
        String entryId = confirmed.get("ledgerEntryId").asText();
        assertThat(ledgerAmount(entryId)).isEqualTo(49_476);
        assertThat(count("select count(*) from ledger_entry where kind = 'donation' and case_id = (select id from aid_case where code = 'HELP-904')"))
                .isEqualTo(1);

        // The public ledger: amount is the F CFA effect; paid and rate say what was paid.
        JsonNode line = entry(ledger("HELP-904"), entryId);
        assertThat(line.get("amount").asLong()).isEqualTo(49_476);
        assertThat(line.get("paid").get("amount").asLong()).isEqualTo(8246);
        assertThat(line.get("paid").get("currency").asText()).isEqualTo("USD");
        assertThat(line.get("rate").asText()).isEqualTo("600");
        // Absent on a gift in F CFA and on a disbursement (the fixture's HELP-901).
        for (JsonNode other : ledger("HELP-901").get("items")) {
            assertThat(other.has("paid")).as(other.toString()).isFalse();
            assertThat(other.has("rate")).as(other.toString()).isFalse();
        }
        // The tracking page.
        JsonNode status = status(visitor(), gift.trackingCode()).json();
        assertThat(status.get("counted").asLong()).isEqualTo(49_476);
        assertThat(status.get("rate").asText()).isEqualTo("600");
        assertThat(status.get("netCounted").asLong()).isEqualTo(49_476);
        // The audit names the currency, the F CFA and the rate.
        assertThat(audits("donation.confirmed")).contains("\"currency\": \"USD\"").contains("\"counted\": \"49476\"").contains("\"rate\": \"600\"");
    }

    @Test
    void cu3_2_expectedRateIsRequiredForAUsdGift_andRefusedForAnFCfaGift() {
        usd("600");
        Reported dollars = report("HELP-904", 8246, dollars());
        assertFieldError(confirmAnswer(dollars, "HELP-904", 8246, null), "expectedRate", "required");
        Reported francs = report("HELP-904", 50_000, method("orange_money", 2));
        assertFieldError(confirmAnswer(francs, "HELP-904", 50_000, "600"), "expectedRate", "invalid_value");
        assertFieldError(confirmAnswer(dollars, "HELP-904", 8246, "600,5"), "expectedRate", "invalid_format");
        assertThat(count("select count(*) from donation where state = 'confirmed'")).isZero();
        assertThat(confirmedAt(francs, "HELP-904", 50_000, null).has("counted")).isFalse();
    }

    @Test
    void cu3_3_aRateThatChangedSinceTheSummary_isRefused_andNothingIsRecorded() {
        usd("600");
        Reported gift = report("HELP-904", 8246, dollars());
        usd("610");
        assertError(confirmAnswer(gift, "HELP-904", 8246, "600"), 409, "exchange_rate_changed");
        assertThat(count("select count(*) from ledger_entry where case_id = (select id from aid_case where code = 'HELP-904')")).isZero();
        assertThat(count("select count(*) from donation where state = 'confirmed'")).isZero();
        assertThat(audits("donation.decision_refused")).contains("exchange_rate_changed");
        assertThat(confirmedAt(gift, "HELP-904", 8246, "610").get("counted").asLong()).isEqualTo(50_301);
    }

    /**
     * The rate lock (contract/currencies.md 3.2, 4.3): a gift being counted shares its currency's
     * lock until it commits, and setting a rate takes that lock alone. So a rate set while a gift
     * is being counted waits for it, and no gift is ever counted at a rate that was replaced
     * before the gift committed.
     */
    @Test
    void aRateSetWaitsForAGiftBeingCounted() throws Exception {
        usd("600");
        java.util.concurrent.CountDownLatch held = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        Thread counting = new Thread(() -> new org.springframework.transaction.support.TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.sql("select code from currency where code = 'USD' for share").query(String.class).single();
            held.countDown();
            try {
                release.await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }));
        counting.start();
        assertThat(held.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        try {
            java.util.concurrent.CompletableFuture<Browser.Answer> set = java.util.concurrent.CompletableFuture.supplyAsync(
                    () -> setRate(theOwner(), "USD", "650"));
            Thread.sleep(1_000);
            assertThat(set).as("the rate set waits while the lock is shared").isNotDone();
            assertThat(currency(currencies(), "USD").get("xofPerUnit").asText()).isEqualTo("600");
            release.countDown();
            counting.join(10_000);
            Browser.Answer answer = set.get(10, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(answer.status()).as(answer.body()).isEqualTo(200);
            assertThat(currency(currencies(), "USD").get("xofPerUnit").asText()).isEqualTo("650");
        } finally {
            release.countDown();
            counting.join(10_000);
        }
    }

    @Test
    void cu3_4_withoutARate_aConfirmationIsRefused() {
        usd("600");
        Reported gift = report("HELP-904", 8246, dollars());
        // A rate is never deleted; the test database is emptied of rates and given the euro's back.
        jdbc.sql("truncate table exchange_rate").update();
        jdbc.sql("insert into exchange_rate (currency, xof_per_unit, set_at, set_by) values ('EUR', 655.957, timestamptz '2026-11-01T00:00:00Z', 'migration')")
                .update();
        assertError(confirmAnswer(gift, "HELP-904", 8246, "600"), 409, "exchange_rate_missing");
        assertThat(count("select count(*) from donation where state = 'confirmed'")).isZero();
    }

    @Test
    void cu3_5_cu3_8_aManualEntryInEuros_isCountedAtTheEurosRate() {
        JsonNode entered = entered(cash("FUND", 10_000, "EUR", "655.957"));
        assertThat(entered.get("currency").asText()).isEqualTo("EUR");
        assertThat(entered.get("counted").asLong()).isEqualTo(65_596);
        assertThat(entered.get("rate").asText()).isEqualTo("655.957");
        assertThat(ledgerAmount(entered.get("ledgerEntryId").asText())).isEqualTo(65_596);
        // 3.8: one cent counts at least one franc, halves up.
        assertThat(entered(cash("FUND", 1, "EUR", "655.957")).get("counted").asLong()).isEqualTo(7);
        usd("600");
        assertThat(entered(cash("FUND", 1, "USD", "600")).get("counted").asLong()).isEqualTo(6);
        usd("650");
        assertThat(entered(cash("FUND", 1, "USD", "650")).get("counted").asLong()).isEqualTo(7);
        // In F CFA: no currency, no rate, counted is the amount.
        JsonNode francs = entered(cash("FUND", 5_000, null, null));
        assertThat(francs.has("currency")).isFalse();
        assertThat(ledgerAmount(francs.get("ledgerEntryId").asText())).isEqualTo(5_000);
    }

    @Test
    void cu3_6_aManualEntryNamingAMethod_mustNotGiveAnotherCurrency() {
        usd("600");
        dollars();
        Map<String, Object> entry = cash("FUND", 1_000, "EUR", "655.957");
        entry.put("method", map("id", "zelle"));
        assertFieldError(enter(entry), "currency", "invalid_value");
        entry.put("currency", "USD");
        entry.put("expectedRate", "600");
        assertThat(entered(entry).get("currency").asText()).isEqualTo("USD");
        // Named, without currency: the method's.
        entry.remove("currency");
        assertThat(entered(entry).get("counted").asLong()).isEqualTo(6_000);
        // F CFA is never named, and nothing else is a currency (negative requests of the contract).
        assertFieldError(enter(cash("FUND", 1_000, "XOF", null)), "currency", "invalid_value");
        assertFieldError(enter(cash("FUND", 1_000, "GBP", null)), "currency", "invalid_value");
    }

    @Test
    void cu3_7_aConfirmationThatWouldCountMoreThanTenBillionFCfa_isRefused() {
        usd("600");
        Reported gift = report("HELP-904", 100, dollars());
        assertFieldError(confirmAnswer(gift, "HELP-904", 2_000_000_000L, "600"), "confirmedAmount", "out_of_range");
        assertFieldError(enter(cash("FUND", 2_000_000_000L, "USD", "600")), "amount", "out_of_range");
        assertThat(count("select count(*) from donation where state = 'confirmed'")).isZero();
    }

    @Test
    void cu3_9_everyStep7CheckComesBeforeTheCounters() {
        usd("600");
        dollars();
        Reported reported = report("HELP-904", 5_000, method("orange_money", 2));
        String confirmed = entered(cash("FUND", 5_000, null, null)).get("id").asText();
        spendTheWriteCounter();
        long spent = writesCounted();

        Browser browser = theOwner().browser();
        String confirm = GIFTS + "/" + giftId(reported.reference()) + "/confirm";
        assertFieldError(post(browser, confirm, body(confirmationOf("HELP-902", 5_000)), key()), "caseCode", "invalid_value");
        Map<String, Object> late = confirmationOf("HELP-904", 5_000);
        late.put("receivedOn", "2026-11-26");
        assertFieldError(post(browser, confirm, body(late), key()), "receivedOn", "out_of_range");
        Map<String, Object> unknown = cash("FUND", 1_000, null, null);
        unknown.put("method", map("id", "nothing"));
        assertFieldError(enter(unknown), "method", "invalid_value");
        Map<String, Object> other = cash("FUND", 1_000, "EUR", "655.957");
        other.put("method", map("id", "zelle"));
        assertFieldError(enter(other), "currency", "invalid_value");
        assertFieldError(enter(cash("FUND", 1_000, "USD", null)), "expectedRate", "required");
        assertFieldError(enter(cash("FUND", 1_000, null, "600")), "expectedRate", "invalid_value");
        Map<String, Object> lateEntry = cash("FUND", 1_000, null, null);
        lateEntry.put("receivedOn", "2026-11-26");
        assertFieldError(enter(lateEntry), "receivedOn", "out_of_range");
        assertFieldError(post(browser, GIFTS + "/" + confirmed + "/refunds",
                body(map("amount", 100, "refundedOn", "2026-11-26", "note", "The donor asked for it back.")), key()), "refundedOn", "out_of_range");
        assertThat(writesCounted()).as("no step-7 refusal is counted").isEqualTo(spent);
        // And with a valid request: the counter.
        assertError(enter(cash("FUND", 1_000, null, null)), 429, "rate_limited");
    }

    @Test
    void cu3_10_aReentryKeepsTheReplacedGiftsCurrencyAndRate() {
        usd("600");
        Reported gift = report("HELP-904", 8246, dollars());
        String original = confirmedAt(gift, "HELP-904", 8246, "600").get("id").asText();
        assertThat(reverse(original, 8246, "wrong_case").status()).isEqualTo(200);
        usd("650");

        Map<String, Object> entry = cash("FUND", 8246, "EUR", "655.957");
        entry.put("method", map("description", "Zelle, entered again"));
        entry.put("reentryOf", original);
        assertFieldError(enter(entry), "currency", "invalid_value");
        entry.put("currency", "USD");
        entry.put("expectedRate", "650");
        assertFieldError(enter(entry), "expectedRate", "invalid_value");
        assertThat(count("select count(*) from donation where reentry_of is not null")).isZero();
        entry.put("expectedRate", "600");
        JsonNode reentry = entered(entry);
        assertThat(reentry.get("counted").asLong()).isEqualTo(49_476);
        assertThat(reentry.get("rate").asText()).isEqualTo("600");
        assertThat(reentry.get("reentryOf").asText()).isEqualTo(original);
        assertError(enter(entry), 409, "reentry_not_allowed");
    }

    @Test
    void cu3_11_aConfirmationThatNeedsTheGiftsCurrency_isCountedFirst() {
        usd("600");
        Reported gift = report("HELP-904", 8246, dollars());
        spendTheWriteCounter();
        assertError(confirmAnswer(gift, "HELP-904", 8246, null), 429, "rate_limited");
    }

    // ------------------------------------------------------------------ 4. corrections

    @Test
    void cu4_1_cu4_2_correctionsOfAUsdGiftUseItsRate_andRemoveAllItCounted() {
        usd("600");
        Reported gift = report("HELP-904", 8246, dollars());
        String id = confirmedAt(gift, "HELP-904", 8246, "600").get("id").asText();
        assertThat(browser().get("/api/cases/HELP-904/donors").json().get("totalItems").asLong()).isEqualTo(1);

        Browser.Answer refunded = refund(id, 2000);
        assertThat(refunded.status()).as(refunded.body()).isEqualTo(200);
        JsonNode after = detail(id);
        assertThat(after.get("netAmount").asLong()).isEqualTo(6246);
        assertThat(after.get("netCounted").asLong()).isEqualTo(37_476);
        JsonNode correction = after.get("corrections").get(0);
        assertThat(correction.get("amount").asLong()).isEqualTo(2000);
        assertThat(correction.get("counted").asLong()).isEqualTo(12_000);
        assertThat(ledgerAmount(correction.get("ledgerEntryId").asText())).isEqualTo(12_000);
        JsonNode refundLine = entry(ledger("HELP-904"), correction.get("ledgerEntryId").asText());
        assertThat(refundLine.get("paid").get("amount").asLong()).isEqualTo(2000);
        assertThat(refundLine.get("rate").asText()).isEqualTo("600");
        assertThat(audits("donation.refunded")).contains("\"currency\": \"USD\"").contains("\"counted\": \"12000\"").contains("\"rate\": \"600\"");

        assertThat(reverse(id, 6246, "wrong_amount").status()).isEqualTo(200);
        JsonNode reversed = detail(id);
        assertThat(reversed.get("corrections").get(1).get("counted").asLong()).isEqualTo(37_476);
        assertThat(reversed.get("netAmount").asLong()).isZero();
        assertThat(reversed.get("netCounted").asLong()).isZero();
        assertThat(browser().get("/api/cases/HELP-904/donors").json().get("totalItems").asLong()).isZero();
        assertThat(count("select coalesce(sum(case when kind = 'donation' then amount_cents else -amount_cents end), 0) from ledger_entry"
                + " where case_id = (select id from aid_case where code = 'HELP-904')")).isZero();
    }

    @Test
    void cu4_3_correctionsAreRoundedOnTheRunningTotal() {
        JsonNode gift = entered(cash("FUND", 3, "EUR", "655.957"));
        assertThat(gift.get("counted").asLong()).isEqualTo(20);
        String id = gift.get("id").asText();
        for (int i = 0; i < 3; i++) {
            assertThat(refund(id, 1).status()).isEqualTo(200);
        }
        List<Long> removed = new ArrayList<>();
        detail(id).get("corrections").forEach(correction -> removed.add(correction.get("counted").asLong()));
        assertThat(removed).containsExactly(7L, 6L, 7L);
        assertThat(detail(id).get("netCounted").asLong()).isZero();
    }

    @Test
    void cu4_6_twentyCorrectionsOfACentEach_removeExactlyWhatWasCounted() {
        assertOneCentAtATime(20, 131);
    }

    @Test
    void cu4_6_sixteenCorrectionsOfACentEach_removeExactlyWhatWasCounted() {
        assertOneCentAtATime(16, 105);
    }

    private void assertOneCentAtATime(long cents, long counted) {
        JsonNode gift = entered(cash("FUND", cents, "EUR", "655.957"));
        assertThat(gift.get("counted").asLong()).isEqualTo(counted);
        String id = gift.get("id").asText();
        for (int i = 0; i < cents; i++) {
            Browser.Answer answer = refund(id, 1);
            assertThat(answer.status()).as(answer.body()).isEqualTo(200);
        }
        List<Long> removed = new ArrayList<>();
        detail(id).get("corrections").forEach(correction -> removed.add(correction.get("counted").asLong()));
        assertThat(removed).hasSize((int) cents).allMatch(each -> each >= 1);
        assertThat(removed.stream().mapToLong(Long::longValue).sum()).isEqualTo(counted);
        assertError(refund(id, 1), 409, "correction_exceeds_remaining");
    }

    @Test
    void cu4_4_aRefundLargerThanWhatStillStandsInDollars_isRefused() {
        usd("600");
        Reported gift = report("HELP-904", 8246, dollars());
        String id = confirmedAt(gift, "HELP-904", 8246, "600").get("id").asText();
        assertThat(refund(id, 8000).status()).isEqualTo(200);
        assertError(refund(id, 247), 409, "correction_exceeds_remaining");
        assertThat(refund(id, 246).status()).isEqualTo(200);
        assertThat(detail(id).get("netCounted").asLong()).isZero();
    }

    @Test
    void cu4_5_aCorrectionUsesTheGiftsOwnRate_notTheCurrentOne() {
        usd("600");
        Reported gift = report("HELP-904", 8246, dollars());
        String id = confirmedAt(gift, "HELP-904", 8246, "600").get("id").asText();
        usd("650");
        assertThat(refund(id, 2000).status()).isEqualTo(200);
        assertThat(detail(id).get("corrections").get(0).get("counted").asLong()).isEqualTo(12_000);
    }

    // ------------------------------------------------------------------ the donor's account

    @Test
    void theDonorsAccountShowsTheGiftsCurrencyAndWhatItCounted() {
        usd("600");
        Browser donor = donor("sample.donor@example.org");
        Map<String, Object> report = reportOf("HELP-904", 8246, dollars());
        Reported gift = reported(post(donor, "/api/donations", body(report), key()));
        String id = confirmedAt(gift, "HELP-904", 8246, "600").get("id").asText();
        assertThat(refund(id, 2000).status()).isEqualTo(200);
        Browser.Answer mine = donor.get("/api/me/donations");
        assertThat(mine.status()).as(mine.body()).isEqualTo(200);
        JsonNode item = mine.json().get("items").get(0);
        assertThat(item.get("currency").asText()).isEqualTo("USD");
        assertThat(item.get("counted").asLong()).isEqualTo(49_476);
        assertThat(item.get("rate").asText()).isEqualTo("600");
        assertThat(item.get("netCounted").asLong()).isEqualTo(37_476);
        assertThat(item.get("corrections").get(0).get("counted").asLong()).isEqualTo(12_000);
    }

    // ------------------------------------------------------------------ 7. emails

    @Test
    void cu7_1_theConfirmationEmailOfAUsdGift_saysWhatItCountedFor_inBothLanguages() {
        usd("600");
        String details = dollars();
        MailCatcher.clear();
        for (String language : List.of("en", "fr")) {
            Browser guest = browser();
            guest.extraHeaders.put("Accept-Language", language);
            guest.csrf();
            Map<String, Object> report = new java.util.LinkedHashMap<>(reportOf("HELP-904", 8246, details));
            report.put("updatesEmail", language + "." + GUEST);
            confirmedAt(reported(post(guest, "/api/donations", body(report), key())), "HELP-904", 8246, "600");
        }
        // The hold passes, the gift events are handled, and the outbox is sent.
        advance(java.time.Duration.ofMinutes(10).plusSeconds(1));
        giftEmails.handleDue();
        String english = plain(mailTo("en." + GUEST).text());
        assertThat(english).contains("$82.46, counted as F CFA 49,476");
        String french = plain(mailTo("fr." + GUEST).text());
        assertThat(french).contains("82,46 $US, compté pour 49 476 F CFA,");
    }

    /** Every kind of space a formatter puts in an amount, as a plain space. */
    private static String plain(String text) {
        return text.replace('\u00A0', ' ').replace('\u202F', ' ');
    }
}
