package org.apvgakasinay.superadmin;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import org.apvgakasinay.identity.Browser;
import org.junit.jupiter.api.Test;

/** Section 4 of contract/tests/super-admin-acceptance.md, with 6.1 for its changes: administrators in the browser (SA 4). */
class StaffScreensIT extends SuperAdminIntegration {

    private static final String LINK = "https://www.apv.life/auth/set-password#";
    private static final String HELPER = "helper@example.org";

    private static String credential(Browser.Answer link) {
        String value = link.json().get("link").asText();
        assertThat(value).startsWith(LINK);
        return value.substring(LINK.length());
    }

    private Browser.Answer setPassword(String credential, String password) {
        Browser browser = browser();
        browser.csrf();
        return browser.post("/api/auth/set-password", json("credential", credential, "newPassword", password));
    }

    /** The helper's account added by the owner, with the link answered. */
    private Browser.Answer addHelper(Staff owner, boolean canDisburse) {
        return change(owner, "/api/admin/staff", "email", HELPER, "displayName", "Sample Helper", "canDisburse", canDisburse, "locale", "fr");
    }

    /** The helper, from the link of 4.2 to an enrolled, signed-in administrator (4.3). */
    private Staff activate(String credential, String email) {
        assertThat(setPassword(credential, PASSWORD).status()).isEqualTo(204);
        Browser browser = browser();
        Browser.Answer login = browser.login(email, PASSWORD);
        assertThat(login.json().get("status").asText()).as(login.body()).isEqualTo("mfa_enrollment_required");
        byte[] secret = base32(browser.postEmpty("/api/auth/mfa/enroll").json().get("secret").asText());
        Browser.Answer confirmed = browser.post("/api/auth/mfa/confirm", json("code", code(secret)));
        assertThat(confirmed.status()).as(confirmed.body()).isEqualTo(200);
        browser.csrf();
        nextCode();
        return new Staff(email, browser, secret, List.of());
    }

    private String state(Staff owner, String accountId) {
        for (var account : owner.browser().get("/api/admin/staff").json().get("accounts")) {
            if (account.get("id").asText().equals(accountId)) {
                return account.get("state").asText();
            }
        }
        throw new AssertionError("not listed: " + accountId);
    }

    @Test
    void a4_1_theListShowsStaffOnlySuperAdministratorsFirstAndNoSecret() {
        Staff admin = staff("sample.admin@example.org", "admin");
        createStaff("waiting.admin@example.org", "admin");
        donor("sample.donor@example.org");
        Staff owner = owner();
        Browser.Answer list = owner.browser().get("/api/admin/staff");
        assertThat(list.status()).isEqualTo(200);
        var accounts = list.json().get("accounts");
        assertThat(accounts).hasSize(3);
        assertThat(accounts.get(0).get("role").asText()).isEqualTo("super_admin");
        assertThat(accounts.get(0).get("canDisburse").asBoolean()).isFalse();
        assertThat(list.body()).doesNotContain("sample.donor@example.org").doesNotContain(owner.browser().address)
                .doesNotContain(admin.browser().address).doesNotContain(owner.browser().sessionId).doesNotContain("set-password");
        boolean waiting = false;
        for (var account : accounts) {
            if (account.get("email").asText().equals("waiting.admin@example.org")) {
                waiting = true;
                assertThat(account.get("state").asText()).isEqualTo("not_activated");
                assertThat(account.at("/pendingLink/purpose").asText()).isEqualTo("activation");
                assertThat(account.get("pendingLink").has("link")).isFalse();
            } else {
                assertThat(account.get("state").asText()).isEqualTo("active");
                assertThat(account.get("pendingLink").isNull()).isTrue();
            }
        }
        assertThat(waiting).isTrue();
    }

    @Test
    void a4_2_a4_3_anAdministratorIsAddedWithALinkShownOnceAndActivates() {
        Staff owner = owner();
        Instant now = clock.now();
        Browser.Answer added = addHelper(owner, true);
        assertThat(added.status()).as(added.body()).isEqualTo(201);
        assertThat(added.json().get("purpose").asText()).isEqualTo("activation");
        assertThat(Instant.parse(added.json().get("expiresAt").asText())).isEqualTo(now.plus(Duration.ofMinutes(60)));
        String credential = credential(added);
        String helperId = accountId(HELPER);
        assertThat(state(owner, helperId)).isEqualTo("not_activated");
        assertThat(count("select count(*) from account where email = '" + HELPER + "' and role = 'admin' and can_disburse and locale = 'fr'"))
                .isEqualTo(1);
        assertThat(count("select count(*) from audit_event where event_type = 'account.created' and details ->> 'role' = 'admin'"
                + " and details ->> 'can_disburse' = 'true' and actor_account_id is not null and target_account_id is not null")).isEqualTo(1);
        // The link is never emailed to the helper (D15).
        deliver();
        assertThat(mailsTo(HELPER)).isEmpty();

        // 4.3
        Staff helper = activate(credential, HELPER);
        assertThat(helper.browser().get("/api/me").json().get("permissions").toString()).contains("disbursements.record");
        assertThat(state(owner, helperId)).isEqualTo("active");
        // The link worked once.
        assertError(setPassword(credential, OTHER_PASSWORD), 400, "credential_invalid");
    }

    @Test
    void a4_4_anAddressAlreadyUsedIsRefused() {
        donor("sample.donor@example.org");
        staff("sample.admin@example.org", "admin");
        Staff owner = owner();
        for (String address : List.of("sample.donor@example.org", "sample.admin@example.org", "Sample.Admin@Example.org")) {
            assertError(change(owner, "/api/admin/staff", "email", address, "displayName", "Sample Helper", "canDisburse", false, "locale", "en"),
                    409, "account_exists");
        }
        assertThat(count("select count(*) from account")).isEqualTo(3);
    }

    @Test
    void a4_5_aNewActivationLinkOnlyForAnAccountNotActivated() {
        Staff owner = owner();
        String first = credential(addHelper(owner, false));
        String helperId = accountId(HELPER);
        Browser.Answer second = change(owner, "/api/admin/staff/" + helperId + "/activation");
        assertThat(second.status()).as(second.body()).isEqualTo(200);
        assertThat(second.json().get("purpose").asText()).isEqualTo("activation");
        assertError(setPassword(first, PASSWORD), 400, "credential_invalid");

        // A password set, the 60 minutes to enroll gone by: still not activated, a new link is allowed.
        assertThat(setPassword(credential(second), PASSWORD).status()).isEqualTo(204);
        advance(Duration.ofMinutes(61));
        Browser again = signedInAgain(owner);
        // Signing in again used this time step's code.
        nextCode();
        Staff ownerAgain = new Staff(owner.email(), again, owner.secret(), owner.recoveryCodes());
        assertThat(state(ownerAgain, helperId)).isEqualTo("not_activated");
        Browser.Answer third = change(ownerAgain, "/api/admin/staff/" + helperId + "/activation");
        assertThat(third.status()).as(third.body()).isEqualTo(200);

        // The activated helper; a disabled administrator.
        Staff helper = activate(credential(third), HELPER);
        assertError(change(ownerAgain, "/api/admin/staff/" + helperId + "/activation"), 409, "staff_state_conflict");
        createStaff("disabled.admin@example.org", "admin");
        staffAdministration.setEnabled("disabled.admin@example.org", false, "test-operator");
        assertError(change(ownerAgain, "/api/admin/staff/" + accountId("disabled.admin@example.org") + "/activation"), 409, "staff_state_conflict");
        assertThat(helper.browser().get("/api/me").status()).isEqualTo(200);
        assertThat(count("select count(*) from audit_event where event_type = 'credential.issued' and details ->> 'purpose' = 'activation'"
                + " and actor_account_id is not null")).isEqualTo(2);
    }

    @Test
    void a4_6_aResetKeepsTheSecondFactorAndEndsTheSessions() {
        Staff owner = owner();
        Staff helper = staff(HELPER, "admin");
        String helperId = accountId(HELPER);
        Instant now = clock.now();
        Browser.Answer reset = change(owner, "/api/admin/staff/" + helperId + "/password-reset", "identityCheck", "called the number on file");
        assertThat(reset.status()).as(reset.body()).isEqualTo(200);
        assertThat(reset.json().get("purpose").asText()).isEqualTo("password_reset");
        assertThat(Instant.parse(reset.json().get("expiresAt").asText())).isEqualTo(now.plus(Duration.ofMinutes(30)));
        assertThat(count("select count(*) from audit_event where event_type = 'credential.issued' and details ->> 'purpose' = 'password_reset'"
                + " and details ->> 'identity_check' = 'called the number on file'")).isEqualTo(1);
        assertThat(setPassword(credential(reset), OTHER_PASSWORD).status()).isEqualTo(204);
        assertError(helper.browser().get("/api/me"), 401, "unauthenticated");
        // The authenticator was kept.
        Browser back = browser();
        assertThat(back.login(HELPER, OTHER_PASSWORD).json().get("status").asText()).isEqualTo("mfa_required");
        nextCode();
        assertThat(back.post("/api/auth/mfa/verify", json("method", "totp", "code", code(helper.secret()))).status()).isEqualTo(200);

        createStaff("waiting.admin@example.org", "admin");
        assertError(change(owner, "/api/admin/staff/" + accountId("waiting.admin@example.org") + "/password-reset", "identityCheck", "met in person"),
                409, "staff_state_conflict");
        staffAdministration.setEnabled(HELPER, false, "test-operator");
        assertError(change(owner, "/api/admin/staff/" + helperId + "/password-reset", "identityCheck", "met in person"), 409, "staff_state_conflict");
    }

    @Test
    void a4_7_aRecoveryRemovesTheSecondFactorAndEndsEveryLink() {
        Staff owner = owner();
        Staff helper = staff(HELPER, "admin");
        String helperId = accountId(HELPER);
        assertThat(helper.browser().post("/api/me/email/change", json("currentPassword", PASSWORD, "newEmail", "helper.next@example.org")).status())
                .isEqualTo(202);
        assertThat(count("select count(*) from email_link where purpose = 'change' and used_at is null and invalidated_at is null")).isEqualTo(1);
        Instant now = clock.now();
        Browser.Answer recovery = change(owner, "/api/admin/staff/" + helperId + "/recovery", "identityCheck", "video call, face known");
        assertThat(recovery.status()).as(recovery.body()).isEqualTo(200);
        assertThat(recovery.json().get("purpose").asText()).isEqualTo("staff_recovery");
        assertThat(Instant.parse(recovery.json().get("expiresAt").asText())).isEqualTo(now.plus(Duration.ofMinutes(60)));
        assertThat(count("select count(*) from account_totp t join account a on a.id = t.account_id where a.email = '" + HELPER + "'")).isZero();
        assertThat(count("select count(*) from account_recovery_code r join account a on a.id = r.account_id where a.email = '" + HELPER + "'"))
                .isZero();
        assertThat(count("select count(*) from account_password p join account a on a.id = p.account_id where a.email = '" + HELPER + "'")).isZero();
        assertThat(count("select count(*) from email_link where purpose = 'change' and used_at is null and invalidated_at is null")).isZero();
        assertError(helper.browser().get("/api/me"), 401, "unauthenticated");
        assertThat(count("select count(*) from audit_event where event_type = 'account.staff_recovery'"
                + " and details ->> 'identity_check' = 'video call, face known' and actor_account_id is not null")).isEqualTo(1);
        // With the link: a password, then a new enrollment.
        Staff again = activate(credential(recovery), HELPER);
        assertThat(again.browser().get("/api/me").status()).isEqualTo(200);

        // A not-activated administrator: allowed. A disabled one: refused.
        createStaff("waiting.admin@example.org", "admin");
        assertThat(change(owner, "/api/admin/staff/" + accountId("waiting.admin@example.org") + "/recovery", "identityCheck", "met in person")
                .status()).isEqualTo(200);
        staffAdministration.setEnabled(HELPER, false, "test-operator");
        assertError(change(owner, "/api/admin/staff/" + helperId + "/recovery", "identityCheck", "met in person"), 409, "staff_state_conflict");
    }

    @Test
    void a4_8_theIdentityCheckIsRequiredAndBounded() {
        Staff owner = owner();
        staff(HELPER, "admin");
        String helperId = accountId(HELPER);
        for (String kind : List.of("password-reset", "recovery")) {
            assertFieldError(change(owner, "/api/admin/staff/" + helperId + "/" + kind, "identityCheck", ""), "identityCheck", "required");
            assertFieldError(change(owner, "/api/admin/staff/" + helperId + "/" + kind, "identityCheck", "x".repeat(201)), "identityCheck", "too_long");
        }
        assertThat(audited("credential.issued") + audited("account.staff_recovery")).isZero();
    }

    /**
     * Scenario 4.8b, through the screens (contract 0.12.1, SA 4.7, I&S 2.1): an identity check or a
     * display name with a NUL, a line break, a tab or U+2028, with a space at either end, or holding
     * a lone surrogate, sent as JSON escapes. Refused at the body checks (SA 6, step 7), before the
     * staff budget and the re-check: nothing changed, counted or audited, and the same code then
     * applies a change. The operator commands are in SuperAdminOperatorTextIT.
     */
    @Test
    void a4_8b_aBrokenIdentityCheckOrDisplayNameIsRefusedBeforeTheReCheck() {
        Staff owner = owner();
        staff(HELPER, "admin");
        String helperId = accountId(HELPER);
        long audit = count("select count(*) from audit_event");
        long failures = accountFailures();
        long credentials = count("select count(*) from one_time_credential");
        int address = 0;
        for (String broken : List.of("Phoned\\u0000them", "Phoned\\nthem", "Phoned\\tthem", "Phoned\\u2028them", " Phoned them", "Phoned them ",
                "Phoned\\ud800them")) {
            // A fresh address for each round: three requests, well within the per-address limit of step 5.
            owner.browser().address = "10.253.0." + ++address;
            for (String kind : List.of("password-reset", "recovery")) {
                Browser.Answer refused = owner.browser().post("/api/admin/staff/" + helperId + "/" + kind,
                        body(with(owner, "identityCheck", "BROKEN")).replace("BROKEN", broken));
                assertFieldError(refused, "identityCheck", "invalid_format");
            }
            Browser.Answer added = owner.browser().post("/api/admin/staff",
                    body(with(owner, "email", "new.admin@example.org", "displayName", "BROKEN", "canDisburse", false, "locale", "en"))
                            .replace("BROKEN", broken));
            assertFieldError(added, "displayName", "invalid_format");
        }
        // Nothing changed, counted or audited: no account, no link, no counter, no staff budget, no record.
        assertThat(count("select count(*) from audit_event")).isEqualTo(audit);
        assertThat(accountFailures()).isEqualTo(failures);
        assertThat(count("select count(*) from donation_throttle where scope = 'staff.write.account'")).isZero();
        assertThat(count("select count(*) from one_time_credential")).isEqualTo(credentials);
        assertThat(count("select count(*) from account where email = 'new.admin@example.org'")).isZero();
        // The code was never used: the same one applies the next change.
        owner.browser().address = "10.253.1.1";
        applied(owner, "/api/admin/staff/" + helperId + "/password-reset", "identityCheck", "Phoned them on the number on file");
        assertThat(count("select count(*) from audit_event where event_type = 'credential.issued' and details ->> 'identity_check' = "
                + "'Phoned them on the number on file'")).isEqualTo(1);
    }

    @Test
    void a4_9_canDisburseChangesOnlyToANewValueAndEndsTheSessions() {
        Staff owner = owner();
        Staff helper = staff(HELPER, "admin");
        staffAdministration.setCanDisburse(HELPER, true, "test-operator");
        Browser helperAgain = signedInAgain(helper);
        String helperId = accountId(HELPER);
        Browser.Answer changed = change(owner, "/api/admin/staff/" + helperId + "/can-disburse", "canDisburse", false);
        assertThat(changed.status()).as(changed.body()).isEqualTo(200);
        assertThat(changed.json().get("canDisburse").asBoolean()).isFalse();
        assertError(helperAgain.get("/api/me"), 401, "unauthenticated");
        assertThat(signedInAgain(helper).get("/api/me").json().get("permissions").toString()).doesNotContain("disbursements.record");
        assertError(change(owner, "/api/admin/staff/" + helperId + "/can-disburse", "canDisburse", false), 409, "staff_state_conflict");
        assertThat(count("select count(*) from audit_event where event_type = 'account.can_disburse_changed' and details ->> 'old' = 'true'"
                + " and details ->> 'new' = 'false' and actor_account_id is not null")).isEqualTo(1);
    }

    @Test
    void a4_10_disablingEndsSessionsAndLinksAndEnablingLetsThemBack() {
        Staff owner = owner();
        Staff helper = staff(HELPER, "admin");
        String helperId = accountId(HELPER);
        String reset = credential(change(owner, "/api/admin/staff/" + helperId + "/password-reset", "identityCheck", "called the number on file"));
        Browser.Answer disabled = change(owner, "/api/admin/staff/" + helperId + "/disable");
        assertThat(disabled.status()).as(disabled.body()).isEqualTo(200);
        assertThat(disabled.json().get("state").asText()).isEqualTo("disabled");
        assertError(helper.browser().get("/api/me"), 401, "unauthenticated");
        assertError(setPassword(reset, OTHER_PASSWORD), 400, "credential_invalid");
        assertError(browser().login(HELPER, PASSWORD), 401, "invalid_credentials");
        assertError(change(owner, "/api/admin/staff/" + helperId + "/disable"), 409, "staff_state_conflict");
        Browser.Answer enabled = change(owner, "/api/admin/staff/" + helperId + "/enable");
        assertThat(enabled.status()).as(enabled.body()).isEqualTo(200);
        assertThat(enabled.json().get("state").asText()).isEqualTo("active");
        assertThat(browser().login(HELPER, PASSWORD).json().get("status").asText()).isEqualTo("mfa_required");
        assertThat(count("select count(*) from audit_event where event_type in ('account.disabled', 'account.enabled') and actor_account_id is not null"))
                .isEqualTo(2);
    }

    @Test
    void a4_11_a4_12_aSuperAdministratorIsTheOperatorsAndADonorIsNotStaff() {
        Staff owner = owner();
        Staff second = staff("second.owner@example.org", "super_admin");
        Browser donor = donor("sample.donor@example.org");
        String donorId = donor.get("/api/me").json().get("id").asText();
        int round = 0;
        for (String target : List.of(accountId(owner.email()), accountId(second.email()))) {
            owner.browser().address = "10.248.0." + ++round;
            for (String change : List.of("activation", "password-reset", "recovery", "can-disburse", "disable", "enable")) {
                assertError(change(owner, "/api/admin/staff/" + target + "/" + change, bodyFor(change)), 409, "staff_operator_only");
            }
        }
        for (String target : List.of(donorId, "acc_AAAAAAAAAAAAAAAAAAAAAA")) {
            owner.browser().address = "10.247.0." + (target.equals(donorId) ? 1 : 2);
            for (String change : List.of("activation", "password-reset", "recovery", "can-disburse", "disable", "enable")) {
                assertError(change(owner, "/api/admin/staff/" + target + "/" + change, bodyFor(change)), 404, "staff_not_found");
            }
        }
        assertThat(count("select count(*) from account where enabled")).isEqualTo(3);
        assertThat(audited("reauth.refused")).isZero();
    }

    private static Object[] bodyFor(String change) {
        return switch (change) {
            case "password-reset", "recovery" -> new Object[] {"identityCheck", "met in person"};
            case "can-disburse" -> new Object[] {"canDisburse", true};
            default -> new Object[] {};
        };
    }

    @Test
    void a4_11b_changesNamingEachOtherAndTheOperatorFinishInTheLockOrder() {
        Staff owner = owner();
        Staff second = staff("second.owner@example.org", "super_admin");
        staff("sample.admin@example.org", "admin");
        String adminId = accountId("sample.admin@example.org");
        Map<String, Object> mine = with(owner);
        Map<String, Object> theirs = with(second);
        List<Browser.Answer> answers = together(List.<Callable<Browser.Answer>>of(
                () -> owner.browser().post("/api/admin/staff/" + adminId + "/disable", body(mine)),
                () -> second.browser().post("/api/admin/staff/" + accountId(owner.email()) + "/disable", body(theirs))));
        nextCode();
        assertThat(answers.get(0).status()).as(answers.get(0).body()).isEqualTo(200);
        assertError(answers.get(1), 409, "staff_operator_only");

        // A browser change while the operator disables the actor: one after the other, never a deadlock or a 500.
        Map<String, Object> enable = with(owner);
        List<Object> results = together(List.<Callable<Object>>of(
                () -> owner.browser().post("/api/admin/staff/" + adminId + "/enable", body(enable)),
                () -> {
                    staffAdministration.setEnabled(owner.email(), false, "test-operator");
                    return "operator";
                }));
        nextCode();
        Browser.Answer browserChange = (Browser.Answer) results.get(0);
        assertThat(browserChange.status()).as(browserChange.body()).isIn(200, 401);
        assertThat(results.get(1)).isEqualTo("operator");
        assertThat(count("select count(*) from account where email = '" + owner.email() + "' and not enabled")).isEqualTo(1);
    }

    @Test
    void a4_11c_twoOwnersDisablingTheSameAdministratorApplyOnce() {
        Staff owner = owner();
        Staff second = staff("second.owner@example.org", "super_admin");
        staff("sample.admin@example.org", "admin");
        String adminId = accountId("sample.admin@example.org");
        Map<String, Object> mine = with(owner);
        Map<String, Object> theirs = with(second);
        List<Browser.Answer> answers = together(List.<Callable<Browser.Answer>>of(
                () -> owner.browser().post("/api/admin/staff/" + adminId + "/disable", body(mine)),
                () -> second.browser().post("/api/admin/staff/" + adminId + "/disable", body(theirs))));
        assertThat(answers.stream().filter(answer -> answer.status() == 200).count()).as(answers.toString()).isEqualTo(1);
        Browser.Answer refused = answers.stream().filter(answer -> answer.status() != 200).findFirst().orElseThrow();
        assertError(refused, 409, "staff_state_conflict");
        assertThat(audited("account.disabled")).isEqualTo(1);
        // The refused one used no code: its owner's code still works.
        Staff loser = answers.get(0).status() == 200 ? second : owner;
        Map<String, Object> sameCode = answers.get(0).status() == 200 ? theirs : mine;
        Browser.Answer enabled = loser.browser().post("/api/admin/staff/" + adminId + "/enable", body(sameCode));
        assertThat(enabled.status()).as(enabled.body()).isEqualTo(200);
    }

    @Test
    void a4_13_a4_14_theLinksAreOnlyInTheirAnswerAndTheOperatorSeesTheBrowsersChanges() {
        Staff owner = owner();
        Staff admin = staff("sample.admin@example.org", "admin");
        String adminId = accountId(admin.email());
        String added = credential(addHelper(owner, false));
        String reset = credential(change(owner, "/api/admin/staff/" + adminId + "/password-reset", "identityCheck", "called the number on file"));
        String helperId = accountId(HELPER);
        String activation = credential(change(owner, "/api/admin/staff/" + helperId + "/activation"));
        String recovery = credential(change(owner, "/api/admin/staff/" + adminId + "/recovery", "identityCheck", "met in person"));
        deliver();
        String list = owner.browser().get("/api/admin/staff").body();
        String recorded = everythingRecorded();
        for (String credential : List.of(added, reset, activation, recovery)) {
            assertThat(list).doesNotContain(credential);
            assertThat(recorded).doesNotContain(credential);
        }
        assertThat(recorded).doesNotContain("set-password#").doesNotContain(PASSWORD);
        // 4.14: the operator's list sees the browser's changes.
        assertThat(staffAdministration.listStaff().stream().map(account -> account.email()).toList()).contains(HELPER);
        staffAdministration.setEnabled(HELPER, false, "test-operator");
        assertThat(state(owner, helperId)).isEqualTo("disabled");
    }
}
