package org.apvgakasinay.superadmin;

import static org.assertj.core.api.Assertions.assertThat;

import org.apvgakasinay.identity.Browser;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * Scenario 2.6 of contract/tests/super-admin-acceptance.md (D16): on a server with email off,
 * the fourteen changes are refused with 403 {@code email_unavailable} at step 6, after the
 * permission and before the body; the reads work. Scenario 2.7, the operator commands, runs on a
 * real database (SuperAdminOperatorEmailOffIT).
 */
@TestPropertySource(properties = "apv.email.enabled=false")
// A context of its own, with its own connection pool: closed when the class is done, so the shared database is not
// left holding one more pool for the rest of the run.
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
class SuperAdminEmailOffIT extends SuperAdminIntegration {

    @Test
    void a2_6_withEmailOffEveryChangeIsRefusedAfterThePermissionAndBeforeTheBody() {
        zelle();
        Staff owner = owner();
        Staff admin = staff("sample.admin@example.org", "admin");
        String adminId = accountId(admin.email());
        assertThat(browser().get("/api/auth/options").json().get("emailAvailable").asBoolean()).isFalse();

        long audit = count("select count(*) from audit_event");
        long failures = accountFailures();
        int address = 0;
        for (String change : CHANGES) {
            String path = path(change, "zelle", adminId);
            owner.browser().address = "10.254.0." + ++address;
            // An invalid body, an empty one, and a complete one with the re-check: the same answer, the body never read.
            assertError(owner.browser().post(path, "{\"nonsense\":true}"), 403, "email_unavailable");
            assertError(owner.browser().post(path, "{"), 403, "email_unavailable");
            assertError(owner.browser().post(path, body(with(owner, "labels", map("en", "Zelle Two", "fr", "Zelle Two")))), 403, "email_unavailable");
            // Still the permission first: an administrator is refused as before.
            assertThat(admin.browser().post(path, "{\"nonsense\":true}").status()).isEqualTo(403);
            assertThat(admin.browser().post(path, "{\"nonsense\":true}").code()).isEqualTo("forbidden");
        }
        // Nothing changed, counted or audited, but the administrator's refusals of the permission.
        assertThat(count("select count(*) from audit_event where event_type <> 'staff.permission_refused'")).isEqualTo(audit);
        assertThat(accountFailures()).isEqualTo(failures);
        assertThat(count("select count(*) from donation_throttle where scope = 'staff.write.account'")).isZero();
        assertThat(count("select count(*) from payment_method where active")).isEqualTo(1);
        assertThat(count("select count(*) from payment_method")).isEqualTo(1);
        assertThat(count("select count(*) from account where enabled")).isEqualTo(2);
        assertThat(count("select count(*) from email_outbox")).isZero();

        // The reads work.
        for (String read : READS) {
            Browser.Answer answer = owner.browser().get(path(read, "zelle", adminId));
            assertThat(answer.status()).as(read + " " + answer.body()).isEqualTo(200);
        }
    }
}
