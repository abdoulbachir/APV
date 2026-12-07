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
 * Scenarios 3.3b and 4.8b of contract/tests/super-admin-acceptance.md for the operator commands
 * (contract 0.12.1): the commands trim the spaces at either end of what is typed, as the screens
 * do, and refuse with a message, changing nothing, a value that still breaks the rule. A tab or a
 * NUL at an end is not trimmed away. The commands as the operator starts them, under production
 * rules, on a database never marked disposable; email is off, as it is by default.
 */
@org.junit.jupiter.api.extension.ExtendWith(org.apvgakasinay.support.RestoreLogLevels.class)
class SuperAdminOperatorTextIT {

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

    /** How a value is named in a failure message: its control characters written as escapes. */
    private static String shown(String value) {
        StringBuilder out = new StringBuilder();
        value.codePoints().forEach(point -> out.append(Character.isISOControl(point) || point == 0x2028
                ? String.format("\\u%04x", point) : new String(Character.toChars(point))));
        return out.toString();
    }

    @Test
    void a4_8b_theStaffCommandsTrimSpacesOnlyAndRefuseWhatStillBreaksTheRule() throws Exception {
        // A first command, so whatever a first start records is recorded before the counts are taken.
        assertThat(run("list-staff", "")).startsWith("0\n");
        String accounts = one("select count(*)::text from account");
        String recorded = one("select count(*)::text from audit_event");
        // A tab, a NUL or U+2028 in a display name, and a tab at either end, which is not trimmed away.
        for (String command : List.of("create-admin", "create-super-admin")) {
            // Contract 0.13.0 (SI 6.1): a character that changes the direction of text or shows as nothing, too.
            for (String name : List.of("Sample\tAdmin", "Sample\0Admin", "Sample\u2028Admin", "Sample Admin\t", "\tSample Admin", "Sample Admin\0",
                    "Sample\u202EAdmin", "Sample\u200BAdmin", "Sample\u00ADAdmin")) {
                String printed = run(command, "sample.admin@example.org\n" + name + "\n");
                assertThat(printed).as("%s %s", command, shown(name)).startsWith("1\n").contains("the display name has white space at either end")
                        .contains("nothing was changed");
            }
        }
        // The address rule of POST /admin/staff: at least 6 characters, as well as the pattern.
        assertThat(run("create-admin", "a@b.c\nSample Admin\n")).startsWith("1\n").contains("not an email address this site accepts");
        assertThat(one("select count(*)::text from account")).isEqualTo(accounts);
        assertThat(one("select count(*)::text from audit_event")).isEqualTo(recorded);

        // The spaces at either end are trimmed, as the screens do; a no-break space is a space.
        assertThat(run("create-super-admin", "sample.owner@example.org\n  Sample Owner \u00a0\n")).startsWith("0\n");
        // Every space separator is trimmed, the no-break spaces U+2007 and U+202F too (the M8 review's F4).
        assertThat(run("create-admin", "sample.admin@example.org\n\u202F Sample Admin \u2007\n")).startsWith("0\n");
        assertThat(one("select string_agg(display_name, '|' order by id) from account where email like 'sample.%'")).isEqualTo("Sample Owner|Sample Admin");

        // A tab, a NUL or U+2028 in an identity check, or a tab at an end, through both commands.
        String credentials = one("select count(*)::text from one_time_credential");
        String audit = one("select count(*)::text from audit_event");
        for (String command : List.of("issue-password-reset", "recover-staff-access")) {
            for (String check : List.of("Phoned\tthem", "Phoned\0them", "Phoned\u2028them", "Phoned them\t", "\0Phoned them", "Phoned\u202Ethem",
                    "Phoned\u200Bthem", "Phoned\u00ADthem")) {
                String printed = run(command, "sample.admin@example.org\n" + check + "\n");
                assertThat(printed).as("%s %s", command, shown(check)).startsWith("1\n").contains("the identity check has white space at either end")
                        .contains("nothing was changed");
            }
        }
        assertThat(one("select count(*)::text from one_time_credential")).isEqualTo(credentials);
        assertThat(one("select count(*)::text from audit_event")).isEqualTo(audit);

        // Typed with spaces at either end: trimmed, then accepted.
        assertThat(run("issue-password-reset", "sample.admin@example.org\n   called the number on file  \n")).startsWith("0\n");
        assertThat(run("recover-staff-access", "sample.admin@example.org\n met in person \n")).startsWith("0\n");
        assertThat(one("select string_agg(details ->> 'identity_check', '|' order by id) from audit_event"
                + " where event_type in ('credential.issued', 'account.staff_recovery') and details ? 'identity_check'"))
                .isEqualTo("called the number on file|met in person");
    }

    @Test
    void a3_3b_thePaymentMethodCommandsMakeTheChecksOfTheScreens(@TempDir Path folder) throws Exception {
        // payment-method-create: the checks of a name through the screens (SA 3.2).
        for (String name : List.of("Wave\tMobile", "Wave\u2028Mobile", "Wave\0", "Cafe\u0301", "4111 1111 1111 1111", "Wave\u202EMobile",
                "Wave\u200BMobile", "Wa\u00ADve")) {
            String printed = run("payment-method-create", "wave_money\n" + name + "\nWave\n1\nXOF\n");
            assertThat(printed).as(shown(name)).startsWith("1\n").contains("Refused: the English name");
        }
        assertThat(run("payment-method-create", "wave_money\n4111 1111 1111 1111\nWave\n1\nXOF\n")).contains("payment card number");
        assertThat(run("payment-method-create", "wave_money\nCafe\u0301\nWave\n1\nXOF\n")).contains("Unicode NFC");
        assertThat(run("payment-method-create", "wave_money\nWave\nWa\u200Bve\n1\nXOF\n")).startsWith("1\n")
                .contains("Refused: the French name has a character that changes the direction of text or shows as nothing");
        assertThat(one("select count(*)::text from payment_method")).isEqualTo("0");
        // Spaces at either end are trimmed, the no-break spaces included (the M8 review's F4).
        assertThat(run("payment-method-create", "wave_money\n  Wave \u00A0\n\u202FWave\u2007\n1\nXOF\n")).startsWith("0\n");
        assertThat(one("select name_en || '|' || name_fr from payment_method where id = 'wave_money'")).isEqualTo("Wave|Wave");

        // The definition file: a line break in a recipient label, then in a value, is refused and nothing is published
        // (SA 3.5). A line break stays allowed in the instructions.
        Path label = folder.resolve("label.json");
        Files.writeString(label, """
                {"instructions": {"en": "Send your gift with Wave,\\nthen report it here.", "fr": "Envoyez votre don avec Wave,\\npuis déclarez-le ici."},
                 "recipient": [{"labels": {"en": "Send\\nto", "fr": "Envoyer à"}, "value": "+227 90 00 00 01", "format": "text"}]}
                """);
        Path value = folder.resolve("value.json");
        Files.writeString(value, """
                {"instructions": {"en": "Send your gift with Wave,\\nthen report it here.", "fr": "Envoyez votre don avec Wave,\\npuis déclarez-le ici."},
                 "recipient": [{"labels": {"en": "Send to", "fr": "Envoyer à"}, "value": "+227 90\\n00 00 01", "format": "text"}]}
                """);
        Path tab = folder.resolve("tab.json");
        Files.writeString(tab, """
                {"instructions": {"en": "Send your gift with Wave.", "fr": "Envoyez votre don avec Wave."},
                 "recipient": [{"labels": {"en": "Send to", "fr": "Envoyer\\tà"}, "value": "+227 90 00 00 01", "format": "text"}]}
                """);
        assertThat(run("payment-method-publish-details", "wave_money\n" + label + "\nwave_money\n")).startsWith("1\n")
                .contains("the English label of a recipient field").contains("a line break or another control character");
        assertThat(run("payment-method-publish-details", "wave_money\n" + value + "\nwave_money\n")).startsWith("1\n")
                .contains("the value of a recipient field").contains("a line break or another control character");
        assertThat(run("payment-method-publish-details", "wave_money\n" + tab + "\nwave_money\n")).startsWith("1\n")
                .contains("the French label of a recipient field");
        // Contract 0.13.0 (SI 6.1, B3): a recipient label or value with a character that changes the direction of text or
        // shows as nothing; a value that is a card number or not in Unicode NFC (scenarios 6.3b and 6.5).
        Path direction = folder.resolve("direction.json");
        Files.writeString(direction, """
                {"instructions": {"en": "Send your gift with Wave.", "fr": "Envoyez votre don avec Wave."},
                 "recipient": [{"labels": {"en": "Send\u202E to", "fr": "Envoyer à"}, "value": "+227 90 00 00 01", "format": "text"}]}
                """);
        Path invisible = folder.resolve("invisible.json");
        Files.writeString(invisible, """
                {"instructions": {"en": "Send your gift with Wave.", "fr": "Envoyez votre don avec Wave."},
                 "recipient": [{"labels": {"en": "Send to", "fr": "Envoyer à"}, "value": "+227 90\u200B00 00 01", "format": "text"}]}
                """);
        Path card = folder.resolve("card.json");
        Files.writeString(card, """
                {"instructions": {"en": "Send your gift with Wave.", "fr": "Envoyez votre don avec Wave."},
                 "recipient": [{"labels": {"en": "Send to", "fr": "Envoyer à"}, "value": "4111 1111 1111 1111", "format": "text"}]}
                """);
        Path decomposed = folder.resolve("decomposed.json");
        Files.writeString(decomposed, """
                {"instructions": {"en": "Send your gift with Wave.", "fr": "Envoyez votre don avec Wave."},
                 "recipient": [{"labels": {"en": "Send to", "fr": "Envoyer à"}, "value": "Cafe\u0301 Wave", "format": "text"}]}
                """);
        assertThat(run("payment-method-publish-details", "wave_money\n" + direction + "\nwave_money\n")).startsWith("1\n")
                .contains("the English label of a recipient field has a character that changes the direction of text or shows as nothing");
        assertThat(run("payment-method-publish-details", "wave_money\n" + invisible + "\nwave_money\n")).startsWith("1\n")
                .contains("the value of a recipient field has a character that changes the direction of text or shows as nothing");
        assertThat(run("payment-method-publish-details", "wave_money\n" + card + "\nwave_money\n")).startsWith("1\n")
                .contains("payment card number");
        assertThat(run("payment-method-publish-details", "wave_money\n" + decomposed + "\nwave_money\n")).startsWith("1\n")
                .contains("Unicode NFC");
        // The M8 review's F4: a no-break space at either end of a recipient label or value. The file is not
        // typed, so nothing is trimmed: refused, as on the screens.
        for (String[] spaced : List.of(new String[] {"Send to\u00A0", "+227 90 00 00 01"}, new String[] {"\u2007Send to", "+227 90 00 00 01"},
                new String[] {"Send to", "\u202F+227 90 00 00 01"}, new String[] {"Send to", "+227 90 00 00 01\u00A0"})) {
            Path file = folder.resolve("spaced.json");
            Files.writeString(file, """
                    {"instructions": {"en": "Send your gift with Wave.", "fr": "Envoyez votre don avec Wave."},
                     "recipient": [{"labels": {"en": "%s", "fr": "Envoyer à"}, "value": "%s", "format": "text"}]}
                    """.formatted(spaced[0], spaced[1]));
            assertThat(run("payment-method-publish-details", "wave_money\n" + file + "\nwave_money\n")).as(shown(spaced[0] + spaced[1]))
                    .startsWith("1\n").contains("has white space at either end");
        }
        // Test 6.5 as worded after M8 (SI 6.2, SA 3.5): a recipient label or the instructions that is a payment card
        // number, each in turn, refused like a value; nothing is published (counted below).
        String cardNumber = "4111 1111 1111 1111";
        for (String[] carded : List.of(
                new String[] {cardNumber, "Envoyer à", "Send your gift with Wave.", "Envoyez votre don avec Wave.", "the English label of a recipient field"},
                new String[] {"Send to", cardNumber, "Send your gift with Wave.", "Envoyez votre don avec Wave.", "the French label of a recipient field"},
                new String[] {"Send to", "Envoyer à", cardNumber, "Envoyez votre don avec Wave.", "the English instructions"},
                new String[] {"Send to", "Envoyer à", "Send your gift with Wave.", cardNumber, "the French instructions"})) {
            Path file = folder.resolve("carded.json");
            Files.writeString(file, """
                    {"instructions": {"en": "%s", "fr": "%s"},
                     "recipient": [{"labels": {"en": "%s", "fr": "%s"}, "value": "+227 90 00 00 01", "format": "text"}]}
                    """.formatted(carded[2], carded[3], carded[0], carded[1]));
            String answer = run("payment-method-publish-details", "wave_money\n" + file + "\nwave_money\n");
            assertThat(answer.startsWith("1\n") && answer.contains(carded[4] + " looks like a payment card number")).as(carded[4]).isTrue();
            assertThat(answer.contains("4111")).as("the number echoed").isFalse();
        }
        // A path with a NUL in it, which the system cannot name: refused like a file that cannot be read, never a stack trace.
        assertThat(run("payment-method-publish-details", "wave_money\n" + folder + "/good\0.json" + "\n")).startsWith("1\n")
                .contains("that file cannot be read").doesNotContain("Exception");
        assertThat(one("select count(*)::text from payment_method_details")).isEqualTo("0");
        assertThat(one("select count(*)::text from audit_event where event_type = 'payment_method.details_published'")).isEqualTo("0");

        Path good = folder.resolve("good.json");
        Files.writeString(good, """
                {"instructions": {"en": "Send your gift with Wave,\\nthen report it here.", "fr": "Envoyez votre don avec Wave,\\npuis déclarez-le ici."},
                 "recipient": [{"labels": {"en": "Send to", "fr": "Envoyer à"}, "value": "+227 90 00 00 01", "format": "text"}]}
                """);
        assertThat(run("payment-method-publish-details", "wave_money\n" + good + "\nwave_money\n")).startsWith("0\n");
        assertThat(one("select count(*)::text from payment_method_details")).isEqualTo("1");
    }
}
