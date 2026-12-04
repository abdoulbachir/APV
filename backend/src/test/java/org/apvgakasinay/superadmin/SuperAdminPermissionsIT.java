package org.apvgakasinay.superadmin;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.apvgakasinay.identity.Browser;
import org.junit.jupiter.api.Test;

/** Section 2.1 to 2.5 of contract/tests/super-admin-acceptance.md: permissions and the order of checks (SA 6). */
class SuperAdminPermissionsIT extends SuperAdminIntegration {

    private static final String UNKNOWN_ACCOUNT = "acc_AAAAAAAAAAAAAAAAAAAAAA";

    /** Every operation of SA 6 as {method, path}, naming a method and an account that do not exist, or that are malformed. */
    private static List<String[]> operations(String method, String account) {
        List<String[]> operations = new ArrayList<>();
        for (String read : READS) {
            operations.add(new String[] {"GET", path(read, method, account)});
        }
        for (String change : CHANGES) {
            operations.add(new String[] {"POST", path(change, method, account)});
        }
        assertThat(operations).hasSize(17);
        return operations;
    }

    private static Browser.Answer call(Browser browser, String[] operation) {
        return operation[0].equals("GET") ? browser.get(operation[1]) : browser.post(operation[1], "{\"nonsense\":true}");
    }

    @Test
    void a2_1_onlyAFullySignedInSuperAdministratorPassesAndNothingNamedIsLookedAt() {
        zelle();
        Staff owner = owner();
        Staff admin = staff("sample.admin@example.org", "admin");
        Staff disburser = staff("sample.disburser@example.org", "admin");
        staffAdministration.setCanDisburse(disburser.email(), true, "test-operator");
        Browser disbursing = signedInAgain(disburser);
        Browser donor = donor("sample.donor@example.org");
        donor.csrf();
        Browser pending = pending(owner);
        pending.csrf();
        Browser visitor = visitor();
        long refusedBefore = audited("staff.permission_refused");
        int round = 0;
        for (List<String[]> operations : List.of(operations("no_such", UNKNOWN_ACCOUNT), operations("Bad-Id", "not-an-account"))) {
            // Each round from new addresses: the per-address counter of step 5 comes first and is not what is tested here.
            round++;
            int n = 0;
            for (Browser browser : List.of(admin.browser(), disbursing, donor, visitor, pending)) {
                browser.address = "10.253." + round + "." + ++n;
            }
            for (String[] operation : operations) {
                String what = operation[0] + " " + operation[1];
                for (Browser staffWithout : List.of(admin.browser(), disbursing, donor)) {
                    Browser.Answer answer = call(staffWithout, operation);
                    assertThat(answer.status()).as(what + " " + answer.body()).isEqualTo(403);
                    assertThat(answer.code()).as(what).isEqualTo("forbidden");
                }
                assertError(call(visitor, operation), 401, "unauthenticated");
                assertError(call(pending, operation), 401, "mfa_required");
            }
        }
        // Each refusal of a signed-in account without the permission is audited (I&S 6.2).
        assertThat(audited("staff.permission_refused") - refusedBefore).isEqualTo(2 * 17 * 3);
        assertThat(count("select count(*) from payment_method")).isEqualTo(1);
    }

    @Test
    void a2_2_theOwnerHoldsBothPermissionsAndAnAdministratorNeither() {
        Staff owner = owner();
        Staff admin = staff("sample.admin@example.org", "admin");
        String ownerPermissions = owner.browser().get("/api/me").json().get("permissions").toString();
        assertThat(ownerPermissions).contains("\"payment_methods.manage\"", "\"staff.manage\"");
        String adminPermissions = admin.browser().get("/api/me").json().get("permissions").toString();
        assertThat(adminPermissions).doesNotContain("payment_methods.manage").doesNotContain("staff.manage");
    }

    @Test
    void a2_3_everyChangeNeedsItsCsrfTokenAndItsOwnOrigin() {
        zelle();
        Staff owner = owner();
        String admin = accountId(staff("sample.admin@example.org", "admin").email());
        for (String change : CHANGES) {
            String path = path(change, "zelle", admin);
            assertError(owner.browser().post(path, body(with(owner)), null), 403, "csrf_invalid");
            owner.browser().extraHeaders.put("Origin", "https://elsewhere.example");
            try {
                assertError(owner.browser().post(path, body(with(owner))), 403, "forbidden");
            } finally {
                owner.browser().extraHeaders.remove("Origin");
            }
        }
        assertThat(count("select count(*) from payment_method where active")).isEqualTo(1);
        assertThat(audited("reauth.refused")).isZero();
    }

    @Test
    void a2_4_anOtherMethodIsAnswered405WithAllow() {
        zelle();
        Staff owner = owner();
        String admin = accountId(staff("sample.admin@example.org", "admin").email());
        for (String change : CHANGES) {
            String path = path(change, "zelle", admin);
            if (READS.contains(change)) {
                continue;
            }
            Browser.Answer answer = owner.browser().get(path);
            assertError(answer, 405, "method_not_allowed");
            assertThat(answer.header("Allow")).as(path).contains("POST");
        }
        Browser.Answer delete = owner.browser().send("DELETE", "/api/admin/payment-methods/zelle", "{}", "application/json", owner.browser().token);
        assertError(delete, 405, "method_not_allowed");
        assertThat(delete.header("Allow")).contains("GET").contains("POST");
        assertThat(count("select count(*) from payment_method where active")).isEqualTo(1);
    }

    /**
     * 2.5 is checked on every answer of every test of these classes, errors included: Cache-Control
     * no-store, no ETag, and the contract's schema (DonationIntegration.everyDonationAnswerMatchesTheContract).
     * Here, once more, on a read, a change, a refusal and a 404.
     */
    @Test
    void a2_5_everyAnswerIsNeverStored() {
        zelle();
        Staff owner = owner();
        List<Browser.Answer> answers = List.of(owner.browser().get("/api/admin/payment-methods"), owner.browser().get("/api/admin/staff"),
                change(owner, "/api/admin/payment-methods/zelle/deactivate"), owner.browser().get("/api/admin/payment-methods/no_such"),
                owner.browser().post("/api/admin/staff", "{}"));
        for (Browser.Answer answer : answers) {
            assertThat(answer.header("Cache-Control")).as(answer.path()).isEqualTo("no-store");
        }
    }
}
