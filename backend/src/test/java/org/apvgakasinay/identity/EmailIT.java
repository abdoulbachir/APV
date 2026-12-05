package org.apvgakasinay.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import org.apvgakasinay.support.MailCatcher;
import org.apvgakasinay.support.MailCatcher.Mail;
import org.junit.jupiter.api.Test;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Sections 1 to 4 and 6 to 11 of contract/tests/email-acceptance.md ("E"): sending through the
 * outbox to the local mail catcher, links and their tokens, sign-up with address proof, password
 * reset, changing and proving the address, security notices, limits, headers and the data kept.
 */
class EmailIT extends IdentityIntegration {

    private static final String ADDRESS = "zephyrine.calloway@example.org";

    @org.springframework.beans.factory.annotation.Autowired
    private org.apvgakasinay.identity.internal.EmailRows emailRows;
    private static final String ORIGIN = MailCatcher.ORIGIN;

    private Browser.Answer resetRequest(Browser browser, String email) {
        browser.csrf();
        Browser.Answer answer = browser.post("/api/auth/password-reset", json("email", email));
        handleEmailRequests();
        return answer;
    }

    /** Finishes a sign-up with its link, the name "Sample Person" and a password, in a browser of its own (contract 0.8.1). */
    private Browser.Answer confirm(String token, String password) {
        Browser browser = browser();
        browser.csrf();
        return browser.post("/api/auth/verify-email", json("token", token, "displayName", "Sample Person", "password", password));
    }

    /** Checks a sign-up link, in a browser of its own (contract 0.8.1). */
    private Browser.Answer check(String token) {
        Browser browser = browser();
        browser.csrf();
        return browser.post("/api/auth/verify-email/check", json("token", token));
    }

    private Browser signedIn(String email) {
        Browser browser = browser();
        Browser.Answer login = browser.login(email, PASSWORD);
        assertThat(login.status()).as(login.body()).isEqualTo(200);
        browser.csrf();
        return browser;
    }

    private long outbox(String where) {
        return count("select count(*) from email_outbox where " + where);
    }

    // ------------------------------------------------------------------ 1. sending

    @Test
    void e1_8_e1_9_aSentMessageIsMultipartWithTheLogo_andItsRowKeepsNothingPrivate() {
        assertThat(signUpRequest(browser(), ADDRESS).status()).isEqualTo(202);
        Mail mail = mailTo(ADDRESS);
        assertThat(mail.subject()).isEqualTo("Complete your APV registration");
        String raw = MailCatcher.raw(mail.id());
        assertThat(raw).contains("multipart/related").contains("multipart/alternative").contains("text/plain").contains("text/html")
                .contains("image/png").contains("Content-ID: <apv-logo@apv-gakasinay>").contains("Auto-Submitted: auto-generated")
                .contains("Content-Language: en").containsPattern("Message-ID: <[A-Za-z0-9_-]+@apv\\.life>").contains("Reply-To: info@apv.life");
        assertThat(mail.html()).contains("cid:apv-logo@apv-gakasinay").doesNotContainPattern("src=\"https?:");
        assertThat(mail.text()).contains(ORIGIN + "/auth/verify-email#");
        // Sent: recipient and message erased, the rest kept.
        assertThat(outbox("sent_at is not null and recipient_sealed is null and message_sealed is null and recipient_hash is not null")).isEqualTo(1);
    }

    @Test
    void e1_9_linksUseTheConfiguredOrigin_neverTheRequestsHost() {
        Browser browser = browser();
        browser.extraHeaders.put("X-Forwarded-Host", "evil.example");
        assertThat(signUpRequest(browser, ADDRESS).status()).isEqualTo(202);
        Mail mail = mailTo(ADDRESS);
        assertThat(mail.text() + mail.html()).doesNotContain("evil.example").contains(ORIGIN + "/auth/verify-email#");
    }

    // ------------------------------------------------------------------ 2. links and tokens

    @Test
    void e2_1_e11_1_theTokenIsNotStored_onlyItsKeyedHash() {
        signUpRequest(browser(), ADDRESS);
        String token = mailTo(ADDRESS).token("/auth/verify-email");
        assertThat(token).hasSize(43).matches("[A-Za-z0-9_-]+");
        assertThat(count("select count(*) from email_link where key_label = 'apv/email-link/v1' and length(token_hash) = 32")).isEqualTo(1);
        assertThat(count("select count(*) from email_link where encode(token_hash, 'escape') like '%" + token + "%'")).isZero();
        // Contract 0.8.1: a pending sign-up holds an address, a language and an expiry, and no name or password at all.
        assertThat(jdbc.sql("select string_agg(column_name, ',' order by column_name) from information_schema.columns where table_name = 'pending_signup'")
                .query(String.class).single()).isEqualTo("created_at,email,email_normalized,expires_at,id,locale");
    }

    @Test
    void e2_2_everyWrongTokenGetsTheSameAnswer() {
        signUpRequest(browser(), ADDRESS);
        String token = mailTo(ADDRESS).token("/auth/verify-email");
        for (String wrong : List.of("x", "A".repeat(43), "A".repeat(128), token + "x", token.substring(1))) {
            Browser.Answer answer = confirm(wrong, PASSWORD);
            assertError(answer, 400, "credential_invalid");
        }
        Browser browser = browser();
        browser.csrf();
        assertError(browser.post("/api/auth/verify-email", json("token", "A".repeat(129), "password", PASSWORD)), 400, "validation_error");
        // A sign-up token is refused by every other operation.
        Browser other = browser();
        other.csrf();
        assertError(other.post("/api/auth/email-change/confirm", json("token", token)), 400, "credential_invalid");
        assertError(other.post("/api/auth/set-password", json("credential", token, "newPassword", OTHER_PASSWORD)), 400, "credential_invalid");
    }

    @Test
    void e2_3_theSameTokenTwiceAtOnce_oneSuccess() {
        signUpRequest(browser(), ADDRESS);
        String token = mailTo(ADDRESS).token("/auth/verify-email");
        List<Integer> statuses = together(List.of(() -> confirm(token, PASSWORD).status(), () -> confirm(token, PASSWORD).status()));
        assertThat(statuses).containsExactlyInAnyOrder(200, 400);
        assertThat(count("select count(*) from account where email_normalized = '" + ADDRESS + "'")).isEqualTo(1);
    }

    @Test
    void e2_4_lifetimes() {
        signUpRequest(browser(), ADDRESS);
        String token = mailTo(ADDRESS).token("/auth/verify-email");
        advance(Duration.ofHours(24).plusSeconds(1));
        assertError(confirm(token, PASSWORD), 400, "credential_invalid");

        clock.pin(START);
        String other = "other.person@example.org";
        signUpRequest(browser(), other);
        String fresh = mailTo(other).token("/auth/verify-email");
        advance(Duration.ofHours(24).minusSeconds(1));
        assertThat(confirm(fresh, PASSWORD).status()).isEqualTo(200);

        clock.pin(START.plus(Duration.ofDays(2)));
        assertThat(resetRequest(browser(), other).status()).isEqualTo(202);
        String reset = mailTo(other).token("/auth/set-password");
        advance(Duration.ofMinutes(30).plusSeconds(1));
        Browser browser = browser();
        browser.csrf();
        assertError(browser.post("/api/auth/set-password", json("credential", reset, "newPassword", OTHER_PASSWORD)), 400, "credential_invalid");
    }

    @Test
    void e2_5_onlyTheNewestLinkOfAKindWorks() {
        register(browser(), ADDRESS, PASSWORD);
        resetRequest(browser(), ADDRESS);
        String first = mailTo(ADDRESS).token("/auth/set-password");
        MailCatcher.clear();
        resetRequest(browser(), ADDRESS);
        String second = mailTo(ADDRESS).token("/auth/set-password");
        assertThat(second).isNotEqualTo(first);
        Browser browser = browser();
        browser.csrf();
        assertError(browser.post("/api/auth/set-password", json("credential", first, "newPassword", OTHER_PASSWORD)), 400, "credential_invalid");
        assertThat(browser.post("/api/auth/set-password", json("credential", second, "newPassword", OTHER_PASSWORD)).status()).isEqualTo(204);
    }

    @Test
    void e2_6_aPasswordChangeEndsResetAndChangeLinks() {
        register(browser(), ADDRESS, PASSWORD);
        resetRequest(browser(), ADDRESS);
        String reset = mailTo(ADDRESS).token("/auth/set-password");
        Browser signedIn = signedIn(ADDRESS);
        assertThat(signedIn.post("/api/auth/change-password", json("currentPassword", PASSWORD, "newPassword", OTHER_PASSWORD)).status()).isEqualTo(204);
        Browser browser = browser();
        browser.csrf();
        assertError(browser.post("/api/auth/set-password", json("credential", reset, "newPassword", "a third harmless passphrase 2028")), 400,
                "credential_invalid");
    }

    @Test
    void e2_7_disablingEndsEveryLinkAndAbandonsQueuedMail() {
        register(browser(), ADDRESS, PASSWORD);
        resetRequest(browser(), ADDRESS);
        // Not sent yet: the worker has not run.
        staffAdministration.setEnabled(ADDRESS, false, "test-operator");
        assertThat(outbox("kind = 'reset' and abandon_reason = 'account_gone'")).isEqualTo(1);
        assertThat(count("select count(*) from email_link where purpose = 'reset' and invalidated_at is not null")).isEqualTo(1);
    }

    // ------------------------------------------------------------------ 3. sign-up (contract 0.8.1)

    @Test
    void e3_1_e3_2_e3_4_signUpTakesTheAddressOnly_theAccountComesWithTheLink() {
        Browser.Answer answer = signUpRequest(browser(), ADDRESS);
        assertThat(answer.status()).isEqualTo(202);
        assertThat(answer.json().get("status").asText()).isEqualTo("accepted");
        assertThat(count("select count(*) from account")).isZero();
        assertThat(count("select count(*) from pending_signup where email = '" + ADDRESS + "' and locale = 'en'")).isEqualTo(1);
        Mail mail = mailTo(ADDRESS);
        assertThat(mail.subject()).isEqualTo("Complete your APV registration");
        assertThat(mail.text()).contains("Welcome to APV").contains("Complete my registration: " + ORIGIN + "/auth/verify-email#")
                .contains("For your security, this link expires in 24 hours.")
                .contains("If you did not request to create an APV account, you can safely ignore this email. No account will be created.")
                .doesNotContain("/email/opt-out");

        // 3.2: before finishing, the address signs in like an unknown one.
        assertError(browser().login(ADDRESS, PASSWORD), 401, "invalid_credentials");

        Browser finishing = browser();
        finishing.csrf();
        Browser.Answer confirmed = finishing.post("/api/auth/verify-email",
                json("token", mail.token("/auth/verify-email"), "displayName", "Zephyrine C.", "password", PASSWORD));
        assertThat(confirmed.status()).as(confirmed.body()).isEqualTo(200);
        assertThat(confirmed.json().at("/account/emailVerified").asBoolean()).isTrue();
        assertThat(confirmed.json().at("/account/displayName").asText()).isEqualTo("Zephyrine C.");
        assertThat(confirmed.json().at("/account/permissions").toString()).contains("account.change_email");
        assertThat(count("select count(*) from pending_signup")).isZero();
        assertThat(count("select count(*) from audit_event where event_type = 'account.sign_up_confirmed'")).isEqualTo(1);
        assertThat(count("select count(*) from audit_event where event_type = 'session.signed_in_by_sign_up'")).isEqualTo(1);
        // The link is used: a check now refuses it.
        assertError(check(mail.token("/auth/verify-email")), 400, "credential_invalid");
    }

    @Test
    void e3_1a_signUpRefusesAPasswordOrANameAndNeedsItsLanguage() {
        Browser browser = browser();
        browser.csrf();
        assertThat(browser.post("/api/auth/register", json("email", ADDRESS, "locale", "en", "password", PASSWORD)).fieldCode())
                .isEqualTo("unknown_field");
        assertThat(browser.post("/api/auth/register", json("email", ADDRESS, "locale", "en", "displayName", "Sample Person")).fieldCode())
                .isEqualTo("unknown_field");
        Browser.Answer noLanguage = browser.post("/api/auth/register", json("email", ADDRESS));
        assertError(noLanguage, 400, "validation_error");
        assertThat(noLanguage.fieldCode()).isEqualTo("required");
        assertThat(count("select count(*) from pending_signup")).isZero();
    }

    @Test
    void e3_3_theCheckShowsTheAddress_usesNothing_andChangesNoSession() {
        Browser typed = browser();
        typed.csrf();
        assertThat(typed.post("/api/auth/register", json("email", "Zephyrine.Calloway@Example.org", "locale", "fr")).status()).isEqualTo(202);
        String token = mailTo("Zephyrine.Calloway@Example.org").token("/auth/verify-email");
        Browser browser = browser();
        browser.csrf();
        String session = browser.storedSessionId();
        for (int i = 0; i < 2; i++) {
            Browser.Answer checked = browser.post("/api/auth/verify-email/check", json("token", token));
            assertThat(checked.status()).as(checked.body()).isEqualTo(200);
            assertThat(checked.body()).isEqualTo("{\"email\":\"Zephyrine.Calloway@Example.org\"}");
        }
        assertThat(browser.storedSessionId()).isEqualTo(session);
        assertThat(count("select count(*) from email_link where used_at is not null")).isZero();
        assertThat(count("select count(*) from audit_event where event_type like 'account.sign_up_%'")).isZero();
        assertThat(confirm(token, PASSWORD).status()).isEqualTo(200);
    }

    @Test
    void e3_3a_e3_3b_theCheckRefusesEveryDeadLinkAlike_andCountsTowardTheLinkLimit() {
        register(browser(), "has.account@example.org", PASSWORD);
        resetRequest(browser(), "has.account@example.org");
        String reset = mailTo("has.account@example.org").token("/auth/set-password");
        signUpRequest(browser(), ADDRESS);
        String token = mailTo(ADDRESS).token("/auth/verify-email");
        String body = null;
        for (String wrong : List.of("x", "A".repeat(43), token + "x", reset)) {
            Browser.Answer answer = check(wrong);
            assertError(answer, 400, "credential_invalid");
            String withoutId = answer.body().replaceAll("\"requestId\":\"[^\"]+\"", "");
            body = body == null ? withoutId : body;
            assertThat(withoutId).isEqualTo(body);
        }
        advance(Duration.ofHours(24).plusSeconds(1));
        assertError(check(token), 400, "credential_invalid");

        Browser one = browser();
        one.address = "203.0.113.77";
        one.csrf();
        for (int i = 0; i < 10; i++) {
            one.post("/api/auth/verify-email/check", json("token", "x"));
        }
        assertError(one.post("/api/auth/verify-email/check", json("token", "x")), 429, "rate_limited");
    }

    @Test
    void e3_5_theNameAndPasswordFollowTheRules_andTheLinkStillWorks() {
        signUpRequest(browser(), ADDRESS);
        String token = mailTo(ADDRESS).token("/auth/verify-email");
        Browser browser = browser();
        browser.csrf();
        Browser.Answer tooShort = browser.post("/api/auth/verify-email", json("token", token, "displayName", "Sample Person", "password", "short"));
        assertError(tooShort, 400, "validation_error");
        assertThat(tooShort.fieldCode()).isEqualTo("too_short");
        Browser.Answer fromAddress = browser.post("/api/auth/verify-email",
                json("token", token, "displayName", "Sample Person", "password", "zephyrinecalloway"));
        assertThat(fromAddress.fieldCode()).isEqualTo("compromised");
        Browser.Answer fromName = browser.post("/api/auth/verify-email",
                json("token", token, "displayName", "Quintessa Brightwater", "password", "quintessabrightwater1"));
        assertThat(fromName.fieldCode()).isEqualTo("compromised");
        Browser.Answer longName = browser.post("/api/auth/verify-email", json("token", token, "displayName", "x".repeat(81), "password", PASSWORD));
        assertThat(longName.fieldCode()).isEqualTo("too_long");
        Browser.Answer noName = browser.post("/api/auth/verify-email", json("token", token, "password", PASSWORD));
        assertThat(noName.fieldCode()).isEqualTo("required");
        assertThat(count("select count(*) from account")).isZero();
        assertThat(check(token).status()).isEqualTo(200);
        assertThat(confirm(token, PASSWORD).status()).isEqualTo(200);
    }

    /**
     * Scenario 3.5b (contract 0.12.1, I&S 2.1): a display name with a NUL, a line break, a tab or
     * U+2028, with a space at either end, or holding a lone surrogate, which is not text. The values
     * are sent as JSON escapes, so the server reads the very characters. Never a 500; no account;
     * the link still works.
     */
    @Test
    void e3_5b_aDisplayNameWithAControlCharacterOrASpaceAtAnEndIsRefused_neverA500() {
        signUpRequest(browser(), ADDRESS);
        String token = mailTo(ADDRESS).token("/auth/verify-email");
        Browser browser = browser();
        browser.csrf();
        for (String broken : List.of("Sample\\u0000Person", "Sample\\nPerson", "Sample\\tPerson", "Sample\\u2028Person", " Sample Person",
                "Sample Person ", "Sample\\ud800Person")) {
            Browser.Answer refused = browser.post("/api/auth/verify-email",
                    json("token", token, "displayName", "BROKEN", "password", PASSWORD).replace("BROKEN", broken));
            assertError(refused, 400, "validation_error");
            assertThat(refused.json().at("/error/fields/0/name").asText()).as(broken).isEqualTo("displayName");
            assertThat(refused.fieldCode()).as(broken).isEqualTo("invalid_format");
        }
        assertThat(count("select count(*) from account")).isZero();
        assertThat(check(token).status()).isEqualTo(200);
        assertThat(confirm(token, PASSWORD).status()).isEqualTo(200);
    }

    @Test
    void e3_6_aStrangersSignUp_finishedByTheAddressOwner_isTheOwnersAccount() {
        // A stranger types someone else's address; the owner follows the unexpected link and chooses their own password.
        signUpRequest(browser(), ADDRESS);
        String token = mailTo(ADDRESS).token("/auth/verify-email");
        assertThat(confirm(token, PASSWORD).status()).isEqualTo(200);
        assertThat(browser().login(ADDRESS, PASSWORD).status()).isEqualTo(200);
        assertError(browser().login(ADDRESS, "the stranger's own long passphrase"), 401, "invalid_credentials");
    }

    @Test
    void e3_7_e3_8_anExistingAddressGetsTheSameAnswer_andItsOwnerIsTold() {
        register(browser(), ADDRESS, PASSWORD);
        MailCatcher.clear();
        Browser.Answer again = signUpRequest(browser(), ADDRESS);
        assertThat(again.status()).isEqualTo(202);
        assertThat(again.body()).isEqualTo("{\"status\":\"accepted\"}");
        Mail mail = mailTo(ADDRESS);
        assertThat(mail.subject()).isEqualTo("You already have an account");
        assertThat(mail.text()).doesNotContain("Sample Person").contains(ORIGIN + "/sign-in");
        assertThat(count("select count(*) from pending_signup")).isZero();
        assertThat(signedIn(ADDRESS)).isNotNull();
    }

    @Test
    void e3_9_threePendingSignUpsAtMost_anyLinkFinishes_theOthersDie() {
        for (int i = 0; i < 4; i++) {
            Browser browser = browser();
            browser.address = "198.51.100." + (10 + i);
            signUpRequest(browser, ADDRESS);
            // Sent at once, as the worker would: a link replaced later is dead and never sent afterwards.
            outboxWorker.sendDue();
            if (i == 2) {
                // The per-recipient limit allows three an hour; the fourth comes the next hour.
                advance(Duration.ofHours(1).plusSeconds(1));
            }
        }
        assertThat(count("select count(*) from pending_signup")).isEqualTo(3);
        outboxWorker.sendDue();
        List<Mail> mails = MailCatcher.to(ADDRESS);
        assertThat(mails).hasSize(4);
        // The first one was replaced: its link is dead.
        assertError(check(mails.get(3).token("/auth/verify-email")), 400, "credential_invalid");
        assertThat(confirm(mails.get(1).token("/auth/verify-email"), PASSWORD).status()).isEqualTo(200);
        assertThat(count("select count(*) from pending_signup")).isZero();
        assertError(check(mails.get(0).token("/auth/verify-email")), 400, "credential_invalid");
    }

    @Test
    void e3_12a_theSameLinkTwiceAtOnce_oneAccount() {
        signUpRequest(browser(), ADDRESS);
        String token = mailTo(ADDRESS).token("/auth/verify-email");
        List<Integer> statuses = together(List.of(() -> confirm(token, PASSWORD).status(), () -> confirm(token, OTHER_PASSWORD).status()));
        assertThat(statuses).containsExactlyInAnyOrder(200, 400);
        assertThat(count("select count(*) from account")).isEqualTo(1);
    }

    @Test
    void e3_10_aPendingSignUpIsGoneAfter24Hours() {
        signUpRequest(browser(), ADDRESS);
        advance(Duration.ofHours(24).minusSeconds(1));
        assertThat(emailRows.removeExpiredPending(clock.now(), 100)).isZero();
        advance(Duration.ofSeconds(1));
        assertThat(emailRows.removeExpiredPending(clock.now(), 100)).isEqualTo(1);
        assertThat(count("select count(*) from pending_signup")).isZero();
        assertThat(count("select count(*) from email_link")).isZero();
    }

    @Test
    void e3_11_resendSendsOnlyForAPendingSignUp_andTheEarlierLinkDies() {
        signUpRequest(browser(), ADDRESS);
        String first = mailTo(ADDRESS).token("/auth/verify-email");
        MailCatcher.clear();
        Browser browser = browser();
        browser.csrf();
        Browser.Answer resent = browser.post("/api/auth/verify-email/resend", json("email", ADDRESS));
        assertThat(resent.status()).isEqualTo(202);
        String second = mailTo(ADDRESS).token("/auth/verify-email");
        assertError(confirm(first, PASSWORD), 400, "credential_invalid");
        assertThat(confirm(second, PASSWORD).status()).isEqualTo(200);

        MailCatcher.clear();
        for (String address : List.of("nobody.here@example.org", ADDRESS)) {
            Browser other = browser();
            other.csrf();
            Browser.Answer answer = other.post("/api/auth/verify-email/resend", json("email", address));
            assertThat(answer.status()).isEqualTo(202);
            assertThat(answer.body()).isEqualTo(resent.body());
        }
        outboxWorker.sendDue();
        assertThat(MailCatcher.count()).isZero();
    }

    @Test
    void e3_13_confirmingFromASignedInSessionIs409() {
        register(browser(), "already.in@example.org", PASSWORD);
        Browser in = signedIn("already.in@example.org");
        signUpRequest(browser(), ADDRESS);
        String token = mailTo(ADDRESS).token("/auth/verify-email");
        assertError(in.post("/api/auth/verify-email", json("token", token, "displayName", "Sample Person", "password", PASSWORD)), 409, "already_signed_in");
        assertError(in.post("/api/auth/verify-email/check", json("token", token)), 409, "already_signed_in");
    }

    // ------------------------------------------------------------------ 4. password reset

    @Test
    void e4_1_theSameAnswerForEveryAddress_andMailOnlyWhereTheRulesSay() {
        register(browser(), ADDRESS, PASSWORD);
        createStaff("team.member@example.org", "admin");
        register(browser(), "disabled.donor@example.org", PASSWORD);
        staffAdministration.setEnabled("disabled.donor@example.org", false, "test-operator");
        signUpRequest(browser(), "pending.only@example.org");
        outboxWorker.sendDue();
        MailCatcher.clear();
        String body = null;
        for (String address : List.of(ADDRESS, "nobody.here@example.org", "pending.only@example.org", "disabled.donor@example.org",
                "team.member@example.org")) {
            Browser.Answer answer = resetRequest(browser(), address);
            assertThat(answer.status()).as(address).isEqualTo(202);
            body = body == null ? answer.body() : body;
            assertThat(answer.body()).isEqualTo(body);
        }
        outboxWorker.sendDue();
        assertThat(mailTo(ADDRESS).token("/auth/set-password")).isNotNull();
        assertThat(MailCatcher.to("nobody.here@example.org")).isEmpty();
        assertThat(MailCatcher.to("pending.only@example.org")).isEmpty();
        assertThat(MailCatcher.to("disabled.donor@example.org")).isEmpty();
        Mail staff = MailCatcher.newest("team.member@example.org");
        assertThat(staff.subject()).isEqualTo("Password reset for a team account");
        assertThat(staff.text()).doesNotContain("/auth/set-password");
    }

    @Test
    void e4_2_aResetEndsEverySessionProvesTheAddressAndTellsTheOwner() {
        register(browser(), ADDRESS, PASSWORD);
        jdbc.sql("update account set email_verified = false").update();
        Browser one = signedIn(ADDRESS);
        resetRequest(browser(), ADDRESS);
        String token = mailTo(ADDRESS).token("/auth/set-password");
        MailCatcher.clear();
        Browser browser = browser();
        browser.csrf();
        assertThat(browser.post("/api/auth/set-password", json("credential", token, "newPassword", OTHER_PASSWORD)).status()).isEqualTo(204);
        assertError(one.get("/api/me"), 401, "unauthenticated");
        assertThat(count("select count(*) from account where email_verified")).isEqualTo(1);
        assertThat(mailTo(ADDRESS).subject()).isEqualTo("Your password was reset");
        assertThat(browser().login(ADDRESS, OTHER_PASSWORD).status()).isEqualTo(200);
    }

    @Test
    void e4_3_aBlockedNewPasswordLeavesTheLinkUsable() {
        register(browser(), ADDRESS, PASSWORD);
        resetRequest(browser(), ADDRESS);
        String token = mailTo(ADDRESS).token("/auth/set-password");
        Browser browser = browser();
        browser.csrf();
        assertError(browser.post("/api/auth/set-password", json("credential", token, "newPassword", "short")), 400, "validation_error");
        assertThat(browser.post("/api/auth/set-password", json("credential", token, "newPassword", OTHER_PASSWORD)).status()).isEqualTo(204);
    }

    @Test
    void e4_5_resetFromASignedInSessionIs409() {
        register(browser(), ADDRESS, PASSWORD);
        Browser in = signedIn(ADDRESS);
        assertError(in.post("/api/auth/password-reset", json("email", ADDRESS)), 409, "already_signed_in");
    }

    // ------------------------------------------------------------------ 6. changing the address

    @Test
    void e6_1_to_e6_7_aChangeNeedsThePasswordAndTheLink_endsEverySession_andTellsTheOldAddress() {
        register(browser(), ADDRESS, PASSWORD);
        MailCatcher.clear();
        Browser browser = signedIn(ADDRESS);
        Browser other = signedIn(ADDRESS);
        String next = "zephyrine.new@example.org";

        assertError(browser.post("/api/me/email/change", json("currentPassword", OTHER_PASSWORD, "newEmail", next)), 401, "invalid_credentials");
        assertThat(browser.get("/api/me").status()).isEqualTo(200);
        Browser.Answer same = browser.post("/api/me/email/change", json("currentPassword", PASSWORD, "newEmail", ADDRESS.toUpperCase()));
        assertError(same, 400, "validation_error");
        assertThat(same.fieldCode()).isEqualTo("same_as_current");

        assertThat(browser.post("/api/me/email/change", json("currentPassword", PASSWORD, "newEmail", next)).status()).isEqualTo(202);
        assertThat(count("select count(*) from account where email_normalized = '" + ADDRESS + "'")).isEqualTo(1);
        Mail link = mailTo(next);
        assertThat(link.text()).doesNotContain("Sample Person");
        assertThat(MailCatcher.to(ADDRESS)).isEmpty();

        Browser elsewhere = browser();
        elsewhere.csrf();
        assertThat(elsewhere.post("/api/auth/email-change/confirm", json("token", link.token("/auth/confirm-email"))).status()).isEqualTo(204);
        assertError(browser.get("/api/me"), 401, "unauthenticated");
        assertError(other.get("/api/me"), 401, "unauthenticated");
        Mail notice = mailTo(ADDRESS);
        assertThat(notice.subject()).isEqualTo("Your email address was changed");
        assertThat(notice.text()).contains("z•••@e•••.org").doesNotContain(next);
        assertError(browser().login(ADDRESS, PASSWORD), 401, "invalid_credentials");
        Browser.Answer login = browser().login(next, PASSWORD);
        assertThat(login.status()).isEqualTo(200);
        assertThat(login.json().at("/account/emailVerified").asBoolean()).isTrue();
    }

    @Test
    void e6_4_e6_6_anAddressThatHasAnAccount_nothingSent_andALinkWhoseAddressWasTakenFails() {
        register(browser(), ADDRESS, PASSWORD);
        register(browser(), "taken.address@example.org", PASSWORD);
        MailCatcher.clear();
        Browser browser = signedIn(ADDRESS);
        assertThat(browser.post("/api/me/email/change", json("currentPassword", PASSWORD, "newEmail", "taken.address@example.org")).status())
                .isEqualTo(202);
        outboxWorker.sendDue();
        assertThat(MailCatcher.count()).isZero();

        assertThat(browser.post("/api/me/email/change", json("currentPassword", PASSWORD, "newEmail", "free.address@example.org")).status())
                .isEqualTo(202);
        String token = mailTo("free.address@example.org").token("/auth/confirm-email");
        register(browser(), "free.address@example.org", PASSWORD);
        Browser other = browser();
        other.csrf();
        assertError(other.post("/api/auth/email-change/confirm", json("token", token)), 400, "credential_invalid");
        assertThat(count("select count(*) from account where email_normalized = '" + ADDRESS + "'")).isEqualTo(1);
    }

    @Test
    void e6_8_provingTheCurrentAddress() {
        register(browser(), ADDRESS, PASSWORD);
        jdbc.sql("update account set email_verified = false").update();
        MailCatcher.clear();
        Browser browser = signedIn(ADDRESS);
        assertThat(browser.postEmpty("/api/me/email/verify").status()).isEqualTo(202);
        String token = mailTo(ADDRESS).token("/auth/confirm-email");
        assertThat(browser.post("/api/auth/email-change/confirm", json("token", token)).status()).isEqualTo(204);
        // Proof ends no session.
        assertThat(browser.get("/api/me").json().get("emailVerified").asBoolean()).isTrue();
        MailCatcher.clear();
        assertThat(browser.postEmpty("/api/me/email/verify").status()).isEqualTo(202);
        outboxWorker.sendDue();
        assertThat(MailCatcher.count()).isZero();
    }

    // ------------------------------------------------------------------ 7. security notices

    @Test
    void e7_1_aPasswordChangeIsNoticed_namingNoDevice() {
        register(browser(), ADDRESS, PASSWORD);
        MailCatcher.clear();
        Browser browser = signedIn(ADDRESS);
        assertThat(browser.post("/api/auth/change-password", json("currentPassword", PASSWORD, "newPassword", OTHER_PASSWORD)).status()).isEqualTo(204);
        Mail notice = mailTo(ADDRESS);
        assertThat(notice.subject()).isEqualTo("Your password was changed");
        assertThat(notice.text()).contains("November 24, 2026").doesNotContain("127.0.0.1");
    }

    @Test
    void e7_1_aDeletionIsNoticedAtTheAddressItHad() {
        register(browser(), ADDRESS, PASSWORD);
        MailCatcher.clear();
        Browser browser = signedIn(ADDRESS);
        assertThat(browser.post("/api/me/delete", "{\"currentPassword\":\"" + PASSWORD + "\",\"hideNameOnGifts\":false}").status()).isEqualTo(204);
        assertThat(mailTo(ADDRESS).subject()).isEqualTo("Your account was deleted");
        assertThat(outbox("sent_at is not null and recipient_sealed is null")).isEqualTo(outbox("true"));
    }

    // ------------------------------------------------------------------ 8. limits

    @Test
    void e8_1_unsolicitedMailToOneAddress_threeAnHour_heldBackSilently() {
        register(browser(), ADDRESS, PASSWORD);
        MailCatcher.clear();
        jdbc.sql("delete from email_outbox").update();
        String body = null;
        for (int i = 0; i < 7; i++) {
            Browser browser = browser();
            browser.address = "203.0.113." + (20 + i);
            Browser.Answer answer = resetRequest(browser, ADDRESS);
            assertThat(answer.status()).isEqualTo(202);
            body = body == null ? answer.body() : body;
            assertThat(answer.body()).isEqualTo(body);
        }
        assertThat(outbox("kind = 'reset'")).isEqualTo(3);
        assertThat(count("select count(*) from email_link where purpose = 'reset'")).isEqualTo(3);
        advance(Duration.ofHours(1).plusSeconds(1));
        for (int i = 0; i < 7; i++) {
            Browser browser = browser();
            browser.address = "203.0.113." + (40 + i);
            resetRequest(browser, ADDRESS);
        }
        // Six a day at most.
        assertThat(outbox("kind = 'reset'")).isEqualTo(6);
    }

    @Test
    void e8_3_resetAndResendShareFiveAnHourPerClientAddress() {
        Browser browser = browser();
        browser.address = "203.0.113.99";
        for (int i = 0; i < 5; i++) {
            assertThat(resetRequest(browser, "nobody" + i + "@example.org").status()).isEqualTo(202);
        }
        browser.csrf();
        Browser.Answer refused = browser.post("/api/auth/verify-email/resend", json("email", "nobody@example.org"));
        assertError(refused, 429, "rate_limited");
        assertThat(refused.header("Retry-After")).isNotBlank();
    }

    @Test
    void e8_4_threeAddressChangesAnHour() {
        register(browser(), ADDRESS, PASSWORD);
        Browser browser = signedIn(ADDRESS);
        for (int i = 0; i < 3; i++) {
            assertThat(browser.post("/api/me/email/change", json("currentPassword", PASSWORD, "newEmail", "next" + i + "@example.org")).status())
                    .isEqualTo(202);
        }
        assertError(browser.post("/api/me/email/change", json("currentPassword", PASSWORD, "newEmail", "next9@example.org")), 429, "rate_limited");
    }

    @Test
    void e8_7_countersAndOutboxHoldNoAddress() {
        signUpRequest(browser(), ADDRESS);
        outboxWorker.sendDue();
        assertThat(count("select count(*) from auth_throttle where encode(key_hash, 'escape') like '%zephyrine%'")).isZero();
        assertThat(count("select count(*) from email_outbox where encode(recipient_hash, 'escape') like '%zephyrine%'")).isZero();
        assertThat(count("select count(*) from audit_event where details::text like '%zephyrine%'")).isZero();
    }

    // ------------------------------------------------------------------ 9. order of checks, headers, permissions

    @Test
    void e9_1_withoutAToken_withAStaleOne_fromAnotherOrigin_nothingSentOrRecorded() {
        register(browser(), ADDRESS, PASSWORD);
        MailCatcher.clear();
        jdbc.sql("delete from email_outbox").update();
        Browser browser = browser();
        browser.csrf();
        for (String[] post : List.of(new String[] {"/api/auth/password-reset", json("email", ADDRESS)},
                new String[] {"/api/auth/verify-email/resend", json("email", ADDRESS)},
                new String[] {"/api/auth/verify-email", json("token", "x", "password", PASSWORD)},
                new String[] {"/api/auth/email-change/confirm", json("token", "x")},
                new String[] {"/api/email/opt-out", json("token", "x")})) {
            assertError(browser.post(post[0], post[1], null), 403, "csrf_invalid");
            assertError(browser.post(post[0], post[1], "stale"), 403, "csrf_invalid");
            browser.extraHeaders.put("Origin", "https://elsewhere.example");
            assertError(browser.post(post[0], post[1]), 403, "forbidden");
            browser.extraHeaders.remove("Origin");
        }
        handleEmailRequests();
        assertThat(count("select count(*) from email_request")).isZero();
        assertThat(outbox("true")).isZero();
    }

    @Test
    void e9_2_e9_3_e9_4_methodsKeysAndUnknownFields() {
        Browser browser = browser();
        browser.csrf();
        for (String path : List.of("/api/auth/verify-email", "/api/auth/verify-email/resend", "/api/auth/password-reset",
                "/api/auth/email-change/confirm", "/api/me/email/change", "/api/me/email/verify", "/api/me/email-preferences", "/api/email/opt-out")) {
            Browser.Answer answer = browser.send("PUT", path, null, null, browser.token);
            assertThat(answer.status()).as(path).isEqualTo(405);
            assertThat(answer.header("Allow")).as(path).isNotBlank();
        }
        Browser.Answer twice = browser.post("/api/auth/password-reset", "{\"email\":\"a@example.org\",\"email\":\"b@example.org\"}");
        assertError(twice, 400, "validation_error");
        assertThat(twice.fieldCode()).isEqualTo("invalid_value");
        Browser.Answer unknown = browser.post("/api/auth/password-reset", json("email", ADDRESS, "role", "admin"));
        assertThat(unknown.fieldCode()).isEqualTo("unknown_field");
    }

    @Test
    void e9_6_e9_7_ownOperationsNeedASignedInSession_andEveryRoleMayChangeItsAddress() {
        Browser anonymous = browser();
        anonymous.csrf();
        assertError(anonymous.get("/api/me/email-preferences"), 401, "unauthenticated");
        assertError(anonymous.postEmpty("/api/me/email/verify"), 401, "unauthenticated");
        Staff admin = staff("sample.admin@example.org", "admin");
        JsonNode me = admin.browser().get("/api/me").json();
        assertThat(me.get("permissions").toString()).contains("account.change_email");
        assertThat(admin.browser().post("/api/me/email/change", json("currentPassword", PASSWORD, "newEmail", "admin.next@example.org")).status())
                .isEqualTo(202);
    }

    @Test
    void e9_5_optionsSayEmailWorks() {
        JsonNode options = browser().get("/api/auth/options").json();
        assertThat(options.get("registrationOpen").asBoolean()).isTrue();
        assertThat(options.get("emailAvailable").asBoolean()).isTrue();
    }

    // ------------------------------------------------------------------ 2.5: the language

    @Test
    void anAccountsEmailsFollowTheLanguageOfItsLastSignedInUse() {
        register(browser(), ADDRESS, PASSWORD);
        Browser browser = signedIn(ADDRESS);
        browser.extraHeaders.put("Accept-Language", "fr-FR,fr;q=0.9");
        assertThat(browser.get("/api/me").status()).isEqualTo(200);
        assertThat(browser.get("/api/me").json().get("locale").asText()).isEqualTo("fr");
        MailCatcher.clear();
        assertThat(browser.post("/api/auth/change-password", json("currentPassword", PASSWORD, "newPassword", OTHER_PASSWORD)).status()).isEqualTo(204);
        Mail notice = mailTo(ADDRESS);
        assertThat(notice.subject()).isEqualTo("Votre mot de passe a été modifié");
        assertThat(MailCatcher.raw(notice.id())).contains("Content-Language: fr");
    }

    @Test
    void aSignUpEmailIsInTheLanguageOfTheSignUpPage() {
        Browser browser = browser();
        browser.csrf();
        assertThat(browser.post("/api/auth/register", json("email", ADDRESS, "locale", "fr"))
                .status()).isEqualTo(202);
        assertThat(mailTo(ADDRESS).subject()).isEqualTo("Finalisez votre inscription à APV");
    }
}
