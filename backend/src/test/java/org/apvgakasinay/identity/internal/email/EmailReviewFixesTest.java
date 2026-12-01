package org.apvgakasinay.identity.internal.email;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import org.apvgakasinay.shared.Language;
import org.junit.jupiter.api.Test;

/** Unit checks of the fixes after the independent review of the email milestone (report 69c6888). */
class EmailReviewFixesTest {

    private static final String ADDRESS = "ignatius.feverfew@example.org";
    private static final String LINK = "https://www.apv.life/auth/verify-email#0123456789abcdefghijklmnopqrstuvwxyzABCDEFG";

    /** E4, contract 0.8.2 (2.3): account security, then gift emails, then sign-up emails. */
    @Test
    void thePriorityClassOfEachKind() {
        for (String kind : List.of("reset", "staff_reset")) {
            assertThat(EmailOutbox.priority(kind, EmailOutbox.Category.UNSOLICITED)).as(kind).isEqualTo(1);
        }
        for (String kind : List.of("change", "prove")) {
            assertThat(EmailOutbox.priority(kind, EmailOutbox.Category.ACCOUNT)).as(kind).isEqualTo(1);
        }
        for (String kind : List.of("password_reset", "password_changed", "address_changed", "account_deleted")) {
            assertThat(EmailOutbox.priority(kind, EmailOutbox.Category.NOTICE)).as(kind).isEqualTo(1);
        }
        for (String kind : List.of("gift_confirmed", "gift_rejected", "gift_refunded", "gift_reversed")) {
            assertThat(EmailOutbox.priority(kind, EmailOutbox.Category.GIFT)).as(kind).isEqualTo(2);
        }
        for (String kind : List.of("signup", "already_registered")) {
            assertThat(EmailOutbox.priority(kind, EmailOutbox.Category.UNSOLICITED)).as(kind).isEqualTo(3);
        }
    }

    /** E1: nothing of the email work prints an address, a link, a body or a key when it is turned into text. */
    @Test
    void theRecordsOfTheEmailWorkNeverPrintWhatTheyHold() {
        EmailMessage.Action action = new EmailMessage.Action("Complete my registration", LINK);
        EmailMessage.Row row = new EmailMessage.Row("Email", ADDRESS, false);
        EmailMessage message = new EmailMessage(Language.EN, "Subject " + ADDRESS, "Preview", EmailMessage.Mark.ENVELOPE, "Welcome",
                List.of("Hello " + ADDRESS), List.of(row), action, null, null, null, "This link expires in 24 hours");
        List<Object> records = List.of(action, row, message,
                new OutboxCipher.Rendered("en", "Subject", "Text " + LINK, "<p>" + ADDRESS + "</p>", LINK),
                new EmailSettings.OutboxKey("abcd", new byte[32]),
                new Wording.Recipient(false, LINK),
                new EmailOutbox.Queued("signup", EmailOutbox.Category.UNSOLICITED, ADDRESS, null, null, 1L, message, LINK, null));
        for (Object record : records) {
            assertThat(record.toString()).as(record.getClass().getSimpleName()).endsWith("[not shown]")
                    .doesNotContain(ADDRESS).doesNotContain("#0123").doesNotContain("Hello");
        }
    }

    /** E3: the run budget is configurable, must be positive, and a send's claim outlasts any SMTP conversation. */
    @Test
    void theRunBudgetAndTheClaim() {
        EmailSettings defaults = new EmailSettings(EmailSettingsTest.production());
        assertThat(defaults.runBudget()).isEqualTo(Duration.ofMinutes(1));
        // 10 s to connect and six reads of 30 s, and a minute more.
        assertThat(defaults.sendingLease()).isEqualTo(Duration.ofSeconds(10 + 180 + 60));
        assertThat(new EmailSettings(EmailSettingsTest.production().withProperty("apv.email.worker-run-budget", "PT10S")).runBudget())
                .isEqualTo(Duration.ofSeconds(10));
        assertThatThrownBy(() -> new EmailSettings(EmailSettingsTest.production().withProperty("apv.email.worker-run-budget", "PT0S")))
                .hasMessageContaining("apv.email.worker-run-budget");
    }

    /** R1 (contract 0.8.4): sign-up emails may use half of the hour, rounded down, never less than one. */
    @Test
    void theSignUpShareOfTheHour() {
        assertThat(new EmailSettings(EmailSettingsTest.production()).signupShare()).isEqualTo(100);
        for (int[] pace : new int[][] {{1, 1}, {2, 1}, {3, 1}, {5, 2}, {201, 100}}) {
            assertThat(new EmailSettings(EmailSettingsTest.production().withProperty("apv.email.max-per-hour", String.valueOf(pace[0])))
                    .signupShare()).as("at %d an hour", pace[0]).isEqualTo(pace[1]);
        }
    }
}
