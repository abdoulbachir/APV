package org.apvgakasinay.caseadmin;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import org.apvgakasinay.caseadmin.internal.CaseSweep;
import org.apvgakasinay.donations.Pictures;
import org.apvgakasinay.identity.Browser;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Sections 4, 5 and 6 of contract/tests/case-acceptance.md: pictures, updates, featured cases and the fund. */
class CasePicturesAndUpdatesIT extends CaseAdminIntegration {

    @Autowired
    private CaseSweep sweep;

    @Autowired
    private org.apvgakasinay.media.PictureDecoder decoder;

    private String path(String code, String operation) {
        return "/api/admin/cases/" + code + operation;
    }

    /** A gallery picture added and described by the owner on a published case; its identifier. */
    private String described(String code) {
        String id = uploadJpeg(theOwner(), path(code, "/photos")).json().at("/gallery/0/id").asText();
        theOwner().browser().post(path(code, "/pictures/alt"), body(map("pictures", List.of(alt(id, "A school bag", "Un sac d’école")))));
        return id;
    }

    // ------------------------------------------------------------------ 4. pictures

    @Test
    void ca4_1_whatIsRefused() {
        String code = draft(admin(), englishOnly());
        Browser.Answer small = upload(admin(), path(code, "/cover"), Pictures.jpeg(600, 399), "image/jpeg");
        assertThat(small.status()).isEqualTo(400);
        assertThat(small.code()).isEqualTo("case_photo_invalid");
        assertThat(upload(admin(), path(code, "/cover"), new byte[6 * 1024 * 1024], "image/jpeg").status()).isEqualTo(413);
        assertThat(upload(admin(), path(code, "/cover"), Pictures.png(500, 500), "image/gif").status()).isEqualTo(415);
        assertThat(upload(admin(), path(code, "/cover"), "%PDF-1.7 fictional".getBytes(), "image/jpeg").code()).isEqualTo("case_photo_invalid");
        assertThat(count("select count(*) from case_picture")).isZero();
    }

    @Test
    void ca4_2_aPictureIsWrittenAgain_atTwoSizes_withoutWhatTheFileCarried() throws Exception {
        String code = draft(admin(), englishOnly());
        byte[] sent = Pictures.withExif(Pictures.jpeg(2400, 1800), 6, "GPS-FICTIONAL-MARKER");
        JsonNode cover = upload(admin(), path(code, "/cover"), sent, "image/jpeg").json().get("cover");
        // Orientation 6: turned upright, so the stored picture is taller than wide, and fits 1600.
        assertThat(cover.get("width").asInt()).isEqualTo(1200);
        assertThat(cover.get("height").asInt()).isEqualTo(1600);
        String display = jdbc.sql("select m.storage_key from case_picture p join media_asset m on m.id = p.media_id").query(String.class).single();
        String thumb = jdbc.sql("select thumb_storage_key from case_picture").query(String.class).single();
        byte[] stored = Files.readAllBytes(CASE_PICTURES.resolve(display));
        assertThat(Pictures.contains(stored, "GPS-FICTIONAL-MARKER")).isFalse();
        assertThat(Math.max(Pictures.decode(Files.readAllBytes(CASE_PICTURES.resolve(thumb))).getWidth(),
                Pictures.decode(Files.readAllBytes(CASE_PICTURES.resolve(thumb))).getHeight())).isEqualTo(480);
        Browser.Answer staffCopy = admin().browser().get(path(code, "/pictures/" + cover.get("id").asText()));
        assertThat(staffCopy.status()).isEqualTo(200);
        assertThat(staffCopy.header("Content-Security-Policy")).isEqualTo("default-src 'none'; sandbox");
        assertThat(staffCopy.header("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(staffCopy.header("Cache-Control")).isEqualTo("no-store");
    }

    @Test
    void ca4_3_aNinthGalleryPicture_isRefused() {
        String code = draft(admin(), englishOnly());
        for (int i = 0; i < 8; i++) {
            assertThat(uploadJpeg(admin(), path(code, "/photos")).status()).isEqualTo(200);
        }
        assertThat(uploadJpeg(admin(), path(code, "/photos")).code()).isEqualTo("case_photo_limit");
    }

    @Test
    void ca4_4_replacingAPublicPicture_retiresItsAddress_keepsItsPlaceAndDescription() {
        String code = published(true);
        String first = described(code);
        described(code);
        String oldUrl = detail(theOwner(), code).at("/gallery/0/url").asText();
        assertThat(browser().get(oldUrl).status()).isEqualTo(200);
        JsonNode replaced = upload(theOwner(), path(code, "/photos/" + first + "/replace"), Pictures.png(900, 700), "image/png").json();
        JsonNode place = replaced.at("/gallery/0");
        assertThat(place.get("position").asInt()).isEqualTo(1);
        assertThat(place.at("/alt/en").asText()).isEqualTo("A school bag");
        assertThat(place.get("public").asBoolean()).isTrue();
        assertThat(browser().get(oldUrl).status()).isEqualTo(404);
        assertThat(browser().get(place.get("url").asText()).status()).isEqualTo(200);
    }

    @Test
    void ca4_5_aNewPictureOnAPublishedCase_isPrivateUntilDescribed() {
        String code = published(true);
        JsonNode added = uploadJpeg(theOwner(), path(code, "/photos")).json().at("/gallery/0");
        assertThat(added.get("public").asBoolean()).isFalse();
        assertThat(added.get("url").isNull()).isTrue();
        theOwner().browser().post(path(code, "/pictures/alt"), body(map("pictures", List.of(alt(added.get("id").asText(), "A bag", "Un sac")))));
        assertThat(browser().get(detail(theOwner(), code).at("/gallery/0/url").asText()).status()).isEqualTo(200);
        // An administrator may not add to a published case, but may take a picture down.
        assertThat(uploadJpeg(admin(), path(code, "/photos")).code()).isEqualTo("forbidden");
        assertThat(postEmpty(admin(), path(code, "/photos/" + added.get("id").asText() + "/delete")).status()).isEqualTo(200);
    }

    @Test
    void ca4_6_theGalleryOrder() {
        String code = draft(admin(), englishOnly());
        uploadJpeg(admin(), path(code, "/photos"));
        JsonNode both = uploadJpeg(admin(), path(code, "/photos")).json().get("gallery");
        String a = both.get(0).get("id").asText();
        String b = both.get(1).get("id").asText();
        assertFieldError(admin().browser().post(path(code, "/photos/order"), body(map("pictureIds", List.of(a, a)))), "pictureIds", "invalid_value");
        assertThat(admin().browser().post(path(code, "/photos/order"), body(map("pictureIds", List.of(a)))).code()).isEqualTo("case_state_conflict");
        JsonNode ordered = admin().browser().post(path(code, "/photos/order"), body(map("pictureIds", List.of(b, a)))).json();
        assertThat(ordered.at("/gallery/0/id").asText()).isEqualTo(b);
        assertThat(postEmpty(admin(), path(code, "/photos/" + b + "/delete")).json().at("/gallery/0/position").asInt()).isEqualTo(1);
    }

    @Test
    void ca4_7_theStaffRouteOfADraftsPicture() {
        String code = draft(admin(), englishOnly());
        String id = uploadJpeg(admin(), path(code, "/cover")).json().at("/cover/id").asText();
        assertThat(secondAdmin().browser().get(path(code, "/pictures/" + id)).status()).isEqualTo(200);
        assertThat(donor("donor.two@example.org").get(path(code, "/pictures/" + id)).code()).isEqualTo("forbidden");
    }

    @Test
    void ca4_8_theDecoderBrake() throws Exception {
        String code = draft(admin(), englishOnly());
        decoder.permits().acquire(decoder.permits().availablePermits());
        try {
            Browser.Answer busy = uploadJpeg(admin(), path(code, "/cover"));
            assertThat(busy.status()).isEqualTo(503);
            assertThat(busy.header("Retry-After")).isNotBlank();
        } finally {
            decoder.permits().release(2);
        }
    }

    @Test
    void ca4_9_tokensAreRetiredAndNeverIssuedAgain() {
        String code = published(true);
        described(code);
        consent(admin(), code, true, false, false, false);
        consent(theOwner(), code, true, false, true, false);
        consent(admin(), code, true, false, false, false);
        consent(theOwner(), code, true, false, true, false);
        assertThat(count("select count(*) from case_picture_token")).isEqualTo(3);
        assertThat(count("select count(*) from case_picture_token where retired_at is null")).isEqualTo(1);
        assertThat(count("select count(distinct token) from case_picture_token")).isEqualTo(3);
    }

    @Test
    void ca4_10_ca4_13_handoverPictures_andTheDiscardList() throws Exception {
        String code = published(true);
        uploadJpeg(admin(), path(code, "/handover-photo"));
        assertThat(postEmpty(admin(), path(code, "/handover-photo/delete")).status()).isEqualTo(200);
        assertThat(count("select count(*) from case_picture")).isZero();
        uploadJpeg(admin(), path(code, "/handover-photo"));
        String key = jdbc.sql("select m.storage_key from case_picture p join media_asset m on m.id = p.media_id").query(String.class).single();
        advance(Duration.ofHours(25));
        int[] run = sweep.run();
        assertThat(run[1]).isEqualTo(1);
        assertThat(count("select count(*) from case_picture")).isZero();
        assertThat(Files.exists(CASE_PICTURES.resolve(key))).isFalse();
        assertThat(count("select count(*) from case_picture_discarded")).isZero();
    }

    @Test
    void ca4_11_anImportedCaseFromBefore090() {
        // (The example fixture's stories are shorter than 0.9.0 allows, so its staff detail is not read here.)
        JsonNode history = theOwner().browser().get(path("HELP-901", "/consent")).json();
        assertThat(history.at("/attestations/0/attestedBy").isNull()).isTrue();
        assertThat(history.at("/attestations/0/pictures").asBoolean()).isTrue();
        assertThat(history.at("/attestations/0/picturesInEmails").asBoolean()).isFalse();
        JsonNode listed = theOwner().browser().get("/api/admin/cases?state=active&pageSize=48").json().get("items");
        assertThat(listed.findValues("code").stream().map(JsonNode::asText)).contains("HELP-901");
        for (JsonNode item : listed) {
            if (item.get("code").asText().equals("HELP-901")) {
                assertThat(item.get("author").isNull()).isTrue();
            }
        }
    }

    @Test
    void ca7_26_aMixedDescriptionRequest_isRefusedWhole() {
        String code = published(true);
        String cover = uploadJpeg(theOwner(), path(code, "/cover")).json().at("/cover/id").asText();
        String update = admin().browser().post(path(code, "/updates"), body(map("text", map("en", "Fictional news of the term.", "fr", null),
                "photoAlt", null))).json().get("id").asText();
        String photo = uploadJpeg(admin(), path(code, "/updates/" + update + "/photo")).json().at("/photo/id").asText();
        Browser.Answer refused = admin().browser().post(path(code, "/pictures/alt"), body(map("pictures",
                List.of(alt(photo, "A receipt", "Un reçu"), alt(cover, "A bag", "Un sac")))));
        assertThat(refused.code()).isEqualTo("forbidden");
        assertThat(count("select count(*) from case_update where photo_alt_en is not null")).isZero();
        assertThat(admin().browser().post(path(code, "/pictures/alt"), body(map("pictures", List.of(alt(photo, "A receipt", "Un reçu"))))).status())
                .isEqualTo(200);
    }

    // ------------------------------------------------------------------ 5. updates

    @Test
    void ca5_1_anUpdateInFrenchOnly() {
        String code = published(false);
        Browser.Answer posted = admin().browser().post(path(code, "/updates"), body(map("text", map("en", null, "fr", "Les frais sont payés pour ce trimestre."),
                "photoAlt", null)));
        assertThat(posted.status()).as(posted.body()).isEqualTo(201);
        JsonNode update = browser().get("/api/cases/" + code + "/updates").json().at("/items/0");
        assertThat(update.get("textLanguage").asText()).isEqualTo("fr");
        assertThat(update.get("author").asText()).isNotBlank();
    }

    @Test
    void ca5_2_ca5_3_ca5_4_editingAndTranslating() {
        String code = published(false);
        String id = admin().browser().post(path(code, "/updates"), body(map("text", map("en", "The fees were paid this week.", "fr", null),
                "photoAlt", null))).json().get("id").asText();
        Map<String, Object> edit = map("text", map("en", "The fees were paid this week, all of them.", "fr", null), "photoAlt", null);
        advance(Duration.ofHours(23));
        Staff author = new Staff(admin().email(), signedInAgain(admin()), admin().secret(), admin().recoveryCodes());
        assertThat(author.browser().post(path(code, "/updates/" + id), body(edit)).status()).isEqualTo(200);
        Staff other = new Staff(secondAdmin().email(), signedInAgain(secondAdmin()), secondAdmin().secret(), secondAdmin().recoveryCodes());
        assertThat(other.browser().post(path(code, "/updates/" + id), body(edit)).code()).isEqualTo("forbidden");
        advance(Duration.ofHours(2));
        author = new Staff(admin().email(), signedInAgain(admin()), admin().secret(), admin().recoveryCodes());
        assertThat(author.browser().post(path(code, "/updates/" + id), body(edit)).code()).isEqualTo("case_update_locked");
        advance(Duration.ofDays(2));
        other = new Staff(secondAdmin().email(), signedInAgain(secondAdmin()), secondAdmin().secret(), secondAdmin().recoveryCodes());
        Browser.Answer translated = other.browser().post(path(code, "/updates/" + id + "/translation"),
                body(map("locale", "fr", "text", "Les frais ont été payés cette semaine.")));
        assertThat(translated.status()).as(translated.body()).isEqualTo(200);
        assertThat(translated.json().get("writtenIn").asText()).isEqualTo("en");
        assertThat(translated.json().at("/text/fr").asText()).isEqualTo("Les frais ont été payés cette semaine.");
        assertFieldError(other.browser().post(path(code, "/updates/" + id + "/translation"), body(map("locale", "en", "text", "Rewritten by someone else."))),
                "locale", "invalid_value");
    }

    @Test
    void ca5_5_removingAnUpdateWithAPicture() {
        String code = published(true);
        String id = admin().browser().post(path(code, "/updates"), body(map("text", map("en", "Fictional news with a picture.", "fr", null),
                "photoAlt", map("en", "A receipt", "fr", "Un reçu")))).json().get("id").asText();
        JsonNode withPhoto = uploadJpeg(admin(), path(code, "/updates/" + id + "/photo")).json();
        String url = withPhoto.at("/photo/url").asText();
        assertThat(browser().get(url).status()).isEqualTo(200);
        Browser.Answer removed = postEmpty(secondAdmin(), path(code, "/updates/" + id + "/remove"));
        assertThat(removed.json().get("removedAt").isNull()).isFalse();
        assertThat(browser().get(url).status()).isEqualTo(404);
        assertThat(browser().get("/api/cases/" + code + "/updates").body()).doesNotContain("Fictional news with a picture");
        String details = jdbc.sql("select details::text from audit_event where event_type = 'case.update_removed'").query(String.class).single();
        assertThat(details).doesNotContain("Fictional news");
    }

    @Test
    void ca5_7_noUpdateOnADraft_orAWithdrawnCase() {
        String draft = draft(admin(), englishOnly());
        Map<String, Object> text = map("text", map("en", "Fictional news of the term.", "fr", null), "photoAlt", null);
        assertThat(admin().browser().post(path(draft, "/updates"), body(text)).code()).isEqualTo("case_state_conflict");
        String withdrawn = published(false);
        admin().browser().post(path(withdrawn, "/withdraw"), body(map("confirm", true)));
        assertThat(admin().browser().post(path(withdrawn, "/updates"), body(text)).code()).isEqualTo("case_state_conflict");
    }

    // ------------------------------------------------------------------ 6. featured and the fund

    @Test
    void ca6_1_ca6_2_ca6_3_featuredCases() {
        List<String> codes = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            codes.add(published(false));
        }
        Browser.Answer set = admin().browser().post("/api/admin/featured", body(map("codes", codes)));
        assertThat(set.status()).as(set.body()).isEqualTo(200);
        assertThat(publicCase(codes.get(0)).at("/case/featuredRank").asInt()).isEqualTo(1);
        assertThat(publicCase("HELP-901").at("/case/featuredRank").isNull()).isTrue();
        List<String> five = new ArrayList<>(codes);
        five.add("HELP-901");
        assertThat(admin().browser().post("/api/admin/featured", body(map("codes", five))).status()).isEqualTo(400);
        String draft = draft(admin(), englishOnly());
        assertThat(admin().browser().post("/api/admin/featured", body(map("codes", List.of(draft)))).code()).isEqualTo("case_state_conflict");
        postEmpty(admin(), path(codes.get(1), "/pause"));
        assertThat(admin().browser().get("/api/admin/featured").json().get("codes")).hasSize(3);
        assertThat(admin().browser().post("/api/admin/featured", body(map("codes", List.of(codes.get(1))))).code()).isEqualTo("case_state_conflict");
    }

    @Test
    void ca6_4_ca6_5_theFundText() {
        assertThat(admin().browser().get("/api/admin/fund").code()).isEqualTo("forbidden");
        Map<String, Object> text = map("title", map("en", "General fund", "fr", "Fonds général"),
                "summary", map("en", "Gifts not tied to one case, kept for urgent needs.", "fr", "Des dons non liés à un cas, gardés pour les urgences."),
                "story", map("en", STORY_EN, "fr", STORY_FR + " Texte fictif de test."));
        Browser.Answer saved = theOwner().browser().post("/api/admin/fund", body(text));
        assertThat(saved.status()).as(saved.body()).isEqualTo(200);
        assertThat(publicCase("FUND").at("/case/summary").asText()).isEqualTo("Gifts not tied to one case, kept for urgent needs.");
        Map<String, Object> withGoal = new java.util.LinkedHashMap<>(text);
        withGoal.put("goal", 1000);
        assertFieldError(theOwner().browser().post("/api/admin/fund", body(withGoal)), "goal", "unknown_field");
    }

    @Test
    void ca1_3_twoUploadsAtOnce_bothStored() {
        String code = draft(admin(), englishOnly());
        Browser first = admin().browser();
        Browser second = signedInAgain(admin());
        byte[] picture = Pictures.jpeg(800, 600);
        String token = first.csrf();
        String other = second.csrf();
        List<Browser.Answer> answers = together(List.<Callable<Browser.Answer>>of(
                () -> first.sendBytes("POST", path(code, "/photos"), picture, "image/jpeg", token),
                () -> second.sendBytes("POST", path(code, "/photos"), picture, "image/jpeg", other)));
        assertThat(answers).allMatch(answer -> answer.status() == 200);
        assertThat(count("select count(*) from case_photo p join aid_case c on c.id = p.case_id where c.code = '" + code + "'")).isEqualTo(2);
    }

    @Test
    void ca6_6_theFundTextOfDevelopmentData_matchesFundText() {
        // The example fixture (this test's data) and the full development dataset: their fund has no summary of its own,
        // and gets its story's first sentence (CA 11, 16), so the fund form can be read and saved as it is.
        for (String fixture : List.of("fixtures/example.json", "fixtures/dataset.json")) {
            if (fixture.endsWith("dataset.json")) {
                importer.replaceAllData(org.apvgakasinay.support.Json.readMap(org.apvgakasinay.support.Repo.contract(fixture)));
            }
            Browser.Answer fund = theOwner().browser().get("/api/admin/fund");
            assertThat(fund.status()).as(fixture + " " + fund.body()).isEqualTo(200);
            assertThat(contract.violations("FundText", fund.body())).as(fixture + " " + fund.body()).isEmpty();
            assertThat(fund.json().at("/summary/en").asText()).as(fixture).isNotBlank();
            assertThat(fund.json().at("/summary/fr").asText()).as(fixture).isNotBlank();
            // Saved back unchanged, as the form would.
            Browser.Answer saved = theOwner().browser().post("/api/admin/fund", fund.body());
            assertThat(saved.status()).as(fixture + " " + saved.body()).isEqualTo(200);
        }
        assertThat(theOwner().browser().get("/api/admin/fund").json().at("/summary/en").asText())
                .isEqualTo("A reserve for the next urgent need or gifts above a case's goal.");
    }
}
