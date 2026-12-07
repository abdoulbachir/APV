package org.apvgakasinay.caseadmin;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.mail.internet.MimeMessage;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import org.apvgakasinay.identity.Browser;
import org.apvgakasinay.identity.CaseMailChecks;
import org.apvgakasinay.identity.EmailJobs;
import org.apvgakasinay.identity.GiftNames;
import org.apvgakasinay.identity.internal.email.EmailMessage;
import org.apvgakasinay.identity.internal.email.EmailOutbox;
import org.apvgakasinay.identity.internal.email.EmailSettings;
import org.apvgakasinay.identity.internal.email.OutboxCipher;
import org.apvgakasinay.identity.internal.email.OutboxWorker;
import org.apvgakasinay.identity.internal.email.SmtpTransport;
import org.apvgakasinay.shared.Language;
import org.apvgakasinay.support.MailCatcher;
import org.apvgakasinay.support.SentSubject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Section 7 of contract/tests/case-acceptance.md: the emails about cases (CA 12). Every address is fictional. */
class CaseEmailsIT extends CaseAdminIntegration {

    private static final String SUBSCRIBER = "hazel.subscriber@example.org";
    private static final String NOT_SUBSCRIBED = "ivo.quiet@example.org";
    private static final String GUEST = "wren.guest@example.org";

    @Autowired
    private EmailSettings settings;

    @Autowired
    private OutboxCipher cipher;

    @Autowired
    private EmailOutbox outbox;

    @Autowired
    private org.apvgakasinay.audit.AuditService audit;

    @Autowired
    private GiftNames giftNames;

    @Autowired
    private EmailJobs jobs;

    @Autowired
    private CaseMailChecks checks;

    @Autowired
    private org.springframework.core.env.ConfigurableEnvironment environment;

    @Autowired
    private org.apvgakasinay.donations.internal.GiftEmails giftEmails;

    @BeforeEach
    void noMail() {
        MailCatcher.clear();
    }

    private String path(String code, String operation) {
        return "/api/admin/cases/" + code + operation;
    }

    /** An account that turned new-case emails on. */
    private Browser subscriber(String email) {
        Browser browser = donor(email);
        Browser.Answer on = browser.post("/api/me/email-preferences", body(map("giftEmails", true, "newCaseEmails", true)));
        assertThat(on.json().get("newCaseEmails").asBoolean()).isTrue();
        return browser;
    }

    private void afterTheHold() {
        advance(Duration.ofMinutes(31));
        outboxWorker.sendDue();
    }

    private List<MailCatcher.Mail> mailAbout(String address, String subjectPart) {
        return MailCatcher.to(address).stream().filter(mail -> mail.subject().contains(subjectPart)).toList();
    }

    /** A worker on the test's database whose mail server says "try again later": rows stay waiting. */
    private OutboxWorker failingWorker() {
        SmtpTransport down = new SmtpTransport(settings) {
            @Override
            public Result send(MimeMessage message) {
                return Result.TEMPORARY;
            }
        };
        OutboxWorker worker = new OutboxWorker(jdbc, transactions, cipher, down, settings, clock::now, audit, giftNames,
                () -> jobs.handleDue(() -> false));
        worker.useCaseChecks(checks);
        return worker;
    }

    // ------------------------------------------------------------------ 12.1 the preference

    @Test
    void ca7_1_ca7_14_newCaseEmailsAreOptIn() {
        Browser quiet = donor(NOT_SUBSCRIBED);
        assertThat(quiet.get("/api/me/email-preferences").json().get("newCaseEmails").asBoolean()).isFalse();
        // Absent leaves it unchanged.
        assertThat(quiet.post("/api/me/email-preferences", body(map("giftEmails", false))).json().get("newCaseEmails").asBoolean()).isFalse();
        Browser on = subscriber(SUBSCRIBER);
        assertThat(on.get("/api/me/email-preferences").json().get("newCaseEmails").asBoolean()).isTrue();
        // The unticked box when finishing sign-up.
        Browser fresh = browser();
        signUpRequest(fresh, "box.ticked@example.org");
        String token = mailTo("box.ticked@example.org").token("/auth/verify-email");
        Browser.Answer finished = fresh.post("/api/auth/verify-email", body(map("token", token, "displayName", "Box Ticked",
                "password", "a long fictional passphrase 2026", "newCaseEmails", true)));
        assertThat(finished.status()).as(finished.body()).isEqualTo(200);
        assertThat(count("select count(*) from account where email_normalized = 'box.ticked@example.org' and new_case_emails")).isEqualTo(1);
    }

    // ------------------------------------------------------------------ 12.2 a new case

    @Test
    void ca7_2_ca7_4_theNewCaseEmail_toSubscribersOnly_afterTheHold() {
        subscriber(SUBSCRIBER);
        donor(NOT_SUBSCRIBED);
        String code = published(false);
        outboxWorker.sendDue();
        assertThat(mailAbout(SUBSCRIBER, "A new family")).isEmpty();
        afterTheHold();
        List<MailCatcher.Mail> sent = mailAbout(SUBSCRIBER, "A new family needs our support");
        assertThat(sent).hasSize(1);
        assertThat(mailAbout(NOT_SUBSCRIBED, "A new family")).isEmpty();
        MailCatcher.Mail mail = sent.get(0);
        assertThat(mail.text()).contains(code).contains(SUMMARY_EN).contains(org.apvgakasinay.support.Xof.en("120,000"))
                .contains("This email never asks for a payment").contains(MailCatcher.ORIGIN + "/cases/" + code)
                .doesNotContain(STORY_EN);
        assertThat(mail.html()).doesNotContain("src=\"http");
        assertThat(MailCatcher.headers(mail.id()).toString()).contains(MailCatcher.ORIGIN + "/account");
        assertThat(count("select count(*) from case_email_sent where kind = 'case_new'")).isEqualTo(1);
        // Never again for the same case.
        afterTheHold();
        assertThat(mailAbout(SUBSCRIBER, "A new family needs our support")).hasSize(1);
        assertThat(jdbc.sql("select string_agg(details::text, ' ') from audit_event where event_type = 'case.email_queued'").query(String.class).single())
                .contains("case_new").contains("\"recipients\": \"1\"").doesNotContain("@");
    }

    @Test
    void ca7_3_aCaseWithdrawnDuringTheHold_isNotAnnounced() {
        subscriber(SUBSCRIBER);
        String code = published(false);
        admin().browser().post(path(code, "/withdraw"), body(map("confirm", true)));
        afterTheHold();
        assertThat(mailAbout(SUBSCRIBER, "A new family")).isEmpty();
    }

    @Test
    void ca7_5_theCoverIsInTheEmail_onlyWithItsOwnConsent() {
        subscriber(SUBSCRIBER);
        String with = draft(admin(), complete());
        String cover = uploadJpeg(admin(), path(with, "/cover")).json().at("/cover/id").asText();
        admin().browser().post(path(with, "/pictures/alt"), body(map("pictures", List.of(alt(cover, "A school bag", "Un sac d’école")))));
        postEmpty(admin(), path(with, "/submit"));
        consent(theOwner(), with, true, false, true, true);
        postEmpty(theOwner(), path(with, "/approve"));
        afterTheHold();
        MailCatcher.Mail mail = mailAbout(SUBSCRIBER, "A new family").get(0);
        assertThat(mail.html()).contains("cid:case-picture@apv-gakasinay").contains("alt=\"A school bag\"");
        assertThat(MailCatcher.raw(mail.id())).contains("Content-ID: <case-picture@apv-gakasinay>");
        MailCatcher.clear();
        signInAgain();
        String without = published(true);
        String other = uploadJpeg(theOwner(), path(without, "/cover")).json().at("/cover/id").asText();
        theOwner().browser().post(path(without, "/pictures/alt"), body(map("pictures", List.of(alt(other, "A bag", "Un sac")))));
        afterTheHold();
        MailCatcher.Mail plain = mailAbout(SUBSCRIBER, "A new family").get(0);
        assertThat(plain.html()).doesNotContain("case-picture");
    }

    @Test
    void ca7_6_narrowingTheConsent_abandonsAWaitingEmailWithItsPicture() {
        subscriber(SUBSCRIBER);
        String code = draft(admin(), complete());
        String cover = uploadJpeg(admin(), path(code, "/cover")).json().at("/cover/id").asText();
        admin().browser().post(path(code, "/pictures/alt"), body(map("pictures", List.of(alt(cover, "A school bag", "Un sac")))));
        postEmpty(admin(), path(code, "/submit"));
        consent(theOwner(), code, true, false, true, true);
        postEmpty(theOwner(), path(code, "/approve"));
        advance(Duration.ofMinutes(31));
        failingWorker().sendDue();
        assertThat(count("select count(*) from email_outbox where kind = 'case_new' and picture_media_id is not null and sent_at is null "
                + "and abandoned_at is null")).isEqualTo(1);
        signInAgain();
        consent(theOwner(), code, true, false, true, false);
        assertThat(count("select count(*) from email_outbox where kind = 'case_new' and abandon_reason = 'picture_not_covered'")).isEqualTo(1);
    }

    // ------------------------------------------------------------------ 12.3, 12.4 the donors

    /** A gift linked to the account of this browser, confirmed by the owner. */
    private void accountGift(Browser donor, String code, long amount) {
        donor.csrf();
        Reported gift = reported(post(donor, "/api/donations", body(reportOf(code, amount, details())), key()));
        confirm(theOwner(), gift, code, amount);
    }

    private Reported guestGift(String code, long amount, String address) {
        Browser guest = visitor();
        Map<String, Object> report = new java.util.LinkedHashMap<>(reportOf(code, amount, details()));
        report.put("updatesEmail", address);
        Reported gift = reported(post(guest, "/api/donations", body(report), key()));
        confirm(theOwner(), gift, code, amount);
        return gift;
    }

    @Test
    void ca7_7_ca7_8_ca7_15_theCollectionEndedEmail_toTheDonors() {
        String code = published(false);
        Browser keen = donor("keen.giver@example.org");
        Browser quiet = donor("quiet.giver@example.org");
        quiet.post("/api/me/email-preferences", body(map("giftEmails", false)));
        accountGift(keen, code, 50000);
        accountGift(keen, code, 10000);
        accountGift(quiet, code, 20000);
        guestGift(code, 30000, "keen.giver@example.org");
        guestGift(code, 10000, GUEST);
        guestGift(code, 5000, "quiet.giver@example.org");
        postEmpty(admin(), path(code, "/end-collection"));
        afterTheHold();
        List<MailCatcher.Mail> keenMail = mailAbout("keen.giver@example.org", "reached its goal");
        assertThat(keenMail).hasSize(1);
        // The account's email, with the sum of its standing gifts and the guest gift given with the same address.
        assertThat(keenMail.get(0).text()).contains(org.apvgakasinay.support.Xof.en("90,000")).contains("Together, we made it happen");
        assertThat(mailAbout(GUEST, "reached its goal")).hasSize(1);
        assertThat(mailAbout("quiet.giver@example.org", "reached its goal")).isEmpty();
    }

    @Test
    void ca7_9_theHelpDeliveredEmail_withTheHandoverPicture() {
        String code = draft(admin(), complete());
        postEmpty(admin(), path(code, "/submit"));
        consent(theOwner(), code, true, false, true, true);
        postEmpty(theOwner(), path(code, "/approve"));
        guestGift(code, 4000, GUEST);
        uploadJpeg(admin(), path(code, "/handover-photo"));
        admin().browser().post(path(code, "/deliver"), body(map("handoverText", map("en", "The fees were paid today with the family.", "fr", null),
                "useHandoverPhoto", true, "handoverPhotoAlt", map("en", "School supplies on a table", "fr", "Des fournitures sur une table"))));
        afterTheHold();
        MailCatcher.Mail mail = mailAbout(GUEST, "The help has reached the family").get(0);
        assertThat(mail.text()).contains("The fees were paid today with the family.").contains(org.apvgakasinay.support.Xof.en("4,000"));
        assertThat(mail.html()).contains("cid:case-picture@apv-gakasinay").contains("School supplies on a table");
        assertThat(mail.text()).contains("/email/opt-out#");
    }

    @Test
    void ca7_26_aTitleTypedAsAnEncodedWordReadsAsTypedInEveryCaseEmailsSubject() {
        // The M8 cleanup: every subject in RFC 2047 encoded words, so a title that looks like one is
        // shown as typed, never what it hides (a direction override, other words).
        String hidden = "Olive Owner (staff)";
        String titleEn = "=?UTF-8?B?" + java.util.Base64.getEncoder().encodeToString(hidden.getBytes(java.nio.charset.StandardCharsets.UTF_8)) + "?=";
        String titleFr = "=?utf-8?q?Frais_=E2=80=AE_pay=C3=A9s?=";
        String french = "lea.abonnee@example.org";
        Browser hazel = subscriber(SUBSCRIBER);
        Browser lea = subscriber(french);
        jdbc.sql("update account set locale = 'fr' where email = :email").param("email", french).update();
        String code = draft(admin(), texts(titleEn, titleFr, SUMMARY_EN, SUMMARY_FR, STORY_EN, STORY_FR));
        assertThat(postEmpty(admin(), path(code, "/submit")).status()).isEqualTo(200);
        assertThat(consent(theOwner(), code, true, false, false, false).status()).isEqualTo(200);
        assertThat(postEmpty(theOwner(), path(code, "/approve")).status()).isEqualTo(200);
        accountGift(hazel, code, 60000);
        accountGift(lea, code, 70000);
        afterTheHold();
        signInAgain();
        assertThat(postEmpty(admin(), path(code, "/end-collection")).status()).isEqualTo(200);
        afterTheHold();
        signInAgain();
        Browser.Answer delivered = admin().browser().post(path(code, "/deliver"),
                body(map("handoverText", null, "useHandoverPhoto", false, "handoverPhotoAlt", null)));
        assertThat(delivered.status()).as(delivered.body()).isEqualTo(200);
        afterTheHold();
        Map<String, List<String>> expected = Map.of(
                SUBSCRIBER, List.of("A new family needs our support · " + titleEn, "Thank you: " + titleEn + " reached its goal",
                        "The help has reached the family · " + titleEn),
                french, List.of("Une nouvelle famille a besoin de notre soutien · " + titleFr, "Merci : " + titleFr + " a atteint son objectif",
                        "L'aide est arrivée à la famille · " + titleFr));
        for (Map.Entry<String, List<String>> each : expected.entrySet()) {
            String title = each.getKey().equals(french) ? titleFr : titleEn;
            List<MailCatcher.Mail> about = MailCatcher.to(each.getKey()).stream().filter(mail -> mail.subject().contains(title)).toList();
            assertThat(about.stream().map(MailCatcher.Mail::subject).toList()).containsExactlyInAnyOrderElementsOf(each.getValue());
            for (MailCatcher.Mail mail : about) {
                // Decoded once, as a mail program does: the title as typed, the =?...?= text included.
                String shown = SentSubject.shown(mail.id());
                assertThat(shown).isEqualTo(mail.subject()).contains(title).doesNotContain(hidden).doesNotContain(Character.toString(0x202E));
                assertThat(SentSubject.headers(mail.id()).contains(title)).as("the title in a header as it is").isFalse();
            }
        }
    }

    @Test
    void ca7_16_ca7_21_ca7_25_aReopenedCollection_andANewerEnding() {
        String code = published(false);
        guestGift(code, 4000, GUEST);
        postEmpty(admin(), path(code, "/end-collection"));
        advance(Duration.ofMinutes(31));
        OutboxWorker down = failingWorker();
        down.sendDue();
        assertThat(count("select count(*) from email_outbox where kind = 'case_collection_ended' and sent_at is null and abandoned_at is null"))
                .isEqualTo(1);
        // Reopened while the row waits: it is not sent.
        signInAgain();
        admin().browser().post(path(code, "/deliver"), body(map("handoverText", null, "useHandoverPhoto", false, "handoverPhotoAlt", null)));
        jdbc.sql("update email_outbox set not_before = :now").param("now", java.sql.Timestamp.from(clock.now())).update();
        admin().browser().post(path(code, "/reopen"), body(map("reopenCollection", true)));
        outboxWorker.sendDue();
        assertThat(mailAbout(GUEST, "collection")).isEmpty();
        assertThat(count("select count(*) from email_outbox where abandon_reason = 'collection_reopened'")).isEqualTo(1);
        // Ending again: one email, the latest ending's.
        guestGift(code, 116000, "second.guest@example.org");
        postEmpty(admin(), path(code, "/end-collection"));
        afterTheHold();
        assertThat(mailAbout(GUEST, "reached its goal")).hasSize(1);
        assertThat(count("select count(*) from case_email_sent where kind = 'case_collection_ended'")).isEqualTo(2);
    }

    @Test
    void ca7_20_aWithdrawalAfterTheHold_abandonsWhatWasNotSent() {
        subscriber(SUBSCRIBER);
        String code = published(false);
        advance(Duration.ofMinutes(31));
        failingWorker().sendDue();
        signInAgain();
        admin().browser().post(path(code, "/withdraw"), body(map("confirm", true)));
        assertThat(count("select count(*) from email_outbox where kind = 'case_new' and abandon_reason = 'case_withdrawn'")).isEqualTo(1);
    }

    @Test
    void ca7_23_aWaitingGiftEmail_isQueuedAgainWithTheNotice() {
        String code = published(false);
        guestGift(code, 4000, GUEST);
        advance(Duration.ofMinutes(11));
        giftEmails.handleDue();
        assertThat(count("select count(*) from email_outbox where category = 'gift' and case_id is not null and sent_at is null")).isEqualTo(1);
        admin().browser().post(path(code, "/withdraw"), body(map("confirm", true)));
        assertThat(count("select count(*) from email_outbox where category = 'gift' and abandon_reason = 'case_withdrawn'")).isEqualTo(1);
        giftEmails.handleDue();
        outboxWorker.sendDue();
        MailCatcher.Mail mail = MailCatcher.to(GUEST).stream().filter(m -> m.subject().contains("confirmed")).findFirst().orElseThrow();
        assertThat(mail.text()).contains("Case withdrawn").doesNotContain("School fees for a family");
    }

    // ------------------------------------------------------------------ 12.8 staff

    @Test
    void ca7_12_ca7_24_staffReviewEmails() {
        // The super administrator exists before the submission.
        theOwner();
        String code = draft(admin(), englishOnly());
        postEmpty(admin(), path(code, "/submit"));
        outboxWorker.sendDue();
        MailCatcher.Mail waiting = mailAbout(theOwner().email(), "waiting for your review").get(0);
        assertThat(waiting.text()).contains(code).doesNotContain(STORY_EN);
        theOwner().browser().post(path(code, "/send-back"), body(map("comment", "Please add the French texts.")));
        postEmpty(admin(), path(code, "/submit"));
        theOwner().browser().post(path(code, "/send-back"), body(map("comment", "Still missing the French summary.")));
        outboxWorker.sendDue();
        assertThat(mailAbout(theOwner().email(), "waiting for your review")).hasSize(2);
        List<MailCatcher.Mail> back = mailAbout(admin().email(), "sent back");
        assertThat(back).hasSize(2);
        assertThat(back.stream().map(MailCatcher.Mail::text).toList()).anyMatch(text -> text.contains("Still missing the French summary."));
        assertThat(count("select count(*) from email_outbox where kind like 'case_review%' and priority = 2")).isEqualTo(4);
    }

    // ------------------------------------------------------------------ 12.7 the pace

    private EmailSettings pace(int perHour, int perDay) {
        org.springframework.core.env.StandardEnvironment copy = new org.springframework.core.env.StandardEnvironment();
        copy.merge(environment);
        copy.getPropertySources().addFirst(new org.springframework.core.env.MapPropertySource("pace",
                Map.of("apv.email.max-per-hour", String.valueOf(perHour), "apv.email.max-per-day", String.valueOf(perDay))));
        return new EmailSettings(copy);
    }

    private static final class Counting extends SmtpTransport {
        final Deque<String> subjects = new ArrayDeque<>();

        Counting(EmailSettings settings) {
            super(settings);
        }

        @Override
        public Result send(MimeMessage message) {
            try {
                subjects.add(message.getSubject());
            } catch (jakarta.mail.MessagingException unreadable) {
                throw new IllegalStateException(unreadable);
            }
            return Result.SENT;
        }
    }

    private void queue(String kind, EmailOutbox.Category category, int n, Long caseId) {
        EmailMessage message = new EmailMessage(Language.EN, "Pace " + kind, "Pace", EmailMessage.Mark.NONE, "Pace", List.of("A fictional message."),
                List.of(), null, null, null, null);
        new org.springframework.transaction.support.TransactionTemplate(transactions).executeWithoutResult(status -> {
            for (int i = 0; i < n; i++) {
                outbox.queue(new EmailOutbox.Queued(kind, category, "pace" + kind.hashCode() + "." + i + "@example.org", null, null, null, message, null,
                        clock.now(), caseId, null), clock.now());
            }
        });
    }

    @Test
    void ca7_10_ca7_18_announcementsUseAQuarterOfTheHour_andSignUpsKeepTheirShare() {
        String code = published(false);
        long caseId = jdbc.sql("select id from aid_case where code = :code").param("code", code).query(Long.class).single();
        jdbc.sql("update case_email_job set abandoned_at = now(), outcome = 'superseded' where handled_at is null").update();
        queue("case_new", EmailOutbox.Category.ANNOUNCEMENT, 50, caseId);
        queue("signup", EmailOutbox.Category.UNSOLICITED, 1, null);
        queue("reset", EmailOutbox.Category.UNSOLICITED, 1, null);
        EmailSettings eight = pace(8, 1000);
        Counting server = new Counting(eight);
        OutboxWorker worker = new OutboxWorker(jdbc, transactions, cipher, server, eight, clock::now, audit, giftNames, null);
        worker.useCaseChecks(checks);
        worker.sendDue();
        assertThat(server.subjects).contains("Pace signup", "Pace reset");
        assertThat(server.subjects.stream().filter(subject -> subject.equals("Pace case_new")).count()).isEqualTo(2);
        worker.sendDue();
        assertThat(server.subjects.stream().filter(subject -> subject.equals("Pace case_new")).count()).isEqualTo(2);
    }

    @Test
    void ca7_11_theDailyLimit() {
        String code = published(false);
        long caseId = jdbc.sql("select id from aid_case where code = :code").param("code", code).query(Long.class).single();
        jdbc.sql("update case_email_job set abandoned_at = now(), outcome = 'superseded' where handled_at is null").update();
        queue("reset", EmailOutbox.Category.UNSOLICITED, 30, null);
        queue("gift_confirmed", EmailOutbox.Category.GIFT, 30, null);
        queue("signup", EmailOutbox.Category.UNSOLICITED, 30, null);
        queue("case_new", EmailOutbox.Category.ANNOUNCEMENT, 30, caseId);
        EmailSettings twenty = pace(1000, 20);
        Counting server = new Counting(twenty);
        OutboxWorker worker = new OutboxWorker(jdbc, transactions, cipher, server, twenty, clock::now, audit, giftNames, null);
        worker.useCaseChecks(checks);
        for (int i = 0; i < 4; i++) {
            worker.sendDue();
            advance(Duration.ofHours(3));
        }
        assertThat(server.subjects).hasSize(20);
        long lowClasses = server.subjects.stream().filter(subject -> subject.equals("Pace signup") || subject.equals("Pace case_new")).count();
        assertThat(lowClasses).isLessThanOrEqualTo(10);
        // Account security and gift emails first: the reset links are handed over before anything else.
        assertThat(server.subjects.stream().limit(20).filter(subject -> subject.equals("Pace reset")).count()).isGreaterThanOrEqualTo(10);
    }

    @Test
    void ca7_19_aClassFourRowWaitsFourteenDays() {
        String code = published(false);
        long caseId = jdbc.sql("select id from aid_case where code = :code").param("code", code).query(Long.class).single();
        jdbc.sql("update case_email_job set abandoned_at = now(), outcome = 'superseded' where handled_at is null").update();
        queue("case_new", EmailOutbox.Category.ANNOUNCEMENT, 1, caseId);
        advance(Duration.ofDays(4));
        outboxWorker.sendDue();
        assertThat(count("select count(*) from email_outbox where kind = 'case_new' and sent_at is not null")).isEqualTo(1);
        queue("case_new", EmailOutbox.Category.ANNOUNCEMENT, 1, caseId);
        advance(Duration.ofDays(15));
        outboxWorker.sendDue();
        assertThat(count("select count(*) from email_outbox where kind = 'case_new' and abandon_reason = 'too_old'")).isEqualTo(1);
    }

    @Autowired
    private org.apvgakasinay.identity.internal.EmailCommands commands;

    @Test
    void ca7_22_donorEmailsGoBeforeNewCaseEmails_andTheBacklogWarning() throws Exception {
        String code = published(false);
        long caseId = jdbc.sql("select id from aid_case where code = :code").param("code", code).query(Long.class).single();
        jdbc.sql("update case_email_job set abandoned_at = now(), outcome = 'superseded' where handled_at is null").update();
        queue("case_new", EmailOutbox.Category.ANNOUNCEMENT, 3, caseId);
        jdbc.sql("update aid_case set collection_ended_at = :now, collection_goal_reached = false where id = :id")
                .param("now", java.sql.Timestamp.from(clock.now())).param("id", caseId).update();
        advance(Duration.ofSeconds(5));
        queue("case_collection_ended", EmailOutbox.Category.ANNOUNCEMENT, 1, caseId);
        EmailSettings pace = pace(1000, 1000);
        Counting server = new Counting(pace);
        OutboxWorker worker = new OutboxWorker(jdbc, transactions, cipher, server, pace, clock::now, audit, giftNames, null);
        worker.useCaseChecks(checks);
        worker.sendDue();
        assertThat(server.subjects.peekFirst()).isEqualTo("Pace case_collection_ended");
        // email-status: 14 days at a daily limit of 1 (a quarter: 1 a day) deliver 14; more are waiting.
        queue("case_new", EmailOutbox.Category.ANNOUNCEMENT, 20, caseId);
        java.io.ByteArrayOutputStream text = new java.io.ByteArrayOutputStream();
        org.springframework.test.util.ReflectionTestUtils.setField(commands, "settings", pace(1000, 1));
        try {
            commands.run("email-status", "test-operator", null, new java.io.PrintStream(text, true, java.nio.charset.StandardCharsets.UTF_8));
        } finally {
            org.springframework.test.util.ReflectionTestUtils.setField(commands, "settings", settings);
        }
        assertThat(text.toString(java.nio.charset.StandardCharsets.UTF_8)).contains("WARNING: the announcement backlog").doesNotContain("@");
    }

    @Test
    void ca7_17_anAccountThatChangedItsAddress_isTheSamePerson() {
        String code = published(false);
        Browser keen = donor("first.address@example.org");
        accountGift(keen, code, 50000);
        long account = jdbc.sql("select id from account where email_normalized = 'first.address@example.org'").query(Long.class).single();
        postEmpty(admin(), path(code, "/end-collection"));
        afterTheHold();
        assertThat(mailAbout("first.address@example.org", "collection")).hasSize(1);
        jdbc.sql("update account set email = 'second.address@example.org', email_normalized = 'second.address@example.org' where id = :id")
                .param("id", account).update();
        signInAgain();
        admin().browser().post(path(code, "/deliver"), body(map("handoverText", null, "useHandoverPhoto", false, "handoverPhotoAlt", null)));
        admin().browser().post(path(code, "/reopen"), body(map("reopenCollection", true)));
        postEmpty(admin(), path(code, "/end-collection"));
        afterTheHold();
        assertThat(mailAbout("second.address@example.org", "collection")).isEmpty();
    }
}
