package org.apvgakasinay.caseadmin;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.apvgakasinay.caseadmin.internal.CaseSweep;
import org.apvgakasinay.identity.Browser;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Section 3 of contract/tests/case-acceptance.md: after publication. */
class CaseLifecycleIT extends CaseAdminIntegration {

    @Autowired
    private CaseSweep sweep;

    private String path(String code, String operation) {
        return "/api/admin/cases/" + code + operation;
    }

    /** A gift of this amount reported and confirmed for the case. */
    private void gift(String code, long amount) {
        confirm(theOwner(), report(code, amount, zelle()), code, amount);
    }

    @Test
    void ca3_1_editingAPublishedStory_isPublicAtOnce_andAuditedByFieldName() {
        String code = published(false);
        Map<String, Object> changed = complete();
        changed.put("story", map("en", STORY_EN + " A fictional new sentence.", "fr", STORY_FR));
        assertThat(theOwner().browser().post(path(code, ""), body(changed)).status()).isEqualTo(200);
        assertThat(publicCase(code).at("/case/story").asText()).endsWith("A fictional new sentence.");
        String details = jdbc.sql("select details::text from audit_event where event_type = 'case.edited'").query(String.class).single();
        assertThat(details).contains("story").doesNotContain("fictional new sentence");
    }

    @Test
    void ca3_2_aPublishedCaseStaysComplete() {
        String code = published(false);
        Map<String, Object> partial = complete();
        partial.put("title", map("en", "School fees for a family", "fr", null));
        Browser.Answer refused = theOwner().browser().post(path(code, ""), body(partial));
        assertThat(refused.code()).isEqualTo("case_incomplete");
        assertThat(refused.body()).contains("title.fr");
    }

    @Test
    void ca3_3_theGoalMovesActiveAndFunded() {
        String code = published(false);
        gift(code, 5000);
        Map<String, Object> lower = complete();
        lower.put("goal", 5000);
        assertThat(theOwner().browser().post(path(code, ""), body(lower)).json().get("state").asText()).isEqualTo("funded");
        Map<String, Object> higher = complete();
        higher.put("goal", 9000);
        assertThat(theOwner().browser().post(path(code, ""), body(higher)).json().get("state").asText()).isEqualTo("active");
        String details = jdbc.sql("select string_agg(details::text, ' ') from audit_event where event_type = 'case.edited'").query(String.class).single();
        assertThat(details).contains("goal_from").contains("goal_to");
    }

    @Test
    void ca3_4_aDeadlineInThePast_isRefused() {
        Map<String, Object> past = complete();
        past.put("deadline", "2026-11-01");
        assertFieldError(admin().browser().post("/api/admin/cases", body(past)), "deadline", "out_of_range");
    }

    @Test
    void ca3_5_aPause_refusesNewReports_andAResumeAcceptsThem() {
        String code = published(false);
        String details = zelle();
        assertThat(postEmpty(admin(), path(code, "/pause")).json().get("paused").asBoolean()).isTrue();
        Browser.Answer refused = post(visitor(), "/api/donations", body(reportOf(code, 5000, details)), key());
        assertThat(refused.code()).isEqualTo("case_not_accepting");
        assertThat(postEmpty(admin(), path(code, "/resume")).json().get("acceptingDonations").asBoolean()).isTrue();
        assertThat(post(visitor(), "/api/donations", body(reportOf(code, 5000, details)), key()).status()).isEqualTo(201);
        assertThat(count("select count(*) from case_email_job where kind not in ('case_new', 'case_review_waiting', 'case_review_approved')")).isZero();
    }

    @Test
    void ca3_6_endingTheCollection_isForGood() {
        String code = published(false);
        gift(code, 120000);
        JsonNode ended = postEmpty(admin(), path(code, "/end-collection")).json();
        assertThat(ended.get("acceptingDonations").asBoolean()).isFalse();
        assertThat(ended.get("collectionEndedAt").isNull()).isFalse();
        assertThat(ended.get("collectionGoalReached").asBoolean()).isTrue();
        assertThat(count("select count(*) from case_email_job where kind = 'case_collection_ended'")).isEqualTo(1);
        assertThat(postEmpty(admin(), path(code, "/resume")).code()).isEqualTo("case_state_conflict");
        assertThat(postEmpty(admin(), path(code, "/end-collection")).code()).isEqualTo("case_state_conflict");
    }

    @Test
    void ca3_7_theDeadlineSweep_endsTheCollectionAtItsCutoff() {
        String code = draft(admin(), complete());
        Map<String, Object> withDeadline = complete();
        withDeadline.put("deadline", "2026-11-25");
        admin().browser().post(path(code, ""), body(withDeadline));
        postEmpty(admin(), path(code, "/submit"));
        consent(theOwner(), code, true, false, false, false);
        postEmpty(theOwner(), path(code, "/approve"));
        theOwner().browser().post("/api/admin/featured", body(map("codes", List.of(code))));
        advance(Duration.ofDays(3));
        // The sweep judges the deadline by the public reads' clock (pinned in the tests, as the fixtures pin it in dev).
        publicClock.pin(START.plus(Duration.ofDays(3)));
        Staff again = new Staff(admin().email(), signedInAgain(admin()), admin().secret(), admin().recoveryCodes());
        assertThat(detail(again, code).get("acceptingDonations").asBoolean()).isFalse();
        // The fixture's own cases whose deadline passed end with it.
        assertThat(sweep.run()[0]).isGreaterThanOrEqualTo(1);
        JsonNode after = detail(again, code);
        assertThat(after.get("collectionEndedAt").isNull()).isFalse();
        assertThat(after.get("featuredRank").isNull()).isTrue();
        assertThat(count("select count(*) from case_email_job j join aid_case c on c.id = j.case_id where j.kind = 'case_collection_ended'"
                + " and c.code = '" + code + "'")).isEqualTo(1);
        assertThat(sweep.run()[0]).isZero();
    }

    @Test
    void ca3_8_ca3_10_markingDelivered_endsTheCollectionWithoutItsEmail() {
        String code = published(false);
        gift(code, 3000);
        Browser.Answer delivered = admin().browser().post(path(code, "/deliver"),
                body(map("handoverText", null, "useHandoverPhoto", false, "handoverPhotoAlt", null)));
        assertThat(delivered.status()).as(delivered.body()).isEqualTo(200);
        assertThat(delivered.json().get("state").asText()).isEqualTo("delivered");
        assertThat(delivered.json().get("collectionEndedAt").isNull()).isFalse();
        assertThat(delivered.json().get("delivered").asLong()).isZero();
        assertThat(count("select count(*) from case_email_job where kind = 'case_collection_ended'")).isZero();
        assertThat(count("select count(*) from case_email_job where kind = 'case_help_delivered'")).isEqualTo(1);
    }

    @Test
    void ca3_9_markingDelivered_withTheHandoverUpdate() {
        String code = published(true);
        assertThat(uploadJpeg(admin(), path(code, "/handover-photo")).status()).isEqualTo(200);
        Map<String, Object> handover = map("handoverText", map("en", "The school fees were paid today, with the family.", "fr", null),
                "useHandoverPhoto", true, "handoverPhotoAlt", map("en", "School supplies handed over", "fr", "Des fournitures remises"));
        Browser.Answer delivered = admin().browser().post(path(code, "/deliver"), body(handover));
        assertThat(delivered.status()).as(delivered.body()).isEqualTo(200);
        JsonNode update = browser().get("/api/cases/" + code + "/updates").json().at("/items/0");
        assertThat(update.get("text").asText()).isEqualTo("The school fees were paid today, with the family.");
        assertThat(update.get("photoUrl").asText()).startsWith("/media/public/");
        assertThat(browser().get(update.get("photoUrl").asText()).status()).isEqualTo(200);
        Map<String, Object> noText = map("handoverText", null, "useHandoverPhoto", true, "handoverPhotoAlt", map("en", "A picture", "fr", "Une image"));
        assertFieldError(admin().browser().post(path(published(true), "/deliver"), body(noText)), "handoverText", "required");
        Map<String, Object> noAlt = map("handoverText", map("en", "Handed over today.", "fr", null), "useHandoverPhoto", true, "handoverPhotoAlt", null);
        assertFieldError(admin().browser().post(path(published(true), "/deliver"), body(noAlt)), "handoverPhotoAlt", "required");
    }

    @Test
    void ca3_11_closing() {
        String delivered = published(false);
        admin().browser().post(path(delivered, "/deliver"), body(map("handoverText", null, "useHandoverPhoto", false, "handoverPhotoAlt", null)));
        assertThat(postEmpty(admin(), path(delivered, "/close")).json().get("state").asText()).isEqualTo("closed");
        String empty = published(false);
        assertThat(postEmpty(admin(), path(empty, "/close")).code()).isEqualTo("case_state_conflict");
        postEmpty(admin(), path(empty, "/end-collection"));
        assertThat(postEmpty(admin(), path(empty, "/close")).json().get("state").asText()).isEqualTo("closed");
    }

    @Test
    void ca3_12_ca3_13_reopening_andEndingAgain() {
        String code = published(false);
        gift(code, 4000);
        postEmpty(admin(), path(code, "/end-collection"));
        admin().browser().post(path(code, "/deliver"), body(map("handoverText", null, "useHandoverPhoto", false, "handoverPhotoAlt", null)));
        postEmpty(admin(), path(code, "/close"));
        Browser.Answer reopened = admin().browser().post(path(code, "/reopen"), body(map("reopenCollection", true)));
        assertThat(reopened.status()).as(reopened.body()).isEqualTo(200);
        assertThat(reopened.json().get("state").asText()).isEqualTo("active");
        assertThat(reopened.json().get("acceptingDonations").asBoolean()).isTrue();
        long jobs = count("select count(*) from case_email_job");
        assertThat(postEmpty(admin(), path(code, "/end-collection")).status()).isEqualTo(200);
        // The reopening gave up the first ending's waiting job (F1 of the review); the new ending queues its own.
        assertThat(count("select count(*) from case_email_job")).isEqualTo(jobs + 1);
        assertThat(count("select count(*) from case_email_job where kind = 'case_collection_ended' and outcome = 'collection_reopened'")).isEqualTo(1);
    }

    @Test
    void ca3_14_withdrawal() {
        String code = published(true);
        String cover = uploadJpeg(theOwner(), path(code, "/cover")).json().at("/cover/id").asText();
        theOwner().browser().post(path(code, "/pictures/alt"), body(map("pictures", List.of(alt(cover, "A school bag", "Un sac")))));
        String url = detail(theOwner(), code).at("/cover/url").asText();
        admin().browser().post(path(code, "/updates"), body(map("text", map("en", "Fictional news of the family.", "fr", null), "photoAlt", null)));
        admin().browser().post(path(code, "/private"), body(map("fullName", "Fictional Real Name", "contact", "c", "notes", "n")));
        theOwner().browser().post("/api/admin/featured", body(map("codes", List.of(code))));
        gift(code, 2500);
        Browser.Answer withdrawn = admin().browser().post(path(code, "/withdraw"), body(map("confirm", true)));
        assertThat(withdrawn.status()).as(withdrawn.body()).isEqualTo(200);
        JsonNode publicView = publicCase(code);
        assertThat(publicView.at("/case/title").asText()).isEqualTo("Case withdrawn");
        assertThat(publicView.at("/case/publicName").asText()).isEmpty();
        assertThat(publicView.at("/case/received").asLong()).isEqualTo(2500);
        assertThat(publicView.at("/case/featuredRank").isNull()).isTrue();
        assertThat(browser().get(url).status()).isEqualTo(404);
        assertThat(browser().get("/api/cases/" + code + "/updates").body()).doesNotContain("Fictional news");
        assertThat(admin().browser().get(path(code, "/private")).json().get("fullName").asText()).isEmpty();
        assertThat(admin().browser().get(path(code, "/consent")).json().get("attestations")).isNotEmpty();
        assertThat(browser().get("/api/cases?q=school&pageSize=48").body()).doesNotContain(code);
        assertThat(count("select count(*) from case_email_job where handled_at is null and abandoned_at is null")).isZero();
    }

    @Test
    void ca3_15_ca3_16_aWithdrawnCaseIsFinal_andAnyAdministratorMayWithdraw() {
        String code = published(false);
        assertThat(secondAdmin().browser().post(path(code, "/withdraw"), body(map("confirm", true))).status()).isEqualTo(200);
        assertThat(theOwner().browser().post(path(code, ""), body(complete())).code()).isEqualTo("case_state_conflict");
        assertThat(postEmpty(theOwner(), path(code, "/approve")).code()).isEqualTo("case_state_conflict");
        assertThat(postEmpty(theOwner(), path(code, "/delete")).code()).isEqualTo("case_state_conflict");
        assertThat(postEmpty(theOwner(), path(code, "/submit")).code()).isEqualTo("case_state_conflict");
        assertFieldError(admin().browser().post(path(published(false), "/withdraw"), body(map("confirm", false))), "confirm", "invalid_value");
    }

    @Test
    void ca3_reviewFlag_isSetByACorrection_andCleared() {
        String code = published(false);
        gift(code, 2000);
        admin().browser().post(path(code, "/deliver"), body(map("handoverText", null, "useHandoverPhoto", false, "handoverPhotoAlt", null)));
        jdbc.sql("update aid_case set review_flag = true where code = :code").param("code", code).update();
        assertThat(postEmpty(admin(), path(code, "/review-flag/clear")).json().get("reviewFlag").asBoolean()).isFalse();
        assertThat(postEmpty(admin(), path(code, "/review-flag/clear")).code()).isEqualTo("case_state_conflict");
    }

    @Test
    void ca3_7b_withTheFixtureClock_theSweepLeavesFixtureCollectionsAsThePublicReadsShowThem() {
        // As in the dev profile: the public reads keep the fixture's instant while real time runs on, here two months.
        java.util.Map<String, Boolean> before = new java.util.LinkedHashMap<>();
        for (String code : jdbc.sql("select code from aid_case where status in ('active', 'funded', 'delivered', 'closed')").query(String.class).list()) {
            before.put(code, publicCase(code).at("/case/acceptingDonations").asBoolean());
        }
        assertThat(before.get("HELP-901")).isTrue();
        advance(Duration.ofDays(60));
        sweep.run();
        // Every public answer is as before; a collection the sweep ended was one the reads already showed closed.
        for (String code : before.keySet()) {
            assertThat(publicCase(code).at("/case/acceptingDonations").asBoolean()).as(code).isEqualTo(before.get(code));
        }
        for (String ended : jdbc.sql("select code from aid_case where collection_ended_at is not null").query(String.class).list()) {
            assertThat(before.get(ended)).as(ended).isFalse();
        }
        assertThat(count("select count(*) from aid_case where code = 'HELP-901' and collection_ended_at is not null")).isZero();
        // Once the reads' clock passes a fixture deadline (HELP-901: 2027-01-18), the sweep and the reads agree it ended.
        publicClock.pin(java.time.Instant.parse("2027-02-01T12:00:00Z"));
        assertThat(sweep.run()[0]).isGreaterThanOrEqualTo(1);
        assertThat(publicCase("HELP-901").at("/case/acceptingDonations").asBoolean()).isFalse();
        assertThat(count("select count(*) from aid_case where code = 'HELP-901' and collection_ended_at is not null")).isEqualTo(1);
    }

    @Test
    void ca3_fixtureSummaries_areImported_andTheFundsIsDerivedOnlyWhenMissing() {
        java.util.Map<String, Object> fixture = org.apvgakasinay.support.Json.readMap(org.apvgakasinay.support.Repo.contract("fixtures/example.json"));
        @SuppressWarnings("unchecked")
        List<java.util.Map<String, Object>> cases = (List<java.util.Map<String, Object>>) fixture.get("cases");
        for (java.util.Map<String, Object> c : cases) {
            if ("HELP-901".equals(c.get("code"))) {
                c.put("summary", map("en", "A fictional summary given by the fixture.", "fr", "Un résumé fictif donné par le jeu de données."));
            }
            if ("fund".equals(c.get("kind"))) {
                c.put("summary", map("en", "The fixture's own fund summary, fictional.", "fr", "Le résumé du fonds donné par le jeu de données."));
            }
        }
        importer.replaceAllData(fixture);
        assertThat(publicCase("HELP-901").at("/case/summary").asText()).isEqualTo("A fictional summary given by the fixture.");
        assertThat(publicCase("FUND").at("/case/summary").asText()).isEqualTo("The fixture's own fund summary, fictional.");
        assertThat(publicCase("HELP-904").at("/case/summary").isMissingNode()).isTrue();
        // Without one, the fund's summary is its story's first sentence.
        for (java.util.Map<String, Object> c : cases) {
            c.remove("summary");
        }
        importer.replaceAllData(fixture);
        assertThat(publicCase("FUND").at("/case/summary").asText()).isEqualTo("Sample fund that tops up cases.");
    }
}
