package org.apvgakasinay.superadmin;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apvgakasinay.identity.Browser;
import org.apvgakasinay.identity.OperatorMode;
import org.apvgakasinay.identity.internal.Totp;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Super administration as it runs for real: no development profile, a database never marked
 * disposable, email on (queued only: the worker never runs here, and every key and token is a
 * test value), and the operator commands started as the operator starts them. Scenario 3.13
 * outside dev and test (the attestation is required), 3.16 and 4.14 (the commands see the
 * browser's changes), and 5.4, 5.4b and 5.5b on the real operator path: each operator change
 * queued to every usable super administrator in the security class.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@org.junit.jupiter.api.extension.ExtendWith(org.apvgakasinay.support.RestoreLogLevels.class)
class SuperAdminProductionIT {

    private static final String PASSWORD = "a long harmless passphrase 2026";
    private static final ObjectMapper JSON = new ObjectMapper();

    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer(System.getProperty("apv.postgres.image", "postgres:18.7"));

    static {
        POSTGRES.start();
    }

    /** Email on, with test values only: nothing is ever sent from this class. */
    private static Map<String, String> settings() {
        Map<String, String> settings = new LinkedHashMap<>();
        settings.put("spring.datasource.url", POSTGRES.getJdbcUrl());
        settings.put("spring.datasource.username", POSTGRES.getUsername());
        settings.put("spring.datasource.password", POSTGRES.getPassword());
        settings.put("apv.identity.mfa-encryption-key", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
        settings.put("apv.identity.hash-key", "AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE=");
        settings.put("apv.identity.password-blocklist-path", org.apvgakasinay.support.TestBlocklist.production().toString());
        settings.put("apv.email.enabled", "true");
        settings.put("apv.email.smtp.host", "127.0.0.1");
        settings.put("apv.email.smtp.port", "9");
        settings.put("apv.email.smtp.username", "test");
        settings.put("apv.email.smtp.token", "test-value-not-a-secret");
        settings.put("apv.email.from-address", "info@apv.life");
        settings.put("apv.email.reply-to", "info@apv.life");
        settings.put("apv.email.public-origin", "https://www.apv.life");
        settings.put("apv.email.outbox-key", "AgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgI=");
        settings.put("apv.email.worker-initial-delay", "PT24H");
        settings.put("apv.email.worker-interval", "PT24H");
        settings.put("apv.email.gift-initial-delay", "PT24H");
        settings.put("apv.email.gift-interval", "PT24H");
        return settings;
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        settings().forEach((name, value) -> registry.add(name, () -> value));
    }

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    org.apvgakasinay.donations.internal.PaymentMethodAdministration paymentMethods;

    /** A staff member enrolled over HTTP, with the last time step their authenticator code was accepted. */
    private static final class Enrolled {
        final Browser browser;
        final byte[] secret;
        long lastStep;

        Enrolled(Browser browser, byte[] secret, long lastStep) {
            this.browser = browser;
            this.secret = secret;
            this.lastStep = lastStep;
        }

        /** The code of the next time step not used yet, waiting for it to come within the window if need be. */
        String freshCode() throws InterruptedException {
            long next = lastStep + 1;
            while (next > Totp.step(Instant.now()) + 1) {
                Thread.sleep(250);
            }
            lastStep = next;
            return Totp.code(secret, next);
        }
    }

    private static Enrolled owner;
    private static Enrolled second;

    private Browser browser() {
        Browser browser = new Browser(port);
        browser.cookieName = "__Host-apv_session";
        return browser;
    }

    private long count(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }

    private static String body(Map<String, Object> values) throws Exception {
        return JSON.writeValueAsString(values);
    }

    private static Map<String, Object> map(Object... pairs) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            values.put((String) pairs[i], pairs[i + 1]);
        }
        return values;
    }

    /** An operator command, exactly as the application's entry point runs it. */
    private static String run(String command, String typed) throws Exception {
        List<String> names = new ArrayList<>();
        InputStream originalIn = System.in;
        PrintStream originalOut = System.out;
        ByteArrayOutputStream printed = new ByteArrayOutputStream();
        try {
            for (Map.Entry<String, String> setting : settings().entrySet()) {
                System.setProperty(setting.getKey(), setting.getValue());
                names.add(setting.getKey());
            }
            System.setProperty("logging.level.root", "WARN");
            names.add("logging.level.root");
            System.setIn(new ByteArrayInputStream(typed.getBytes(StandardCharsets.UTF_8)));
            System.setOut(new PrintStream(printed, true, StandardCharsets.UTF_8));
            int exit = OperatorMode.run(command, org.apvgakasinay.donations.DonationOperatorConfiguration.class,
                    org.apvgakasinay.team.TeamOperatorConfiguration.class);
            return exit + "\n" + printed.toString(StandardCharsets.UTF_8);
        } finally {
            System.setIn(originalIn);
            System.setOut(originalOut);
            names.forEach(System::clearProperty);
        }
    }

    private static String credentialIn(String printed) {
        Matcher matcher = Pattern.compile("(?m)^\\s{4}([A-Za-z0-9_-]{43})\\s*$").matcher(printed);
        assertThat(matcher.find()).as(printed).isTrue();
        return matcher.group(1);
    }

    /** From a one-time credential to a fully signed-in staff member with an authenticator. */
    private Enrolled activate(String credential, String email) {
        Browser browser = browser();
        browser.csrf();
        assertThat(browser.post("/api/auth/set-password", "{\"credential\":\"" + credential + "\",\"newPassword\":\"" + PASSWORD + "\"}").status())
                .isEqualTo(204);
        Browser.Answer login = browser.login(email, PASSWORD);
        assertThat(login.json().get("status").asText()).as(login.body()).isEqualTo("mfa_enrollment_required");
        String text = browser.postEmpty("/api/auth/mfa/enroll").json().get("secret").asText();
        byte[] secret = SuperAdminIntegration.base32(text);
        long step = Totp.step(Instant.now());
        Browser.Answer confirmed = browser.post("/api/auth/mfa/confirm", "{\"code\":\"" + Totp.code(secret, step) + "\"}");
        assertThat(confirmed.status()).as(confirmed.body()).isEqualTo(200);
        browser.csrf();
        return new Enrolled(browser, secret, step);
    }

    private Map<String, Object> reauth(Enrolled staff) throws InterruptedException {
        return map("currentPassword", PASSWORD, "code", staff.freshCode());
    }

    private long queued(String kind) {
        return count("select count(*) from email_outbox where kind = '" + kind + "' and category = 'notice'");
    }

    @Test
    @Order(1)
    void a5_4b_a5_5b_theFirstSuperAdministratorIsAnnouncedToNobody() throws Exception {
        String printed = run("create-super-admin", "sample.owner@example.org\nSample Owner\n");
        assertThat(printed).startsWith("0\n").doesNotContain("Nothing was emailed");
        owner = activate(credentialIn(printed), "sample.owner@example.org");
        assertThat(owner.browser.get("/api/me").json().get("permissions").toString()).contains("payment_methods.manage").contains("staff.manage");
        assertThat(count("select count(*) from email_outbox")).isZero();
    }

    @Test
    @Order(2)
    void a3_13_outsideDevAndTestEveryActivationCarriesTheAttestation(@TempDir Path folder) throws Exception {
        assertThat(run("payment-method-create", "wave_money\nWave\nWave\n1\nXOF\n")).startsWith("0\n");
        Path definition = folder.resolve("wave.json");
        Files.writeString(definition, """
                {"instructions": {"en": "Send your gift with Wave, then report it here.", "fr": "Envoyez votre don avec Wave, puis déclarez-le ici."},
                 "recipient": [{"labels": {"en": "Send to", "fr": "Envoyer à"}, "value": "+227 90 00 00 01", "format": "text"}]}
                """);
        assertThat(run("payment-method-publish-details", "wave_money\n" + definition + "\nwave_money\n")).startsWith("0\n");
        assertThat(queued("sa_method_created")).isEqualTo(1);
        assertThat(queued("sa_details_published")).isEqualTo(1);

        // Without an attestation: 400 at step 7, before the re-check (no code used, nothing counted).
        Browser.Answer missing = owner.browser.post("/api/admin/payment-methods/wave_money/activate", body(map("reauth",
                map("currentPassword", PASSWORD, "code", "000000"))));
        assertThat(missing.status()).as(missing.body()).isEqualTo(400);
        assertThat(missing.json().at("/error/fields/0/name").asText()).isEqualTo("attestation");
        assertThat(missing.fieldCode()).isEqualTo("required");
        // Dated tomorrow in the organization's time zone.
        String tomorrow = paymentMethods.today().plusDays(1).toString();
        Browser.Answer early = owner.browser.post("/api/admin/payment-methods/wave_money/activate", body(map("attestation",
                map("checkedBy", "Sample Checker", "checkedOn", tomorrow, "notes", "Read the terms."), "reauth",
                map("currentPassword", PASSWORD, "code", "000000"))));
        assertThat(early.status()).as(early.body()).isEqualTo(400);
        assertThat(early.json().at("/error/fields/0/name").asText()).isEqualTo("attestation.checkedOn");
        // The operator command refuses tomorrow too.
        assertThat(run("payment-method-activate", "wave_money\nSample Checker\n" + tomorrow + "\nRead the terms.\n")).startsWith("1\n")
                .contains("Refused");
        assertThat(count("select count(*) from audit_event where event_type = 'reauth.refused'")).isZero();
        assertThat(count("select count(*) from payment_method where active")).isZero();

        // With a valid one.
        String today = paymentMethods.today().toString();
        Browser.Answer activated = owner.browser.post("/api/admin/payment-methods/wave_money/activate", body(map("attestation",
                map("checkedBy", "Sample Checker", "checkedOn", today, "notes", "Read the provider's terms for organizations."),
                "reauth", reauth(owner))));
        assertThat(activated.status()).as(activated.body()).isEqualTo(200);
        assertThat(activated.json().at("/attestation/checkedBy").asText()).isEqualTo("Sample Checker");
        assertThat(jdbc.sql("select eligibility_checked_by || '|' || eligibility_checked_on from payment_method where id = 'wave_money'")
                .query(String.class).single()).isEqualTo("Sample Checker|" + today);
        assertThat(queued("sa_method_activated")).isEqualTo(1);
    }

    @Test
    @Order(3)
    void a3_16_a4_14_a5_4_a5_5b_theOperatorsChangesAreQueuedToEverySuperAdministratorAndSeeTheBrowsers() throws Exception {
        // A second super administrator, by the operator: announced to the first, then their enrollment too (D12).
        String printed = run("create-super-admin", "second.owner@example.org\nSecond Owner\n");
        assertThat(printed).startsWith("0\n");
        assertThat(queued("sa_staff_added")).isEqualTo(1);
        second = activate(credentialIn(printed), "second.owner@example.org");
        assertThat(queued("sa_staff_activated")).isEqualTo(1);

        // The second owner adds an administrator in the browser: emailed to both.
        Browser.Answer added = second.browser.post("/api/admin/staff", body(map("email", "helper@example.org", "displayName", "Sample Helper",
                "canDisburse", false, "locale", "en", "reauth", reauth(second))));
        assertThat(added.status()).as(added.body()).isEqualTo(201);
        assertThat(added.json().get("link").asText()).startsWith("https://www.apv.life/auth/set-password#");
        assertThat(queued("sa_staff_added")).isEqualTo(3);

        // Every staff and payment-method command, emailed to both usable super administrators; never "nothing was emailed".
        List<String> outputs = new ArrayList<>();
        outputs.add(run("create-admin", "op.admin@example.org\nOperator Admin\n"));
        outputs.add(run("set-can-disburse", "op.admin@example.org\nyes\n"));
        outputs.add(run("issue-password-reset", "helper@example.org\ncalled the number on file\n"));
        outputs.add(run("recover-staff-access", "op.admin@example.org\nmet in person\n"));
        outputs.add(run("disable-account", "op.admin@example.org\n"));
        outputs.add(run("enable-account", "op.admin@example.org\n"));
        outputs.add(run("payment-method-deactivate", "wave_money\n"));
        outputs.add(run("payment-method-currency", "wave_money\nEUR\n"));
        for (String output : outputs) {
            assertThat(output).startsWith("0\n").doesNotContain("Nothing was emailed");
        }
        assertThat(queued("sa_staff_added")).isEqualTo(5);
        Map<String, Long> expected = Map.of("sa_can_disburse", 2L, "sa_reset_link", 2L, "sa_recovery_link", 2L, "sa_account_disabled", 2L,
                "sa_account_enabled", 2L, "sa_method_deactivated", 2L, "sa_method_currency", 2L);
        expected.forEach((kind, n) -> assertThat(queued(kind)).as(kind).isEqualTo(n));
        // The person's own notices: the disabling has none.
        assertThat(queued("can_disburse_notice") + queued("staff_reset_notice") + queued("staff_recovery_notice") + queued("account_enabled_notice"))
                .isEqualTo(4);
        assertThat(count("select count(*) from email_outbox where category <> 'notice'")).isZero();

        // 3.16 and 4.14: the commands that only read send nothing and see the browser's changes.
        long before = count("select count(*) from email_outbox");
        assertThat(run("list-staff", "")).startsWith("0\n").contains("helper@example.org").doesNotContain("Nothing was emailed");
        assertThat(run("payment-method-list", "")).startsWith("0\n").contains("eligibility checked by Sample Checker")
                .doesNotContain("Nothing was emailed");
        assertThat(count("select count(*) from email_outbox")).isEqualTo(before);
        // The screens see the operator's changes.
        assertThat(owner.browser.get("/api/admin/payment-methods/wave_money").json().get("currency").asText()).isEqualTo("EUR");
        assertThat(owner.browser.get("/api/admin/staff").body()).contains("op.admin@example.org");
        // The operator's audit records name the operator, the browser's the account.
        assertThat(count("select count(*) from audit_event where event_type = 'account.created' and actor_account_id is not null")).isEqualTo(1);
        assertThat(count("select count(*) from audit_event where event_type = 'account.created' and actor_operator is not null")).isEqualTo(3);
    }

    /**
     * Re-check R1 and R3 (contract 0.12.1, SA 1, D6): the attestation that payment-method-activate
     * asks for gets the checks of attestation.checkedBy and attestation.notes over HTTP, and a yes/no
     * question takes "yes" or "no" only. Each refusal is a message, never a stack trace: nothing
     * changes, nothing is audited and nobody is emailed, where two usable super administrators would be.
     */
    @Test
    @Order(4)
    void r1_r3_theAttestationAndTheYesNoAnswerAreCheckedBeforeAnythingChanges() throws Exception {
        String today = paymentMethods.today().toString();
        String methodRow = "select row_to_json(p)::text from payment_method p where id = 'wave_money'";
        String helperRow = "select row_to_json(a)::text from account a where email = 'helper@example.org'";
        String method = jdbc.sql(methodRow).query(String.class).single();
        String helper = jdbc.sql(helperRow).query(String.class).single();
        assertThat(method).contains("\"active\":false");
        assertThat(helper).contains("\"can_disburse\":false");
        long audit = count("select count(*) from audit_event");
        long outbox = count("select count(*) from email_outbox");

        // R1: a tab inside, a tab at an end, U+2028 and a NUL in each answer; and, as over HTTP, a card number and a text not in NFC.
        List<String[]> answers = List.of(
                new String[] {"Rev\tChecker", "Read the terms.", "Who checked"},
                new String[] {"Rev Checker\t", "Read the terms.", "Who checked"},
                new String[] {"Rev\u2028Checker", "Read the terms.", "Who checked"},
                new String[] {"Rev\0Checker", "Read the terms.", "Who checked"},
                new String[] {"4111 1111 1111 1111", "Read the terms.", "Who checked"},
                new String[] {"Rev Checker", "Read\tthe terms.", "What was checked"},
                new String[] {"Rev Checker", "Read the terms.\t", "What was checked"},
                new String[] {"Rev Checker", "Read the\u2028terms.", "What was checked"},
                new String[] {"Rev Checker", "Read the\0terms.", "What was checked"},
                new String[] {"Rev Checker", "Read the terms of the cafe\u0301.", "What was checked"});
        for (String[] answer : answers) {
            String printed = run("payment-method-activate", "wave_money\n" + answer[0] + "\n" + today + "\n" + answer[1] + "\n");
            assertThat(printed).as("%s / %s", shown(answer[0]), shown(answer[1])).startsWith("1\n")
                    .contains("Refused: the answer to \"" + answer[2] + "\"").doesNotContain("Exception").doesNotContain("\tat ");
        }
        // R3: "yes" followed by a tab, or any answer but yes or no, is refused; never read as "no".
        for (String answer : List.of("yes\t", "\tyes", "y", "yes please", "nope")) {
            String printed = run("set-can-disburse", "helper@example.org\n" + answer + "\n");
            assertThat(printed).as(shown(answer)).startsWith("1\n").contains("answer yes or no; nothing was changed")
                    .doesNotContain("sessions have ended");
        }
        // Nothing changed, nothing audited, nobody emailed.
        assertThat(jdbc.sql(methodRow).query(String.class).single()).isEqualTo(method);
        assertThat(jdbc.sql(helperRow).query(String.class).single()).isEqualTo(helper);
        assertThat(count("select count(*) from audit_event")).isEqualTo(audit);
        assertThat(count("select count(*) from email_outbox")).isEqualTo(outbox);

        // Typed with spaces at either end: trimmed, then accepted, and emailed to both super administrators.
        assertThat(run("payment-method-activate", "wave_money\n  Rev Checker \n" + today + "\n Read the provider's terms again. \n"))
                .startsWith("0\n");
        assertThat(jdbc.sql("select eligibility_checked_by || '|' || eligibility_notes from payment_method where id = 'wave_money' and active")
                .query(String.class).single()).isEqualTo("Rev Checker|Read the provider's terms again.");
        assertThat(queued("sa_method_activated")).isEqualTo(3);
        // " YES " and " No " still work.
        assertThat(run("set-can-disburse", "helper@example.org\n YES \n")).startsWith("0\n").contains("sessions have ended");
        assertThat(count("select count(*) from account where email = 'helper@example.org' and can_disburse")).isEqualTo(1);
        assertThat(run("set-can-disburse", "helper@example.org\n No \n")).startsWith("0\n");
        assertThat(count("select count(*) from account where email = 'helper@example.org' and can_disburse")).isZero();
        assertThat(queued("sa_can_disburse")).isEqualTo(6);
    }

    /** How a typed answer is named in a failure message: its control characters written as escapes. */
    private static String shown(String value) {
        StringBuilder out = new StringBuilder();
        value.codePoints().forEach(point -> out.append(Character.isISOControl(point) || point == 0x2028
                ? String.format("\\u%04x", point) : new String(Character.toChars(point))));
        return out.toString();
    }
}
