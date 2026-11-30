package org.apvgakasinay.donations;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import org.apvgakasinay.identity.Browser;
import org.apvgakasinay.support.SharedPostgres;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * Section 5 of contract/tests/account-acceptance.md: profile pictures for donors and staff
 * (contract/donor-accounts.md 6), shown beside a gift listed by name, and their removal by the
 * super administrator (6.5). In the donations tests because a picture is seen beside a gift.
 */
@ExtendWith(OutputCaptureExtension.class)
class ProfilePictureIT extends DonationIntegration {

    private static final String PICTURE = "/api/me/picture";

    @BeforeEach
    void noPictureFileLeftFromAnotherTest() throws Exception {
        java.nio.file.Path root = SharedPostgres.profilePictureRoot();
        if (Files.isDirectory(root)) {
            try (var files = Files.walk(root)) {
                files.sorted(java.util.Comparator.reverseOrder()).filter(path -> !path.equals(root)).forEach(path -> path.toFile().delete());
            }
        }
    }

    private static Browser.Answer upload(Browser browser, byte[] picture, String type) {
        return browser.sendBytes("POST", PICTURE, picture, type, browser.token);
    }

    private static Browser.Answer settings(Browser browser, boolean shown, String text, String language) {
        Map<String, Object> body = map("shown", shown, "description", text == null ? null : map("text", text, "language", language));
        return browser.post(PICTURE + "/settings", body(body));
    }

    /** A donor whose gift for HELP-901, listed by name, is confirmed; their picture shown with a French description. */
    private record Shown(Browser donor, Reported gift, String url) {
    }

    private Shown donorWithAShownPictureBesideANamedGift(Staff owner, String details) {
        Browser donor = donor("sample.donor@example.org");
        Map<String, Object> report = reportOf("HELP-901", 5000, details);
        report.put("display", map("mode", "named", "publicName", "Sample Named"));
        Reported gift = reported(post(donor, "/api/donations", body(report), key()));
        confirm(owner, gift, "HELP-901", 5000);
        assertThat(upload(donor, Pictures.jpeg(600, 600), "image/jpeg").status()).isEqualTo(200);
        Browser.Answer shown = settings(donor, true, "Un visage souriant", "fr");
        assertThat(shown.status()).as(shown.body()).isEqualTo(200);
        return new Shown(donor, gift, shown.json().get("url").asText());
    }

    private JsonNode donors(String code) {
        Browser.Answer answer = browser().get("/api/cases/" + code + "/donors");
        assertThat(answer.status()).isEqualTo(200);
        assertThat(contract.violations("PublicDonorPage", answer.body())).isEmpty();
        return answer.json().get("items");
    }

    @Test
    void m5_1_storedReencodedWithoutMetadataNotShownAndWithoutDescription() {
        Browser donor = donor("sample.donor@example.org");
        byte[] camera = Pictures.withExif(Pictures.jpeg(1200, 900), 1, "SecretCameraMaker");
        Browser.Answer answer = upload(donor, camera, "image/jpeg");
        assertThat(answer.status()).as(answer.body()).isEqualTo(200);
        assertValid("ProfilePicture", answer);
        assertThat(answer.json().get("width").asInt()).isEqualTo(256);
        assertThat(answer.json().get("height").asInt()).isEqualTo(192);
        assertThat(answer.json().get("shown").asBoolean()).isFalse();
        assertThat(answer.json().get("description").isNull()).isTrue();
        assertThat(answer.json().get("url").isNull()).isTrue();

        Browser.Answer file = donor.get(PICTURE + "/file");
        assertThat(file.status()).isEqualTo(200);
        assertThat(file.header("Cache-Control")).isEqualTo("no-store");
        assertThat(file.header("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(file.header("Content-Disposition")).isEqualTo("inline");
        assertThat(file.header("Content-Security-Policy")).isEqualTo("default-src 'none'; sandbox");
        byte[] stored = storedBytes(donor);
        assertThat(Pictures.contains(stored, "SecretCameraMaker")).isFalse();
        assertThat(Pictures.contains(stored, "Exif")).isFalse();
        BufferedImage image = Pictures.decode(stored);
        assertThat(image.getWidth()).isEqualTo(256);
        assertThat(count("select count(*) from audit_event where event_type = 'account.picture_uploaded'")).isEqualTo(1);
    }

    private byte[] storedBytes(Browser browser) {
        String key = jdbc.sql("select storage_key from account_picture").query(String.class).single();
        try {
            return Files.readAllBytes(SharedPostgres.profilePictureRoot().resolve(key));
        } catch (Exception failure) {
            throw new AssertionError(failure);
        }
    }

    @Test
    void m5_2_whatIsNotAUsablePicture() {
        Browser donor = donor("sample.donor@example.org");
        assertError(upload(donor, Pictures.png(100, 300), "image/png"), 400, "picture_invalid");
        assertError(upload(donor, "GIF89a not really".getBytes(), "image/png"), 400, "picture_invalid");
        byte[] large = new byte[6 * 1024 * 1024];
        assertThat(upload(donor, large, "image/jpeg").status()).isEqualTo(413);
        assertThat(upload(donor, Pictures.png(300, 300), "image/gif").status()).isEqualTo(415);
        assertError(donor.get(PICTURE), 404, "picture_not_found");
        assertThat(count("select count(*) from account_picture")).isZero();
    }

    @Test
    void m5_3_m5_4_aDescriptionIsNeededToShowAndFollowsTheRuleOfAName() {
        Browser donor = donor("sample.donor@example.org");
        assertError(settings(donor, true, "A smile", "en"), 404, "picture_not_found");
        upload(donor, Pictures.jpeg(300, 300), "image/jpeg");
        assertFieldError(settings(donor, true, null, null), "description", "required");
        assertFieldError(settings(donor, true, "Ab​cd", "en"), "description.text", "invalid_format");
        assertFieldError(settings(donor, true, "Ab‮cd", "en"), "description.text", "invalid_format");
        assertFieldError(settings(donor, true, "4111 1111 1111 1111", "en"), "description.text", "card_number");
        assertFieldError(settings(donor, true, " Leading", "en"), "description.text", "invalid_format");
        assertFieldError(settings(donor, true, "x".repeat(161), "en"), "description.text", "too_long");
        assertFieldError(settings(donor, true, "A smile", "de"), "description.language", "invalid_value");
        assertFieldError(donor.post(PICTURE + "/settings", body(map("description", null))), "shown", "required");
        assertThat(jdbc.sql("select count(*) from account_picture where public_token is not null").query(Long.class).single()).isZero();
        // ZWNJ is allowed, as in names.
        assertThat(settings(donor, false, "می‌خواهم", "fr").status()).isEqualTo(200);
    }

    @Test
    void m5_5_m5_6_m5_7_m5_8_shownBesideTheOwnersNamedGiftsOnly() {
        String details = zelle();
        Staff owner = owner();
        Shown shown = donorWithAShownPictureBesideANamedGift(owner, details);
        assertThat(shown.url()).matches("^/media/public/[A-Za-z0-9_-]{22}/thumb\\.jpg$");
        Browser.Answer served = browser().get(shown.url());
        assertThat(served.status()).isEqualTo(200);
        assertThat(served.header("Content-Type")).isEqualTo("image/jpeg");

        JsonNode listed = donors("HELP-901").get(0);
        assertThat(listed.get("name").asText()).isEqualTo("Sample Named");
        assertThat(listed.get("avatarUrl").asText()).isEqualTo(shown.url());
        assertThat(listed.get("avatarAlt").asText()).isEqualTo("Un visage souriant");
        assertThat(listed.get("avatarAltLanguage").asText()).isEqualTo("fr");
        JsonNode inDetail = publicCase("HELP-901").at("/donors/0");
        assertThat(inDetail.get("avatarAlt").asText()).isEqualTo("Un visage souriant");

        // The same donor's anonymous and hidden gifts, and a guest's gift by name: no picture.
        Browser donor = shown.donor();
        Reported anonymous = reported(post(donor, "/api/donations", body(reportOf("HELP-904", 1000, details)), key()));
        confirm(owner, anonymous, "HELP-904", 1000);
        Map<String, Object> guestReport = reportOf("HELP-904", 700, details);
        guestReport.put("display", map("mode", "named", "publicName", "Guest Named"));
        Reported guest = reported(post(visitor(), "/api/donations", body(guestReport), key()));
        confirm(owner, guest, "HELP-904", 700);
        for (JsonNode item : donors("HELP-904")) {
            assertThat(item.get("avatarUrl").isNull()).as(item.toString()).isTrue();
            assertThat(item.has("avatarAlt")).as(item.toString()).isFalse();
            assertThat(item.has("avatarAltLanguage")).as(item.toString()).isFalse();
        }
        // The home page's row shows no picture (owner question 5a).
        Browser.Answer recent = browser().get("/api/donors/recent");
        assertThat(recent.body()).doesNotContain("avatar").doesNotContain(shown.url());
        // "Show less" takes the picture away with the name.
        String id = giftId(shown.gift().reference());
        assertThat(owner.browser().post("/api/admin/donations/" + id + "/listing", body(map("listing", "anonymous"))).status()).isEqualTo(200);
        assertThat(donors("HELP-901").get(0).get("avatarUrl").isNull()).isTrue();
    }

    /** Owner decision of 2026-11-30 (6.3, fifth condition): a disabled account's picture is on no public page. */
    @Test
    void aDisabledAccountsPictureIsHiddenAndShownAgainWhenItIsEnabled() {
        String details = zelle();
        Shown shown = donorWithAShownPictureBesideANamedGift(owner(), details);
        assertThat(donors("HELP-901").get(0).get("avatarUrl").asText()).isEqualTo(shown.url());

        staffAdministration.setEnabled("sample.donor@example.org", false, "test-operator");
        JsonNode hidden = donors("HELP-901").get(0);
        assertThat(hidden.get("name").asText()).isEqualTo("Sample Named");
        assertThat(hidden.get("avatarUrl").isNull()).isTrue();
        assertThat(hidden.has("avatarAlt")).isFalse();
        assertThat(publicCase("HELP-901").at("/donors/0/avatarUrl").isNull()).isTrue();
        assertThat(browser().get(shown.url()).status()).isEqualTo(404);
        // Still marked shown: the owner never withdrew it, so its address was not retired.
        assertThat(count("select count(*) from account_picture where shown_at is not null")).isEqualTo(1);
        assertThat(count("select count(*) from account_picture_token where retired_at is not null")).isZero();

        staffAdministration.setEnabled("sample.donor@example.org", true, "test-operator");
        JsonNode again = donors("HELP-901").get(0);
        assertThat(again.get("avatarUrl").asText()).isEqualTo(shown.url());
        assertThat(again.get("avatarAlt").asText()).isEqualTo("Un visage souriant");
        assertThat(browser().get(shown.url()).status()).isEqualTo(200);
    }

    @Test
    void m5_9_m5_10_aNewPictureOrHidingItRetiresTheAddress() {
        String details = zelle();
        Shown shown = donorWithAShownPictureBesideANamedGift(owner(), details);
        Browser donor = shown.donor();
        Browser.Answer replaced = upload(donor, Pictures.png(400, 400), "image/png");
        assertThat(replaced.status()).isEqualTo(200);
        assertThat(replaced.json().get("shown").asBoolean()).isFalse();
        assertThat(replaced.json().get("description").isNull()).isTrue();
        assertThat(browser().get(shown.url()).status()).isEqualTo(404);
        assertThat(donors("HELP-901").get(0).get("avatarUrl").isNull()).isTrue();

        String again = settings(donor, true, "A drawing of a cat", "en").json().get("url").asText();
        assertThat(again).isNotEqualTo(shown.url()).endsWith("/thumb.png");
        assertThat(browser().get(again).status()).isEqualTo(200);
        assertThat(settings(donor, false, "A drawing of a cat", "en").json().get("url").isNull()).isTrue();
        assertThat(browser().get(again).status()).isEqualTo(404);
        String third = settings(donor, true, "A drawing of a cat", "en").json().get("url").asText();
        assertThat(third).isNotEqualTo(again);
        assertThat(count("select count(*) from account_picture_token")).isEqualTo(3);
        assertThat(count("select count(*) from account_picture_token where retired_at is null")).isEqualTo(1);
    }

    @Test
    void m5_11_m5_12_removedByItsOwner() {
        String details = zelle();
        Shown shown = donorWithAShownPictureBesideANamedGift(owner(), details);
        String key = jdbc.sql("select storage_key from account_picture").query(String.class).single();
        Browser.Answer removed = shown.donor().postEmpty(PICTURE + "/delete");
        assertThat(removed.status()).isEqualTo(204);
        assertThat(browser().get(shown.url()).status()).isEqualTo(404);
        assertError(shown.donor().get(PICTURE), 404, "picture_not_found");
        assertError(shown.donor().get(PICTURE + "/file"), 404, "picture_not_found");
        assertError(shown.donor().postEmpty(PICTURE + "/delete"), 404, "picture_not_found");
        assertThat(Files.exists(SharedPostgres.profilePictureRoot().resolve(key))).isFalse();
        assertThat(shown.donor().post(PICTURE + "/delete", "{}").status()).isEqualTo(400);
    }

    @Test
    void m5_13_staffHavePicturesToo() {
        Staff admin = staff("sample.admin@example.org", "admin");
        assertThat(upload(admin.browser(), Pictures.jpeg(300, 300), "image/jpeg").status()).isEqualTo(200);
        Browser.Answer shown = settings(admin.browser(), true, "Portrait of an organiser", "en");
        assertThat(shown.status()).as(shown.body()).isEqualTo(200);
        assertThat(browser().get(shown.json().get("url").asText()).status()).isEqualTo(200);
        assertError(browser().get(PICTURE), 401, "unauthenticated");
        assertError(pending(owner()).get(PICTURE), 401, "mfa_required");
    }

    @Test
    void m5_14_elevenUploadsInAnHour() {
        Browser donor = donor("sample.donor@example.org");
        for (int i = 0; i < 10; i++) {
            assertThat(upload(donor, Pictures.jpeg(200 + i, 200), "image/jpeg").status()).isEqualTo(200);
        }
        Browser.Answer limited = upload(donor, Pictures.jpeg(300, 300), "image/jpeg");
        assertError(limited, 429, "rate_limited");
        assertThat(count("select count(*) from account_picture_discarded")).isEqualTo(9);
    }

    @Test
    void m5_15_m5_16_m5_17_theSuperAdministratorRemovesThePictureBesideAGift(CapturedOutput output) {
        String details = zelle();
        Staff owner = owner();
        Shown shown = donorWithAShownPictureBesideANamedGift(owner, details);
        String id = giftId(shown.gift().reference());

        Staff admin = staff("sample.admin@example.org", "admin");
        assertError(admin.browser().post("/api/admin/donations/" + id + "/picture/delete", body(map("reason", "offensive"))), 403, "forbidden");
        assertFieldError(owner.browser().post("/api/admin/donations/" + id + "/picture/delete", body(map())), "reason", "required");
        assertFieldError(owner.browser().post("/api/admin/donations/" + id + "/picture/delete", body(map("reason", "ugly"))), "reason", "invalid_value");

        Browser.Answer removed = owner.browser().post("/api/admin/donations/" + id + "/picture/delete", body(map("reason", "offensive")));
        assertThat(removed.status()).as(removed.body()).isEqualTo(204);
        assertThat(removed.body()).isEmpty();
        assertThat(browser().get(shown.url()).status()).isEqualTo(404);
        assertThat(donors("HELP-901").get(0).get("avatarUrl").isNull()).isTrue();
        assertError(shown.donor().get(PICTURE), 404, "picture_not_found");
        JsonNode record = org.apvgakasinay.support.Json.parse(jdbc.sql(
                "select details::text from audit_event where event_type = 'account.picture_removed'").query(String.class).single());
        assertThat(record.get("gift").asText()).isEqualTo(id);
        assertThat(record.get("reason").asText()).isEqualTo("offensive");
        assertThat(record.get("by").asText()).isEqualTo("super_administrator");

        // A gift whose account has no picture any more, and a guest gift: the same answer.
        Reported guest = report("FUND", 900, details);
        confirm(owner, guest, "FUND", 900);
        Browser.Answer again = owner.browser().post("/api/admin/donations/" + id + "/picture/delete", body(map("reason", "other")));
        Browser.Answer ofGuest = owner.browser().post("/api/admin/donations/" + giftId(guest.reference()) + "/picture/delete",
                body(map("reason", "other")));
        assertError(again, 404, "picture_not_found");
        assertError(ofGuest, 404, "picture_not_found");
        assertError(owner.browser().post("/api/admin/donations/don_AAAAAAAAAAAAAAAAAAAAAA/picture/delete", body(map("reason", "other"))),
                404, "donation_not_found");
        assertThat(output.getAll()).doesNotContain("Un visage souriant");
    }

    @Test
    void neverTheDescriptionInTheAuditLogOrTheLog(CapturedOutput output) {
        Browser donor = donor("sample.donor@example.org");
        upload(donor, Pictures.jpeg(300, 300), "image/jpeg");
        settings(donor, true, "Zephyrine under a quince tree", "en");
        assertThat(count("select count(*) from audit_event where details::text like '%quince%'")).isZero();
        assertThat(output.getAll()).doesNotContain("quince");
        assertThat(List.of(count("select count(*) from audit_event where event_type = 'account.picture_settings_changed'"))).containsExactly(1L);
    }
}
