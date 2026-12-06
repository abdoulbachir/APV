package org.apvgakasinay.siteadmin;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.apvgakasinay.identity.Browser;
import org.junit.jupiter.api.Test;

/** Section 1 of contract/tests/site-admin-acceptance.md: permissions and the order of checks (SI 7, 8). */
class SiteAdminPermissionsIT extends SiteAdminIntegration {

    /** Every operation of SI 8 but POST /contact, as {method, path}: {c} a category, {e} an event, {m} a message. */
    private static final List<String[]> OPERATIONS = List.of(
            new String[] {"GET", "/api/admin/categories"},
            new String[] {"POST", "/api/admin/categories"},
            new String[] {"POST", "/api/admin/categories/{c}"},
            new String[] {"POST", "/api/admin/category-order"},
            new String[] {"POST", "/api/admin/categories/{c}/activate"},
            new String[] {"POST", "/api/admin/categories/{c}/deactivate"},
            new String[] {"POST", "/api/admin/audit/search"},
            new String[] {"GET", "/api/admin/audit/events/{e}"},
            new String[] {"GET", "/api/admin/contact-messages"},
            new String[] {"POST", "/api/admin/contact-messages/{m}/answered"},
            new String[] {"POST", "/api/admin/contact-messages/{m}/delete"});

    /** The changes of SI 2 and 5. */
    private static final List<String> CHANGES = List.of("/api/admin/categories", "/api/admin/categories/{c}", "/api/admin/category-order",
            "/api/admin/categories/{c}/activate", "/api/admin/categories/{c}/deactivate", "/api/admin/contact-messages/{m}/answered",
            "/api/admin/contact-messages/{m}/delete");

    private static String named(String template, String category, String event, String message) {
        return template.replace("{c}", category).replace("{e}", event).replace("{m}", message);
    }

    private static Browser.Answer call(Browser browser, String method, String path) {
        return method.equals("GET") ? browser.get(path) : browser.post(path, "{\"nonsense\":true}");
    }

    @Test
    void a1_1_onlyAFullySignedInSuperAdministratorPassesAndNothingNamedIsLookedAt() {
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
        for (String[] names : List.of(new String[] {"no-such", "999999", "cmsg_AAAAAAAAAAAAAAAAAAAAAA"},
                new String[] {"Bad_Id", "abc", "not-a-message"})) {
            round++;
            int n = 0;
            for (Browser browser : List.of(admin.browser(), disbursing, donor, visitor, pending)) {
                browser.address = "10.252." + round + "." + ++n;
            }
            for (String[] operation : OPERATIONS) {
                String path = named(operation[1], names[0], names[1], names[2]);
                String what = operation[0] + " " + path;
                for (Browser without : List.of(admin.browser(), disbursing, donor)) {
                    Browser.Answer answer = call(without, operation[0], path);
                    assertThat(answer.status()).as(what + " " + answer.body()).isEqualTo(403);
                    assertThat(answer.code()).as(what).isEqualTo("forbidden");
                }
                assertError(call(visitor, operation[0], path), 401, "unauthenticated");
                assertError(call(pending, operation[0], path), 401, "mfa_required");
            }
        }
        assertThat(audited("staff.permission_refused") - refusedBefore).isEqualTo(2 * 11 * 3);
        assertThat(audited("audit.searched")).isZero();
        assertThat(count("select count(*) from category")).isEqualTo(9);
    }

    @Test
    void a1_2_theOwnerHoldsTheThreePermissionsAndAnAdministratorNone() {
        Staff owner = owner();
        Staff admin = staff("sample.admin@example.org", "admin");
        String ownerPermissions = owner.browser().get("/api/me").json().get("permissions").toString();
        assertThat(ownerPermissions).contains("\"categories.manage\"", "\"audit.read\"", "\"contact_messages.read\"");
        String adminPermissions = admin.browser().get("/api/me").json().get("permissions").toString();
        assertThat(adminPermissions).doesNotContain("categories.manage").doesNotContain("audit.read").doesNotContain("contact_messages.read");
    }

    @Test
    void a1_3_everyChangeAndTheFormNeedTheirCsrfTokenAndTheirOwnOrigin() {
        Staff owner = owner();
        String message = storedAt(clock.now(), "gift");
        List<String> paths = new ArrayList<>();
        for (String change : CHANGES) {
            paths.add(named(change, "food", "1", message));
        }
        paths.add("/api/contact");
        for (String path : paths) {
            assertError(owner.browser().post(path, "{}", null), 403, "csrf_invalid");
            owner.browser().extraHeaders.put("Origin", "https://elsewhere.example");
            try {
                assertError(owner.browser().post(path, "{}"), 403, "forbidden");
            } finally {
                owner.browser().extraHeaders.remove("Origin");
            }
        }
        assertThat(count("select count(*) from category where active")).isEqualTo(7);
        assertThat(storedMessages()).isEqualTo(1);
    }

    @Test
    void a1_5_noReauthAndNoBodyWhereNoneIsDefined() {
        Staff owner = owner();
        String message = storedAt(clock.now(), "gift");
        assertFieldError(owner.browser().post("/api/admin/categories/food", body(map("labels", map("en", "Meals", "fr", "Repas"),
                "reauth", map("currentPassword", PASSWORD, "code", "000000")))), "reauth", "unknown_field");
        for (String path : List.of("/api/admin/categories/food/deactivate", "/api/admin/categories/transport/activate",
                "/api/admin/contact-messages/" + message + "/delete")) {
            Browser.Answer answer = owner.browser().post(path, "{}");
            assertThat(answer.status()).as(path + " " + answer.body()).isEqualTo(400);
            assertThat(answer.code()).isEqualTo("validation_error");
        }
        assertThat(count("select count(*) from category where active")).isEqualTo(7);
        assertThat(storedMessages()).isEqualTo(1);
        // Without a body and without the re-check, the change applies.
        assertThat(owner.browser().postEmpty("/api/admin/categories/food/deactivate").status()).isEqualTo(200);
        assertThat(owner.browser().postEmpty("/api/admin/contact-messages/" + message + "/delete").status()).isEqualTo(204);
    }

    @Test
    void a1_6_theSixtyFirstChangeInAMinuteIsRefusedByTheStaffWriteCounter() {
        Staff owner = owner();
        for (int i = 1; i <= 60; i++) {
            Browser.Answer answer = rename(owner, "food", "Food " + i, "Alimentation " + i);
            assertThat(answer.status()).as(i + " " + answer.body()).isEqualTo(200);
        }
        Browser.Answer refused = rename(owner, "food", "Food 61", "Alimentation 61");
        assertThat(refused.status()).as(refused.body()).isEqualTo(429);
        assertThat(jdbc.sql("select label_en from category where id = 'food'").query(String.class).single()).isEqualTo("Food 60");
    }
}
