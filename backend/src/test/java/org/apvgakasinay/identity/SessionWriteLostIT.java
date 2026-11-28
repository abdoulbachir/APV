package org.apvgakasinay.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.apvgakasinay.support.ConnectionCut;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * The identity operations when the database is lost at the write of the session (independent
 * check of the re-check branch, finding P1, requirement 2).
 *
 * <p>For these operations the session write is not a detail: it is the sign-in, the sign-out,
 * the session that continues after a password change. Each of them also commits something
 * before it. So a lost session write is answered neither "nothing was done" (503
 * {@code unavailable}), which the commits make false, nor success, which the session makes
 * false: it is answered 500, the stored session and the browser's cookie stay exactly as they
 * were, and nobody is signed in or out by half. The one write that is lost before anything is
 * recorded, the deletion that is a sign-out, is the one case that may still say "nothing was
 * done", and then the session must really stand and the browser must keep its cookie.
 *
 * <p>The connection is lost with the reviewer's own means ({@link ConnectionCut}).
 */
@ExtendWith(OutputCaptureExtension.class)
class SessionWriteLostIT extends IdentityIntegration {

    @AfterEach
    void noCutLeftBehind() {
        ConnectionCut.nowhere(jdbc);
    }

    /** 500 internal_error: not "send it again", no session cookie issued or withdrawn, and one error line that names the request. */
    private void assertFailedAsRecorded(Browser.Answer answer, CapturedOutput output, int logFrom) {
        assertThat(answer.status()).as("%s %s -> %s", answer.method(), answer.path(), answer.body()).isEqualTo(500);
        assertThat(answer.code()).isEqualTo("internal_error");
        assertValid("Error", answer);
        assertThat(answer.header("Retry-After")).isNull();
        assertThat(answer.headers().allValues("Set-Cookie")).as("the cookie is left as it was").isEmpty();
        String requestId = answer.json().at("/error/requestId").asText();
        List<String> ofThisRequest = output.getAll().substring(logFrom).lines().filter(line -> line.contains(requestId)).toList();
        assertThat(ofThisRequest).as("one line for the request").hasSize(1);
        assertThat(ofThisRequest.get(0)).contains(" ERROR ").contains("Database connection lost (SQLSTATE 57P01)")
                .contains("after this request had recorded work");
    }

    private long signedInSessions() {
        return count("select count(*) from spring_session where principal_name is not null");
    }

    @Test
    void p1_aSignInWhoseSessionWriteIsLostSignsNobodyInAndIsNotAnsweredUnavailable(CapturedOutput output) {
        Browser browser = browser();
        assertThat(register(browser, "lost.signin@example.org", PASSWORD).status()).isEqualTo(202);
        browser.csrf();
        String cookieBefore = browser.sessionId;
        String storedBefore = browser.storedSessionId();
        int from = output.getAll().length();

        ConnectionCut.at(jdbc, "spring_session", "update");
        Browser.Answer answer = browser.post("/api/auth/login", json("email", "lost.signin@example.org", "password", PASSWORD));
        ConnectionCut.nowhere(jdbc);

        assertFailedAsRecorded(answer, output, from);
        // The stored session, the cookie and the answer agree: nothing about the session changed.
        assertThat(browser.sessionId).isEqualTo(cookieBefore);
        assertThat(count("select count(*) from spring_session where session_id = '" + storedBefore + "' and principal_name is null")).isEqualTo(1);
        assertThat(signedInSessions()).isZero();
        assertThat(browser.get("/api/me").status()).isEqualTo(401);
        assertThat(count("select count(*) from audit_event where event_type = 'session.sign_in' and outcome = 'success'")).isZero();
        // The same browser signs in when the database is back.
        Browser.Answer again = browser.login("lost.signin@example.org", PASSWORD);
        assertThat(again.status()).as(again.body()).isEqualTo(200);
        assertThat(browser.get("/api/me").status()).isEqualTo(200);
    }

    @Test
    void p1_aStaffPasswordStepWhoseSessionWriteIsLostLeavesNoPendingSignInToUse(CapturedOutput output) {
        Staff staff = staff("lost.staff@example.org", "admin");
        Browser second = browser();
        second.csrf();
        int from = output.getAll().length();

        ConnectionCut.at(jdbc, "spring_session", "update");
        Browser.Answer answer = second.post("/api/auth/login", json("email", staff.email(), "password", PASSWORD));
        ConnectionCut.nowhere(jdbc);

        // The pending sign-in was recorded before the session write was lost: that is why this is not a 503.
        assertFailedAsRecorded(answer, output, from);
        assertThat(count("select count(*) from pending_sign_in where outcome is null")).isEqualTo(1);
        // Nothing can reach it: the session that would have held its identifier was never stored.
        assertError(second.post("/api/auth/mfa/verify", json("method", "totp", "code", code(staff.secret()))), 401, "unauthenticated");
        assertThat(signedInSessions()).isEqualTo(1);
    }

    @Test
    void p1_aSignOutThatCouldNotEndTheSessionSaysNothingWasDoneAndLeavesTheCookie(CapturedOutput output) {
        Browser browser = donor("lost.signout@example.org");
        String cookieBefore = browser.sessionId;
        int from = output.getAll().length();

        ConnectionCut.at(jdbc, "spring_session", "delete");
        Browser.Answer answer = browser.postEmpty("/api/auth/logout");
        ConnectionCut.nowhere(jdbc);

        // Nothing was recorded before the deletion that is the sign-out, so "nothing was done" is true, and must be true of the cookie too.
        assertError(answer, 503, "unavailable");
        assertThat(Integer.parseInt(answer.header("Retry-After"))).isBetween(1, 60);
        assertThat(answer.headers().allValues("Set-Cookie")).as("the cookie of a session that still stands is not withdrawn").isEmpty();
        assertThat(browser.sessionId).isEqualTo(cookieBefore);
        assertThat(signedInSessions()).isEqualTo(1);
        assertThat(browser.get("/api/me").status()).isEqualTo(200);
        assertThat(count("select count(*) from audit_event where event_type = 'session.sign_out'")).isZero();
        String requestId = answer.json().at("/error/requestId").asText();
        List<String> ofThisRequest = output.getAll().substring(from).lines().filter(line -> line.contains(requestId)).toList();
        assertThat(ofThisRequest).hasSize(1);
        assertThat(ofThisRequest.get(0)).contains(" WARN ").contains("Database connection lost (SQLSTATE 57P01)");

        // Sent again, as the answer asked, it ends the session.
        Browser.Answer again = browser.postEmpty("/api/auth/logout");
        assertThat(again.status()).as(again.body()).isEqualTo(204);
        assertThat(signedInSessions()).isZero();
        assertThat(browser.get("/api/me").status()).isEqualTo(401);
    }

    @Test
    void p1_aSignOutThatEndedTheSessionIsNeverAnsweredAsNothingDone(CapturedOutput output) {
        Browser browser = donor("lost.audit@example.org");
        int from = output.getAll().length();

        // The session is ended first; the connection is lost at the audit record that follows.
        ConnectionCut.at(jdbc, "audit_event", "insert", "new.event_type = 'session.sign_out'");
        Browser.Answer answer = browser.postEmpty("/api/auth/logout");
        ConnectionCut.nowhere(jdbc);

        assertThat(answer.status()).as(answer.body()).isEqualTo(500);
        assertThat(answer.code()).isEqualTo("internal_error");
        assertThat(answer.header("Retry-After")).isNull();
        assertThat(signedInSessions()).as("the session is gone").isZero();
        // And the browser is told so: its cookie is withdrawn.
        assertThat(browser.sessionId).isNull();
        String requestId = answer.json().at("/error/requestId").asText();
        List<String> ofThisRequest = output.getAll().substring(from).lines().filter(line -> line.contains(requestId)).toList();
        assertThat(ofThisRequest).hasSize(1);
        assertThat(ofThisRequest.get(0)).contains(" ERROR ").contains("after this request had recorded work");
    }

    @Test
    void p1_aPasswordChangeWhoseSessionWriteIsLostIsNotAnsweredUnavailable(CapturedOutput output) {
        Browser browser = donor("lost.change@example.org");
        int from = output.getAll().length();

        ConnectionCut.at(jdbc, "spring_session", "update");
        Browser.Answer answer = browser.post("/api/auth/change-password", json("currentPassword", PASSWORD, "newPassword", OTHER_PASSWORD));
        ConnectionCut.nowhere(jdbc);

        assertFailedAsRecorded(answer, output, from);
        // The password did change. The session was issued for the account as it was before, so it no longer stands.
        assertThat(browser.get("/api/me").status()).isEqualTo(401);
        Browser fresh = browser();
        assertThat(fresh.login("lost.change@example.org", PASSWORD).status()).isEqualTo(401);
        assertThat(fresh.login("lost.change@example.org", OTHER_PASSWORD).status()).isEqualTo(200);
    }

    @Test
    void p1_aSecondFactorWhoseSessionWriteIsLostIsNotAnsweredUnavailable(CapturedOutput output) {
        Staff staff = staff("lost.factor@example.org", "admin");
        Browser second = pending(staff);
        long completedBefore = count("select count(*) from pending_sign_in where outcome = 'completed'");
        int from = output.getAll().length();

        ConnectionCut.at(jdbc, "spring_session", "update");
        Browser.Answer answer = second.post("/api/auth/mfa/verify", json("method", "totp", "code", code(staff.secret())));
        ConnectionCut.nowhere(jdbc);

        assertFailedAsRecorded(answer, output, from);
        // The code was used and the pending sign-in completed; the session never became a signed-in one.
        assertThat(count("select count(*) from pending_sign_in where outcome = 'completed'")).isEqualTo(completedBefore + 1);
        assertThat(second.get("/api/me").status()).isEqualTo(401);
    }

    @Test
    void p1_anEnrolmentWhoseSessionWriteIsLostIsNotAnsweredUnavailable(CapturedOutput output) {
        Browser browser = activatedStaff("lost.enrol@example.org", "admin");
        Browser.Answer login = browser.login("lost.enrol@example.org", PASSWORD);
        assertThat(login.json().get("status").asText()).as(login.body()).isEqualTo("mfa_enrollment_required");
        Browser.Answer enrollment = browser.postEmpty("/api/auth/mfa/enroll");
        byte[] secret = base32Decode(enrollment.json().get("secret").asText());
        int from = output.getAll().length();

        ConnectionCut.at(jdbc, "spring_session", "update");
        Browser.Answer answer = browser.post("/api/auth/mfa/confirm", json("code", code(secret)));
        ConnectionCut.nowhere(jdbc);

        assertFailedAsRecorded(answer, output, from);
        // The second factor is active; the session was not signed in.
        assertThat(count("select count(*) from account_totp where activated_at is not null")).isEqualTo(1);
        assertThat(browser.get("/api/me").status()).isEqualTo(401);
    }

    @Test
    void aNewSessionThatCouldNotBeStoredIssuesNoCookieAndSaysNothingWasDone() {
        Browser browser = browser();

        ConnectionCut.at(jdbc, "spring_session", "insert");
        Browser.Answer answer = browser.get("/api/auth/csrf");
        ConnectionCut.nowhere(jdbc);

        // Only the attempt was counted: nothing the request asked for exists.
        assertError(answer, 503, "unavailable");
        assertThat(answer.headers().allValues("Set-Cookie")).isEmpty();
        assertThat(count("select count(*) from spring_session")).isZero();
        assertThat(browser.csrf()).isNotBlank();
    }

    @Test
    void p2_aSignInWhoseAuditRecordIsLostAfterItsAnswerHasStartedIsAnsweredWhole(CapturedOutput output) {
        Browser browser = browser();
        assertThat(register(browser, "lost.record@example.org", PASSWORD).status()).isEqualTo(202);
        browser.csrf();
        int from = output.getAll().length();

        // A sign-in stores its session, which sends the first bytes of its answer, and only then records its success.
        ConnectionCut.at(jdbc, "audit_event", "insert", "new.event_type = 'session.sign_in'");
        Browser.Answer answer = browser.post("/api/auth/login", json("email", "lost.record@example.org", "password", PASSWORD));
        ConnectionCut.nowhere(jdbc);

        // The status that left is true, and so is the body that follows it: the person is signed in.
        assertThat(answer.status()).as(answer.body()).isEqualTo(200);
        assertValid("LoginResult", answer);
        assertThat(answer.json().get("status").asText()).isEqualTo("authenticated");
        assertThat(browser.get("/api/me").status()).isEqualTo(200);
        // The log holds what the audit table could not: one error line, no stack trace.
        List<String> lines = output.getAll().substring(from).lines().toList();
        List<String> errors = lines.stream().filter(line -> line.contains(" ERROR ")).toList();
        assertThat(errors).hasSize(1);
        assertThat(errors.get(0)).contains("session.sign_in").contains("Database connection lost (SQLSTATE 57P01)")
                .contains("request " + answer.header("X-Request-Id"));
        assertThat(lines).as("no stack trace").noneMatch(line -> line.startsWith("\tat ") || line.startsWith("Caused by: "));
    }
}
