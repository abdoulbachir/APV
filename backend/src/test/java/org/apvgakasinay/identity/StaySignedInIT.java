package org.apvgakasinay.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Section 3 of contract/tests/account-acceptance.md: "stay signed in" for donors only
 * (contract/donor-accounts.md 4; identity-and-security.md 4.2 and 4.4 as of contract 0.7.0).
 */
class StaySignedInIT extends IdentityIntegration {

    private static final String EMAIL = "staying.donor@example.org";

    /** Signs in with the box ticked or not, as the frontend does: token, sign-in, new token. */
    private Browser.Answer signIn(Browser browser, String email, Boolean stay) {
        browser.csrf();
        String body = stay == null
                ? json("email", email, "password", PASSWORD)
                : "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\",\"staySignedIn\":" + stay + "}";
        Browser.Answer answer = browser.post("/api/auth/login", body);
        if (answer.status() == 200) {
            browser.csrf();
        }
        return answer;
    }

    private static String cookie(Browser.Answer answer) {
        return answer.headers().allValues("Set-Cookie").stream().filter(value -> value.startsWith("apv_session=")).findFirst().orElse("");
    }

    private static Long maxAge(Browser.Answer answer) {
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("Max-Age=(\\d+)").matcher(cookie(answer));
        return matcher.find() ? Long.parseLong(matcher.group(1)) : null;
    }

    private Browser staying() {
        Browser browser = browser();
        assertThat(register(browser, EMAIL, PASSWORD).status()).isEqualTo(202);
        Browser.Answer login = signIn(browser, EMAIL, true);
        assertThat(login.status()).as(login.body()).isEqualTo(200);
        return browser;
    }

    @Test
    void m3_1_aDonorWhoTicksTheBoxGetsThirtyDaysAndACookieThatOutlivesTheBrowser() {
        Browser browser = browser();
        assertThat(register(browser, EMAIL, PASSWORD).status()).isEqualTo(202);
        Browser.Answer login = signIn(browser, EMAIL, true);
        assertThat(login.status()).as(login.body()).isEqualTo(200);
        assertThat(login.json().at("/account/session/absoluteExpiresAt").asText()).isEqualTo("2026-12-24T12:00:00Z");
        assertThat(login.json().at("/account/session/idleExpiresAt").asText()).isEqualTo("2026-12-01T12:00:00Z");
        assertThat(maxAge(login)).isBetween(Duration.ofDays(30).toSeconds() - 5, Duration.ofDays(30).toSeconds());
        assertThat(cookie(login)).contains("HttpOnly").contains("SameSite=Lax").contains("Path=/");
        assertThat(count("select count(*) from audit_event where event_type = 'session.sign_in' and details ->> 'stay_signed_in' = 'true'"))
                .isEqualTo(1);
    }

    @Test
    void m3_2_withoutTheBoxTheSessionIsAsItWas() {
        Browser browser = browser();
        assertThat(register(browser, EMAIL, PASSWORD).status()).isEqualTo(202);
        for (Boolean stay : new Boolean[] {null, false}) {
            Browser fresh = browser();
            Browser.Answer login = signIn(fresh, EMAIL, stay);
            assertThat(login.status()).isEqualTo(200);
            assertThat(maxAge(login)).as(cookie(login)).isNull();
            assertThat(login.json().at("/account/session/absoluteExpiresAt").asText()).isEqualTo("2026-11-25T12:00:00Z");
            assertThat(login.json().at("/account/session/idleExpiresAt").asText()).isEqualTo("2026-11-24T14:00:00Z");
        }
    }

    @Test
    void m3_3_theBoxChangesNothingForStaff() {
        Staff admin = staff("sample.admin@example.org", "admin");
        Browser browser = browser();
        Browser.Answer login = signIn(browser, admin.email(), true);
        assertThat(login.json().get("status").asText()).isEqualTo("mfa_required");
        assertThat(login.json().get("pendingExpiresAt").asText()).isEqualTo(clock.now().plus(Duration.ofMinutes(10)).toString());
        assertThat(maxAge(login)).isNull();
        nextCode();
        Browser.Answer verified = browser.post("/api/auth/mfa/verify", json("method", "totp", "code", code(admin.secret())));
        assertThat(verified.status()).isEqualTo(200);
        assertThat(maxAge(verified)).isNull();
        assertThat(verified.json().at("/account/session/absoluteExpiresAt").asText())
                .isEqualTo(clock.now().minus(Duration.ofSeconds(30)).plus(Duration.ofHours(12)).toString());
        assertThat(count("select count(*) from audit_event where event_type = 'session.sign_in' and details ->> 'stay_signed_in' = 'true'"))
                .isZero();
    }

    @Test
    void m3_4_aReturningBrowserKeepsItsSessionAndItsToken() {
        Browser browser = staying();
        String session = browser.sessionId;
        String token = browser.token;
        // The browser was closed: what it kept is the cookie. The page asks for a token again.
        browser.token = null;
        assertThat(browser.csrf()).isNotBlank();
        assertThat(browser.sessionId).isEqualTo(session);
        assertThat(browser.get("/api/me").status()).isEqualTo(200);
        assertThat(browser.post("/api/auth/logout", null, token).status()).isEqualTo(204);
    }

    @Test
    void m3_5_m3_6_sevenIdleDaysAndThirtyDaysAtMost() {
        Browser idle = staying();
        lastUsed(idle, Duration.ofDays(6));
        assertThat(idle.get("/api/me").status()).isEqualTo(200);
        lastUsed(idle, Duration.ofDays(7).plusMinutes(1));
        assertError(idle.get("/api/me"), 401, "unauthenticated");

        Browser busy = browser();
        assertThat(signIn(busy, EMAIL, true).status()).isEqualTo(200);
        advance(Duration.ofDays(29));
        assertThat(busy.get("/api/me").status()).isEqualTo(200);
        advance(Duration.ofDays(1).plusSeconds(1));
        assertError(busy.get("/api/me"), 401, "unauthenticated");
    }

    @Test
    void m3_7_m3_8_aPasswordChangeEndsTheOthersAndNeverLengthensThisOne() {
        Browser browser = staying();
        Browser other = browser();
        assertThat(signIn(other, EMAIL, true).status()).isEqualTo(200);
        String deadline = browser.get("/api/me").json().at("/session/absoluteExpiresAt").asText();
        advance(Duration.ofDays(3));
        Browser.Answer changed = browser.post("/api/auth/change-password", json("currentPassword", PASSWORD, "newPassword", OTHER_PASSWORD));
        assertThat(changed.status()).as(changed.body()).isEqualTo(204);
        browser.csrf();
        assertThat(browser.get("/api/me").json().at("/session/absoluteExpiresAt").asText()).isEqualTo(deadline);
        assertThat(maxAge(changed)).isBetween(Duration.ofDays(27).toSeconds() - 5, Duration.ofDays(27).toSeconds());
        assertError(other.get("/api/me"), 401, "unauthenticated");
    }

    @Test
    void m3_9_signingOutEndsThatBrowserOnly() {
        Browser first = staying();
        Browser second = browser();
        assertThat(signIn(second, EMAIL, true).status()).isEqualTo(200);
        Browser.Answer out = first.postEmpty("/api/auth/logout");
        assertThat(out.status()).isEqualTo(204);
        assertThat(cookie(out)).contains("Max-Age=0");
        assertError(first.get("/api/me"), 401, "unauthenticated");
        assertThat(second.get("/api/me").status()).isEqualTo(200);
    }

    @Test
    void m3_10_disablingTheAccountOrMakingItStaffEndsIt() {
        Browser disabled = staying();
        staffAdministration.setEnabled(EMAIL, false, "test-operator");
        assertError(disabled.get("/api/me"), 401, "unauthenticated");
        staffAdministration.setEnabled(EMAIL, true, "test-operator");

        // A role change ends every session through the security version. Should a row ever claim a
        // stay-signed-in lifetime for an account that is no longer a donor, it is refused all the same.
        Browser promoted = browser();
        assertThat(signIn(promoted, EMAIL, true).status()).isEqualTo(200);
        jdbc.sql("update account set role = 'admin' where email_normalized = :email").param("email", EMAIL).update();
        assertError(promoted.get("/api/me"), 401, "unauthenticated");
    }

    @Test
    void m3_11_theBoxIsTrueOrFalse() {
        Browser browser = browser();
        assertThat(register(browser, EMAIL, PASSWORD).status()).isEqualTo(202);
        browser.csrf();
        for (String value : List.of("\"yes\"", "1")) {
            Browser.Answer answer = browser.post("/api/auth/login",
                    "{\"email\":\"" + EMAIL + "\",\"password\":\"" + PASSWORD + "\",\"staySignedIn\":" + value + "}");
            assertError(answer, 400, "validation_error");
            assertThat(answer.fieldCode()).isEqualTo("invalid_type");
        }
    }
}
