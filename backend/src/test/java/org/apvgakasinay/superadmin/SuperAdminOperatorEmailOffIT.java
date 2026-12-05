package org.apvgakasinay.superadmin;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.apvgakasinay.identity.OperatorMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Scenario 2.7 of contract/tests/super-admin-acceptance.md (D16): on a server with email off,
 * the operator commands of SA 5.1 still work, and each change says that nothing was emailed.
 * The commands as the operator starts them, under production rules, on a database never marked
 * disposable; email is off, as it is by default.
 */
@org.junit.jupiter.api.extension.ExtendWith(org.apvgakasinay.support.RestoreLogLevels.class)
class SuperAdminOperatorEmailOffIT {

    private static final String NOTHING_EMAILED = "Nothing was emailed: this server does not send email.";

    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer(System.getProperty("apv.postgres.image", "postgres:18.7"));

    static {
        POSTGRES.start();
    }

    private static String run(String command, String typed) throws Exception {
        List<String> names = new ArrayList<>();
        InputStream originalIn = System.in;
        PrintStream originalOut = System.out;
        ByteArrayOutputStream printed = new ByteArrayOutputStream();
        try {
            set(names, "spring.datasource.url", POSTGRES.getJdbcUrl());
            set(names, "spring.datasource.username", POSTGRES.getUsername());
            set(names, "spring.datasource.password", POSTGRES.getPassword());
            set(names, "apv.identity.mfa-encryption-key", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
            set(names, "apv.identity.hash-key", "AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE=");
            set(names, "apv.identity.password-blocklist-path", org.apvgakasinay.support.TestBlocklist.production().toString());
            set(names, "logging.level.root", "WARN");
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

    private static void set(List<String> names, String name, String value) {
        System.setProperty(name, value);
        names.add(name);
    }

    private static String one(String sql) throws Exception {
        try (Connection connection = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery(sql)) {
            return rows.next() ? rows.getString(1) : null;
        }
    }

    @Test
    void a2_7_withEmailOffTheOperatorCommandsWorkAndSayNothingWasEmailed(@TempDir Path folder) throws Exception {
        Path definition = folder.resolve("wave.json");
        Files.writeString(definition, """
                {"instructions": {"en": "Send your gift with Wave, then report it here.", "fr": "Envoyez votre don avec Wave, puis déclarez-le ici."},
                 "recipient": [{"labels": {"en": "Send to", "fr": "Envoyer à"}, "value": "+227 90 00 00 01", "format": "text"}]}
                """);
        String[][] changes = {
                {"create-super-admin", "sample.owner@example.org\nSample Owner\n"},
                {"create-admin", "sample.admin@example.org\nSample Admin\n"},
                {"set-can-disburse", "sample.admin@example.org\nyes\n"},
                {"issue-password-reset", "sample.admin@example.org\ncalled the number on file\n"},
                {"recover-staff-access", "sample.admin@example.org\nmet in person\n"},
                {"disable-account", "sample.admin@example.org\n"},
                {"enable-account", "sample.admin@example.org\n"},
                {"payment-method-create", "wave_money\nWave\nWave\n1\nXOF\n"},
                {"payment-method-currency", "wave_money\nUSD\n"},
                {"payment-method-publish-details", "wave_money\n" + definition + "\nwave_money\n"},
                {"payment-method-activate", "wave_money\nSample Checker\n2026-11-20\nRead the provider's terms for organizations.\n"},
                {"payment-method-deactivate", "wave_money\n"}};
        for (String[] change : changes) {
            String printed = run(change[0], change[1]);
            assertThat(printed).as(change[0]).startsWith("0\n").contains(NOTHING_EMAILED);
        }
        // The commands that only read say nothing of email.
        assertThat(run("list-staff", "")).startsWith("0\n").contains("sample.admin@example.org").doesNotContain(NOTHING_EMAILED);
        assertThat(run("payment-method-list", "")).startsWith("0\n").contains("wave_money").doesNotContain(NOTHING_EMAILED);
        // A refused command says why, not that nothing was emailed.
        assertThat(run("payment-method-deactivate", "wave_money\n")).startsWith("1\n").doesNotContain(NOTHING_EMAILED);
        assertThat(one("select count(*)::text from email_outbox")).isEqualTo("0");
        // Each change was made and audited with the operator as actor.
        assertThat(Integer.parseInt(one("select count(*)::text from audit_event where actor_operator is not null and outcome = 'success'")))
                .isGreaterThanOrEqualTo(changes.length);
        assertThat(one("select active::text || '|' || currency from payment_method where id = 'wave_money'")).isEqualTo("false|USD");
        assertThat(one("select enabled::text || '|' || can_disburse::text from account where email = 'sample.admin@example.org'")).isEqualTo("true|true");
    }
}
