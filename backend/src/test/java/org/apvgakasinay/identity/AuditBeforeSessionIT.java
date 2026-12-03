package org.apvgakasinay.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.apvgakasinay.support.AfterTheAnswerStarted;
import org.apvgakasinay.support.ConnectionCut;
import org.apvgakasinay.support.Logs;
import org.apvgakasinay.support.NoConnectionFor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * A session is never established or elevated without its audit record, and an answer of 500
 * or 503 never leaves the browser signed in (independent re-check of the P1 and P2
 * corrections, finding S1, and the half-applied sign-in found with it).
 *
 * <p>The record of a success used to be written last, after the work had committed and after
 * the session had been changed in memory. Lost there, the request was answered 500, and the
 * error answer then stored the changed session and sent its cookie: signed in, told it had
 * failed, and nothing in the audit log. Now the record is written in the same transaction as
 * what it describes: the code's use, the factor, the password; for a sign-in, the session
 * itself. Here the connection is lost at exactly that record, with the reviewer's own means
 * ({@link ConnectionCut}), and in every case nothing of the operation is stored, the session
 * and the cookie are what they were, and the same request sent again does the whole thing.
 */
@ExtendWith(OutputCaptureExtension.class)
class AuditBeforeSessionIT extends IdentityIntegration {

    @AfterEach
    void noCutLeftBehind() {
        ConnectionCut.nowhere(jdbc);
    }

    private static String recordOf(String eventType) {
        return "new.event_type = '" + eventType + "' and new.outcome = 'success'";
    }

    private long successes(String eventType) {
        return count("select count(*) from audit_event where outcome = 'success' and event_type = '" + eventType + "'");
    }

    /** 503 unavailable, "nothing was done, send it again": true of the database, of the session and of the cookie. */
    private void assertNothingWasDone(Browser.Answer answer, CapturedOutput output, int logFrom) {
        assertError(answer, 503, "unavailable");
        assertThat(Integer.parseInt(answer.header("Retry-After"))).isBetween(1, 60);
        assertThat(answer.headers().allValues("Set-Cookie")).as("no cookie is issued or withdrawn").isEmpty();
        String requestId = answer.json().at("/error/requestId").asText();
        List<String> ofThisRequest = Logs.withoutCutConnections(output.getAll().substring(logFrom)).stream().filter(line -> line.contains(requestId)).toList();
        assertThat(ofThisRequest).as("one line for the request").hasSize(1);
        assertThat(ofThisRequest.get(0)).contains(" WARN ").contains("Database connection lost (SQLSTATE 57P01)");
    }

    /** 500 internal_error, for a request that had recorded something before: still no cookie, and one error line. */
    private void assertFailedWithoutACookie(Browser.Answer answer, CapturedOutput output, int logFrom) {
        assertError(answer, 500, "internal_error");
        assertThat(answer.header("Retry-After")).isNull();
        assertThat(answer.headers().allValues("Set-Cookie")).as("no cookie is issued or withdrawn").isEmpty();
        String requestId = answer.json().at("/error/requestId").asText();
        List<String> ofThisRequest = Logs.withoutCutConnections(output.getAll().substring(logFrom)).stream().filter(line -> line.contains(requestId)).toList();
        assertThat(ofThisRequest).as("one line for the request").hasSize(1);
        assertThat(ofThisRequest.get(0)).contains(" ERROR ").contains("Database connection lost (SQLSTATE 57P01)");
    }

    private long sessionsOf(String email) {
        return count("select count(*) from spring_session s join account a on a.public_id = s.principal_name where a.email = '" + email + "'");
    }

    // ------------------------------------------------------------------ S1, the three operations of the finding

    /** The reviewer's reproduction. */
    @Test
    void s1_aSecondFactorWhoseRecordCannotBeWrittenSignsNobodyIn(CapturedOutput output) {
        Staff staff = staff("s1.factor@example.org", "admin");
        Browser second = pending(staff);
        String cookieBefore = second.sessionId;
        long completedBefore = count("select count(*) from pending_sign_in where outcome = 'completed'");
        long recordsBefore = successes("session.second_factor");
        String code = code(staff.secret());
        int from = output.getAll().length();

        ConnectionCut.at(jdbc, "audit_event", "insert", recordOf("session.second_factor"));
        Browser.Answer answer = second.post("/api/auth/mfa/verify", json("method", "totp", "code", code));
        ConnectionCut.nowhere(jdbc);

        assertNothingWasDone(answer, output, from);
        // The session is the pending one it was, under the identifier it had: not signed in.
        assertThat(second.sessionId).isEqualTo(cookieBefore);
        assertError(second.get("/api/me"), 401, "mfa_required");
        assertThat(count("select count(*) from pending_sign_in where outcome = 'completed'")).as("the pending sign-in is still open").isEqualTo(completedBefore);
        assertThat(successes("session.second_factor")).isEqualTo(recordsBefore);

        // Nothing of the attempt was kept, not even the code's use: the same code completes the sign-in.
        Browser.Answer again = second.post("/api/auth/mfa/verify", json("method", "totp", "code", code));
        assertThat(again.status()).as(again.body()).isEqualTo(200);
        assertThat(second.get("/api/me").status()).isEqualTo(200);
        assertThat(successes("session.second_factor")).as("signed in, and recorded").isEqualTo(recordsBefore + 1);
    }

    @Test
    void s1_aRecoveryCodeIsNotUsedUpWhenItsRecordCannotBeWritten(CapturedOutput output) {
        Staff staff = staff("s1.recovery@example.org", "admin");
        Browser second = pending(staff);
        String recoveryCode = staff.recoveryCodes().get(0);
        int from = output.getAll().length();

        ConnectionCut.at(jdbc, "audit_event", "insert", recordOf("session.second_factor"));
        Browser.Answer answer = second.post("/api/auth/mfa/verify", json("method", "recovery_code", "code", recoveryCode));
        ConnectionCut.nowhere(jdbc);

        assertNothingWasDone(answer, output, from);
        assertThat(count("select count(*) from account_recovery_code where used_at is not null")).as("the code is not used up").isZero();
        assertError(second.get("/api/me"), 401, "mfa_required");
        Browser.Answer again = second.post("/api/auth/mfa/verify", json("method", "recovery_code", "code", recoveryCode));
        assertThat(again.status()).as(again.body()).isEqualTo(200);
        assertThat(count("select count(*) from account_recovery_code where used_at is not null")).isEqualTo(1);
    }

    @Test
    void s1_anEnrolmentWhoseRecordCannotBeWrittenActivatesNoFactorAndSignsNobodyIn(CapturedOutput output) {
        Browser browser = activatedStaff("s1.enrol@example.org", "admin");
        Browser.Answer login = browser.login("s1.enrol@example.org", PASSWORD);
        assertThat(login.json().get("status").asText()).as(login.body()).isEqualTo("mfa_enrollment_required");
        Browser.Answer enrollment = browser.postEmpty("/api/auth/mfa/enroll");
        byte[] secret = base32Decode(enrollment.json().get("secret").asText());
        String cookieBefore = browser.sessionId;
        String code = code(secret);
        int from = output.getAll().length();

        ConnectionCut.at(jdbc, "audit_event", "insert", recordOf("mfa.enroll_confirm"));
        Browser.Answer answer = browser.post("/api/auth/mfa/confirm", json("code", code));
        ConnectionCut.nowhere(jdbc);

        assertNothingWasDone(answer, output, from);
        assertThat(browser.sessionId).isEqualTo(cookieBefore);
        assertThat(count("select count(*) from account_totp where state = 'active'")).as("no factor was activated").isZero();
        assertThat(count("select count(*) from account_recovery_code")).as("no recovery codes were made").isZero();
        assertError(browser.get("/api/me"), 401, "mfa_enrollment_required");
        assertThat(successes("mfa.enroll_confirm")).isZero();

        // The same code confirms the enrolment, and this time the recovery codes are shown.
        Browser.Answer again = browser.post("/api/auth/mfa/confirm", json("code", code));
        assertThat(again.status()).as(again.body()).isEqualTo(200);
        assertThat(again.json().get("codes")).hasSize(10);
        assertThat(browser.get("/api/me").status()).isEqualTo(200);
        assertThat(successes("mfa.enroll_confirm")).isEqualTo(1);
    }

    @Test
    void s1_aPasswordChangeWhoseRecordCannotBeWrittenChangesNothing(CapturedOutput output) {
        Browser browser = donor("s1.change@example.org");
        Browser elsewhere = browser();
        assertThat(elsewhere.login("s1.change@example.org", PASSWORD).status()).isEqualTo(200);
        String cookieBefore = browser.sessionId;
        int from = output.getAll().length();

        ConnectionCut.at(jdbc, "audit_event", "insert", recordOf("account.password_change"));
        Browser.Answer answer = browser.post("/api/auth/change-password", json("currentPassword", PASSWORD, "newPassword", OTHER_PASSWORD));
        ConnectionCut.nowhere(jdbc);

        assertNothingWasDone(answer, output, from);
        // The password, this session and the account's other session are what they were.
        assertThat(browser.sessionId).isEqualTo(cookieBefore);
        assertThat(browser.get("/api/me").status()).isEqualTo(200);
        assertThat(elsewhere.get("/api/me").status()).as("the other session was not ended").isEqualTo(200);
        assertThat(browser().login("s1.change@example.org", OTHER_PASSWORD).status()).isEqualTo(401);
        assertThat(successes("account.password_change")).isZero();

        // Sent again, it changes the password, ends the other session and is recorded.
        browser.csrf();
        Browser.Answer again = browser.post("/api/auth/change-password", json("currentPassword", PASSWORD, "newPassword", OTHER_PASSWORD));
        assertThat(again.status()).as(again.body()).isEqualTo(204);
        assertThat(elsewhere.get("/api/me").status()).isEqualTo(401);
        assertThat(browser.get("/api/me").status()).isEqualTo(200);
        assertThat(successes("account.password_change")).isEqualTo(1);
    }

    /**
     * The second half of the finding: an answer of 500 must leave the browser without a
     * signed-in session, whatever failed. Here the code is accepted and recorded and the
     * session is made a signed-in one in memory; then the answer cannot be built, because the
     * account view it carries needs the database, which cannot be reached at that moment.
     */
    @Test
    void s1_aRequestThatFailsAfterItsSessionWasChangedStoresNoneOfTheChange(CapturedOutput output) {
        Staff staff = staff("s1.later@example.org", "admin");
        Browser second = pending(staff);
        String cookieBefore = second.sessionId;
        String storedBefore = second.storedSessionId();
        int from = output.getAll().length();

        Browser.Answer answer = NoConnectionFor.callsFrom("org.apvgakasinay.identity.internal.web.AccountViews",
                () -> second.post("/api/auth/mfa/verify", json("method", "totp", "code", code(staff.secret()))));

        assertError(answer, 500, "internal_error");
        assertThat(answer.headers().allValues("Set-Cookie")).as("no cookie for a session that was not stored").isEmpty();
        assertThat(second.sessionId).isEqualTo(cookieBefore);
        // The stored session is the pending one it was, under the identifier it had.
        assertThat(count("select count(*) from spring_session where session_id = '" + storedBefore + "'")).isEqualTo(1);
        assertThat(second.get("/api/me").status()).as("not signed in").isEqualTo(401);
        assertThat(sessionsOf(staff.email())).as("the session the staff member already had, and the pending one").isEqualTo(2);
        // The code's use is stored, and recorded: what the audit log says happened did happen.
        assertThat(successes("session.second_factor")).isEqualTo(1);
        String requestId = answer.json().at("/error/requestId").asText();
        assertThat(Logs.withoutCutConnections(output.getAll().substring(from)).stream().filter(line -> line.contains(requestId) && line.contains(" ERROR ")).count()).isEqualTo(1);
        // The person signs in again from the password.
        Browser again = pending(staff);
        nextCode();
        assertThat(again.post("/api/auth/mfa/verify", json("method", "totp", "code", code(staff.secret()))).status()).isEqualTo(200);
    }

    // ------------------------------------------------------------------ sign-in: the session and its record, together

    @Test
    void s1_aSignInWhoseRecordCannotBeWrittenSignsNobodyIn(CapturedOutput output) {
        Browser browser = browser();
        assertThat(register(browser, "s1.signin@example.org", PASSWORD).status()).isEqualTo(202);
        browser.csrf();
        String cookieBefore = browser.sessionId;
        String storedBefore = browser.storedSessionId();
        int from = output.getAll().length();

        // The record of a sign-in is written in the transaction that stores its session.
        ConnectionCut.at(jdbc, "audit_event", "insert", recordOf("session.sign_in"));
        Browser.Answer answer = browser.post("/api/auth/login", json("email", "s1.signin@example.org", "password", PASSWORD));
        ConnectionCut.nowhere(jdbc);

        // Not a 200 with an error line in place of the record: neither the session nor the record is stored.
        assertFailedWithoutACookie(answer, output, from);
        assertThat(browser.sessionId).isEqualTo(cookieBefore);
        assertThat(count("select count(*) from spring_session where session_id = '" + storedBefore + "' and principal_name is null"))
                .as("the stored session is the anonymous one it was").isEqualTo(1);
        assertThat(sessionsOf("s1.signin@example.org")).isZero();
        assertThat(browser.get("/api/me").status()).isEqualTo(401);
        assertThat(successes("session.sign_in")).isZero();

        Browser.Answer again = browser.login("s1.signin@example.org", PASSWORD);
        assertThat(again.status()).as(again.body()).isEqualTo(200);
        assertThat(browser.get("/api/me").status()).isEqualTo(200);
        assertThat(successes("session.sign_in")).isEqualTo(1);
    }

    @Test
    void s1_aStaffPasswordStepWhoseRecordCannotBeWrittenOpensNoPendingSignIn(CapturedOutput output) {
        Staff staff = staff("s1.staff@example.org", "admin");
        Browser second = browser();
        second.csrf();
        String cookieBefore = second.sessionId;
        long pendingBefore = count("select count(*) from pending_sign_in");
        long recordsBefore = successes("session.sign_in");
        int from = output.getAll().length();

        ConnectionCut.at(jdbc, "audit_event", "insert", recordOf("session.sign_in"));
        Browser.Answer answer = second.post("/api/auth/login", json("email", staff.email(), "password", PASSWORD));
        ConnectionCut.nowhere(jdbc);

        assertFailedWithoutACookie(answer, output, from);
        assertThat(second.sessionId).isEqualTo(cookieBefore);
        // The pending sign-in is written with the session and its record: none of the three exists.
        assertThat(count("select count(*) from pending_sign_in")).isEqualTo(pendingBefore);
        assertThat(sessionsOf(staff.email())).as("only the session the staff member already had").isEqualTo(1);
        assertThat(successes("session.sign_in")).isEqualTo(recordsBefore);
        assertError(second.post("/api/auth/mfa/verify", json("method", "totp", "code", code(staff.secret()))), 401, "unauthenticated");
    }

    /** The half-applied sign-in of the same report. */
    @Test
    void aSignInThatCannotOpenItsPendingSignInStoresNothingAndLeavesTheCookie(CapturedOutput output) {
        Staff staff = staff("half.signin@example.org", "admin");
        Browser second = browser();
        second.csrf();
        String cookieBefore = second.sessionId;
        String storedBefore = second.storedSessionId();
        long attributesBefore = count("select count(*) from spring_session_attributes a join spring_session s on s.primary_id = a.session_primary_id"
                + " where s.session_id = '" + storedBefore + "'");
        long recordsBefore = successes("session.sign_in");
        int from = output.getAll().length();

        ConnectionCut.at(jdbc, "pending_sign_in", "insert");
        Browser.Answer answer = second.post("/api/auth/login", json("email", staff.email(), "password", PASSWORD));
        ConnectionCut.nowhere(jdbc);

        assertFailedWithoutACookie(answer, output, from);
        // Nothing stored: the session has the identifier, the attributes and the anonymity it had, and the browser its cookie.
        assertThat(second.sessionId).isEqualTo(cookieBefore);
        assertThat(count("select count(*) from spring_session where session_id = '" + storedBefore + "' and principal_name is null")).isEqualTo(1);
        assertThat(count("select count(*) from spring_session_attributes a join spring_session s on s.primary_id = a.session_primary_id"
                + " where s.session_id = '" + storedBefore + "'")).as("no half of a sign-in among its attributes").isEqualTo(attributesBefore);
        assertThat(sessionsOf(staff.email())).isEqualTo(1);
        assertThat(successes("session.sign_in")).isEqualTo(recordsBefore);
        // The same browser, with the token it had, signs in when the database is back.
        Browser.Answer again = second.post("/api/auth/login", json("email", staff.email(), "password", PASSWORD));
        assertThat(again.status()).as(again.body()).isEqualTo(200);
        assertThat(again.json().get("status").asText()).isEqualTo("mfa_required");
    }

    // ------------------------------------------------------------------ the same shape in the other identity operations

    @Test
    void aSignUpIsNotRecordedWithoutItsRecord() {
        Browser browser = browser();
        browser.csrf();
        // Since the email review (E2) the request is answered once recorded; the email worker records the pending
        // sign-up, its email and the audit record together, or nothing, and keeps the request for its next run.
        Browser.Answer answer = browser.post("/api/auth/register", json("email", "shape.signup@example.org", "locale", "en"));
        assertThat(answer.status()).as(answer.body()).isEqualTo(202);
        ConnectionCut.at(jdbc, "audit_event", "insert", recordOf("account.sign_up"));
        handleEmailRequests();
        ConnectionCut.nowhere(jdbc);

        assertThat(count("select count(*) from pending_signup")).isZero();
        assertThat(count("select count(*) from email_outbox")).isZero();
        assertThat(count("select count(*) from email_request where attempts = 1")).isEqualTo(1);
        assertThat(successes("account.sign_up")).isZero();
        handleEmailRequests();
        assertThat(count("select count(*) from email_request")).isZero();
        assertThat(count("select count(*) from pending_signup")).isEqualTo(1);
        assertThat(count("select count(*) from email_outbox")).isEqualTo(1);
        assertThat(successes("account.sign_up")).isEqualTo(1);
    }

    @Test
    void aCredentialIsNotSpentAndNoPasswordSetWithoutTheRecord(CapturedOutput output) {
        String credential = createStaff("shape.credential@example.org", "admin");
        Browser browser = browser();
        browser.csrf();
        int from = output.getAll().length();

        ConnectionCut.at(jdbc, "audit_event", "insert", recordOf("credential.redeem"));
        Browser.Answer answer = browser.post("/api/auth/set-password", json("credential", credential, "newPassword", PASSWORD));
        ConnectionCut.nowhere(jdbc);

        assertNothingWasDone(answer, output, from);
        assertThat(count("select count(*) from account_password")).as("no password was set").isZero();
        // The credential is still good: it does what it was issued for.
        Browser.Answer again = browser.post("/api/auth/set-password", json("credential", credential, "newPassword", PASSWORD));
        assertThat(again.status()).as(again.body()).isEqualTo(204);
        assertThat(successes("credential.redeem")).isEqualTo(1);
    }

    @Test
    void anAuthenticatorSecretIsNotStoredWithoutItsRecord(CapturedOutput output) {
        Browser browser = activatedStaff("shape.enroll@example.org", "admin");
        assertThat(browser.login("shape.enroll@example.org", PASSWORD).json().get("status").asText()).isEqualTo("mfa_enrollment_required");
        int from = output.getAll().length();

        ConnectionCut.at(jdbc, "audit_event", "insert", recordOf("mfa.enroll"));
        Browser.Answer answer = browser.postEmpty("/api/auth/mfa/enroll");
        ConnectionCut.nowhere(jdbc);

        assertNothingWasDone(answer, output, from);
        assertThat(count("select count(*) from account_totp")).isZero();
        Browser.Answer again = browser.postEmpty("/api/auth/mfa/enroll");
        assertThat(again.status()).as(again.body()).isEqualTo(200);
        assertThat(successes("mfa.enroll")).isEqualTo(1);
    }

    @Test
    void recoveryCodesAreNotReplacedWithoutTheRecord(CapturedOutput output) {
        Staff staff = staff("shape.codes@example.org", "admin");
        String hashesBefore = jdbc.sql("select string_agg(encode(code_hash, 'hex'), ',' order by code_hash) from account_recovery_code").query(String.class).single();
        String code = code(staff.secret());
        int from = output.getAll().length();

        ConnectionCut.at(jdbc, "audit_event", "insert", recordOf("mfa.recovery_codes"));
        Browser.Answer answer = staff.browser().post("/api/auth/mfa/recovery-codes", json("currentPassword", PASSWORD, "code", code));
        ConnectionCut.nowhere(jdbc);

        assertNothingWasDone(answer, output, from);
        assertThat(jdbc.sql("select string_agg(encode(code_hash, 'hex'), ',' order by code_hash) from account_recovery_code").query(String.class).single())
                .as("the codes the person holds are still the codes").isEqualTo(hashesBefore);
        // The authenticator code was not used up either.
        Browser.Answer again = staff.browser().post("/api/auth/mfa/recovery-codes", json("currentPassword", PASSWORD, "code", code));
        assertThat(again.status()).as(again.body()).isEqualTo(200);
        assertThat(successes("mfa.recovery_codes")).isEqualTo(1);
    }

    // ------------------------------------------------------------------ Q1 for the identity answers: complete or not started

    @Test
    void q1_identityAnswersAreWholeWhenNoConnectionIsToBeHadOnceTheyHaveStarted() {
        Staff staff = staff("q1.staff@example.org", "admin");
        Browser browser = browser();
        browser.csrf();

        // 202, 200 with a new session, 401 after the session was ended by the answer itself, 409, and 204.
        Browser.Answer registration = AfterTheAnswerStarted.refusing(() ->
                browser.post("/api/auth/register", json("email", "q1.signup@example.org", "locale", "en")));
        assertThat(registration.status()).as(registration.body()).isEqualTo(202);
        // Since contract 0.8.0 the account exists once the emailed link is used (email.md 4).
        confirmSignUp("q1.signup@example.org", PASSWORD);

        Browser.Answer signIn = AfterTheAnswerStarted.refusing(() -> browser.login("q1.signup@example.org", PASSWORD));
        assertThat(signIn.status()).as(signIn.body()).isEqualTo(200);
        assertValid("LoginResult", signIn);

        Browser.Answer conflict = AfterTheAnswerStarted.refusing(() ->
                browser.post("/api/auth/login", json("email", "q1.signup@example.org", "password", PASSWORD)));
        assertError(conflict, 409, "already_signed_in");

        Browser second = pending(staff);
        Browser.Answer exhausted = null;
        for (int attempt = 0; attempt < 5; attempt++) {
            exhausted = AfterTheAnswerStarted.refusing(() -> second.post("/api/auth/mfa/verify", json("method", "totp", "code", "000000")));
        }
        // The fifth wrong code ends the pending session before it answers.
        assertError(exhausted, 401, "unauthenticated");

        Browser.Answer signOut = AfterTheAnswerStarted.refusing(() -> browser.postEmpty("/api/auth/logout"));
        assertThat(signOut.status()).as(signOut.body()).isEqualTo(204);

        assertThat(AfterTheAnswerStarted.drain()).as("nothing was asked of the database after an answer had started").isEmpty();
    }
}
