package org.apvgakasinay.team;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.awt.image.BufferedImage;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import org.apvgakasinay.donations.Pictures;
import org.apvgakasinay.identity.Browser;
import org.apvgakasinay.media.PictureDecoder;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Sections 6 and 6a of contract/tests/team-acceptance.md: uploading, storing, serving, replacing
 * and removing a member's photo, and the one-request replacement of the photo of a published
 * member with its attestation (decision 7).
 */
class TeamPhotoIT extends TeamIntegration {

    @Autowired
    private PictureDecoder decoder;

    private static BufferedImage picture(byte[] bytes) {
        return Pictures.decode(bytes);
    }

    // ------------------------------------------------------------------ 6. photos

    @Test
    void t6_1_t6_2_aPhotoIsScaledDownToFit800AndNeverEnlarged() throws Exception {
        String large = member("Large Photo");
        Browser.Answer stored = upload(large, Pictures.jpeg(1600, 1200), "image/jpeg", null);

        assertThat(stored.status()).as(stored.body()).isEqualTo(200);
        assertValid("TeamMemberDetail", stored);
        JsonNode photo = stored.json().get("photo");
        assertThat(photo.get("format").asText()).isEqualTo("jpeg");
        assertThat(photo.get("width").asInt()).isEqualTo(800);
        assertThat(photo.get("height").asInt()).isEqualTo(600);
        assertThat(photo.get("public").asBoolean()).isFalse();
        assertThat(photo.get("url").isNull()).isTrue();
        assertThat(team().json().get("members")).isEmpty();

        String small = member("Small Photo");
        JsonNode smallPhoto = uploadPng(small, 400, 400, false).json().get("photo");
        assertThat(smallPhoto.get("width").asInt()).isEqualTo(400);
        assertThat(smallPhoto.get("format").asText()).isEqualTo("png");
        BufferedImage served = picture(bytes("/api/admin/team/members/" + small + "/photo", ownerBrowser()).body());
        assertThat(served.getWidth()).isEqualTo(400);
    }

    @Test
    void t6_3_t6_4_theStoredFileIsWrittenAgainWithoutWhatItCarried() throws Exception {
        String id = member("Camera Photo");
        // A phone's photo, turned, with a camera's data in it, and something appended after the picture.
        byte[] camera = Pictures.withExif(Pictures.jpeg(300, 240), 6, "SecretCameraMaker");
        byte[] appended = new byte[camera.length + 20];
        System.arraycopy(camera, 0, appended, 0, camera.length);
        System.arraycopy("APPENDED-PRIVATE-DATA".getBytes(StandardCharsets.US_ASCII), 0, appended, camera.length, 20);

        Browser.Answer stored = upload(id, appended, "image/jpeg", null);
        assertThat(stored.status()).as(stored.body()).isEqualTo(200);
        byte[] file = bytes("/api/admin/team/members/" + id + "/photo", ownerBrowser()).body();

        assertThat(file).isNotEqualTo(appended);
        assertThat(Pictures.contains(file, "SecretCameraMaker")).isFalse();
        assertThat(Pictures.contains(file, "APPENDED")).isFalse();
        assertThat(Pictures.contains(file, "Exif")).isFalse();
        // The orientation was applied to the pixels: 300 by 240 turned is 240 by 300.
        BufferedImage upright = picture(file);
        assertThat(upright.getWidth()).isEqualTo(240);
        assertThat(upright.getHeight()).isEqualTo(300);
        // The database keeps the facts of the stored file, and its SHA-256.
        String sha = jdbc.sql("select encode(p.sha256, 'hex') from team_member_photo p join team_member m on m.id = p.member_id where m.public_id = :id")
                .param("id", id).query(String.class).single();
        assertThat(sha).isEqualTo(java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(file)));
    }

    @Test
    void t6_5_t6_6_theDeclaredTypeAndSizeAreJudgedFirst() throws Exception {
        String id = member("Wrong Type");
        for (String type : List.of("image/gif", "application/pdf", "image/svg+xml")) {
            assertError(upload(id, Pictures.png(300, 300), type, null), 415, "unsupported_media_type");
        }
        assertError(upload(id, new byte[5 * 1024 * 1024 + 1], "image/png", null), 413, "payload_too_large");
        assertThat(photoFiles()).isEmpty();
        assertThat(count("select count(*) from team_member_photo")).isZero();
    }

    @Test
    void t6_7_t6_8_onlyAPictureWithinTheLimitsIsStored() throws Exception {
        String id = member("Bad Content");
        assertThat(uploadPng(id, 300, 300, false).status()).isEqualTo(200);
        String before = storageKey(id);
        byte[] gif = Pictures.encode(Pictures.halves(300, 300), "gif");
        byte[] pdf = "%PDF-1.4\n1 0 obj\n<<>>\nendobj\n".getBytes(StandardCharsets.US_ASCII);
        byte[] svg = "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"300\" height=\"300\"/>".getBytes(StandardCharsets.US_ASCII);
        for (byte[] content : List.of(gif, pdf, svg, "just some text".getBytes(StandardCharsets.US_ASCII), Pictures.png(150, 150))) {
            assertError(upload(id, content, "image/png", null), 400, "team_photo_invalid");
        }
        assertThat(storageKey(id)).as("the previous photo is unchanged").isEqualTo(before);
        assertThat(photoFiles()).hasSize(1);
        assertThat(auditCount("team.photo_refused")).isEqualTo(5);
    }

    @Test
    void t6_10_aNewPhotoOfAnUnpublishedMemberReplacesTheOld() throws Exception {
        String id = member("Two Photos");
        assertThat(uploadPng(id, 300, 300, false).status()).isEqualTo(200);
        String first = storageKey(id);
        assertThat(upload(id, Pictures.jpeg(500, 500), "image/jpeg", null).status()).isEqualTo(200);

        assertThat(storageKey(id)).isNotEqualTo(first);
        assertThat(photoFiles()).as("one stored file for the member").hasSize(1);
        assertThat(detail(id).at("/photo/format").asText()).isEqualTo("jpeg");
    }

    @Test
    void t6_11_withBothDecodersBusyAnUploadIsAskedToComeBack() throws Exception {
        String id = member("Busy Decoders");
        decoder.permits().acquire(2);
        try {
            Browser.Answer busy = uploadPng(id, 300, 300, false);
            assertError(busy, 503, "unavailable");
            assertThat(busy.header("Retry-After")).isEqualTo("5");
            assertThat(photoFiles()).isEmpty();
        } finally {
            decoder.permits().release(2);
        }
        assertThat(uploadPng(id, 300, 300, false).status()).isEqualTo(200);
    }

    @Test
    void t6_12_aRefusedUploadIsNeverDecoded() throws Exception {
        String published = publishedWithPhoto("Published Already");
        decoder.permits().acquire(2);
        try {
            // If the picture were decoded, these would wait for a decoder and answer 503.
            assertError(upload("mem_0000000000000000000000", Pictures.png(300, 300), "image/png", null), 404, "team_member_not_found");
            assertError(upload(published, Pictures.png(300, 300), "image/png", null), 409, "team_attestation_required");
        } finally {
            decoder.permits().release(2);
        }
        Browser donor = donor("photo.donor@example.org");
        assertError(donor.sendBytes("POST", "/api/admin/team/members/" + published + "/photo", Pictures.png(300, 300), "image/png", donor.token),
                403, "forbidden");
    }

    @Test
    void t6_13_t6_14_theStaffRouteServesTheStoredFileAsAPictureOnly() throws Exception {
        String id = member("Staff View");
        assertThat(uploadPng(id, 300, 300, false).status()).isEqualTo(200);

        HttpResponse<byte[]> served = bytes("/api/admin/team/members/" + id + "/photo", ownerBrowser());
        assertThat(served.statusCode()).isEqualTo(200);
        assertThat(served.headers().firstValue("Content-Type")).hasValue("image/png");
        assertThat(served.headers().firstValue("Cache-Control")).hasValue("no-store");
        assertThat(served.headers().firstValue("X-Content-Type-Options")).hasValue("nosniff");
        assertThat(served.headers().firstValue("Content-Disposition").orElseThrow()).startsWith("inline");
        assertThat(served.headers().firstValue("Content-Security-Policy")).hasValue("default-src 'none'; sandbox");

        String bare = member("No Photo");
        assertError(ownerBrowser().get("/api/admin/team/members/" + bare + "/photo"), 404, "team_photo_not_found");
        assertError(ownerBrowser().get("/api/admin/team/members/mem_0000000000000000000000/photo"), 404, "team_member_not_found");
    }

    @Test
    void t6_15_t6_18_thePublicAddressServesThePictureForFiveMinutesAndNothingElse() {
        publishedWithPhoto("Public Photo");
        String url = publicUrl("Public Photo");

        HttpResponse<byte[]> served = bytes(url, null);
        assertThat(served.statusCode()).isEqualTo(200);
        assertThat(served.headers().firstValue("Cache-Control")).hasValue("max-age=300, public");
        assertThat(served.headers().firstValue("Content-Type")).hasValue("image/png");
        assertThat(served.headers().firstValue("X-Content-Type-Options")).hasValue("nosniff");
        assertThat(picture(served.body()).getWidth()).isEqualTo(400);
        // The same token with another variant or format names nothing.
        assertThat(bytes(url.replace("/display.png", "/thumb.png"), null).statusCode()).isEqualTo(404);
        assertThat(bytes(url.replace(".png", ".jpg"), null).statusCode()).isEqualTo(404);
        // An address built from what is known of the member names nothing either.
        String id = roster().json().at("/members/0/id").asText();
        for (String guess : List.of(id, "Public-Photo-Public-Photo", "0000000000000000000001")) {
            assertThat(bytes("/media/public/" + guess + "/display.png", null).statusCode()).as(guess).isEqualTo(404);
        }
    }

    @Test
    void t6_16_t6_17_removingThePhotoOfAPublishedMember() throws Exception {
        String id = publishedWithPhoto("Removing Photo");
        String url = publicUrl("Removing Photo");

        Browser.Answer removed = ownerBrowser().postEmpty("/api/admin/team/members/" + id + "/photo/delete");

        assertThat(removed.status()).as(removed.body()).isEqualTo(200);
        assertThat(removed.json().get("photo").isNull()).isTrue();
        assertThat(removed.json().get("published").asBoolean()).as("the member stays published").isTrue();
        assertThat(removed.json().at("/consent/photo").asBoolean()).isFalse();
        assertThat(team().json().at("/members/0/photo").isNull()).isTrue();
        assertThat(bytes(url, null).statusCode()).isEqualTo(404);
        assertThat(photoFiles()).isEmpty();
        assertError(ownerBrowser().postEmpty("/api/admin/team/members/" + id + "/photo/delete"), 404, "team_photo_not_found");
    }

    @Test
    void t6_19_everyAddressIsNew() {
        String id = publishedWithPhoto("Many Addresses");
        Set<String> seen = new HashSet<>();
        seen.add(publicUrl("Many Addresses"));
        for (int i = 0; i < 4; i++) {
            ownerBrowser().postEmpty("/api/admin/team/members/" + id + "/unpublish");
            publish(id, true);
            seen.add(publicUrl("Many Addresses"));
            assertThat(uploadPng(id, 300 + i, 300, true).status()).isEqualTo(200);
            seen.add(publicUrl("Many Addresses"));
        }
        assertThat(seen).hasSize(9);
        assertThat(count("select count(*) from team_photo_token")).isEqualTo(9);
        assertThat(count("select count(*) from team_photo_token where retired_at is null")).isEqualTo(1);
    }

    // ------------------------------------------------------------------ L2: a read never follows a link

    /** Independent acceptance at 9134338, finding L2: a stored file replaced by a link was served by the public route. */
    @Test
    void l2_aStoredPhotoThatIsALinkIsAnsweredAsMissing() throws Exception {
        String id = publishedWithPhoto("Linked Photo");
        String url = publicUrl("Linked Photo");
        java.nio.file.Path file = PHOTOS.resolve(storageKey(id));
        java.nio.file.Path outside = java.nio.file.Files.write(java.nio.file.Files.createTempFile("apv-private", ".png"), Pictures.png(250, 250));
        try {
            java.nio.file.Files.delete(file);
            java.nio.file.Files.createSymbolicLink(file, outside);

            assertThat(bytes(url, null).statusCode()).as("the public route").isEqualTo(404);
            assertError(ownerBrowser().get("/api/admin/team/members/" + id + "/photo"), 404, "team_photo_not_found");
        } finally {
            java.nio.file.Files.deleteIfExists(file);
            java.nio.file.Files.delete(outside);
        }
    }

    @Test
    void l2_aPhotoUnderADirectoryThatIsALinkIsAnsweredAsMissing() throws Exception {
        String id = publishedWithPhoto("Linked Directory");
        String url = publicUrl("Linked Directory");
        String key = storageKey(id);
        java.nio.file.Path level = PHOTOS.resolve(key.substring(0, 2));
        java.nio.file.Path outside = java.nio.file.Files.createTempDirectory("apv-private-directory");
        java.nio.file.Files.write(outside.resolve(key.substring(3)), Pictures.png(250, 250));
        try {
            java.nio.file.Files.delete(PHOTOS.resolve(key));
            java.nio.file.Files.delete(level);
            java.nio.file.Files.createSymbolicLink(level, outside);

            assertThat(bytes(url, null).statusCode()).isEqualTo(404);
            assertError(ownerBrowser().get("/api/admin/team/members/" + id + "/photo"), 404, "team_photo_not_found");
            // Removing the photo deletes nothing through the link.
            ownerBrowser().postEmpty("/api/admin/team/members/" + id + "/photo/delete");
            assertThat(outside.resolve(key.substring(3))).exists();
        } finally {
            java.nio.file.Files.deleteIfExists(level);
            try (var all = java.nio.file.Files.list(outside)) {
                for (java.nio.file.Path inside : all.toList()) {
                    java.nio.file.Files.delete(inside);
                }
            }
            java.nio.file.Files.delete(outside);
        }
    }

    // ------------------------------------------------------------------ 6a. replacing the photo of a published member

    @Test
    void t6a_1_t6a_2_t6a_4_oneRequestReplacesThePhotoTheAddressAndTheAttestation() throws Exception {
        String id = publishedWithPhoto("Replaced Photo");
        JsonNode before = detail(id);
        String oldUrl = publicUrl("Replaced Photo");
        nextCode();

        Browser.Answer replaced = upload(id, Pictures.jpeg(600, 600), "image/jpeg", "true");

        assertThat(replaced.status()).as(replaced.body()).isEqualTo(200);
        assertValid("TeamMemberDetail", replaced);
        JsonNode member = replaced.json();
        String newUrl = member.at("/photo/url").asText();
        assertThat(newUrl).isNotEqualTo(oldUrl).endsWith("/display.jpg");
        assertThat(member.at("/photo/public").asBoolean()).isTrue();
        assertThat(member.at("/consent/photo").asBoolean()).isTrue();
        assertThat(member.at("/consent/attestedAt").asText()).isNotEqualTo(before.at("/consent/attestedAt").asText());
        assertThat(member.get("publishedAt")).as("the member stayed published throughout").isEqualTo(before.get("publishedAt"));
        assertThat(publicUrl("Replaced Photo")).isEqualTo(newUrl);
        assertThat(bytes(newUrl, null).statusCode()).isEqualTo(200);
        assertThat(bytes(oldUrl, null).statusCode()).isEqualTo(404);
        assertThat(photoFiles()).hasSize(1);
        List<String> fields = new ArrayList<>();
        member.get("photo").fieldNames().forEachRemaining(fields::add);
        assertThat(fields).as("no pending or previous photo").containsExactlyInAnyOrder("format", "width", "height", "bytes", "uploadedAt", "public", "url");
    }

    @Test
    void t6a_3_thePublicReadNeverShowsTwoPhotosOrNone() {
        String id = publishedWithPhoto("Steady Photo");
        Browser browser = ownerBrowser();
        List<Callable<Integer>> work = new ArrayList<>();
        work.add(() -> {
            browser.extraHeaders.put("X-Photo-Consent-Attested", "true");
            return browser.sendBytes("POST", "/api/admin/team/members/" + id + "/photo", Pictures.jpeg(700, 700), "image/jpeg", browser.token).status();
        });
        for (int i = 0; i < 6; i++) {
            work.add(() -> {
                JsonNode member = team().json().at("/members/0");
                return member.get("photo").isNull() ? -1 : 1;
            });
        }
        List<Integer> results = together(work);
        browser.extraHeaders.remove("X-Photo-Consent-Attested");
        assertThat(results.get(0)).isEqualTo(200);
        assertThat(results.subList(1, results.size())).allSatisfy(result -> assertThat(result).isEqualTo(1));
    }

    @Test
    void t6a_5_theAttestationHeaderHasOneValue() {
        String id = publishedWithPhoto("Header Values");
        String key = storageKey(id);
        for (String value : List.of("false", "1", "TRUE", "")) {
            assertFieldError(upload(id, Pictures.png(300, 300), "image/png", value), "X-Photo-Consent-Attested", "invalid_value");
        }
        assertThat(storageKey(id)).isEqualTo(key);
    }

    @Test
    void t6a_6_t6a_7_theHeaderBelongsToAPublication() throws Exception {
        String id = member("Unpublished Member");
        assertError(uploadPng(id, 300, 300, true), 409, "team_state_conflict");
        assertThat(photoFiles()).isEmpty();
        assertThat(count("select count(*) from team_member where attested_at is not null")).isZero();

        Browser.Answer withoutHeader = uploadPng(id, 300, 300, false);
        assertThat(withoutHeader.status()).isEqualTo(200);
        assertThat(withoutHeader.json().get("consent").isNull()).isTrue();
        assertThat(withoutHeader.json().at("/photo/public").asBoolean()).isFalse();
    }

    @Test
    void t6a_8_t6a_9_aMemberPublishedWithoutAPhotoGainsOne() throws Exception {
        Browser.Answer created = create(memberBody("Later Photo", text("Founder", "Fondatrice"), null, null));
        String noDescription = created.json().get("id").asText();
        publish(noDescription, false);
        assertError(uploadPng(noDescription, 300, 300, true), 409, "team_member_incomplete");
        assertThat(photoFiles()).isEmpty();

        String id = member("Gains A Photo");
        publish(id, false);
        Browser.Answer gained = uploadPng(id, 300, 300, true);
        assertThat(gained.status()).as(gained.body()).isEqualTo(200);
        assertThat(gained.json().at("/consent/photo").asBoolean()).isTrue();
        assertThat(publicUrl("Gains A Photo")).isNotNull();
    }

    @Test
    void t6a_10_aRefusedReplacementLeavesEverythingAsItWas() throws Exception {
        String id = publishedWithPhoto("Kept Photo");
        JsonNode before = detail(id);
        String url = publicUrl("Kept Photo");

        assertError(upload(id, "not a picture".getBytes(StandardCharsets.US_ASCII), "image/png", "true"), 400, "team_photo_invalid");
        decoder.permits().acquire(2);
        try {
            assertError(uploadPng(id, 300, 300, true), 503, "unavailable");
        } finally {
            decoder.permits().release(2);
        }
        assertThat(detail(id).get("photo")).isEqualTo(before.get("photo"));
        assertThat(detail(id).get("consent")).isEqualTo(before.get("consent"));
        assertThat(bytes(url, null).statusCode()).isEqualTo(200);
        assertThat(photoFiles()).hasSize(1);
    }

    @Test
    void t6a_12_twoReplacementsAtOnceLeaveOnePhotoAndOneAddress() throws Exception {
        String id = publishedWithPhoto("Racing Photos");
        Browser browser = ownerBrowser();
        browser.extraHeaders.put("X-Photo-Consent-Attested", "true");
        List<Integer> statuses;
        try {
            statuses = together(List.<Callable<Browser.Answer>>of(
                    () -> browser.sendBytes("POST", "/api/admin/team/members/" + id + "/photo", Pictures.png(310, 310), "image/png", browser.token),
                    () -> browser.sendBytes("POST", "/api/admin/team/members/" + id + "/photo", Pictures.png(320, 320), "image/png", browser.token)))
                    .stream().map(Browser.Answer::status).toList();
        } finally {
            browser.extraHeaders.remove("X-Photo-Consent-Attested");
        }
        assertThat(statuses).containsExactly(200, 200);
        assertThat(count("select count(*) from team_photo_token where retired_at is null")).isEqualTo(1);
        assertThat(count("select count(*) from team_photo_token")).isEqualTo(3);
        assertThat(photoFiles()).hasSize(1);
    }

    @Test
    void t6a_13_whoAttestsAndWhenAreTheServersToSay() {
        String id = publishedWithPhoto("Server Says");
        Browser browser = ownerBrowser();
        browser.extraHeaders.put("X-Attested-By", "acc_7Yk2mQ9xT1bLw4RmN8cYp3");
        browser.extraHeaders.put("X-Attested-At", "2020-01-01T00:00:00Z");
        Browser.Answer replaced;
        try {
            replaced = uploadPng(id, 300, 300, true);
        } finally {
            browser.extraHeaders.remove("X-Attested-By");
            browser.extraHeaders.remove("X-Attested-At");
        }
        assertThat(replaced.status()).isEqualTo(200);
        assertThat(replaced.json().at("/consent/attestedBy/displayName").asText()).isEqualTo("Sample Staff");
        assertThat(replaced.json().at("/consent/attestedAt").asText()).startsWith("2026-");
    }

    @Test
    void t6a_17_t6a_18_theOrderOfChecksAndTheLimitsAreThoseOfEveryUpload() {
        String id = publishedWithPhoto("Same Checks");
        Browser browser = ownerBrowser();
        browser.extraHeaders.put("X-Photo-Consent-Attested", "true");
        try {
            browser.extraHeaders.put("Origin", "https://elsewhere.example");
            assertError(browser.sendBytes("POST", "/api/admin/team/members/" + id + "/photo", Pictures.png(300, 300), "image/png", browser.token), 403, "forbidden");
            browser.extraHeaders.remove("Origin");
            assertError(browser.sendBytes("POST", "/api/admin/team/members/" + id + "/photo", Pictures.png(300, 300), "image/png", "wrong-token-wrong-token"),
                    403, "csrf_invalid");
            assertError(browser.sendBytes("POST", "/api/admin/team/members/" + id + "/photo", new byte[5 * 1024 * 1024 + 1], "image/png", browser.token),
                    413, "payload_too_large");
            assertError(browser.sendBytes("POST", "/api/admin/team/members/" + id + "/photo", Pictures.png(300, 300), "image/gif", browser.token),
                    415, "unsupported_media_type");
        } finally {
            browser.extraHeaders.remove("X-Photo-Consent-Attested");
            browser.extraHeaders.remove("Origin");
        }
    }
}
