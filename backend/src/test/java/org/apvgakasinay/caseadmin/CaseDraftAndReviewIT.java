package org.apvgakasinay.caseadmin;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import org.apvgakasinay.identity.Browser;
import org.junit.jupiter.api.Test;

/** Sections 1 and 2 of contract/tests/case-acceptance.md: drafts and codes, review, publication and consent. */
class CaseDraftAndReviewIT extends CaseAdminIntegration {

    // ------------------------------------------------------------------ 1. drafts and codes

    @Test
    void ca1_1_aDraftInOneLanguage_hasAServerCode_andIsNotPublic() {
        Browser.Answer created = admin().browser().post("/api/admin/cases", body(englishOnly()));
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        String code = created.json().get("code").asText();
        assertThat(code).matches("^HELP-[0-9]{3,6}$");
        assertThat(created.json().get("state").asText()).isEqualTo("draft");
        assertThat(created.json().at("/author/displayName").asText()).isNotBlank();
        assertThat(browser().get("/api/cases/" + code).status()).isEqualTo(404);
        assertThat(browser().get("/api/cases?pageSize=48").body()).doesNotContain(code);
    }

    @Test
    void ca1_2_aBodyNamingWhatTheServerDecides_isRefused() {
        for (String field : List.of("code", "status", "publishedAt", "featuredRank", "consent")) {
            Map<String, Object> texts = englishOnly();
            texts.put(field, field.equals("featuredRank") ? 1 : "x");
            Browser.Answer answer = admin().browser().post("/api/admin/cases", body(texts));
            assertFieldError(answer, field, "unknown_field");
        }
        assertThat(count("select count(*) from aid_case where author_account_id is not null")).isZero();
    }

    @Test
    void ca1_3_twoCreatesAtOnce_getTwoCodes() {
        Browser first = admin().browser();
        Browser second = secondAdmin().browser();
        List<Browser.Answer> answers = together(List.<Callable<Browser.Answer>>of(
                () -> first.post("/api/admin/cases", body(englishOnly())), () -> second.post("/api/admin/cases", body(englishOnly()))));
        assertThat(answers).allMatch(answer -> answer.status() == 201);
        assertThat(answers.get(0).json().get("code").asText()).isNotEqualTo(answers.get(1).json().get("code").asText());
    }

    @Test
    void ca1_4_ca1_5_codesGrowPast999_andAreNeverReused() {
        jdbc.sql("update case_code_counter set last_number = 999").update();
        String code = draft(admin(), englishOnly());
        assertThat(code).isEqualTo("HELP-1000");
        assertThat(postEmpty(admin(), "/api/admin/cases/" + code + "/delete").status()).isEqualTo(204);
        assertThat(draft(admin(), englishOnly())).isEqualTo("HELP-1001");
    }

    @Test
    void ca1_6_ca1_7_ca1_8_theTextRules() {
        Map<String, Object> none = texts(null, null, null, null, STORY_EN, null);
        assertFieldError(admin().browser().post("/api/admin/cases", body(none)), "title", "required");
        assertFieldError(admin().browser().post("/api/admin/cases", body(texts("abc", null, null, null, STORY_EN, null))), "title.en", "too_short");
        assertFieldError(admin().browser().post("/api/admin/cases", body(texts("x".repeat(91), null, null, null, STORY_EN, null))), "title.en", "too_long");
        assertFieldError(admin().browser().post("/api/admin/cases", body(texts("Title", null, "s".repeat(19), null, STORY_EN, null))), "summary.en", "too_short");
        assertFieldError(admin().browser().post("/api/admin/cases", body(texts("Title", null, "s".repeat(201), null, STORY_EN, null))), "summary.en", "too_long");
        assertFieldError(admin().browser().post("/api/admin/cases", body(texts("Title", null, null, null, "s".repeat(49), null))), "story.en", "too_short");
        assertFieldError(admin().browser().post("/api/admin/cases", body(texts("Title", null, null, null, "s".repeat(6001), null))), "story.en", "too_long");
        String paragraphs = STORY_EN + "\n\n" + STORY_EN;
        assertThat(admin().browser().post("/api/admin/cases", body(texts("Title", null, null, null, paragraphs, null))).status()).isEqualTo(201);
        assertFieldError(admin().browser().post("/api/admin/cases", body(texts("Title", null, null, null, STORY_EN + "\r\n" + STORY_EN, null))),
                "story.en", "invalid_format");
        assertFieldError(admin().browser().post("/api/admin/cases", body(texts("Title", null, null, null, STORY_EN + "\n\n\n" + STORY_EN, null))),
                "story.en", "invalid_format");
        assertFieldError(admin().browser().post("/api/admin/cases", body(texts("Title", null, null, null, STORY_EN + "‮", null))),
                "story.en", "invalid_format");
        assertFieldError(admin().browser().post("/api/admin/cases", body(texts("Title\nmore", null, null, null, STORY_EN, null))),
                "title.en", "invalid_format");
    }

    @Test
    void ca1_9_aDraftIsDeleted_withItsPicturesAndPrivateRecord_theAuditKeepsTheCodeOnly() {
        String code = draft(admin(), englishOnly());
        assertThat(uploadJpeg(admin(), "/api/admin/cases/" + code + "/cover").status()).isEqualTo(200);
        assertThat(admin().browser().post("/api/admin/cases/" + code + "/private", body(map("fullName", "Fictional Person", "contact",
                "Through the school", "notes", "Met at the school office."))).status()).isEqualTo(200);
        assertThat(postEmpty(admin(), "/api/admin/cases/" + code + "/delete").status()).isEqualTo(204);
        assertThat(count("select count(*) from aid_case where code = '" + code + "'")).isZero();
        assertThat(count("select count(*) from case_picture")).isZero();
        assertThat(count("select count(*) from case_private p where not exists (select 1 from aid_case c where c.id = p.case_id)")).isZero();
        String details = jdbc.sql("select details::text from audit_event where event_type = 'case.draft_deleted'").query(String.class).single();
        assertThat(details).contains(code).doesNotContain("School fees").doesNotContain("Fictional Person");
        assertThat(admin().browser().get("/api/admin/cases/" + code).status()).isEqualTo(404);
    }

    @Test
    void ca1_10_aPublishedCase_andACaseInReview_cannotBeDeleted() {
        String code = published(false);
        assertThat(postEmpty(theOwner(), "/api/admin/cases/" + code + "/delete").code()).isEqualTo("case_state_conflict");
        String inReview = draft(admin(), englishOnly());
        postEmpty(admin(), "/api/admin/cases/" + inReview + "/submit");
        Browser.Answer refused = postEmpty(admin(), "/api/admin/cases/" + inReview + "/delete");
        assertThat(refused.status()).isEqualTo(409);
        assertThat(refused.code()).isEqualTo("case_state_conflict");
    }

    @Test
    void ca1_11_aDonor_andAVisitor_cannotCreate() {
        Browser donor = donor("donor.one@example.org");
        assertThat(donor.post("/api/admin/cases", body(englishOnly())).code()).isEqualTo("forbidden");
        Browser visitor = visitor();
        assertThat(visitor.post("/api/admin/cases", body(englishOnly())).status()).isEqualTo(401);
    }

    // ------------------------------------------------------------------ 2. review, publication and consent

    @Test
    void ca2_1_theAuthorSubmitsAnEnglishOnlyDraft() {
        String code = draft(admin(), englishOnly());
        Browser.Answer submitted = postEmpty(admin(), "/api/admin/cases/" + code + "/submit");
        assertThat(submitted.status()).as(submitted.body()).isEqualTo(200);
        assertThat(submitted.json().get("state").asText()).isEqualTo("in_review");
        assertThat(browser().get("/api/cases/" + code).status()).isEqualTo(404);
        assertThat(count("select count(*) from case_email_job where kind = 'case_review_waiting'")).isEqualTo(1);
    }

    @Test
    void ca2_2_whoMayEditADraft_andACaseInReview() {
        String code = draft(admin(), englishOnly());
        assertThat(secondAdmin().browser().post("/api/admin/cases/" + code, body(complete())).code()).isEqualTo("forbidden");
        // A malformed body is refused at step 7, before the authorship of step 8.
        assertThat(secondAdmin().browser().post("/api/admin/cases/" + code, body(map("title", "x"))).status()).isEqualTo(400);
        postEmpty(admin(), "/api/admin/cases/" + code + "/submit");
        assertThat(admin().browser().post("/api/admin/cases/" + code, body(complete())).code()).isEqualTo("forbidden");
        assertThat(secondAdmin().browser().post("/api/admin/cases/" + code, body(complete())).code()).isEqualTo("forbidden");
        assertThat(theOwner().browser().post("/api/admin/cases/" + code, body(complete())).status()).isEqualTo(200);
    }

    @Test
    void ca2_2b_aCaseInReviewIsNotPublicAnywhere() {
        String code = draft(admin(), complete());
        postEmpty(admin(), "/api/admin/cases/" + code + "/submit");
        assertThat(browser().get("/api/cases/" + code).code()).isEqualTo("case_not_found");
        String details = zelle();
        Browser guest = visitor();
        // Answered as a draft and an unknown code are (DL 3: 400 on caseCode): nothing tells that the case exists.
        Browser.Answer report = post(guest, "/api/donations", body(reportOf(code, 5000, details)), key());
        Browser.Answer unknown = post(visitor(), "/api/donations", body(reportOf("HELP-99999", 5000, details)), key());
        assertFieldError(report, "caseCode", "invalid_value");
        assertThat(report.json().at("/error/message").asText()).isEqualTo(unknown.json().at("/error/message").asText());
        assertThat(browser().get("/api/cases?pageSize=48").body()).doesNotContain(code);
    }

    @Test
    void ca2_2c_sendBackAndWithdrawingASubmission_returnToDraft() {
        String code = draft(admin(), englishOnly());
        postEmpty(admin(), "/api/admin/cases/" + code + "/submit");
        assertThat(postEmpty(admin(), "/api/admin/cases/" + code + "/withdraw-submission").json().get("state").asText()).isEqualTo("draft");
        postEmpty(admin(), "/api/admin/cases/" + code + "/submit");
        Browser.Answer back = theOwner().browser().post("/api/admin/cases/" + code + "/send-back",
                body(map("comment", "Please add the French title and story.")));
        assertThat(back.status()).as(back.body()).isEqualTo(200);
        assertThat(back.json().get("state").asText()).isEqualTo("draft");
    }

    @Test
    void ca2_3_anAdministratorCannotApproveOrSendBack() {
        String code = draft(admin(), complete());
        postEmpty(admin(), "/api/admin/cases/" + code + "/submit");
        assertThat(postEmpty(secondAdmin(), "/api/admin/cases/" + code + "/approve").code()).isEqualTo("forbidden");
        assertThat(secondAdmin().browser().post("/api/admin/cases/" + code + "/send-back", body(map("comment", "Looks fine to me."))).code())
                .isEqualTo("forbidden");
    }

    @Test
    void ca2_4_aSendBack_isShownToTheAuthor_butIsInNoPublicAnswerAndNoAuditDetail() {
        String code = draft(admin(), englishOnly());
        postEmpty(admin(), "/api/admin/cases/" + code + "/submit");
        theOwner().browser().post("/api/admin/cases/" + code + "/send-back", body(map("comment", "Please add a summary in French.")));
        JsonNode seen = detail(admin(), code);
        assertThat(seen.at("/reviewComments/0/comment").asText()).isEqualTo("Please add a summary in French.");
        assertThat(jdbc.sql("select string_agg(details::text, ' ') from audit_event").query(String.class).single())
                .doesNotContain("summary in French");
        assertThat(count("select count(*) from case_email_job where kind = 'case_review_sent_back'")).isEqualTo(1);
    }

    @Test
    void ca2_5_ca2_6_ca2_7_approvalNeedsTheTextsAndTheConsent() {
        String code = draft(admin(), englishOnly());
        postEmpty(admin(), "/api/admin/cases/" + code + "/submit");
        // 2.6: missing French texts, named.
        Browser.Answer incomplete = postEmpty(theOwner(), "/api/admin/cases/" + code + "/approve");
        assertThat(incomplete.code()).isEqualTo("case_incomplete");
        assertThat(incomplete.body()).contains("summary.fr").contains("title.fr").contains("story.fr");
        // 2.5: complete, but no consent recorded.
        theOwner().browser().post("/api/admin/cases/" + code, body(complete()));
        assertThat(postEmpty(theOwner(), "/api/admin/cases/" + code + "/approve").code()).isEqualTo("case_consent_missing");
        // 2.7: a public name without the name consent.
        Map<String, Object> named = complete();
        named.put("publicName", "Amina");
        theOwner().browser().post("/api/admin/cases/" + code, body(named));
        consent(theOwner(), code, true, false, false, false);
        Browser.Answer name = postEmpty(theOwner(), "/api/admin/cases/" + code + "/approve");
        assertThat(name.code()).isEqualTo("case_consent_missing");
        assertThat(name.body()).contains("publicName");
        assertThat(detail(theOwner(), code).get("state").asText()).isEqualTo("in_review");
    }

    @Test
    void ca2_6_aPictureShownNeedsBothDescriptions() {
        String code = draft(admin(), complete());
        uploadJpeg(admin(), "/api/admin/cases/" + code + "/cover");
        postEmpty(admin(), "/api/admin/cases/" + code + "/submit");
        consent(theOwner(), code, true, false, true, false);
        Browser.Answer refused = postEmpty(theOwner(), "/api/admin/cases/" + code + "/approve");
        assertThat(refused.code()).isEqualTo("case_incomplete");
        assertThat(refused.body()).contains("cover.alt.en").contains("cover.alt.fr");
    }

    @Test
    void ca2_8_approval_publishes_givesPicturesAddresses_andQueuesTheEmails() {
        String code = draft(admin(), complete());
        String cover = uploadJpeg(admin(), "/api/admin/cases/" + code + "/cover").json().at("/cover/id").asText();
        admin().browser().post("/api/admin/cases/" + code + "/pictures/alt", body(map("pictures",
                List.of(alt(cover, "A school bag on a table", "Un sac d’école sur une table")))));
        postEmpty(admin(), "/api/admin/cases/" + code + "/submit");
        consent(theOwner(), code, true, true, true, false);
        Browser.Answer approved = postEmpty(theOwner(), "/api/admin/cases/" + code + "/approve");
        assertThat(approved.status()).as(approved.body()).isEqualTo(200);
        assertThat(approved.json().get("state").asText()).isEqualTo("active");
        assertThat(approved.json().get("publishedAt").isNull()).isFalse();
        String url = approved.json().at("/cover/url").asText();
        assertThat(url).startsWith("/media/public/");
        JsonNode publicCase = publicCase(code);
        assertThat(publicCase.at("/case/summary").asText()).isEqualTo(SUMMARY_EN);
        assertThat(publicCase.at("/case/photoUrl").asText()).isEqualTo(url);
        assertThat(browser().get(url).status()).isEqualTo(200);
        assertThat(browser().get(url.replace("display", "thumb")).status()).isEqualTo(200);
        assertThat(count("select count(*) from case_email_job where kind in ('case_new', 'case_review_approved')")).isEqualTo(2);
    }

    @Test
    void ca2_9_withoutThePictureConsent_noPictureHasAnAddress() {
        String code = draft(admin(), complete());
        String cover = uploadJpeg(admin(), "/api/admin/cases/" + code + "/cover").json().at("/cover/id").asText();
        admin().browser().post("/api/admin/cases/" + code + "/pictures/alt", body(map("pictures", List.of(alt(cover, "A school bag", "Un sac")))));
        postEmpty(admin(), "/api/admin/cases/" + code + "/submit");
        consent(theOwner(), code, true, false, false, false);
        assertThat(postEmpty(theOwner(), "/api/admin/cases/" + code + "/approve").status()).isEqualTo(200);
        assertThat(publicCase(code).at("/case/photoUrl").isNull()).isTrue();
        assertThat(count("select count(*) from media_asset where published")).isEqualTo(
                count("select count(*) from media_asset m where published and not exists (select 1 from case_picture p where p.media_id = m.id)"));
    }

    @Test
    void ca2_10_consentRequestRules() {
        String code = draft(admin(), englishOnly());
        Browser.Answer emailsOnly = admin().browser().post("/api/admin/cases/" + code + "/consent", body(map("story", true, "name", false,
                "pictures", false, "picturesInEmails", true, "guardian", false, "consentGivenOn", TODAY)));
        assertFieldError(emailsOnly, "picturesInEmails", "invalid_value");
        Browser.Answer tomorrow = admin().browser().post("/api/admin/cases/" + code + "/consent", body(map("story", true, "name", false,
                "pictures", false, "picturesInEmails", false, "guardian", false, "consentGivenOn", "2099-01-01")));
        assertThat(tomorrow.status()).isEqualTo(400);
        Browser.Answer named = admin().browser().post("/api/admin/cases/" + code + "/consent", body(map("story", true, "name", false,
                "pictures", false, "picturesInEmails", false, "guardian", false, "consentGivenOn", TODAY, "attestedBy", "acc_x")));
        assertFieldError(named, "attestedBy", "unknown_field");
    }

    @Test
    void ca2_11_twoApprovalsAtOnce_oneSucceeds() {
        String code = draft(admin(), complete());
        postEmpty(admin(), "/api/admin/cases/" + code + "/submit");
        consent(theOwner(), code, true, false, false, false);
        Browser first = theOwner().browser();
        Browser second = signedInAgain(theOwner());
        List<Browser.Answer> answers = together(List.<Callable<Browser.Answer>>of(
                () -> first.postEmpty("/api/admin/cases/" + code + "/approve"), () -> second.postEmpty("/api/admin/cases/" + code + "/approve")));
        assertThat(answers.stream().map(Browser.Answer::status).sorted().toList()).containsExactly(200, 409);
        assertThat(count("select count(*) from case_email_job where kind = 'case_new'")).isEqualTo(1);
        assertThat(count("select count(*) from case_email_job where kind = 'case_review_approved'")).isEqualTo(1);
    }

    @Test
    void ca2_12_theOwnerApprovesTheirOwnCase_noStaffEmailToThemselves() {
        String code = draft(theOwner(), complete());
        postEmpty(theOwner(), "/api/admin/cases/" + code + "/submit");
        consent(theOwner(), code, true, false, false, false);
        assertThat(postEmpty(theOwner(), "/api/admin/cases/" + code + "/approve").status()).isEqualTo(200);
        assertThat(count("select count(*) from case_email_job where kind = 'case_review_approved'")).isZero();
    }

    @Test
    void ca2_13_anAdministrator_andAPublishedCase() {
        String code = published(false);
        Map<String, Object> changed = complete();
        changed.put("story", map("en", STORY_EN + " More.", "fr", STORY_FR));
        assertThat(admin().browser().post("/api/admin/cases/" + code, body(changed)).code()).isEqualTo("forbidden");
        assertThat(consent(admin(), code, true, false, true, false).code()).isEqualTo("forbidden");
        assertThat(consent(admin(), code, true, false, false, false).status()).isEqualTo(200);
    }

    @Test
    void ca2_14_ca2_15_narrowing_retiresEveryAddress_wideningIssuesNewOnes() {
        String code = published(true);
        String cover = uploadJpeg(theOwner(), "/api/admin/cases/" + code + "/cover").json().at("/cover/id").asText();
        theOwner().browser().post("/api/admin/cases/" + code + "/pictures/alt", body(map("pictures", List.of(alt(cover, "A school bag", "Un sac")))));
        String first = detail(theOwner(), code).at("/cover/url").asText();
        assertThat(browser().get(first).status()).isEqualTo(200);
        consent(admin(), code, true, false, false, false);
        assertThat(browser().get(first).status()).isEqualTo(404);
        assertThat(count("select count(*) from case_picture_token where retired_at is not null")).isEqualTo(1);
        consent(theOwner(), code, true, false, true, false);
        String second = detail(theOwner(), code).at("/cover/url").asText();
        assertThat(second).isNotEqualTo(first).startsWith("/media/public/");
        assertThat(browser().get(second).status()).isEqualTo(200);
        assertThat(browser().get(first).status()).isEqualTo(404);
    }

    @Test
    void ca2_16_ca2_16b_takingAwayTheNameOrTheStory() {
        String code = draft(admin(), complete());
        Map<String, Object> named = complete();
        named.put("publicName", "Amina");
        admin().browser().post("/api/admin/cases/" + code, body(named));
        postEmpty(admin(), "/api/admin/cases/" + code + "/submit");
        consent(theOwner(), code, true, true, false, false);
        postEmpty(theOwner(), "/api/admin/cases/" + code + "/approve");
        assertThat(consent(theOwner(), code, true, false, false, false).status()).isEqualTo(409);
        theOwner().browser().post("/api/admin/cases/" + code, body(complete()));
        assertThat(consent(theOwner(), code, true, false, false, false).status()).isEqualTo(200);
        assertThat(consent(theOwner(), code, false, false, false, false).code()).isEqualTo("case_state_conflict");
        String draft = draft(admin(), englishOnly());
        assertThat(consent(admin(), draft, false, false, false, false).status()).isEqualTo(200);
    }

    @Test
    void ca2_17_everyAttestationIsKept() {
        String code = draft(admin(), englishOnly());
        consent(admin(), code, true, false, false, false);
        consent(admin(), code, true, true, true, true);
        Browser.Answer history = admin().browser().get("/api/admin/cases/" + code + "/consent");
        assertThat(history.json().get("attestations")).hasSize(2);
        assertThat(history.json().at("/attestations/0/picturesInEmails").asBoolean()).isTrue();
        assertThat(history.json().at("/attestations/1/attestedBy/displayName").asText()).isNotBlank();
    }

    @Test
    void ca2_19_publicAnswersCarryNoPrivateDetail() {
        String code = draft(admin(), complete());
        admin().browser().post("/api/admin/cases/" + code + "/private", body(map("fullName", "Fictional Private Name", "contact",
                "fictional contact line", "notes", "fictional private note")));
        postEmpty(admin(), "/api/admin/cases/" + code + "/submit");
        theOwner().browser().post("/api/admin/cases/" + code + "/send-back", body(map("comment", "Fictional review comment text.")));
        postEmpty(admin(), "/api/admin/cases/" + code + "/submit");
        consent(theOwner(), code, true, false, false, false);
        postEmpty(theOwner(), "/api/admin/cases/" + code + "/approve");
        String everything = browser().get("/api/cases/" + code).body() + browser().get("/api/cases?pageSize=48").body()
                + browser().get("/api/cases/" + code + "/updates").body();
        assertThat(everything).doesNotContain("Fictional Private Name").doesNotContain("fictional contact line")
                .doesNotContain("fictional private note").doesNotContain("Fictional review comment").doesNotContain("consent");
    }
}
