package org.apvgakasinay.superadmin;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import org.apvgakasinay.identity.Browser;
import org.junit.jupiter.api.Test;

/** Section 1 of contract/tests/super-admin-acceptance.md, and 6.2: the re-check (SA 2). */
class ReauthenticationIT extends SuperAdminIntegration {

    private Staff owner;
    private Staff admin;
    private String adminId;
    private String waveDetails;

    /** The owner; zelle active; wave_money inactive with revision 1; an active administrator. */
    private void setUp() {
        zelle();
        paymentMethods.create("wave_money", "Wave", "Wave", 2, "XOF", "test-operator");
        paymentMethods.publishDetails("wave_money", sampleDetails("+227 90 00 00 01"), "test-operator");
        waveDetails = currentDetails("wave_money");
        admin = staff("sample.admin@example.org", "admin");
        adminId = accountId(admin.email());
        owner = owner();
    }

    /** A body for each change, valid but for the re-check, with the path it is sent to. */
    private Map<String, Map<String, Object>> validBodies() {
        Map<String, Map<String, Object>> bodies = new LinkedHashMap<>();
        bodies.put("/api/admin/payment-methods", map("id", "new_method", "labels", map("en", "New", "fr", "Nouveau"), "currency", "XOF"));
        bodies.put("/api/admin/payment-methods/wave_money", map("labels", map("en", "Wave Mobile", "fr", "Wave Mobile")));
        bodies.put("/api/admin/payment-method-order", map("methodIds", List.of("wave_money", "zelle")));
        bodies.put("/api/admin/payment-methods/wave_money/currency", map("currency", "EUR"));
        bodies.put("/api/admin/payment-methods/wave_money/details", map(details(waveDetails, "+227 90 00 00 02")));
        bodies.put("/api/admin/payment-methods/wave_money/activate", map());
        bodies.put("/api/admin/payment-methods/zelle/deactivate", map());
        bodies.put("/api/admin/staff", map("email", "helper@example.org", "displayName", "Sample Helper", "canDisburse", true, "locale", "fr"));
        bodies.put("/api/admin/staff/" + adminId + "/activation", map());
        bodies.put("/api/admin/staff/" + adminId + "/password-reset", map("identityCheck", "called the number on file"));
        bodies.put("/api/admin/staff/" + adminId + "/recovery", map("identityCheck", "called the number on file"));
        bodies.put("/api/admin/staff/" + adminId + "/can-disburse", map("canDisburse", true));
        bodies.put("/api/admin/staff/" + adminId + "/disable", map());
        bodies.put("/api/admin/staff/" + adminId + "/enable", map());
        assertThat(bodies).hasSize(CHANGES.size());
        return bodies;
    }

    @Test
    void a1_1_everyChangeAsksForTheReCheckAtStep7AndRefusesARecoveryCode() {
        setUp();
        long audit = count("select count(*) from audit_event");
        int address = 0;
        for (Map.Entry<String, Map<String, Object>> change : validBodies().entrySet()) {
            // Three requests a change: each change from its own address, within the per-address counter of step 5.
            owner.browser().address = "10.252.0." + ++address;
            assertFieldError(owner.browser().post(change.getKey(), body(change.getValue())), "reauth", "required");
            Map<String, Object> recovery = new LinkedHashMap<>(change.getValue());
            recovery.put("reauth", map("currentPassword", PASSWORD, "code", owner.recoveryCodes().get(0)));
            assertFieldError(owner.browser().post(change.getKey(), body(recovery)), "reauth.code", "invalid_format");
            Map<String, Object> extra = new LinkedHashMap<>(change.getValue());
            extra.put("reauth", map("currentPassword", PASSWORD, "code", code(owner.secret()), "remember", true));
            assertFieldError(owner.browser().post(change.getKey(), body(extra)), "reauth.remember", "unknown_field");
        }
        // Nothing changed, counted or recorded.
        assertThat(count("select count(*) from audit_event")).isEqualTo(audit);
        assertThat(accountFailures()).isZero();
        assertThat(count("select count(*) from payment_method")).isEqualTo(2);
        assertThat(count("select count(*) from account where email = 'helper@example.org'")).isZero();
        // The recovery code was not spent.
        assertThat(count("select count(*) from account_recovery_code where used_at is not null")).isZero();
    }

    @Test
    void a1_2_aWrongPasswordIsRefusedAndLeavesTheCodeAndTheSessionAlone() {
        setUp();
        String code = code(owner.secret());
        Browser.Answer wrong = owner.browser().post("/api/admin/payment-methods/zelle/deactivate",
                body(map("reauth", map("currentPassword", WRONG_PASSWORD, "code", code))));
        assertError(wrong, 401, "invalid_credentials");
        assertThat(count("select count(*) from payment_method where id = 'zelle' and active")).isEqualTo(1);
        assertThat(owner.browser().get("/api/me").status()).isEqualTo(200);
        // The same code still works for the next request.
        Browser.Answer right = owner.browser().post("/api/admin/payment-methods/zelle/deactivate",
                body(map("reauth", map("currentPassword", PASSWORD, "code", code))));
        assertThat(right.status()).as(right.body()).isEqualTo(200);
        assertThat(right.json().get("active").asBoolean()).isFalse();
        assertThat(count("select count(*) from audit_event where event_type = 'reauth.refused' and details ->> 'reason' = 'password'"
                + " and details ->> 'operation' = 'deactivatePaymentMethod'")).isEqualTo(1);
    }

    @Test
    void a1_3_a1_4_aWrongCodeAndAUsedCodeAreRefusedAndTheNextCodeWorks() {
        setUp();
        String code = code(owner.secret());
        String wrongCode = code.equals("000000") ? "111111" : "000000";
        assertError(owner.browser().post("/api/admin/payment-methods/zelle/deactivate",
                body(map("reauth", map("currentPassword", PASSWORD, "code", wrongCode)))), 401, "mfa_code_invalid");
        assertThat(count("select count(*) from payment_method where id = 'zelle' and active")).isEqualTo(1);
        assertThat(owner.browser().get("/api/me").status()).isEqualTo(200);

        // 1.4: the first change applies, the second with the same code does not, the next code works.
        Browser.Answer first = owner.browser().post("/api/admin/payment-methods/zelle/deactivate", body(map("reauth", reauth(owner))));
        assertThat(first.status()).as(first.body()).isEqualTo(200);
        assertError(owner.browser().post("/api/admin/payment-methods/zelle/activate", body(map("reauth", reauth(owner)))), 401, "mfa_code_invalid");
        assertThat(count("select count(*) from payment_method where id = 'zelle' and active")).isZero();
        assertThat(owner.browser().get("/api/me").status()).isEqualTo(200);
        nextCode();
        assertThat(owner.browser().post("/api/admin/payment-methods/zelle/activate", body(map("reauth", reauth(owner)))).status()).isEqualTo(200);
        assertThat(count("select count(*) from audit_event where event_type = 'reauth.refused' and details ->> 'reason' = 'code'")).isEqualTo(2);
    }

    @Test
    void a1_5_twoChangesWithTheSameCodeAtTheSameInstantApplyOnce() {
        setUp();
        for (int round = 0; round < 2; round++) {
            Map<String, Object> reauth = reauth(owner);
            Browser one = sameSession(owner.browser());
            Browser two = sameSession(owner.browser());
            List<Callable<Browser.Answer>> calls = new ArrayList<>();
            if (round == 0) {
                // A method change and a staff change.
                calls.add(() -> one.post("/api/admin/payment-methods/zelle/deactivate", body(map("reauth", reauth))));
                calls.add(() -> two.post("/api/admin/staff/" + adminId + "/disable", body(map("reauth", reauth))));
            } else {
                // Two method changes.
                calls.add(() -> one.post("/api/admin/payment-methods/wave_money", body(map("labels", map("en", "Wave A", "fr", "Wave A"), "reauth", reauth))));
                calls.add(() -> two.post("/api/admin/payment-methods/zelle", body(map("labels", map("en", "Zelle A", "fr", "Zelle A"), "reauth", reauth))));
            }
            List<Browser.Answer> answers = together(calls);
            assertThat(answers.stream().filter(answer -> answer.status() == 200).count()).as(answers.toString()).isEqualTo(1);
            Browser.Answer refused = answers.stream().filter(answer -> answer.status() != 200).findFirst().orElseThrow();
            assertError(refused, 401, "mfa_code_invalid");
            nextCode();
        }
        assertThat(count("select count(*) from audit_event where event_type in ('payment_method.deactivated', 'account.disabled')")).isEqualTo(1);
        assertThat(count("select count(*) from audit_event where event_type = 'payment_method.renamed'")).isEqualTo(1);
    }

    @Test
    void a1_6_aRefusalForAnotherReasonComesBeforeTheReCheck() {
        setUp();
        long failures = accountFailures();
        Map<String, Object> wrong = map("currentPassword", WRONG_PASSWORD, "code", code(owner.secret()));
        assertError(owner.browser().post("/api/admin/payment-methods/no_such/deactivate", body(map("reauth", wrong))), 404, "payment_method_not_found");
        applied(owner, "/api/admin/payment-methods/wave_money/details", details(waveDetails, "+227 90 00 00 03"));
        Map<String, Object> stale = map(details(waveDetails, "+227 90 00 00 04"));
        stale.put("reauth", map("currentPassword", WRONG_PASSWORD, "code", code(owner.secret())));
        assertError(owner.browser().post("/api/admin/payment-methods/wave_money/details", body(stale)), 409, "payment_details_stale");
        Browser.Answer tooLong = owner.browser().post("/api/admin/payment-methods/wave_money",
                body(map("labels", map("en", "W".repeat(41), "fr", "Wave"), "reauth", map("currentPassword", WRONG_PASSWORD, "code", code(owner.secret())))));
        assertFieldError(tooLong, "labels.en", "too_long");
        assertThat(accountFailures()).isEqualTo(failures);
        assertThat(audited("reauth.refused")).isZero();
    }

    @Test
    void a1_6b_aStateChangedBetweenThePasswordAndTheCodeIsAConflictThatUsesNoCode() {
        setUp();
        long failures = accountFailures();
        String code = code(owner.secret());
        Browser.Answer answer = whileLocked(
                // Another super administrator (here the operator) deactivates zelle while the request waits for its lock.
                () -> paymentMethods.deactivate("zelle", "test-operator"),
                () -> owner.browser().post("/api/admin/payment-methods/zelle/deactivate",
                        body(map("reauth", map("currentPassword", PASSWORD, "code", code)))));
        assertError(answer, 409, "payment_method_state_conflict");
        assertThat(accountFailures()).isEqualTo(failures);
        assertThat(audited("reauth.refused")).isZero();
        // The code was not used: it applies the corrected change.
        Browser.Answer activated = owner.browser().post("/api/admin/payment-methods/zelle/activate",
                body(map("reauth", map("currentPassword", PASSWORD, "code", code))));
        assertThat(activated.status()).as(activated.body()).isEqualTo(200);
    }

    @Test
    void a1_7_aConflictUsesNoCode() {
        setUp();
        String code = code(owner.secret());
        assertError(owner.browser().post("/api/admin/payment-methods/wave_money",
                body(map("labels", map("en", "Wave", "fr", "Wave"), "reauth", map("currentPassword", PASSWORD, "code", code)))), 409,
                "payment_method_state_conflict");
        Browser.Answer renamed = owner.browser().post("/api/admin/payment-methods/wave_money",
                body(map("labels", map("en", "Wave Mobile", "fr", "Wave Mobile"), "reauth", map("currentPassword", PASSWORD, "code", code))));
        assertThat(renamed.status()).as(renamed.body()).isEqualTo(200);
        assertThat(renamed.json().at("/labels/en").asText()).isEqualTo("Wave Mobile");
    }

    @Test
    void a1_8_twentyWrongPasswordsStopTheReCheckAndSignIn() {
        setUp();
        owner.browser().address = "10.251.0.1";
        for (int i = 0; i < 20; i++) {
            assertError(owner.browser().post("/api/admin/payment-methods/zelle/deactivate",
                    body(map("reauth", map("currentPassword", WRONG_PASSWORD, "code", code(owner.secret()))))), 401, "invalid_credentials");
        }
        // The 21st, even right, is refused before any secret is checked.
        Browser.Answer limited = owner.browser().post("/api/admin/payment-methods/zelle/deactivate", body(map("reauth", reauth(owner))));
        assertError(limited, 429, "rate_limited");
        assertThat(Integer.parseInt(limited.header("Retry-After"))).isBetween(1, 900);
        assertThat(count("select count(*) from payment_method where id = 'zelle' and active")).isEqualTo(1);
        // The counter is the one of sign-in.
        Browser elsewhere = browser();
        assertThat(elsewhere.login(owner.email(), PASSWORD).status()).isEqualTo(429);
        assertThat(count("select count(*) from audit_event where event_type = 'reauth.refused' and details ->> 'reason' = 'password'")).isEqualTo(20);
        assertThat(count("select count(*) from audit_event where event_type = 'reauth.refused' and details ->> 'reason' = 'throttled'")).isEqualTo(1);
    }

    @Test
    void a1_8_tenWrongCodesStopTheReCheckAndTheSecondFactor() {
        setUp();
        owner.browser().address = "10.251.0.2";
        String code = code(owner.secret());
        String wrongCode = code.equals("000000") ? "111111" : "000000";
        for (int i = 0; i < 10; i++) {
            assertError(owner.browser().post("/api/admin/payment-methods/zelle/deactivate",
                    body(map("reauth", map("currentPassword", PASSWORD, "code", wrongCode)))), 401, "mfa_code_invalid");
        }
        Browser.Answer limited = owner.browser().post("/api/admin/payment-methods/zelle/deactivate", body(map("reauth", reauth(owner))));
        assertError(limited, 429, "rate_limited");
        assertThat(Integer.parseInt(limited.header("Retry-After"))).isBetween(1, 900);
        assertThat(count("select count(*) from payment_method where id = 'zelle' and active")).isEqualTo(1);
        // The counter is the one of the second factor at sign-in and of new recovery codes.
        assertThat(owner.browser().post("/api/auth/mfa/recovery-codes", json("currentPassword", PASSWORD, "code", code(owner.secret()))).status())
                .isEqualTo(429);
        Browser elsewhere = pending(owner);
        assertThat(elsewhere.post("/api/auth/mfa/verify", json("method", "totp", "code", code(owner.secret()))).status()).isEqualTo(429);
        assertThat(count("select count(*) from audit_event where event_type = 'reauth.refused' and details ->> 'reason' = 'code'")).isEqualTo(10);
    }

    @Test
    void a1_8b_successesAreNotCounted() {
        setUp();
        owner.browser().address = "10.251.0.3";
        for (int i = 0; i < 25; i++) {
            String name = "Wave " + i;
            applied(owner, "/api/admin/payment-methods/wave_money", "labels", map("en", name, "fr", name));
        }
        assertThat(accountFailures()).isZero();
        Browser again = signedInAgain(owner);
        assertThat(again.get("/api/me").status()).isEqualTo(200);
    }

    @Test
    void a1_8c_thePerAddressCounterComesBeforeTheBody() {
        setUp();
        owner.browser().address = "10.251.0.4";
        for (int i = 0; i < 30; i++) {
            assertThat(owner.browser().post("/api/admin/payment-methods", "{}").status()).isEqualTo(400);
        }
        Browser.Answer limited = owner.browser().post("/api/admin/payment-methods", "{\"nonsense\":");
        assertError(limited, 429, "rate_limited");
    }

    @Test
    void a1_8d_aSessionSignedInWithARecoveryCodeReadsButCannotChange() {
        setUp();
        Browser recovered = pending(owner);
        assertThat(recovered.post("/api/auth/mfa/verify", json("method", "recovery_code", "code", owner.recoveryCodes().get(0))).status()).isEqualTo(200);
        recovered.csrf();
        for (String read : READS) {
            assertThat(recovered.get(path(read, "zelle", adminId)).status()).isEqualTo(200);
        }
        long failures = accountFailures();
        Staff lost = new Staff(owner.email(), recovered, owner.secret(), owner.recoveryCodes());
        for (Map.Entry<String, Map<String, Object>> change : validBodies().entrySet()) {
            Map<String, Object> values = new LinkedHashMap<>(change.getValue());
            values.put("reauth", map("currentPassword", PASSWORD, "code", lost.recoveryCodes().get(1)));
            assertFieldError(recovered.post(change.getKey(), body(values)), "reauth.code", "invalid_format");
        }
        assertThat(accountFailures()).isEqualTo(failures);
        assertThat(count("select count(*) from account_recovery_code where used_at is not null")).isEqualTo(1);
    }

    @Test
    void a1_10_noReadAsksForTheReCheck() {
        setUp();
        for (String read : READS) {
            Browser.Answer answer = owner.browser().get(path(read, "zelle", adminId));
            assertThat(answer.status()).as(read).isEqualTo(200);
        }
        assertThat(owner.browser().get("/api/admin/payment-methods/zelle").json().has("history")).isTrue();
        assertThat(owner.browser().get("/api/admin/payment-methods").json().at("/methods/0").has("history")).isFalse();
    }

    @Test
    void a6_2_everyRefusedReCheckIsAuditedWithItsOperationAndReason() {
        setUp();
        String code = code(owner.secret());
        String wrongCode = code.equals("000000") ? "111111" : "000000";
        owner.browser().post("/api/admin/staff/" + adminId + "/disable", body(map("reauth", map("currentPassword", WRONG_PASSWORD, "code", code))));
        owner.browser().post("/api/admin/payment-method-order",
                body(map("methodIds", List.of("wave_money", "zelle"), "reauth", map("currentPassword", PASSWORD, "code", wrongCode))));
        List<String> records = jdbc.sql("""
                        select (details ->> 'operation') || ' ' || (details ->> 'reason') || ' ' || outcome || ' ' || (actor_account_id is not null)
                          from audit_event where event_type = 'reauth.refused' order by id
                        """).query(String.class).list();
        assertThat(records).containsExactly("disableStaffAccount password refused true", "setPaymentMethodOrder code refused true");
        // Never emailed (D14).
        deliver();
        assertThat(mailsTo(owner.email())).isEmpty();
    }
}
