package org.apvgakasinay.donations;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.apvgakasinay.identity.Browser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * Section 6 of contract/tests/account-acceptance.md: what holds for every new operation of
 * contract 0.7.0. The token and the origin are checked before anything else, an unsupported
 * method is 405, a key named twice is refused, and nothing private reaches the log at any level.
 */
@ExtendWith({org.apvgakasinay.support.RestoreLogLevels.class, OutputCaptureExtension.class})
class DonorAccountChecksIT extends DonationIntegration {

    /** Every new POST with a JSON body, and a valid body for it. */
    private static final List<String[]> JSON_POSTS = List.of(
            new String[] {"/api/me/donations/claim", "{\"trackingCode\":\"7K4M-2QXD-9FTR-C3VZ-H8NW\"}"},
            new String[] {"/api/me/delete", "{\"currentPassword\":\"" + PASSWORD + "\",\"hideNameOnGifts\":false}"},
            new String[] {"/api/me/picture/settings", "{\"shown\":false,\"description\":null}"});

    @Test
    void m6_1_withoutAToken_withAStaleOne_fromAnotherOrigin_nothingChanges() {
        Browser donor = donor("sample.donor@example.org");
        for (String[] post : JSON_POSTS) {
            assertError(donor.post(post[0], post[1], null), 403, "csrf_invalid");
            assertError(donor.post(post[0], post[1], "stale-token-of-a-session-long-gone"), 403, "csrf_invalid");
            donor.extraHeaders.put("Origin", "https://elsewhere.example");
            assertError(donor.post(post[0], post[1]), 403, "forbidden");
            donor.extraHeaders.remove("Origin");
        }
        assertError(donor.sendBytes("POST", "/api/me/picture", Pictures.jpeg(300, 300), "image/jpeg", null), 403, "csrf_invalid");
        assertError(donor.send("POST", "/api/me/picture/delete", null, null, null), 403, "csrf_invalid");
        assertThat(donor.get("/api/me").status()).isEqualTo(200);
        assertThat(count("select count(*) from account where deleted_at is not null")).isZero();
        assertThat(count("select count(*) from account_picture")).isZero();
    }

    @Test
    void m6_2_anotherMethodIs405WithAllow() {
        Browser donor = donor("sample.donor@example.org");
        for (String path : List.of("/api/me/donations", "/api/me/donations/claim", "/api/me/delete", "/api/me/picture", "/api/me/picture/file",
                "/api/me/picture/settings", "/api/me/picture/delete", "/api/admin/donations/don_AAAAAAAAAAAAAAAAAAAAAA/picture/delete")) {
            Browser.Answer answer = donor.send("PUT", path, null, null, donor.token);
            assertThat(answer.status()).as(path).isEqualTo(405);
            assertThat(answer.header("Allow")).as(path).isNotBlank();
        }
        assertThat(donor.send("DELETE", "/api/me/picture", null, null, donor.token).header("Allow")).contains("GET").contains("POST");
    }

    @Test
    void m6_3_aKeyNamedTwiceIsRefusedNamingIt() {
        Browser donor = donor("sample.donor@example.org");
        assertFieldError(donor.post("/api/me/donations/claim", "{\"trackingCode\":\"A\",\"trackingCode\":\"B\"}"), "trackingCode", "invalid_value");
        assertFieldError(donor.post("/api/me/delete", "{\"currentPassword\":\"" + PASSWORD + "\",\"hideNameOnGifts\":true,\"hideNameOnGifts\":false}"),
                "hideNameOnGifts", "invalid_value");
        assertFieldError(donor.post("/api/me/picture/settings",
                "{\"shown\":false,\"description\":{\"text\":\"A smile\",\"text\":\"Another\",\"language\":\"en\"}}"), "description.text", "invalid_value");
        Staff owner = owner();
        assertFieldError(owner.browser().post("/api/admin/donations/don_AAAAAAAAAAAAAAAAAAAAAA/picture/delete",
                "{\"reason\":\"other\",\"reason\":\"offensive\"}"), "reason", "invalid_value");
        assertThat(count("select count(*) from account where deleted_at is not null")).isZero();
    }

    @Test
    void m6_4_nothingPrivateInTheLogAtTrace(CapturedOutput output) {
        String details = zelle();
        Reported gift = report("HELP-901", 2500, details);
        Browser donor = donor("zephyrine.marlowquist@example.org");
        LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());
        for (String name : List.of("org.apvgakasinay", "org.springframework.web", "org.springframework.http", "org.springframework.security",
                "org.springframework.session", "org.springframework.jdbc", "org.apache.coyote", "org.apache.catalina", "org.postgresql")) {
            logging.setLogLevel(name, LogLevel.TRACE);
        }
        int from = output.getAll().length();
        String session = donor.storedSessionId();
        String token = donor.token;

        assertThat(donor.post("/api/me/donations/claim", body(map("trackingCode", gift.trackingCode()))).status()).isEqualTo(200);
        assertThat(donor.get("/api/me/donations").status()).isEqualTo(200);
        assertThat(donor.sendBytes("POST", "/api/me/picture", Pictures.jpeg(300, 300), "image/jpeg", donor.token).status()).isEqualTo(200);
        assertThat(donor.post("/api/me/picture/settings",
                body(map("shown", true, "description", map("text", "Kestrels above a bergamot tree", "language", "en")))).status()).isEqualTo(200);
        assertThat(donor.get("/api/me/picture").status()).isEqualTo(200);
        Browser.Answer deleted = donor.post("/api/me/delete", body(map("currentPassword", PASSWORD, "hideNameOnGifts", true)));
        assertThat(deleted.status()).as(deleted.body()).isEqualTo(204);

        String log = output.getAll().substring(from);
        assertThat(log).as("the capture is working").contains("Writing [");
        for (String secret : List.of(gift.trackingCode(), gift.trackingCode().substring(10), session, token, PASSWORD, "zephyrine",
                "marlowquist", "Kestrels", "bergamot")) {
            assertThat(log).as(secret).doesNotContain(secret);
        }
    }
}
