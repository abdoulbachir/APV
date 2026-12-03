package org.apvgakasinay.money;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import org.apvgakasinay.donations.Pictures;
import org.apvgakasinay.identity.Browser;
import org.apvgakasinay.support.MailCatcher;
import org.junit.jupiter.api.Test;

/** Recording a disbursement, its proof and its correction (contract/tests/money-acceptance.md 1 to 3, 7). */
class DisbursementsIT extends MoneyIntegration {

    // ------------------------------------------------------------------ 1. recording

    @Test
    void mo1_1_aDisbursingAdministratorRecordsHelpHandedOver() {
        String code = publishedWith(50000);
        String before = status(code);
        Browser.Answer answer = disburse(disbursingAdmin(), code, disbursement(30000, TODAY, "cash", NOTE), key());
        assertThat(answer.status()).as(answer.body()).isEqualTo(201);
        JsonNode recorded = answer.json();
        assertThat(recorded.get("caseCode").asText()).isEqualTo(code);
        assertThat(recorded.get("amount").asLong()).isEqualTo(30000);
        assertThat(recorded.get("deliveredOn").asText()).isEqualTo(TODAY);
        assertThat(recorded.get("method").asText()).isEqualTo("cash");
        assertThat(recorded.get("note").asText()).isEqualTo(NOTE);
        assertThat(recorded.at("/recordedBy/displayName").asText()).isEqualTo("Sample Staff");
        assertThat(recorded.get("proof").isNull()).isTrue();
        assertThat(recorded.get("standing").asLong()).isEqualTo(30000);

        // Public from the next request: the entry dated at the start of deliveredOn in America/Chicago, delivered +30000.
        JsonNode entry = entry(publicLedger(code, "en"), recorded.get("id").asText());
        assertThat(entry.get("kind").asText()).isEqualTo("disbursement");
        assertThat(entry.get("amount").asLong()).isEqualTo(30000);
        assertThat(entry.get("date").asText()).isEqualTo("2026-11-24T06:00:00Z");
        assertThat(publicCase(code).at("/financials/delivered").asLong()).isEqualTo(30000);
        assertThat(publicCase(code).at("/financials/available").asLong()).isEqualTo(20000);
        assertThat(status(code)).isEqualTo(before);
        assertThat(reviewFlag(code)).isFalse();
        assertThat(audits("money.disbursement_recorded")).contains(code).contains("\"method\": \"cash\"").doesNotContain("Fictional private note");
    }

    @Test
    void mo1_2_whoMayRecord() {
        Map<String, Object> request = disbursement(1000, TODAY, "cash", null);
        assertError(disburse(admin(), "HELP-901", request, key()), 403, "forbidden");
        Browser donor = donor("sample.donor@example.org");
        assertError(post(donor, "/api/admin/cases/HELP-901/disbursements", body(request), key()), 403, "forbidden");
        assertError(post(visitor(), "/api/admin/cases/HELP-901/disbursements", body(request), key()), 401, "unauthenticated");
        assertThat(count("select count(*) from ledger_entry where kind = 'disbursement'")).isEqualTo(2);
    }

    @Test
    void mo1_3_moreThanAvailable_aDraft_aCaseInReview_andTheFund() {
        assertError(disburse(theOwner(), "HELP-901", disbursement(8501, TODAY, "cash", null), key()), 409, "money_exceeds_available");
        assertError(disburse(theOwner(), "HELP-902", disbursement(100, TODAY, "cash", null), key()), 409, "case_state_conflict");
        String inReview = draft(admin(), complete());
        assertThat(postEmpty(admin(), "/api/admin/cases/" + inReview + "/submit").status()).isEqualTo(200);
        assertError(disburse(theOwner(), inReview, disbursement(100, TODAY, "cash", null), key()), 409, "case_state_conflict");
        assertError(disburse(theOwner(), "FUND", disbursement(100, TODAY, "cash", null), key()), 409, "case_state_conflict");
        assertError(disburse(theOwner(), "HELP-999", disbursement(100, TODAY, "cash", null), key()), 404, "case_not_found");
        // The whole of what is available is fine.
        assertThat(disburse(theOwner(), "HELP-901", disbursement(8500, TODAY, "cash", null), key()).status()).isEqualTo(201);
        assertThat(publicCase("HELP-901").at("/financials/available").asLong()).isZero();
        assertThat(audits("money.refused")).contains("money_exceeds_available").contains("case_state_conflict");
    }

    @Test
    void mo1_4_mo3_4_onAWithdrawnCase_aRealHandoverIsRecorded_withoutItsNote() {
        String code = publishedWith(50000);
        assertThat(theOwner().browser().post("/api/admin/cases/" + code + "/withdraw", body(map("confirm", true))).status()).isEqualTo(200);
        Browser.Answer answer = disburse(disbursingAdmin(), code, disbursement(10000, TODAY, "mobile_money", NOTE), key());
        assertThat(answer.status()).as(answer.body()).isEqualTo(201);
        assertThat(answer.json().get("note").isNull()).isTrue();
        assertThat(count("select count(*) from disbursement_detail where note is not null")).isZero();
    }

    @Test
    void mo1_5_theDay_isNeverInTheFuture_norBeforeTheCaseWasPublished() {
        // 2026-11-24T12:00Z is 06:00 on the 24th in Chicago: the 25th is tomorrow there.
        assertFieldError(disburse(theOwner(), "HELP-901", disbursement(100, "2026-11-25", "cash", null), key()), "deliveredOn", "out_of_range");
        // HELP-901 was published on 2026-10-04 (Chicago).
        assertFieldError(disburse(theOwner(), "HELP-901", disbursement(100, "2026-10-03", "cash", null), key()), "deliveredOn", "out_of_range");
        assertThat(disburse(theOwner(), "HELP-901", disbursement(100, "2026-10-04", "cash", null), key()).status()).isEqualTo(201);
        // After the state: a draft is 409 whatever the day (MO 11).
        assertError(disburse(theOwner(), "HELP-902", disbursement(100, "2020-01-01", "cash", null), key()), 409, "case_state_conflict");
    }

    @Test
    void mo1_6_theFields() {
        assertFieldError(disburse(theOwner(), "HELP-901", disbursement(100, TODAY, "cheque", null), key()), "method", "invalid_value");
        assertFieldError(disburse(theOwner(), "HELP-901", disbursement(100, TODAY, "cash", "x".repeat(501)), key()), "note", "too_long");
        Map<String, Object> withRecorder = disbursement(100, TODAY, "cash", null);
        withRecorder.put("recordedBy", "acc_someone");
        assertFieldError(disburse(theOwner(), "HELP-901", withRecorder, key()), "recordedBy", "unknown_field");
        Map<String, Object> noNote = disbursement(100, TODAY, "cash", null);
        noNote.remove("note");
        assertFieldError(disburse(theOwner(), "HELP-901", noNote, key()), "note", "required");
        assertFieldError(disburse(theOwner(), "HELP-901", disbursement(0, TODAY, "cash", null), key()), "amount", "out_of_range");
        assertFieldError(disburse(theOwner(), "HELP-901", disbursement(100, "24/11/2026", "cash", null), key()), "deliveredOn", "invalid_format");
        // The text rules of CA 2.2 with line breaks: one empty line is fine, two are not, and no carriage return.
        assertThat(disburse(theOwner(), "HELP-901", disbursement(100, TODAY, "cash", "First line.\n\nSecond line."), key()).status()).isEqualTo(201);
        assertFieldError(disburse(theOwner(), "HELP-901", disbursement(100, TODAY, "cash", "First.\n\n\nSecond."), key()), "note", "invalid_format");
        assertFieldError(disburse(theOwner(), "HELP-901", disbursement(100, TODAY, "cash", "First.\r\nSecond."), key()), "note", "invalid_format");
        assertFieldError(disburse(theOwner(), "HELP-901", disbursement(100, TODAY, "cash", "Paid ‮evil"), key()), "note", "invalid_format");
        assertFieldError(disburse(theOwner(), "help-901", disbursement(100, TODAY, "cash", null), key()), "code", "invalid_format");
        Browser.Answer noKey = post(theOwner().browser(), "/api/admin/cases/HELP-901/disbursements", body(disbursement(100, TODAY, "cash", null)), null);
        assertFieldError(noKey, "Idempotency-Key", "required");
    }

    @Test
    void mo1_7_mo3_6_recordedOnce() {
        String key = key();
        Map<String, Object> request = disbursement(8500, TODAY, "cash", NOTE);
        Browser.Answer first = disburse(theOwner(), "HELP-901", request, key);
        assertThat(first.status()).isEqualTo(201);
        // The first used up available: the resend is answered from the entry, never 409 money_exceeds_available (3.6).
        Browser.Answer again = disburse(theOwner(), "HELP-901", request, key);
        assertThat(again.status()).isEqualTo(201);
        assertThat(again.body()).isEqualTo(first.body());
        assertThat(count("select count(*) from ledger_entry where kind = 'disbursement'")).isEqualTo(3);
        assertError(disburse(theOwner(), "HELP-901", disbursement(8400, TODAY, "cash", NOTE), key), 409, "idempotency_key_reused");
        assertThat(audits("money.refused")).contains("idempotency_key_reused");
        // The same key from another account is that account's own.
        assertError(disburse(disbursingAdmin(), "HELP-901", request, key), 409, "money_exceeds_available");
    }

    @Test
    void mo1_8_twoAtOnce_neverBelowZero() {
        Staff owner = theOwner();
        Staff disbursing = disbursingAdmin();
        for (int round = 0; round < 6; round++) {
            String code = publishedWith(10000);
            List<Browser.Answer> answers = together(List.<Callable<Browser.Answer>>of(
                    () -> disburse(owner, code, disbursement(7000, TODAY, "cash", null), key()),
                    () -> disburse(disbursing, code, disbursement(6000, TODAY, "cash", null), key())));
            assertThat(answers.stream().map(Browser.Answer::status).sorted().toList()).as("round " + round).containsExactly(201, 409);
            assertThat(answers.stream().filter(a -> a.status() == 409).findFirst().orElseThrow().code()).isEqualTo("money_exceeds_available");
            assertThat(publicCase(code).at("/financials/available").asLong()).as("round " + round).isGreaterThanOrEqualTo(0);
        }
    }

    @Test
    void mo1_9_thePublicAnswers_showNothingPrivate() {
        String code = publishedWith(50000);
        String id = disburse(disbursingAdmin(), code, disbursement(30000, TODAY, "bank_transfer", NOTE), key()).json().get("id").asText();
        assertThat(upload(disbursingAdmin(), "/api/admin/disbursements/" + id + "/proof", Pictures.jpeg(300, 200), "image/jpeg").status())
                .isEqualTo(200);
        for (String language : List.of("en", "fr")) {
            Browser reader = browser();
            reader.extraHeaders.put("Accept-Language", language);
            for (String[] read : List.of(new String[] {"/api/cases/" + code, "CaseDetail"}, new String[] {"/api/cases/" + code + "/ledger", "LedgerEntryPage"},
                    new String[] {"/api/cases?status=active", "CasePage"}, new String[] {"/api/stats", "Stats"})) {
                Browser.Answer answer = reader.get(read[0]);
                assertThat(answer.status()).as(read[0]).isEqualTo(200);
                assertValid(read[1], answer);
                String body = answer.body();
                assertThat(body).as(read[0]).doesNotContain("bank_transfer").doesNotContain("Fictional private note").doesNotContain("Sample Staff")
                        .doesNotContain("proof").doesNotContain("recordedBy");
            }
        }
    }

    @Test
    void mo1_10_anAdministratorsDisbursement_isEmailedToTheSuperAdministrators() {
        MailCatcher.clear();
        String code = publishedWith(50000);
        // The owner's own: no staff email.
        disbursed(theOwner(), code, 1000);
        assertThat(count("select count(*) from email_outbox where kind = 'disbursement_recorded'")).isZero();
        disburse(disbursingAdmin(), code, disbursement(30000, TODAY, "cash", NOTE), key());
        assertThat(count("select count(*) from email_outbox where kind = 'disbursement_recorded' and category = 'staff'")).isEqualTo(1);
        MailCatcher.Mail mail = mailAbout("sample.owner@example.org", "A disbursement was recorded");
        assertThat(mail.subject()).contains("A disbursement was recorded").contains(code);
        assertThat(mail.text()).contains(code).contains("School fees for a family").contains(org.apvgakasinay.support.Xof.en("30,000")).contains("November 24, 2026").contains("Cash")
                .contains("Sample Staff").contains("/admin/cases/" + code + "/money").doesNotContain("Fictional private note");
    }

    // ------------------------------------------------------------------ 2. proof

    @Test
    void mo2_1_aCameraJpeg_isStoredReencoded_andServedAsEvidenceIs() throws Exception {
        String id = disbursed(disbursingAdmin(), "HELP-901", 1000).get("id").asText();
        byte[] sent = Pictures.withExif(Pictures.jpeg(400, 200), 6, "SampleCameraMaker GPS 14.5N 5.9E");
        Browser.Answer stored = upload(disbursingAdmin(), "/api/admin/disbursements/" + id + "/proof", sent, "image/jpeg");
        assertThat(stored.status()).as(stored.body()).isEqualTo(200);
        assertThat(stored.json().at("/proof/format").asText()).isEqualTo("jpeg");
        assertThat(stored.json().at("/proof/width").asInt()).isEqualTo(200);
        assertThat(stored.json().at("/proof/height").asInt()).isEqualTo(400);
        byte[] file = Files.readAllBytes(proofFile(id));
        assertThat(Pictures.contains(file, "SampleCameraMaker")).isFalse();
        assertThat(Pictures.contains(file, "Exif")).isFalse();

        Browser.Answer read = disbursingAdmin().browser().get("/api/admin/disbursements/" + id + "/proof");
        assertThat(read.status()).isEqualTo(200);
        assertThat(read.header("Content-Type")).isEqualTo("image/jpeg");
        assertThat(read.header("Cache-Control")).isEqualTo("no-store");
        assertThat(read.header("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(read.header("Content-Security-Policy")).isEqualTo("default-src 'none'; sandbox");
        assertThat(read.header("Content-Disposition")).startsWith("inline");
        assertThat(audits("money.proof_read")).contains(id);
        assertThat(audits("money.proof_added")).contains(id).contains("sha256");

        // Replaced: the earlier file goes, its row stays known to the sweep, marked gone.
        Path earlier = proofFile(id);
        assertThat(upload(disbursingAdmin(), "/api/admin/disbursements/" + id + "/proof", Pictures.png(120, 90), "image/png").json()
                .at("/proof/format").asText()).isEqualTo("png");
        assertThat(Files.exists(earlier)).isFalse();
        assertThat(count("select count(*) from disbursement_proof where gone_reason = 'replaced'")).isEqualTo(1);
        // Removed, by the owner, who holds donations.confirm too.
        Browser.Answer removed = theOwner().browser().postEmpty("/api/admin/disbursements/" + id + "/proof/delete");
        assertThat(removed.status()).as(removed.body()).isEqualTo(200);
        assertThat(removed.json().get("proof").isNull()).isTrue();
        assertError(theOwner().browser().get("/api/admin/disbursements/" + id + "/proof"), 404, "proof_not_found");
        assertError(theOwner().browser().postEmpty("/api/admin/disbursements/" + id + "/proof/delete"), 404, "proof_not_found");
        assertThat(count("select count(*) from disbursement_proof where gone_at is null")).isZero();
    }

    @Test
    void mo2_2_whatIsNotAPicture_andTooLarge() {
        String id = disbursed(theOwner(), "HELP-901", 1000).get("id").asText();
        byte[] pdf = "%PDF-1.7\n1 0 obj\n<<>>\nendobj\n".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
        assertError(upload(theOwner(), "/api/admin/disbursements/" + id + "/proof", pdf, "image/jpeg"), 400, "proof_invalid");
        assertThat(audits("money.proof_refused")).contains("content");
        byte[] large = new byte[6 * 1024 * 1024];
        new java.util.Random(7).nextBytes(large);
        assertThat(upload(theOwner(), "/api/admin/disbursements/" + id + "/proof", large, "image/jpeg").status()).isEqualTo(413);
        assertThat(count("select count(*) from disbursement_proof")).isZero();
        // Not a disbursement: a donation's entry, a correction's, or nothing.
        assertError(upload(theOwner(), "/api/admin/disbursements/L02/proof", Pictures.jpeg(10, 10), "image/jpeg"), 404, "disbursement_not_found");
        assertError(upload(theOwner(), "/api/admin/disbursements/nothing/proof", Pictures.jpeg(10, 10), "image/jpeg"), 404, "disbursement_not_found");
        assertFieldError(theOwner().browser().get("/api/admin/disbursements/bad%20id/proof"), "entryId", "invalid_format");
    }

    @Test
    void mo2_3_whoMayReadAProof() {
        String id = disbursed(theOwner(), "HELP-901", 1000).get("id").asText();
        upload(theOwner(), "/api/admin/disbursements/" + id + "/proof", Pictures.jpeg(60, 40), "image/jpeg");
        assertError(admin().browser().get("/api/admin/disbursements/" + id + "/proof"), 403, "forbidden");
        assertError(donor("sample.donor@example.org").get("/api/admin/disbursements/" + id + "/proof"), 403, "forbidden");
        assertError(browser().get("/api/admin/disbursements/" + id + "/proof"), 401, "unauthenticated");
    }

    // ------------------------------------------------------------------ 3. correcting

    @Test
    void mo3_1_theOwnerCorrectsPartOfADisbursement() {
        String code = publishedWith(50000);
        String id = disbursed(disbursingAdmin(), code, 30000).get("id").asText();
        Browser.Answer corrected = correct(theOwner(), id, 10000, "money_returned", "Fictional: the family gave back what was not needed.", key());
        assertThat(corrected.status()).as(corrected.body()).isEqualTo(200);
        JsonNode correction = corrected.json().get("corrections").get(0);
        assertThat(correction.get("amount").asLong()).isEqualTo(10000);
        assertThat(correction.get("reason").asText()).isEqualTo("money_returned");
        assertThat(correction.at("/by/displayName").asText()).isEqualTo("Sample Staff");
        assertThat(corrected.json().get("standing").asLong()).isEqualTo(20000);
        JsonNode ledger = publicLedger(code, "en");
        JsonNode reversal = entry(ledger, correction.get("id").asText());
        assertThat(reversal.get("kind").asText()).isEqualTo("disbursement_reversal");
        assertThat(reversal.get("corrects").asText()).isEqualTo(id);
        assertThat(publicCase(code).at("/financials/delivered").asLong()).isEqualTo(20000);
        assertThat(audits("money.disbursement_corrected")).contains(id).contains("money_returned").doesNotContain("gave back");
    }

    @Test
    void mo3_2_mo3_3_mo3_5_whoMayCorrect_andHowMuch() {
        String id = disbursed(theOwner(), "HELP-901", 3000).get("id").asText();
        assertError(correct(disbursingAdmin(), id, 100, "wrong_amount", "Fictional reason.", key()), 403, "forbidden");
        assertThat(correct(theOwner(), id, 2000, "wrong_amount", "Fictional reason.", key()).status()).isEqualTo(200);
        assertError(correct(theOwner(), id, 1001, "wrong_amount", "Fictional reason.", key()), 409, "correction_exceeds_remaining");
        Browser.Answer rest = correct(theOwner(), id, 1000, "recorded_in_error", "Fictional reason.", key());
        assertThat(rest.json().get("standing").asLong()).isZero();
        // A correction is final: correcting one is 404 (MO 11).
        String correctionId = rest.json().get("corrections").get(0).get("id").asText();
        assertError(correct(theOwner(), correctionId, 1, "other", "Fictional reason.", key()), 404, "disbursement_not_found");
        assertError(correct(theOwner(), "L02", 1, "other", "Fictional reason.", key()), 404, "disbursement_not_found");
        // The note is required.
        assertFieldError(post(theOwner().browser(), "/api/admin/disbursements/" + id + "/reversals",
                body(map("amount", 1, "reason", "other", "note", null)), key()), "note", "required");
        assertFieldError(correct(theOwner(), id, 1, "typo", "Fictional reason.", key()), "reason", "invalid_value");
    }

    @Test
    void mo3_4_mo7_8_onADeliveredCaseWithAShortfall_aCorrectionIsRecorded_andFlagsTheCase() {
        // HELP-903 is delivered with a shortfall of 1000. A disbursement there never flags it.
        jdbc.sql("update aid_case set review_flag = false where code = 'HELP-903'").update();
        assertThat(publicCase("HELP-903").at("/financials/hasShortfall").asBoolean()).isTrue();
        assertError(disburse(theOwner(), "HELP-903", disbursement(1, TODAY, "cash", null), key()), 409, "money_exceeds_available");
        confirmedFor("HELP-903", 5000);
        jdbc.sql("update aid_case set review_flag = false where code = 'HELP-903'").update();
        assertThat(disburse(theOwner(), "HELP-903", disbursement(2000, TODAY, "cash", null), key()).status()).isEqualTo(201);
        assertThat(reviewFlag("HELP-903")).as("a disbursement never flags").isFalse();
        assertThat(status("HELP-903")).isEqualTo("delivered");
        // An older disbursement (L13) corrected: recorded, and the correction raises the flag (FT 9).
        Browser.Answer corrected = correct(theOwner(), "L13", 500, "wrong_amount", "Fictional reason.", key());
        assertThat(corrected.status()).as(corrected.body()).isEqualTo(200);
        assertThat(reviewFlag("HELP-903")).isTrue();
        assertThat(status("HELP-903")).isEqualTo("delivered");
        assertThat(audits("case.review_needed")).contains("HELP-903");
    }

    @Test
    void mo7_6c_aGiftConfirmedOnADeliveredCase_stillRaisesTheFlag() {
        jdbc.sql("update aid_case set review_flag = false where code = 'HELP-903'").update();
        confirmedFor("HELP-903", 5000);
        assertThat(reviewFlag("HELP-903")).isTrue();
    }

    // ------------------------------------------------------------------ 7. help delivered

    @Test
    void mo7_1_mo7_2_theHelpDeliveredEmail_saysWhatWasHandedOver() {
        MailCatcher.clear();
        String withMoney = published(false);
        guestGift(withMoney, 150000, "first.guest@example.org");
        disbursed(theOwner(), withMoney, 100000);
        String partly = disbursed(theOwner(), withMoney, 30000).get("id").asText();
        correct(theOwner(), partly, 10000, "wrong_amount", "Fictional reason.", key());
        theOwner().browser().post("/api/admin/cases/" + withMoney + "/deliver",
                body(map("handoverText", null, "useHandoverPhoto", false, "handoverPhotoAlt", null)));
        String without = published(false);
        guestGift(without, 4000, "second.guest@example.org");
        theOwner().browser().post("/api/admin/cases/" + without + "/deliver",
                body(map("handoverText", null, "useHandoverPhoto", false, "handoverPhotoAlt", null)));
        advance(Duration.ofMinutes(31));
        outboxWorker.sendDue();
        MailCatcher.Mail first = mailAbout("first.guest@example.org", "reached the family");
        assertThat(first.text()).contains(org.apvgakasinay.support.Xof.en("120,000") + " was handed over to the family.");
        MailCatcher.Mail second = mailAbout("second.guest@example.org", "reached the family");
        assertThat(second.text().toLowerCase(Locale.ROOT)).doesNotContain("was handed over to the family");
    }

    /** Sends what is due, and returns the one message to an address whose subject has these words. */
    private MailCatcher.Mail mailAbout(String address, String subjectPart) {
        outboxWorker.sendDue();
        for (int attempt = 0; attempt < 50; attempt++) {
            List<MailCatcher.Mail> found = MailCatcher.to(address).stream().filter(mail -> mail.subject().contains(subjectPart)).toList();
            if (!found.isEmpty()) {
                assertThat(found).hasSize(1);
                return found.get(0);
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(interrupted);
            }
        }
        throw new AssertionError("no email to " + address + " about " + subjectPart);
    }

    /** A gift reported for an open case and confirmed for another, as a reviewer may (DL 6.3): a delivered case accepts none itself. */
    private void confirmedFor(String code, long amount) {
        Reported gift = report("HELP-904", amount, details());
        Map<String, Object> confirmation = new java.util.LinkedHashMap<>(confirmationOf(code, amount));
        confirmation.put("note", "Fictional: the donor asked for this case.");
        Browser.Answer answer = post(theOwner().browser(), "/api/admin/donations/" + giftId(gift.reference()) + "/confirm", body(confirmation), key());
        assertThat(answer.status()).as(answer.body()).isEqualTo(200);
    }

    private void guestGift(String code, long amount, String address) {
        Browser guest = visitor();
        Map<String, Object> report = new java.util.LinkedHashMap<>(reportOf(code, amount, details()));
        report.put("updatesEmail", address);
        Reported gift = reported(post(guest, "/api/donations", body(report), key()));
        confirm(theOwner(), gift, code, amount);
    }
}
