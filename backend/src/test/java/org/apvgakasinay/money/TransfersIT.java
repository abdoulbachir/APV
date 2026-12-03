package org.apvgakasinay.money;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import org.apvgakasinay.identity.Browser;
import org.junit.jupiter.api.Test;

/** Transfers and their undoing, and a case's money for staff (contract/tests/money-acceptance.md 4, 5). */
class TransfersIT extends MoneyIntegration {

    private static final String REASON_EN = "Goal reached; the surplus goes to the general fund.";

    // ------------------------------------------------------------------ 4. transfers

    @Test
    void mo4_1_theOwnerMovesMoneyToTheFund_withAPublicReason() {
        String code = publishedWith(130000);
        assertThat(status(code)).isEqualTo("funded");
        Browser.Answer answer = transfer(theOwner(), code, "FUND", 12000, TODAY, reason(REASON_EN, null), key());
        assertThat(answer.status()).as(answer.body()).isEqualTo(201);
        JsonNode moved = answer.json();
        assertThat(moved.get("fromCode").asText()).isEqualTo(code);
        assertThat(moved.get("toCode").asText()).isEqualTo("FUND");
        assertThat(moved.get("amount").asLong()).isEqualTo(12000);
        assertThat(moved.get("transferredOn").asText()).isEqualTo(TODAY);
        assertThat(moved.at("/reason/en").asText()).isEqualTo(REASON_EN);
        assertThat(moved.at("/reason/fr").isNull()).isTrue();
        assertThat(moved.at("/recordedBy/displayName").asText()).isEqualTo("Sample Staff");
        assertThat(moved.get("standing").asLong()).isEqualTo(12000);

        // A French reader sees the English reason, said to be English; both ends name each other, same amount and date.
        JsonNode out = entry(publicLedger(code, "fr"), moved.get("id").asText());
        assertThat(out.get("kind").asText()).isEqualTo("transfer_out");
        assertThat(out.get("counterpartCaseCode").asText()).isEqualTo("FUND");
        assertThat(out.get("reason").asText()).isEqualTo(REASON_EN);
        assertThat(out.get("reasonLanguage").asText()).isEqualTo("en");
        JsonNode in = null;
        for (JsonNode item : publicLedger("FUND", "en").get("items")) {
            if (item.get("kind").asText().equals("transfer_in") && code.equals(item.get("counterpartCaseCode").asText())) {
                in = item;
            }
        }
        assertThat(in).isNotNull();
        assertThat(in.get("amount").asLong()).isEqualTo(12000);
        assertThat(in.get("date").asText()).isEqualTo(out.get("date").asText()).isEqualTo("2026-11-24T06:00:00Z");
        assertThat(in.get("reason").asText()).isEqualTo(REASON_EN);
        assertThat(in.get("reasonLanguage").asText()).isEqualTo("en");
        // received fell below the goal: funded returns to active, and a transfer never flags (MO 3.1).
        assertThat(status(code)).isEqualTo("active");
        assertThat(reviewFlag(code)).isFalse();
        assertThat(audits("money.transfer_recorded")).contains(code).contains("FUND").doesNotContain("surplus goes");
    }

    @Test
    void mo4_2_mo4_9_whoMayTransfer_andAnUnknownCase() {
        assertError(transfer(disbursingAdmin(), "HELP-901", "FUND", 100, TODAY, reason(REASON_EN, null), key()), 403, "forbidden");
        assertError(transfer(admin(), "HELP-901", "FUND", 100, TODAY, reason(REASON_EN, null), key()), 403, "forbidden");
        assertError(transfer(theOwner(), "HELP-998", "FUND", 100, TODAY, reason(REASON_EN, null), key()), 404, "case_not_found");
        assertError(transfer(theOwner(), "FUND", "HELP-998", 100, TODAY, reason(REASON_EN, null), key()), 404, "case_not_found");
        assertError(undo(theOwner(), "nothing", 100, reason(REASON_EN, null), key()), 404, "transfer_not_found");
        // A transfer is named by its transfer_out entry: the transfer_in of T1 is not one.
        assertError(undo(theOwner(), "L06", 100, reason(REASON_EN, null), key()), 404, "transfer_not_found");
    }

    @Test
    void mo4_3_whichCases() {
        assertFieldError(transfer(theOwner(), "FUND", "FUND", 100, TODAY, reason(REASON_EN, null), key()), "toCode", "invalid_value");
        assertError(transfer(theOwner(), "FUND", "HELP-902", 100, TODAY, reason(REASON_EN, null), key()), 409, "case_state_conflict");
        String withdrawn = publishedWith(20000);
        assertThat(theOwner().browser().post("/api/admin/cases/" + withdrawn + "/withdraw", body(map("confirm", true))).status()).isEqualTo(200);
        assertError(transfer(theOwner(), "FUND", withdrawn, 100, TODAY, reason(REASON_EN, null), key()), 409, "case_state_conflict");
        // From a withdrawn case: allowed, and its public reason is the neutral notice, whatever was sent (MO 3.4).
        Browser.Answer out = transfer(theOwner(), withdrawn, "FUND", 20000, TODAY, reason(REASON_EN, "Objectif atteint, le reste va au fonds."), key());
        assertThat(out.status()).as(out.body()).isEqualTo(201);
        assertThat(out.json().at("/reason/en").asText()).startsWith("This case was withdrawn at the request of the person concerned.");
        assertThat(out.json().at("/reason/fr").asText()).startsWith("Ce cas a été retiré");
        // The reason: at least one language, 10 to 300 characters, one paragraph.
        assertFieldError(transfer(theOwner(), "FUND", "HELP-901", 100, TODAY, reason(null, null), key()), "reason", "required");
        assertFieldError(transfer(theOwner(), "FUND", "HELP-901", 100, TODAY, reason("Too short", null), key()), "reason.en", "too_short");
        assertFieldError(transfer(theOwner(), "FUND", "HELP-901", 100, TODAY, reason("x".repeat(301), null), key()), "reason.en", "too_long");
        assertFieldError(transfer(theOwner(), "FUND", "HELP-901", 100, TODAY, reason("One line\nand another.", null), key()), "reason.en",
                "invalid_format");
        assertFieldError(transfer(theOwner(), "FUND", "HELP-901", 100, TODAY, map("en", REASON_EN), key()), "reason.fr", "required");
        assertFieldError(transfer(theOwner(), "FUND", "HELP-901", 100, "2026-11-25", reason(REASON_EN, null), key()), "transferredOn", "out_of_range");
        // Not before either case was published: HELP-904 on 2026-11-15.
        assertFieldError(transfer(theOwner(), "FUND", "HELP-904", 100, "2026-11-14", reason(REASON_EN, null), key()), "transferredOn", "out_of_range");
        assertFieldError(transfer(theOwner(), "FUND", "help-904", 100, TODAY, reason(REASON_EN, null), key()), "toCode", "invalid_format");
    }

    @Test
    void mo4_4_mo4_5_neverMoreThanTheSourceHolds() {
        assertError(transfer(theOwner(), "HELP-901", "FUND", 8501, TODAY, reason(REASON_EN, null), key()), 409, "money_exceeds_available");
        Browser first = theOwner().browser();
        Browser second = sameSession(first);
        for (int round = 0; round < 6; round++) {
            String code = publishedWith(10000);
            List<Browser.Answer> answers = together(List.<Callable<Browser.Answer>>of(
                    () -> transfer(first, code, "FUND", 7000, TODAY, reason(REASON_EN, null), key()),
                    () -> transfer(second, code, "HELP-904", 6000, TODAY, reason(REASON_EN, null), key())));
            assertThat(answers.stream().map(Browser.Answer::status).sorted().toList()).as("round " + round).containsExactly(201, 409);
            assertThat(publicCase(code).at("/financials/available").asLong()).isGreaterThanOrEqualTo(0);
        }
    }

    @Test
    void mo4_6_undoingATransfer() {
        JsonNode moved = transferred("FUND", "HELP-904", 10000);
        String id = moved.get("id").asText();
        Browser.Answer undone = undo(theOwner(), id, 5000, reason("Moved by mistake; half of it goes back.", null), key());
        assertThat(undone.status()).as(undone.body()).isEqualTo(200);
        JsonNode reversal = undone.json().get("reversals").get(0);
        assertThat(reversal.get("amount").asLong()).isEqualTo(5000);
        assertThat(reversal.at("/reason/en").asText()).isEqualTo("Moved by mistake; half of it goes back.");
        assertThat(undone.json().get("standing").asLong()).isEqualTo(5000);
        // Both reversal entries, one pair, on each ledger, each with the reason.
        assertThat(count("select count(*) from ledger_entry where kind in ('transfer_out_reversal', 'transfer_in_reversal') and pair_id like 'tp_%'"))
                .isEqualTo(2);
        JsonNode inReversal = null;
        for (JsonNode item : publicLedger("HELP-904", "en").get("items")) {
            if (item.get("kind").asText().equals("transfer_in_reversal")) {
                inReversal = item;
            }
        }
        assertThat(inReversal).isNotNull();
        assertThat(inReversal.get("reason").asText()).isEqualTo("Moved by mistake; half of it goes back.");
        assertThat(publicCase("HELP-904").at("/financials/available").asLong()).isEqualTo(5000);
        // More than still stands; then the destination would go below zero.
        assertError(undo(theOwner(), id, 5001, reason(REASON_EN, null), key()), 409, "correction_exceeds_remaining");
        disbursed(theOwner(), "HELP-904", 4500);
        assertError(undo(theOwner(), id, 501, reason(REASON_EN, null), key()), 409, "money_exceeds_available");
        assertThat(undo(theOwner(), id, 500, reason(REASON_EN, null), key()).status()).isEqualTo(200);
        assertThat(publicCase("HELP-904").at("/financials/available").asLong()).isZero();
        assertThat(audits("money.transfer_undone")).contains(id);
        // Recorded once: the same key replays, another request with it is refused.
        String key = key();
        JsonNode again = transferred("FUND", "HELP-904", 1000);
        Browser.Answer first = undo(theOwner(), again.get("id").asText(), 1000, reason(REASON_EN, null), key);
        assertThat(undo(theOwner(), again.get("id").asText(), 1000, reason(REASON_EN, null), key).body()).isEqualTo(first.body());
        assertError(undo(theOwner(), again.get("id").asText(), 999, reason(REASON_EN, null), key), 409, "idempotency_key_reused");
    }

    @Test
    void mo4_7_aTransferFromBefore010_hasNoReason() {
        JsonNode ledger = publicLedger("HELP-901", "en");
        for (String id : List.of("L06", "L11")) {
            assertThat(entry(ledger, id).has("reason")).as(id).isFalse();
            assertThat(entry(ledger, id).has("reasonLanguage")).as(id).isFalse();
        }
        JsonNode t1 = money(theOwner(), "FUND").get("transfers").get(0);
        assertThat(t1.get("id").asText()).isEqualTo("L05");
        assertThat(t1.get("reason").isNull()).isTrue();
        assertThat(t1.get("recordedBy").isNull()).isTrue();
        assertThat(t1.get("transferredOn").asText()).isEqualTo("2026-11-08");
        assertThat(t1.get("recordedAt").asText()).isEqualTo("2026-11-08T12:00:00Z");
        assertThat(t1.get("reversals").get(0).get("id").asText()).isEqualTo("L10");
        assertThat(t1.get("reversals").get(0).get("reason").isNull()).isTrue();
        assertThat(t1.get("standing").asLong()).isEqualTo(10000);
    }

    @Test
    void mo4_8_aTransfer_aGiftForTheFund_andADisbursement_atOnce_neverDeadlock() {
        List<String> gifts = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            gifts.add(giftId(report("FUND", 1000, details()).reference()));
        }
        Browser transferring = theOwner().browser();
        Browser confirming = sameSession(transferring);
        Staff disbursing = disbursingAdmin();
        for (int round = 0; round < 8; round++) {
            String gift = gifts.get(round);
            List<Browser.Answer> answers = together(List.<Callable<Browser.Answer>>of(
                    () -> transfer(transferring, "HELP-901", "FUND", 300, TODAY, reason(REASON_EN, null), key()),
                    () -> post(confirming, "/api/admin/donations/" + gift + "/confirm", body(confirmationOf("FUND", 1000)), key()),
                    () -> disburse(disbursing, "HELP-901", disbursement(300, TODAY, "cash", null), key())));
            assertThat(answers.stream().map(Browser.Answer::status).toList()).as("round " + round).containsExactlyInAnyOrder(201, 200, 201);
            assertThat(publicCase("HELP-901").at("/financials/available").asLong()).isGreaterThanOrEqualTo(0);
        }
        assertThat(publicCase("HELP-901").at("/financials/available").asLong()).isEqualTo(8500 - 8 * 600);
    }

    @Test
    void mo4_10_transfersBetweenFeaturedCases_whileOneLeavesTheList_neverDeadlock() {
        String a = publishedWith(20000);
        String b = publishedWith(20000);
        String c = publishedWith(20000);
        List<String> featured = List.of("HELP-901", a, b, c);
        Browser owner = theOwner().browser();
        Browser forth = sameSession(owner);
        Browser back = sameSession(owner);
        Browser staff = admin().browser();
        for (int round = 0; round < 8; round++) {
            // Paused (and resumed) in the first rounds; then a collection ended, on a case of its own each time: an ended collection is not resumed.
            boolean pausing = round < 4;
            String other = pausing ? b : publishedWith(20000);
            List<String> list = List.of("HELP-901", a, other, c);
            assertThat(owner.post("/api/admin/featured", body(map("codes", list))).status()).isEqualTo(200);
            String leaving = pausing && round % 2 == 1 ? a : other;
            String operation = pausing ? "/pause" : "/end-collection";
            List<Browser.Answer> answers = together(List.<Callable<Browser.Answer>>of(
                    () -> transfer(forth, a, other, 100, TODAY, reason(REASON_EN, null), key()),
                    () -> transfer(back, other, a, 100, TODAY, reason(REASON_EN, null), key()),
                    () -> staff.postEmpty("/api/admin/cases/" + leaving + operation)));
            assertThat(answers.stream().map(answer -> answer.status() + " " + answer.body()).toList()).as("round " + round)
                    .allMatch(answer -> answer.startsWith("200 ") || answer.startsWith("201 "));
            List<String> left = list.stream().filter(code -> !code.equals(leaving)).toList();
            assertThat(left.stream().map(code -> detail(admin(), code).get("featuredRank").asInt()).toList()).as("round " + round)
                    .containsExactly(1, 2, 3);
            JsonNode rank = detail(admin(), leaving).get("featuredRank");
            assertThat(rank == null || rank.isNull()).as("round " + round + ": " + rank).isTrue();
            if (pausing) {
                assertThat(staff.postEmpty("/api/admin/cases/" + leaving + "/resume").status()).isEqualTo(200);
            }
        }
        // Withdrawn while transfers run into and out of it.
        assertThat(owner.post("/api/admin/featured", body(map("codes", featured))).status()).isEqualTo(200);
        List<Browser.Answer> answers = together(List.<Callable<Browser.Answer>>of(
                () -> transfer(forth, c, a, 100, TODAY, reason(REASON_EN, null), key()),
                () -> transfer(back, a, c, 100, TODAY, reason(REASON_EN, null), key()),
                () -> owner.post("/api/admin/cases/" + c + "/withdraw", body(map("confirm", true)))));
        assertThat(answers.stream().map(answer -> answer.status() + " " + answer.body()).toList())
                .allMatch(answer -> answer.startsWith("200 ") || answer.startsWith("201 ") || answer.startsWith("409 {\"error\":{\"code\":\"case_state_conflict\""));
        assertThat(List.of("HELP-901", a, b).stream().map(code -> detail(admin(), code).get("featuredRank").asInt()).toList()).containsExactly(1, 2, 3);
        // The public list shows the same ranks, without a gap.
        Browser.Answer list = browser().get("/api/cases?status=active&sort=featured");
        assertThat(list.status()).isEqualTo(200);
        List<String> ranked = new ArrayList<>();
        for (JsonNode item : list.json().get("items")) {
            if (!item.get("featuredRank").isNull()) {
                ranked.add(item.get("featuredRank").asInt() + " " + item.get("code").asText());
            }
        }
        assertThat(ranked).containsExactly("1 HELP-901", "2 " + a, "3 " + b);
    }

    // ------------------------------------------------------------------ 5. a case's money

    @Test
    void mo5_1_mo5_2_theMoneyView_andTheSurplus() {
        String code = publishedWith(140000);
        disbursed(disbursingAdmin(), code, 10000);
        JsonNode view = money(disbursingAdmin(), code);
        JsonNode financials = publicCase(code).get("financials");
        assertThat(view.get("goal").asLong()).isEqualTo(120000);
        assertThat(view.get("received").asLong()).isEqualTo(financials.get("allocated").asLong()).isEqualTo(140000);
        assertThat(view.get("delivered").asLong()).isEqualTo(financials.get("delivered").asLong());
        assertThat(view.get("available").asLong()).isEqualTo(financials.get("available").asLong());
        assertThat(view.get("hasShortfall").asBoolean()).isEqualTo(financials.get("hasShortfall").asBoolean());
        assertThat(view.get("surplus").asLong()).isEqualTo(20000);
        assertThat(view.get("disbursements")).hasSize(1);

        JsonNode fund = money(theOwner(), "FUND");
        assertThat(fund.get("goal").isNull()).isTrue();
        assertThat(fund.get("surplus").asLong()).isZero();
        assertThat(fund.get("received").asLong()).isEqualTo(40000);
        assertThat(fund.get("disbursements")).isEmpty();
        // HELP-901: its older disbursement, dated by its ledger date in Chicago, with no method, note or author (MO 4).
        JsonNode l07 = money(theOwner(), "HELP-901").get("disbursements").get(0);
        assertThat(l07.get("id").asText()).isEqualTo("L07");
        assertThat(l07.get("deliveredOn").asText()).isEqualTo("2026-11-09");
        assertThat(l07.get("recordedAt").asText()).isEqualTo("2026-11-09T12:00:00Z");
        assertThat(l07.get("method").isNull()).isTrue();
        assertThat(l07.get("recordedBy").isNull()).isTrue();
        // A draft has no money yet, and an administrator without can_disburse cannot read it.
        assertThat(money(theOwner(), "HELP-902").get("received").asLong()).isZero();
        assertError(admin().browser().get("/api/admin/cases/HELP-901/money"), 403, "forbidden");
        assertError(theOwner().browser().get("/api/admin/cases/HELP-998/money"), 404, "case_not_found");
        assertFieldError(theOwner().browser().get("/api/admin/cases/help-901/money"), "code", "invalid_format");
    }

    @Test
    void mo7_7_theMoneyViewOfEveryCaseOfTheDevelopmentDataset() {
        importer.replaceAllData(org.apvgakasinay.support.Json.readMap(org.apvgakasinay.support.Repo.contract("fixtures/dataset.json")));
        List<String> codes = jdbc.sql("select code from aid_case order by code").query(String.class).list();
        assertThat(codes.size()).isGreaterThan(100);
        int corrections = 0;
        for (String code : codes) {
            Browser.Answer answer = theOwner().browser().get("/api/admin/cases/" + code + "/money");
            assertThat(answer.status()).as(code + " " + answer.body()).isEqualTo(200);
            assertValid("CaseMoney", answer);
            for (JsonNode disbursement : answer.json().get("disbursements")) {
                corrections += disbursement.get("corrections").size();
            }
        }
        assertThat(corrections).as("the dataset has corrections from before 0.10.0").isPositive();
    }

    // ------------------------------------------------------------------ 7.3 the order of checks

    @Test
    void mo7_3_theOrderOfChecks() {
        // Step 6 before step 7: no permission, a broken body: 403; signed out: 401.
        Browser.Answer refused = post(admin().browser(), "/api/admin/transfers", "{\"broken\":", key());
        assertError(refused, 403, "forbidden");
        Browser visitor = visitor();
        assertError(post(visitor, "/api/admin/transfers", "{\"broken\":", key()), 401, "unauthenticated");
        // The key before the case: a key used once, sent again for a case that does not exist, is 409, not 404.
        String key = key();
        assertThat(disburse(theOwner(), "HELP-901", disbursement(100, TODAY, "cash", null), key).status()).isEqualTo(201);
        assertError(disburse(theOwner(), "HELP-997", disbursement(100, TODAY, "cash", null), key), 409, "idempotency_key_reused");
        // The case before its state, its state before the day, the day before the money.
        assertError(disburse(theOwner(), "HELP-997", disbursement(100, "2000-01-01", "cash", null), key()), 404, "case_not_found");
        assertError(disburse(theOwner(), "FUND", disbursement(999_999_999, "2000-01-01", "cash", null), key()), 409, "case_state_conflict");
        assertFieldError(disburse(theOwner(), "HELP-901", disbursement(999_999_999, "2000-01-01", "cash", null), key()), "deliveredOn", "out_of_range");
        // A proof upload on a withdrawn case: 409 before the body is read.
        String code = publishedWith(10000);
        String id = disbursed(theOwner(), code, 1000).get("id").asText();
        assertThat(theOwner().browser().post("/api/admin/cases/" + code + "/withdraw", body(map("confirm", true))).status()).isEqualTo(200);
        byte[] notAPicture = "not a picture".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        assertError(upload(theOwner(), "/api/admin/disbursements/" + id + "/proof", notAPicture, "image/png"), 409, "case_state_conflict");
    }
}
