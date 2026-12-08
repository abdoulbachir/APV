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
 * <p>The commands trim the space separators at either end of what is typed (I&S 2.1, DL 3.3)
 * before the rule is applied: a refused entry whose {@code trimmedBy} names the operator is taken
 * there without them; a tab at an end stays and is refused; the line break last cannot be typed
 * into a command, which reads one line per answer, and is skipped. The length's edges in code
 * points ({@link EmailAddressList#lengthEdges}) are refused too, and an empty answer is refused
 * before the next question, as the commands are (1.4d is HTTP only). Each command and each half of
 * the list runs on a database of its own, so that every accepted address is new where it is typed. The commands as the operator starts them, under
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
        List<EmailAddressList.Entry> typable = new ArrayList<>(EmailAddressList.refused().stream().filter(EmailAddressList.Entry::typable).toList());
        // The line break last cannot be typed into a command, which reads one line per answer (1.4b).
        assertThat(typable).hasSizeLessThan(EmailAddressList.refused().size());
        typable.addAll(EmailAddressList.lengthEdges());
        long marked = typable.stream().filter(EmailAddressList.Entry::takenByTheOperatorTrimmed).count();
        assertThat(marked).as("refused entries the commands take once trimmed").isPositive();
        for (String command : List.of("create-super-admin", "create-admin")) {
            String database = database(command.replace('-', '_') + "_refused");
            for (EmailAddressList.Entry entry : typable) {
                String accounts = one(database, "select count(*)::text from account");
                String events = one(database, "select count(*)::text from audit_event");
                String printed = run(database, command, entry.address() + "\nSample Staff\n");
                if (entry.takenByTheOperatorTrimmed()) {
                    // trimmedBy names the operator (I&S 2.1, DL 3.3): taken, and stored without the spaces at its ends.
                    String trimmed = entry.address().replaceAll("^\\p{Zs}+|\\p{Zs}+$", "");
                    assertThat(printed.startsWith("0\n")).as(command + " takes " + entry.named() + " trimmed").isTrue();
                    assertThat(one(database, "select count(*)::text from account where email = '" + trimmed.replace("'", "''") + "'"))
                            .as(command + " stores " + entry.named() + " trimmed").isEqualTo("1");
                    continue;
                }
                assertThat(printed).as(command + " refuses " + entry.named()).startsWith("1\n").doesNotContain("Exception")
                        .contains("not an email address this site accepts");
                assertThat(one(database, "select count(*)::text from account")).as(entry.named()).isEqualTo(accounts);
                assertThat(one(database, "select count(*)::text from audit_event")).as(entry.named()).isEqualTo(events);
            }
            assertThat(one(database, "select count(*)::text from account")).isEqualTo(String.valueOf(marked));
        }
    }

    @Test
    void a1_4d_anEmptyAnswerToEmailIsRefusedWithAMessage() throws Exception {
        // As the commands are: an empty or blank answer is refused before the next question, and nothing changes.
        String[][] answers = {{"an empty line", "\nSample Staff\n"}, {"a line of spaces", "   \nSample Staff\n"}, {"nothing typed", ""}};
        for (String command : List.of("create-super-admin", "create-admin")) {
            String database = database(command.replace('-', '_') + "_empty");
            for (String[] answer : answers) {
                String what = command + " given " + answer[0];
                String accounts = one(database, "select count(*)::text from account");
                String events = one(database, "select count(*)::text from audit_event");
                String printed = run(database, command, answer[1]);
                assertThat(printed).as(what).startsWith("1\n").doesNotContain("Exception").contains("nothing was entered for: Email")
                        .doesNotContain("Display name");
                assertThat(one(database, "select count(*)::text from account")).as(what).isEqualTo(accounts).isEqualTo("0");
                assertThat(one(database, "select count(*)::text from audit_event")).as(what).isEqualTo(events);
            }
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
