package org.apvgakasinay.superadmin;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.apvgakasinay.identity.OperatorMode;
import org.apvgakasinay.support.EmailAddressList;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Test 1.4b of contract/tests/security-acceptance.md (contract 0.13.1) for the operator commands
 * that create an account, {@code create-super-admin} and {@code create-admin}: every address of
 * {@code contract/tests/email-addresses.json}, as the operator types it. An accepted address is
 * taken; a refused one is refused with a message and changes nothing.
 *
 * <p>The commands trim the space separators at either end of what is typed (DL 3.3, contract
 * 0.12.1) before the rule is applied, so the refused entry whose only fault is a space at an end
 * is taken there without it, as the accepted address it then is; a tab at an end stays and is
 * refused. Each command and each half of the list runs on a database of its own, so that every
 * accepted address is new where it is typed. The commands as the operator starts them, under
 * production rules; email is off, as it is by default.
 */
@org.junit.jupiter.api.extension.ExtendWith(org.apvgakasinay.support.RestoreLogLevels.class)
class EmailAddressOperatorIT {

    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer(System.getProperty("apv.postgres.image", "postgres:18.7"));

    static {
        POSTGRES.start();
    }

    @Test
    void a1_4b_theCommandsThatCreateAnAccountTakeEveryAcceptedAddress() throws Exception {
        for (String command : List.of("create-super-admin", "create-admin")) {
            String database = database(command.replace('-', '_') + "_accepted");
            List<EmailAddressList.Entry> accepted = EmailAddressList.accepted();
            for (EmailAddressList.Entry entry : accepted) {
                String printed = run(database, command, entry.address() + "\nSample Staff\n");
                // The output holds the one-time activation credential: never shown in a failure message.
                assertThat(printed.startsWith("0\n")).as(command + " takes " + entry.named()).isTrue();
                assertThat(one(database, "select count(*)::text from account where email = '" + entry.address().replace("'", "''") + "'"))
                        .as(command + " stores " + entry.named() + " as typed").isEqualTo("1");
            }
            assertThat(one(database, "select count(*)::text from account")).isEqualTo(String.valueOf(accepted.size()));
        }
    }

    @Test
    void a1_4b_theCommandsThatCreateAnAccountRefuseEveryRefusedAddressWithAMessage() throws Exception {
        List<String> accepted = EmailAddressList.accepted().stream().map(EmailAddressList.Entry::address).toList();
        for (String command : List.of("create-super-admin", "create-admin")) {
            String database = database(command.replace('-', '_') + "_refused");
            int taken = 0;
            for (EmailAddressList.Entry entry : EmailAddressList.refused()) {
                String trimmed = entry.address().replaceAll("^\\p{Zs}+|\\p{Zs}+$", "");
                String accounts = one(database, "select count(*)::text from account");
                String events = one(database, "select count(*)::text from audit_event");
                String printed = run(database, command, entry.address() + "\nSample Staff\n");
                if (!trimmed.equals(entry.address()) && accepted.contains(trimmed)) {
                    // Trimmed as typed (DL 3.3): the accepted address it then is, stored without the space.
                    assertThat(printed.startsWith("0\n")).as(command + " takes " + entry.named() + " trimmed").isTrue();
                    assertThat(one(database, "select count(*)::text from account where email = '" + trimmed + "'")).isEqualTo("1");
                    taken++;
                    continue;
                }
                assertThat(printed).as(command + " refuses " + entry.named()).startsWith("1\n").doesNotContain("Exception")
                        .contains("not an email address this site accepts");
                assertThat(one(database, "select count(*)::text from account")).as(entry.named()).isEqualTo(accounts);
                assertThat(one(database, "select count(*)::text from audit_event")).as(entry.named()).isEqualTo(events);
            }
            assertThat(taken).as("the one refused entry a command trims into an accepted address").isEqualTo(1);
            assertThat(one(database, "select count(*)::text from account")).isEqualTo("1");
        }
    }

    /** A new database in the container, migrated by a first command that changes nothing ({@code list-staff}). */
    private static String database(String name) throws Exception {
        try (Connection connection = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement statement = connection.createStatement()) {
            statement.execute("create database " + name);
        }
        String database = POSTGRES.getJdbcUrl().replaceFirst("/[^/?]+(\\?|$)", "/" + name + "$1");
        assertThat(run(database, "list-staff", "")).startsWith("0\n");
        return database;
    }

    private static String run(String database, String command, String typed) throws Exception {
        List<String> names = new ArrayList<>();
        InputStream originalIn = System.in;
        PrintStream originalOut = System.out;
        ByteArrayOutputStream printed = new ByteArrayOutputStream();
        try {
            set(names, "spring.datasource.url", database);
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

    private static String one(String database, String sql) throws Exception {
        try (Connection connection = DriverManager.getConnection(database, POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery(sql)) {
            return rows.next() ? rows.getString(1) : null;
        }
    }
}
