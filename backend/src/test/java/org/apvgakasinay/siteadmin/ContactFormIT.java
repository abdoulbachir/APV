package org.apvgakasinay.siteadmin;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import org.apvgakasinay.identity.Browser;
import org.apvgakasinay.siteadmin.internal.ContactMaintenance;
import org.apvgakasinay.support.MailCatcher;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Section 4 of contract/tests/site-admin-acceptance.md: the contact form (SI 4), with email on. */
class ContactFormIT extends SiteAdminIntegration {

    /** A tracking code of the code's alphabet (DL 5): five groups of four. */
    private static final String TRACKING_CODE = "K7QM-3XRT-9PZB-HW4N-CD2F";
    private static final String CARD = "4111 1111 1111 1111";

    @Autowired
    ContactMaintenance maintenance;

    private Map<String, Object> row() {
        return jdbc.sql("select * from contact_message").query().singleRow();
    }

    /** The clock moved on: the visitor's page has a new session by then, from the same address. */
    private void later(Browser visitor, Duration duration) {
        advance(duration);
        visitor.sessionId = null;
        visitor.csrf();
    }

    private static void assertRetryAfter(Browser.Answer answer, int status, long atMost) {
        assertThat(answer.status()).as(answer.body()).isEqualTo(status);
        assertThat(Long.parseLong(answer.header("Retry-After"))).isBetween(1L, atMost);
    }

    @Test
    void a4_1_aSignedOutMessageIsStoredAndCopiedToTheOrganisersOnly() {
        Browser visitor = sender();
        visitor.extraHeaders.put("Accept-Language", "fr-FR,fr;q=0.9,en;q=0.5");
        sent(visitor, "topic", "gift", "giftReference", "ABCD-2345", "message", "J'ai envoyé un don lundi et il est toujours « déclaré ».");
        Map<String, Object> row = row();
        assertThat(row.get("topic")).isEqualTo("gift");
        assertThat(row.get("gift_reference")).isEqualTo("ABCD-2345");
        assertThat(row.get("locale")).isEqualTo("fr");
        assertThat(row.get("account_id")).isNull();
        assertThat(row.get("answered_at")).isNull();
        assertThat((String) row.get("public_id")).matches("^cmsg_[A-Za-z0-9]{22}$");
        assertThat(count("select count(*) from email_outbox where category = 'contact' and priority = 3")).isEqualTo(1);
        deliver();
        List<MailCatcher.Mail> copies = mailsTo(ORGANISERS);
        assertThat(copies).hasSize(1);
        MailCatcher.Mail copy = copies.get(0);
        assertThat(copy.subject()).isEqualTo("Contact form: a gift, from Sample Sender");
        assertThat(copy.text()).contains("Sample Sender (" + SENDER + ") wrote through the contact form about a gift, gift reference ABCD-2345, in French:")
                .contains("> J'ai envoyé un don lundi et il est toujours « déclaré ».").contains("Reply to this email to answer them.")
                .contains(MailCatcher.ORIGIN + "/admin/messages");
        String raw = MailCatcher.raw(copy.id());
        assertThat(raw).contains("Reply-To: " + SENDER).contains("Content-Language: en");
        assertThat(mailsTo(SENDER)).isEmpty();
        // Nothing about the message in the audit log.
        assertThat(count("select count(*) from audit_event where event_type like 'contact%'")).isZero();
    }

    @Test
    void a4_2_aSignedInDonorsMessageRecordsTheAccount() {
        Browser donor = donor("sample.donor@example.org");
        donor.csrf();
        sent(donor, "email", "sample.donor@example.org", "name", "Sample Person", "topic", "case");
        assertThat(row().get("account_id")).isEqualTo(accountNumber("sample.donor@example.org"));
        deliver();
        assertThat(mailsTo(ORGANISERS).get(0).text()).contains("while signed in as Sample Person");
    }

    @Test
    void a4_2b_aPendingSecondFactorIsNoAccount() {
        Staff owner = owner();
        Browser pending = pending(owner);
        pending.csrf();
        sent(pending);
        assertThat(row().get("account_id")).isNull();
    }

    @Test
    void a4_4_eachFieldOutOfItsRuleIsRefusedAndNothingKept() {
        List<Object[]> cases = List.of(
                new Object[] {message("name", "Sample \u202ESender"), "name", "invalid_format"},
                new Object[] {message("email", "a@b.c"), "email", "too_short"},
                new Object[] {message("email", "not-an-address"), "email", "invalid_format"},
                new Object[] {message("topic", "money"), "topic", "invalid_value"},
                new Object[] {message("topic", null), "topic", "required"},
                new Object[] {message("giftReference", "ABCD-2345-6789"), "giftReference", "invalid_format"},
                new Object[] {message("giftReference", TRACKING_CODE), "giftReference", "tracking_code"},
                new Object[] {message("message", "Too short"), "message", "too_short"},
                new Object[] {message("message", "x".repeat(2001)), "message", "too_long"},
                new Object[] {message("message", "A message\twith a tab."), "message", "invalid_format"},
                new Object[] {message("message", "A message\r\nwith a carriage return."), "message", "invalid_format"},
                new Object[] {message("message", "A message\u2028with a line separator."), "message", "invalid_format"},
                new Object[] {message("message", "My card is " + CARD + ", can you refund it?"), "message", "card_number"},
                new Object[] {message("message", "My tracking code is " + TRACKING_CODE + ", what is its status?"), "message", "tracking_code"},
                new Object[] {message("message", " Starts with a space."), "message", "invalid_format"},
                new Object[] {message("unexpected", "value"), "unexpected", "unknown_field"});
        for (Object[] wrong : cases) {
            @SuppressWarnings("unchecked")
            Browser.Answer answer = contact(sender(), (Map<String, Object>) wrong[0]);
            assertFieldError(answer, (String) wrong[1], (String) wrong[2]);
            assertThat(answer.body()).doesNotContain(CARD).doesNotContain(TRACKING_CODE);
        }
        assertThat(storedMessages()).isZero();
        assertThat(count("select count(*) from email_outbox")).isZero();
        assertThat(everythingRecorded()).doesNotContain(CARD).doesNotContain(TRACKING_CODE).doesNotContain("4111");
    }

    @Test
    void a4_4b_longNumbersAreRefusedOnlyWhenTheyAreCardsOrTrackingCodes() {
        List<String> refusedAsCard = List.of("Card " + CARD + " 12/27 was charged twice.", "4111-1111-1111-1111", "Is 4111111111111111 my card?");
        for (String text : refusedAsCard) {
            Browser.Answer answer = contact(sender(), message("message", text));
            assertFieldError(answer, "message", "card_number");
            assertThat(answer.json().at("/error/message").asText()).contains("put a dot or a slash between groups of digits");
        }
        Browser.Answer lower = contact(sender(), message("message", "my code is k7qm 3xrt 9pzb hw4n cd2f, thank you"));
        assertFieldError(lower, "message", "tracking_code");
        assertThat(lower.json().at("/error/message").asText()).contains("give only the last four");
        for (String accepted : List.of("Please call me back on 0612345678 tomorrow.", "My gift ABCD-2345 still shows as reported.",
                "Reference 1234.5678.9012.3456.7890 from my bank.", "Hash 9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08 here",
                "Card ending in 1111, sent on 2026-11-24.")) {
            sent(sender(), "message", accepted);
        }
        assertThat(storedMessages()).isEqualTo(5);
    }

    @Test
    void a4_4c_aCodeRightAfterALetterOrDigitOutsideTheBmpDoesNotStandAlone() {
        // The M8 re-check's R1 (SI 4.1, D11): a letter or digit outside the Basic Multilingual Plane
        // counts like any other, so the code after it does not stand alone. Failures never show the text.
        List<String> typed = new ArrayList<>();
        for (int point : new int[] {0x1D400, 0x10437, 0x1D7CE}) {
            typed.add("Item " + Character.toString(point) + TRACKING_CODE + ", printed on the box.");
            sent(sender(), "message", typed.getLast());
        }
        // Right after the code: U+1D7CE, a digit outside the BMP.
        typed.add("Item " + TRACKING_CODE + Character.toString(0x1D7CE) + ", printed on the box.");
        sent(sender(), "message", typed.getLast());
        List<String> stored = jdbc.sql("select message from contact_message").query(String.class).list();
        assertThat(stored.size() == 4 && stored.containsAll(typed)).as("the four messages stored as typed").isTrue();
        // Standing alone: after an astral letter and a space, or after a symbol outside the BMP.
        for (String text : List.of("Item " + Character.toString(0x1D400) + " " + TRACKING_CODE + ", printed on the box.",
                "Item " + Character.toString(0x1F30D) + TRACKING_CODE + ", printed on the box.")) {
            Browser.Answer answer = contact(sender(), message("message", text));
            assertFieldError(answer, "message", "tracking_code");
            assertThat(answer.body().contains(TRACKING_CODE)).as("the code echoed").isFalse();
        }
        assertThat(storedMessages()).isEqualTo(4);
    }

    @Test
    void a4_5_lineBreaksAreKept() {
        sent(sender(), "message", "First line.\nSecond line.\n\nAfter a blank line.");
        assertThat((String) row().get("message")).isEqualTo("First line.\nSecond line.\n\nAfter a blank line.");
        deliver();
        MailCatcher.Mail copy = mailsTo(ORGANISERS).get(0);
        assertThat(copy.text().replace("\r\n", "\n")).contains("> First line.\n> Second line.\n> \n> After a blank line.");
        assertThat(copy.html()).contains("First line.<br>Second line.<br><br>After a blank line.");
    }

    @Test
    void a4_6_theHiddenFieldDropsTheMessageButCounts() {
        Browser robot = sender();
        for (String website : List.of("https://spam.example", "w".repeat(10_000), "x")) {
            Browser.Answer answer = contact(robot, message("website", website));
            assertThat(answer.status()).as(answer.body()).isEqualTo(202);
        }
        assertThat(storedMessages()).isZero();
        assertThat(count("select count(*) from email_outbox")).isZero();
        assertThat(count("select count(*) from audit_event")).isZero();
        // The three counted: the fourth attempt from that address is refused, even a real one.
        assertRetryAfter(contact(robot, message()), 429, 3600);
        // An empty hidden field is a real message.
        sent(sender(), "website", "");
        assertThat(storedMessages()).isEqualTo(1);
    }

    @Test
    void a4_7_perAddressLimitsAnHourAndAUtcDay() {
        Browser one = sender();
        for (int i = 0; i < 3; i++) {
            sent(one);
        }
        assertRetryAfter(contact(one, message()), 429, 3600);
        // START is 12:00 UTC. Every attempt counts, the refused one included (D12): with three more at 13:00 and
        // three at 14:00, ten attempts in the day; the eleventh, at 15:00, is refused.
        for (int hour = 0; hour < 2; hour++) {
            later(one, Duration.ofHours(1));
            for (int i = 0; i < 3; i++) {
                sent(one);
            }
        }
        assertThat(storedMessages()).isEqualTo(9);
        later(one, Duration.ofHours(1));
        assertRetryAfter(contact(one, message()), 429, 3600);
        later(one, Duration.ofHours(1));
        Browser.Answer still = contact(one, message());
        assertRetryAfter(still, 429, 3600);
        assertThat(still.header("Retry-After")).isEqualTo("3600");
        // Another address is not held.
        sent(sender());
        // The next UTC day.
        clock.pin(Instant.parse("2026-11-25T00:00:05Z"));
        later(one, Duration.ZERO);
        sent(one);
        // 24 hours after the last count, the day's row is still there; 25 hours after, gone.
        String thatDay = "select count(*) from contact_throttle where scope = 'contact.address.day' and window_start = '2026-11-25T00:00:00Z'";
        assertThat(count(thatDay)).isEqualTo(1);
        clock.pin(Instant.parse("2026-11-25T00:00:05Z").plus(Duration.ofHours(24)));
        maintenance.daily();
        assertThat(count(thatDay)).isEqualTo(1);
        clock.pin(Instant.parse("2026-11-25T00:00:05Z").plus(Duration.ofHours(25)).plusSeconds(1));
        maintenance.daily();
        assertThat(count("select count(*) from contact_throttle")).isZero();
        assertThat(count("select count(*) from contact_throttle where length(key_hash) <> 32")).isZero();
    }

    @Test
    void a4_8_theCountersComeBeforeTheBody() {
        Browser one = sender();
        for (int i = 0; i < 3; i++) {
            sent(one);
        }
        assertRetryAfter(one.post("/api/contact", "{not json"), 429, 3600);
        assertRetryAfter(one.post("/api/contact", body(message("topic", "money"))), 429, 3600);
    }

    @Test
    void a4_9_theSiteBoundPausesTheFormForAnHourAtMost() {
        storedAt(clock.now().minus(Duration.ofMinutes(50)), "other");
        for (int i = 0; i < 19; i++) {
            storedAt(clock.now().minus(Duration.ofMinutes(5)), "gift");
        }
        Browser.Answer paused = contact(sender(), message());
        assertError(paused, 503, "contact_paused");
        assertThat(paused.header("Retry-After")).isEqualTo("600");
        assertError(contact(sender(), message()), 503, "contact_paused");
        assertThat(audited("contact.paused")).isEqualTo(1);
        assertThat(count("select count(*) from audit_event where event_type = 'contact.paused' and outcome = 'refused' and actor_account_id is null"
                + " and details ->> 'limit' = '20'")).isEqualTo(1);
        // Robots caught by the hidden field never close it, nor count in the bound.
        assertThat(contact(sender(), message("website", "https://spam.example")).status()).isEqualTo(202);
        assertThat(storedMessages()).isEqualTo(20);
        assertThat(count("select count(*) from email_outbox")).isZero();
        // The oldest is 60 minutes old: open again.
        advance(Duration.ofMinutes(10).plusSeconds(1));
        sent(sender());
        assertThat(storedMessages()).isEqualTo(21);
        // An hour later, a new pause is recorded again.
        for (int i = 0; i < 20; i++) {
            storedAt(clock.now(), "other");
        }
        advance(Duration.ofMinutes(61));
        jdbc.sql("update contact_message set received_at = :at").param("at", java.sql.Timestamp.from(clock.now().minusSeconds(60))).update();
        assertError(contact(sender(), message()), 503, "contact_paused");
        assertThat(audited("contact.paused")).isEqualTo(2);
    }

    @Test
    void a4_9b_twoMessagesAtTheBoundAtTheSameInstantStoreOne() {
        for (int i = 0; i < 19; i++) {
            storedAt(clock.now().minus(Duration.ofMinutes(5)), "gift");
        }
        Browser a = sender();
        Browser b = sender();
        List<Browser.Answer> answers = together(List.<Callable<Browser.Answer>>of(() -> contact(a, message()), () -> contact(b, message())));
        List<Integer> statuses = new ArrayList<>(answers.stream().map(Browser.Answer::status).toList());
        java.util.Collections.sort(statuses);
        assertThat(statuses).containsExactly(202, 503);
        assertThat(storedMessages()).isEqualTo(20);
    }

    @Test
    void a4_11_theCopyIsEscapedAndItsReplyToIsItsOwn() {
        sent(sender(), "name", "Sample \"Sender\" <x@example.org>", "message", "<b>Bold</b> & <script>alert(1)</script> text");
        deliver();
        MailCatcher.Mail copy = mailsTo(ORGANISERS).get(0);
        assertThat(copy.subject()).isEqualTo("Contact form: something else, from Sample \"Sender\" <x@example.org>");
        assertThat(copy.html()).contains("&lt;b&gt;Bold&lt;/b&gt; &amp; &lt;script&gt;").doesNotContain("<script>").doesNotContain("<b>Bold");
        // No contact line in the footer: a reply goes to the sender.
        assertThat(copy.text()).doesNotContain("Questions? Reply to this email or write to");
        assertThat(copy.html()).doesNotContain("Questions? Reply to this email or write to");
        assertThat(MailCatcher.raw(copy.id())).contains("Reply-To: " + SENDER);
        // The next email the site sends has the site's Reply-To again.
        signUpRequest(visitor(), "sample.next@example.org");
        deliver();
        MailCatcher.Mail next = mailsTo("sample.next@example.org").get(0);
        assertThat(MailCatcher.raw(next.id())).contains("Reply-To: info@apv.life");
        assertThat(next.text()).contains("Questions? Reply to this email or write to info@apv.life.");
    }

    /** A name of 80 characters, the longest the form takes, most of them outside ASCII. */
    private static final String LONG_NAME = "Marie-Thérèse Éléonore Bénédicte Hélène Zoé Françoise Désirée Noëlle d'Arçonvill";

    /**
     * The M8 review's F3: a name written as an encoded word ({@code =?utf-8?q?...?=}) is plain ASCII.
     * The organisers' copy's subject is always in RFC 2047 encoded words, so a mail program decodes
     * the header once and shows the name as typed: no direction override, no line break and no
     * other words come out of it. Each line of the header within 76 characters, each encoded word
     * within 75.
     */
    @Test
    void a4_11c_theCopysSubjectIsInEncodedWordsSoANameShowsAsTyped() throws Exception {
        assertThat(LONG_NAME.codePointCount(0, LONG_NAME.length())).isEqualTo(80);
        List<String> names = List.of("=?utf-8?q?Zo=C3=A9_=E2=80=AEevil?=", "=?utf-8?q?Zoe=0D=0ABcc:_x@evil.example?=",
                "=?utf-8?b?" + java.util.Base64.getEncoder().encodeToString("Olive Owner (staff)".getBytes(java.nio.charset.StandardCharsets.UTF_8))
                        + "?=",
                "Zoé Ngô-Ɓàrtélémy 黎 🌍", LONG_NAME);
        for (String name : names) {
            sent(sender(), "name", name);
        }
        deliver();
        List<MailCatcher.Mail> copies = mailsTo(ORGANISERS);
        assertThat(copies).hasSize(names.size());
        List<String> shown = new ArrayList<>();
        for (MailCatcher.Mail copy : copies) {
            String raw = MailCatcher.raw(copy.id()).replaceAll("\r?\n", "\r\n");
            String header = header(raw, "Subject");
            String[] lines = ("Subject: " + header).split("\r\n");
            for (int i = 0; i < lines.length; i++) {
                assertThat(lines[i].length()).as(lines[i]).isLessThanOrEqualTo(76);
                String word = i == 0 ? lines[i].substring("Subject: ".length()) : lines[i].substring(1);
                assertThat(word).as(lines[i]).matches("^=\\?UTF-8\\?Q\\?[A-Za-z0-9!*+\\-/_=]+\\?=$").hasSizeLessThanOrEqualTo(75);
            }
            // Decoded once, as a mail program does: the name as typed, the =?...?= text included.
            String once = jakarta.mail.internet.MimeUtility.decodeText(jakarta.mail.internet.MimeUtility.unfold(header));
            assertThat(once).startsWith("Contact form: something else, from ").doesNotContain("\u202E").doesNotContain("\r").doesNotContain("\n");
            shown.add(once.substring("Contact form: something else, from ".length()));
            // The mail catcher decodes subjects as mail programs do.
            assertThat(copy.subject()).isEqualTo(once);
            for (String name : names) {
                assertThat(raw.substring(0, raw.indexOf("\r\n\r\n"))).doesNotContain(name);
            }
        }
        assertThat(shown).containsExactlyInAnyOrderElementsOf(names);
        assertThat(shown.stream().filter(name -> name.startsWith("=?") && name.endsWith("?=")).count()).isEqualTo(3);
        // Nothing the encoded words hid comes out: no direction override, no line break, no other words.
        assertThat(String.join("", shown)).doesNotContain("\u202E").doesNotContain("\r").doesNotContain("\n").doesNotContain("Olive Owner (staff)");
    }

    /** A header's value as sent, its folded lines included. */
    private static String header(String raw, String name) {
        String headers = "\r\n" + raw.substring(0, raw.indexOf("\r\n\r\n") + 2);
        int start = headers.indexOf("\r\n" + name + ": ");
        assertThat(start).as(name).isNotNegative();
        int lineEnd = headers.indexOf("\r\n", start + 2);
        StringBuilder value = new StringBuilder(headers.substring(start + 2 + name.length() + 2, lineEnd));
        int next = lineEnd + 2;
        while (next < headers.length() && (headers.charAt(next) == ' ' || headers.charAt(next) == '\t')) {
            int end = headers.indexOf("\r\n", next);
            value.append("\r\n").append(headers, next, end);
            next = end + 2;
        }
        return value.toString();
    }

    @Test
    void a4_11b_copiesAreOutsideThePerRecipientLimit() {
        for (int i = 0; i < 7; i++) {
            sent(sender());
        }
        signUpRequest(visitor(), ORGANISERS);
        assertThat(count("select count(*) from email_outbox where category = 'contact'")).isEqualTo(7);
        for (int i = 0; i < 20; i++) {
            deliver();
            advance(Duration.ofMinutes(1));
        }
        List<MailCatcher.Mail> received = mailsTo(ORGANISERS);
        assertThat(received.stream().filter(mail -> mail.subject().startsWith("Contact form:")).count()).isEqualTo(7);
        assertThat(received.stream().filter(mail -> !mail.subject().startsWith("Contact form:")).count()).as("the sign-up email").isEqualTo(1);
    }

    @Test
    void a4_12_twoAtTheHourlyLimitFromOneAddressStoreOne() {
        Browser one = sender();
        sent(one);
        sent(one);
        Browser same = sender();
        same.address = one.address;
        List<Browser.Answer> answers = together(List.<Callable<Browser.Answer>>of(() -> contact(one, message()), () -> contact(same, message())));
        List<Integer> statuses = new ArrayList<>(answers.stream().map(Browser.Answer::status).toList());
        java.util.Collections.sort(statuses);
        assertThat(statuses).containsExactly(202, 429);
        assertThat(storedMessages()).isEqualTo(3);
    }

    @Test
    void a4_13_noCsrfTokenNoMessage() {
        Browser visitor = sender();
        assertError(visitor.post("/api/contact", body(message()), null), 403, "csrf_invalid");
        visitor.extraHeaders.put("Origin", "https://elsewhere.example");
        assertError(visitor.post("/api/contact", body(message())), 403, "forbidden");
        assertThat(storedMessages()).isZero();
    }
}
