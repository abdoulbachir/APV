package org.apvgakasinay.caseadmin;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Locale;
import org.apvgakasinay.identity.Browser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** Section 8 of contract/tests/case-acceptance.md: permissions, the order of checks and privacy. */
@ExtendWith({org.apvgakasinay.support.RestoreLogLevels.class, OutputCaptureExtension.class})
class CasePermissionsIT extends CaseAdminIntegration {

    /** One request of each kind under /api/admin/cases, on a code that does not exist. */
    private static final List<String[]> OPERATIONS = List.of(
            new String[] {"GET", "/api/admin/cases"}, new String[] {"POST", "/api/admin/cases"},
            new String[] {"GET", "/api/admin/cases/HELP-99999"}, new String[] {"POST", "/api/admin/cases/HELP-99999"},
            new String[] {"POST", "/api/admin/cases/HELP-99999/submit"}, new String[] {"POST", "/api/admin/cases/HELP-99999/approve"},
            new String[] {"POST", "/api/admin/cases/HELP-99999/withdraw"}, new String[] {"GET", "/api/admin/cases/HELP-99999/private"},
            new String[] {"POST", "/api/admin/cases/HELP-99999/consent"}, new String[] {"GET", "/api/admin/cases/HELP-99999/updates"},
            new String[] {"POST", "/api/admin/cases/HELP-99999/updates"}, new String[] {"GET", "/api/admin/featured"},
            new String[] {"POST", "/api/admin/featured"}, new String[] {"GET", "/api/admin/fund"});

    private static Browser.Answer call(Browser browser, String[] operation) {
        // A JSON body, so the request passes step 3 and is decided at step 6.
        return operation[0].equals("GET") ? browser.get(operation[1]) : browser.post(operation[1], "{}");
    }

    @Test
    void ca8_1_noSession_aDonor_andAPendingStaffState_areRefusedBeforeTheCodeIsLookedAt() {
        Browser visitor = visitor();
        Browser donor = donor("donor.three@example.org");
        Browser pending = pending(admin());
        pending.csrf();
        for (String[] operation : OPERATIONS) {
            String what = operation[0] + " " + operation[1];
            assertThat(call(visitor, operation).status()).as(what).isEqualTo(401);
            assertThat(call(donor, operation).code()).as(what).isEqualTo("forbidden");
            Browser.Answer half = call(pending, operation);
            assertThat(half.status()).as(what).isEqualTo(401);
            assertThat(half.code()).as(what).isEqualTo("mfa_required");
        }
    }

    @Test
    void ca8_2_anUnknownCode_isNotFound() {
        assertThat(admin().browser().get("/api/admin/cases/HELP-99999").code()).isEqualTo("case_not_found");
        assertThat(admin().browser().postEmpty("/api/admin/cases/HELP-99999/submit").code()).isEqualTo("case_not_found");
        assertFieldError(admin().browser().get("/api/admin/cases/FUND"), "code", "invalid_format");
    }

    @Test
    void ca8_3_everyPostNeedsItsCsrfToken() {
        String code = draft(admin(), englishOnly());
        Browser.Answer refused = admin().browser().send("POST", "/api/admin/cases/" + code + "/submit", null, null, null);
        assertThat(refused.status()).isEqualTo(403);
        assertThat(refused.code()).isEqualTo("csrf_invalid");
    }

    @Test
    void ca8_6_thePermissionsOfAdministratorsAndOfTheOwner() {
        assertThat(admin().browser().get("/api/me").json().get("permissions").toString())
                .contains("cases.manage").contains("case_updates.post").doesNotContain("cases.review").doesNotContain("fund.manage");
        assertThat(theOwner().browser().get("/api/me").json().get("permissions").toString())
                .contains("cases.manage").contains("case_updates.post").contains("cases.review").contains("fund.manage");
    }

    @Test
    void ca8_5_aDisabledAdministrator_isRefused() {
        String code = draft(admin(), englishOnly());
        jdbc.sql("update account set enabled = false where email_normalized = :email").param("email", admin().email()).update();
        Browser.Answer refused = admin().browser().postEmpty("/api/admin/cases/" + code + "/submit");
        assertThat(refused.status()).isEqualTo(401);
        assertThat(count("select count(*) from aid_case where code = '" + code + "' and status = 'draft'")).isEqualTo(1);
    }

    @Test
    void ca8_7_nothingPrivateInAnyLog_atTrace(CapturedOutput output) {
        LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());
        for (String name : List.of("org.apvgakasinay", "org.springframework.web", "org.springframework.http", "org.springframework.security",
                "org.springframework.jdbc", "org.springframework.transaction", "org.apache.coyote", "org.apache.catalina", "org.postgresql")) {
            logging.setLogLevel(name, LogLevel.TRACE);
        }
        int from = output.getAll().length();
        String code = draft(admin(), complete());
        admin().browser().post("/api/admin/cases/" + code + "/private", body(map("fullName", "Zephyrine Fictional-Realname",
                "contact", "Fictional contact by the school gate", "notes", "Fictional private note about the family")));
        postEmpty(admin(), "/api/admin/cases/" + code + "/submit");
        theOwner().browser().post("/api/admin/cases/" + code + "/send-back", body(map("comment", "Fictional reviewer comment for the author.")));
        postEmpty(admin(), "/api/admin/cases/" + code + "/submit");
        consent(theOwner(), code, true, false, false, false);
        postEmpty(theOwner(), "/api/admin/cases/" + code + "/approve");
        outboxWorker.sendDue();
        String log = output.getAll().substring(from);
        assertThat(log).as("the capture is working").contains("DEBUG");
        for (String secret : List.of("Zephyrine", "Fictional-Realname", "school gate", "private note about", "reviewer comment for", "fictional family needs help",
                "famille fictive")) {
            assertThat(log.toLowerCase(Locale.ROOT)).as(secret).doesNotContain(secret.toLowerCase(Locale.ROOT));
        }
        for (String level : List.of("DEBUG", "TRACE")) {
            assertThat(org.apvgakasinay.support.Logs.records(log, level)).as(level).noneMatch(line -> line.contains("@example.org"));
        }
    }
}
