package org.apvgakasinay.superadmin;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.apvgakasinay.identity.Browser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.TestPropertySource;

/**
 * Scenarios 1.9 and 4.13 of contract/tests/super-admin-acceptance.md for the logs, the audit and
 * the emails: the re-checks of section 1 and the links of section 4, with everything that could
 * print a request, a session or a statement turned up to TRACE, as LogInspectionIT does for
 * identity. Every password, code, session identifier, token and link the journey used is searched
 * for in all that was written to the console, in the audit log and in every email sent.
 */
@ExtendWith({org.apvgakasinay.support.RestoreLogLevels.class, OutputCaptureExtension.class})
@TestPropertySource(properties = {
        "logging.level.org.apvgakasinay=TRACE",
        "logging.level.org.springframework.security=TRACE",
        "logging.level.org.springframework.session=TRACE",
        "logging.level.org.springframework.web=TRACE",
        "logging.level.org.springframework.jdbc=TRACE",
        "logging.level.org.springframework.transaction=TRACE",
        "logging.level.org.apache.coyote=TRACE",
        "logging.level.org.apache.tomcat=TRACE",
        "logging.level.org.apache.catalina=TRACE",
        "logging.level.org.postgresql=TRACE",
        "logging.level.com.zaxxer.hikari=TRACE"})
class SuperAdminLogsIT extends SuperAdminIntegration {

    /**
     * The same properties as LogInspectionIT, so the two share one application context. The levels
     * are set here as well: a cached context does not set them again, and RestoreLogLevels has put
     * them back after the class that started it. They are put back after this class too.
     */
    @org.junit.jupiter.api.BeforeEach
    void everythingAtTrace() {
        ch.qos.logback.classic.LoggerContext loggers = (ch.qos.logback.classic.LoggerContext) org.slf4j.LoggerFactory.getILoggerFactory();
        for (String name : List.of("org.apvgakasinay", "org.springframework.security", "org.springframework.session", "org.springframework.web",
                "org.springframework.jdbc", "org.springframework.transaction", "org.apache.coyote", "org.apache.tomcat", "org.apache.catalina",
                "org.postgresql", "com.zaxxer.hikari")) {
            loggers.getLogger(name).setLevel(ch.qos.logback.classic.Level.TRACE);
        }
    }

    @Test
    void a1_9_a4_13_noSecretOfTheReCheckAndNoLinkIsLoggedAuditedOrEmailed(CapturedOutput output) {
        List<String[]> secrets = new ArrayList<>();
        List<String> codes = new ArrayList<>();
        Staff owner = owner();
        Staff admin = staff("sample.admin@example.org", "admin");
        String adminId = accountId(admin.email());
        secrets.add(new String[] {"password", PASSWORD});
        secrets.add(new String[] {"wrong password", WRONG_PASSWORD});
        for (Staff staff : List.of(owner, admin)) {
            secrets.add(new String[] {"session cookie value", staff.browser().sessionId});
            secrets.add(new String[] {"session identifier", staff.browser().storedSessionId()});
            secrets.add(new String[] {"CSRF token", staff.browser().token});
        }

        // Re-checks that pass and fail (1.1 to 1.8).
        codes.add(code(owner.secret()));
        applied(owner, "/api/admin/payment-methods", "id", "wave_money", "labels", map("en", "Wave", "fr", "Wave"), "currency", "XOF");
        codes.add(code(owner.secret()));
        applied(owner, "/api/admin/payment-methods/wave_money/details", details(null, "+227 90 00 00 01"));
        String code = code(owner.secret());
        codes.add(code);
        owner.browser().post("/api/admin/payment-methods/wave_money/activate", body(map("reauth", map("currentPassword", WRONG_PASSWORD, "code", code))));
        String wrongCode = code.equals("000000") ? "111111" : "000000";
        owner.browser().post("/api/admin/payment-methods/wave_money/activate", body(map("reauth", map("currentPassword", PASSWORD, "code", wrongCode))));
        owner.browser().post("/api/admin/payment-methods/wave_money/activate",
                body(map("reauth", map("currentPassword", PASSWORD, "code", owner.recoveryCodes().get(0)))));
        secrets.add(new String[] {"recovery code", owner.recoveryCodes().get(0)});
        applied(owner, "/api/admin/payment-methods/wave_money/activate");
        // The same code again.
        owner.browser().post("/api/admin/payment-methods/wave_money/deactivate", body(map("reauth", map("currentPassword", PASSWORD, "code", code))));

        // Links (4.2, 4.5, 4.6, 4.7).
        List<Browser.Answer> links = new ArrayList<>();
        codes.add(code(owner.secret()));
        links.add(applied(owner, "/api/admin/staff", "email", "helper@example.org", "displayName", "Sample Helper", "canDisburse", false, "locale", "en"));
        codes.add(code(owner.secret()));
        links.add(applied(owner, "/api/admin/staff/" + accountId("helper@example.org") + "/activation"));
        codes.add(code(owner.secret()));
        links.add(applied(owner, "/api/admin/staff/" + adminId + "/password-reset", "identityCheck", "called the number on file"));
        codes.add(code(owner.secret()));
        links.add(applied(owner, "/api/admin/staff/" + adminId + "/recovery", "identityCheck", "met in person"));
        for (Browser.Answer link : links) {
            String value = link.json().get("link").asText();
            secrets.add(new String[] {"link", value});
            secrets.add(new String[] {"credential", value.substring(value.indexOf('#') + 1)});
        }
        // One of them used: the set-password page takes it.
        String recovery = links.get(3).json().get("link").asText();
        Browser page = browser();
        page.csrf();
        assertThat(page.post("/api/auth/set-password", json("credential", recovery.substring(recovery.indexOf('#') + 1), "newPassword", OTHER_PASSWORD))
                .status()).isEqualTo(204);
        secrets.add(new String[] {"new password", OTHER_PASSWORD});
        deliver();

        String log = output.getAll();
        assertThat(log).as("the capture is working and the log is verbose").contains("/api/admin/staff").contains("TRACE").contains("DEBUG");
        String recorded = everythingRecorded();
        assertThat(recorded).as("the audit and the emails were read").contains("reauth.refused").contains("Administrator added");
        List<String> found = new ArrayList<>();
        for (String[] entry : secrets) {
            if (entry[1] != null && log.contains(entry[1])) {
                found.add("log: " + entry[0]);
            }
            if (entry[1] != null && recorded.contains(entry[1])) {
                found.add("audit or email: " + entry[0]);
            }
        }
        // A code counts as written only when it stands alone (six digits occur by chance in timestamps and identifiers).
        codes.add(wrongCode);
        for (String used : codes) {
            Pattern alone = Pattern.compile("(?<![0-9A-Za-z.:,_+-])" + used + "(?![0-9A-Za-z_+-])");
            if (alone.matcher(log).find()) {
                found.add("log: an authenticator code");
            }
            if (alone.matcher(recorded).find()) {
                found.add("audit or email: an authenticator code");
            }
        }
        assertThat(found).as("kinds of secret found").isEmpty();
        assertThat(recorded).doesNotContain("set-password#");
        // The refusals name the operation and which secret failed (1.9).
        assertThat(jdbc.sql("select (details ->> 'operation') || ' ' || (details ->> 'reason') from audit_event where event_type = 'reauth.refused' order by id")
                .query(String.class).list()).containsExactly("activatePaymentMethod password", "activatePaymentMethod code",
                "deactivatePaymentMethod code");
    }
}
