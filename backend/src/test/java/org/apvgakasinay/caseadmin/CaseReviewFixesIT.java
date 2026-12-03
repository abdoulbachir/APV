package org.apvgakasinay.caseadmin;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.mail.internet.MimeMessage;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.apvgakasinay.identity.Browser;
import org.apvgakasinay.identity.CaseMailChecks;
import org.apvgakasinay.identity.EmailJobs;
import org.apvgakasinay.identity.GiftNames;
import org.apvgakasinay.identity.internal.email.EmailSettings;
import org.apvgakasinay.identity.internal.email.OutboxCipher;
import org.apvgakasinay.identity.internal.email.OutboxWorker;
import org.apvgakasinay.identity.internal.email.SmtpTransport;
import org.apvgakasinay.support.MailCatcher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * The fixes after the independent review of M4 (vault, "M4 Independent Acceptance Report (4b8df99)"):
 * F1, F2, F3, F5, F6, the notes 7 to 9, and the owner's decisions of 2026-12-02 on re-filing consent
 * and on a strict approval. Every address, name and text is fictional.
 */
@ExtendWith({org.apvgakasinay.support.RestoreLogLevels.class, OutputCaptureExtension.class})
class CaseReviewFixesIT extends CaseAdminIntegration {

    @Autowired
    private EmailSettings settings;

    @Autowired
    private OutboxCipher cipher;

    @Autowired
    private org.apvgakasinay.audit.AuditService audit;

    @Autowired
    private GiftNames giftNames;

    @Autowired
    private EmailJobs jobs;

    @Autowired
    private CaseMailChecks checks;

    @BeforeEach
    void noMail() {
        MailCatcher.clear();
    }

    private String path(String code, String operation) {
        return "/api/admin/cases/" + code + operation;
    }

    private void guestGift(String code, long amount, String address) {
        Map<String, Object> report = new java.util.LinkedHashMap<>(reportOf(code, amount, details()));
        report.put("updatesEmail", address);
        confirm(theOwner(), reported(post(visitor(), "/api/donations", body(report), key())), code, amount);
    }

    /** A worker whose mail server says "try again later": rows are written and stay waiting, as when the pace holds them. */
    private OutboxWorker holdingWorker() {
        SmtpTransport later = new SmtpTransport(settings) {
            @Override
            public Result send(MimeMessage message) {
                return Result.TEMPORARY;
            }
        };
        OutboxWorker worker = new OutboxWorker(jdbc, transactions, cipher, later, settings, clock::now, audit, giftNames,
                () -> jobs.handleDue(() -> false));
        worker.useCaseChecks(checks);
        return worker;
    }

    private String audits(String type) {
        String all = jdbc.sql("select coalesce(string_agg(details::text, ' '), '') from audit_event where event_type = :type").param("type", type)
                .query(String.class).single();
        return all == null ? "" : all;
    }

    // ------------------------------------------------------------------ F1

    @Test
    void f1_anEarlierEndingsEmail_isNeverSentAfterTheCollectionEndsAgain() {
        // The reviewer's reproduction: goal 120,000 F CFA, the collection ends short, its emails are held, then the case is
        // delivered, reopened, a new donor gives, and the collection ends again with the goal reached.
        String code = published(false);
        guestGift(code, 60000, "first.donor@example.org");
        guestGift(code, 10000, "second.donor@example.org");
        postEmpty(admin(), path(code, "/end-collection"));
        advance(Duration.ofMinutes(31));
        holdingWorker().sendDue();
        assertThat(count("select count(*) from email_outbox where kind = 'case_collection_ended' and sent_at is null and abandoned_at is null"))
                .isEqualTo(2);
        signInAgain();
        admin().browser().post(path(code, "/deliver"), body(map("handoverText", null, "useHandoverPhoto", false, "handoverPhotoAlt", null)));
        admin().browser().post(path(code, "/reopen"), body(map("reopenCollection", true)));
        assertThat(count("select count(*) from email_outbox where kind = 'case_collection_ended' and abandon_reason = 'collection_reopened'"))
                .isEqualTo(2);
        guestGift(code, 60000, "third.donor@example.org");
        postEmpty(admin(), path(code, "/end-collection"));
        advance(Duration.ofMinutes(31));
        jdbc.sql("update email_outbox set not_before = :now where sent_at is null").param("now", java.sql.Timestamp.from(clock.now())).update();
        outboxWorker.sendDue();
        for (String donor : List.of("first.donor@example.org", "second.donor@example.org", "third.donor@example.org")) {
            List<MailCatcher.Mail> mail = MailCatcher.to(donor).stream().filter(m -> m.subject().contains(code) || m.subject().contains("Thank you"))
                    .filter(m -> !m.subject().contains("donation")).toList();
            assertThat(mail).as(donor).hasSize(1);
            assertThat(mail.get(0).text()).as(donor).contains("Together, we made it happen").contains(org.apvgakasinay.support.Xof.en("130,000")).doesNotContain(org.apvgakasinay.support.Xof.en("70,000"));
        }
        assertThat(audits("case.email_abandoned")).contains("case_collection_ended").contains("collection_reopened");
    }

    @Test
    void f1_anEndingWhileTheEarlierRowsWait_replacesThem() {
        String code = published(false);
        guestGift(code, 5000, "waiting.donor@example.org");
        postEmpty(admin(), path(code, "/end-collection"));
        advance(Duration.ofMinutes(31));
        holdingWorker().sendDue();
        long caseId = jdbc.sql("select id from aid_case where code = :code").param("code", code).query(Long.class).single();
        // Ended again without a reopening in between (the sweep, or a newer ending): the waiting row goes.
        jdbc.sql("update aid_case set collection_ended_at = null, collection_goal_reached = null where id = :id").param("id", caseId).update();
        signInAgain();
        postEmpty(admin(), path(code, "/end-collection"));
        assertThat(count("select count(*) from email_outbox where kind = 'case_collection_ended' and abandon_reason = 'superseded'")).isEqualTo(1);
        assertThat(audits("case.email_abandoned")).contains("superseded");
    }

    // ------------------------------------------------------------------ F2

    @Test
    void f2_everyAbandonedCaseEmailIsAudited_andStaffJobsAreAuditedAsQueued() {
        theOwner();
        String code = draft(admin(), complete());
        postEmpty(admin(), path(code, "/submit"));
        outboxWorker.sendDue();
        assertThat(audits("case.email_queued")).contains("case_review_waiting");
        consent(theOwner(), code, true, false, true, true);
        String cover = uploadJpeg(theOwner(), path(code, "/cover")).json().at("/cover/id").asText();
        theOwner().browser().post(path(code, "/pictures/alt"), body(map("pictures", List.of(alt(cover, "A school bag", "Un sac")))));
        postEmpty(theOwner(), path(code, "/approve"));
        Browser subscriber = donor("audit.subscriber@example.org");
        subscriber.post("/api/me/email-preferences", body(map("giftEmails", true, "newCaseEmails", true)));
        advance(Duration.ofMinutes(31));
        holdingWorker().sendDue();
        signInAgain();
        // Narrowing abandons the waiting new-case email with its picture: audited with kind and count.
        consent(admin(), code, true, false, true, false);
        assertThat(audits("case.email_abandoned")).contains("case_new").contains("picture_not_covered").doesNotContain("@");
        // A withdrawal: one record per kind.
        postEmpty(admin(), path(code, "/end-collection"));
        admin().browser().post(path(code, "/withdraw"), body(map("confirm", true)));
        assertThat(audits("case.email_abandoned")).contains("case_collection_ended").contains("case_withdrawn");
    }

    @Test
    void f2_aRowRefusedAtHandOver_isAudited() {
        Browser subscriber = donor("handover.subscriber@example.org");
        subscriber.post("/api/me/email-preferences", body(map("giftEmails", true, "newCaseEmails", true)));
        String code = published(false);
        advance(Duration.ofMinutes(31));
        holdingWorker().sendDue();
        long caseId = jdbc.sql("select id from aid_case where code = :code").param("code", code).query(Long.class).single();
        // The person already had it (a second row, as two workers could leave): refused at hand-over, and audited.
        long account = jdbc.sql("select id from account where email_normalized = 'handover.subscriber@example.org'").query(Long.class).single();
        jdbc.sql("insert into case_email_sent (case_id, kind, account_id, sent_at) values (:caseId, 'case_new', :account, now())")
                .param("caseId", caseId).param("account", account).update();
        jdbc.sql("update email_outbox set not_before = :now where sent_at is null").param("now", java.sql.Timestamp.from(clock.now())).update();
        outboxWorker.sendDue();
        assertThat(count("select count(*) from email_outbox where kind = 'case_new' and abandon_reason = 'already_sent'")).isEqualTo(1);
        assertThat(audits("case.email_abandoned")).contains("already_sent");
    }

    @Test
    void f2_pictureAuditsNameTheKind() {
        String code = draft(admin(), englishOnly());
        String a = uploadJpeg(admin(), path(code, "/photos")).json().at("/gallery/0/id").asText();
        String b = uploadJpeg(admin(), path(code, "/photos")).json().at("/gallery/1/id").asText();
        admin().browser().post(path(code, "/photos/order"), body(map("pictureIds", List.of(b, a))));
        admin().browser().post(path(code, "/pictures/alt"), body(map("pictures", List.of(alt(a, "A bag", "Un sac")))));
        assertThat(audits("case.gallery_order_set")).contains("\"kind\": \"gallery\"");
        assertThat(audits("case.picture_descriptions_set")).contains("\"kinds\": \"gallery\"");
    }

    // ------------------------------------------------------------------ F3

    @Test
    void f3_publicCaseTexts_andTheSearchTerm_neverReachTheLog(CapturedOutput output) {
        LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());
        for (String name : List.of("org.apvgakasinay", "org.springframework.web", "org.springframework.http", "org.springframework.jdbc",
                "org.springframework.transaction", "org.apache.coyote", "org.apache.catalina")) {
            logging.setLogLevel(name, LogLevel.TRACE);
        }
        int from = output.getAll().length();
        String code = draft(admin(), texts("Quillfeather household school fees", "Frais scolaires Quillfeather",
                "Fictional Quillfeather summary for the card.", "Résumé fictif Quillfeather pour la carte.",
                STORY_EN + " Quillfeather.", STORY_FR + " Quillfeather."));
        postEmpty(admin(), path(code, "/submit"));
        consent(theOwner(), code, true, false, false, false);
        postEmpty(theOwner(), path(code, "/approve"));
        Browser visitor = browser();
        assertThat(visitor.get("/api/cases/" + code).status()).isEqualTo(200);
        assertThat(visitor.get("/api/cases?q=quillfeather&pageSize=48").body()).contains(code);
        assertThat(visitor.get("/api/cases/" + code + "/updates").status()).isEqualTo(200);
        admin().browser().post(path(code, "/withdraw"), body(map("confirm", true)));
        assertThat(visitor.get("/api/cases/" + code).status()).isEqualTo(200);
        String log = output.getAll().substring(from);
        assertThat(log).as("the capture is working").contains("TRACE");
        assertThat(log.toLowerCase(Locale.ROOT)).doesNotContain("quillfeather").doesNotContain("fictional family needs help")
                .doesNotContain("famille fictive");
    }

    // ------------------------------------------------------------------ F5

    @Test
    void f5_descriptions_stateAndAuthorityComeBeforeThePicture() {
        String draft = draft(admin(), englishOnly());
        Browser.Answer other = secondAdmin().browser().post(path(draft, "/pictures/alt"),
                body(map("pictures", List.of(alt("cpic_AAAAAAAAAAAAAAAAAAAAAA", "A bag", "Un sac")))));
        assertThat(other.code()).isEqualTo("forbidden");
        String withdrawn = published(false);
        admin().browser().post(path(withdrawn, "/withdraw"), body(map("confirm", true)));
        Browser.Answer gone = theOwner().browser().post(path(withdrawn, "/pictures/alt"),
                body(map("pictures", List.of(alt("cpic_AAAAAAAAAAAAAAAAAAAAAA", "A bag", "Un sac")))));
        assertThat(gone.code()).isEqualTo("case_state_conflict");
    }

    @Test
    void f5_aConsentDayInTheFuture_isABodyError_beforeStateAndAuthority() {
        String withdrawn = published(false);
        admin().browser().post(path(withdrawn, "/withdraw"), body(map("confirm", true)));
        Map<String, Object> future = map("story", true, "name", false, "pictures", false, "picturesInEmails", false, "guardian", false,
                "consentGivenOn", "2099-01-01");
        assertFieldError(secondAdmin().browser().post(path(withdrawn, "/consent"), body(future)), "consentGivenOn", "invalid_value");
        String draft = draft(admin(), englishOnly());
        assertFieldError(secondAdmin().browser().post(path(draft, "/consent"), body(future)), "consentGivenOn", "invalid_value");
    }

    // ------------------------------------------------------------------ F6 (development fixtures)

    @Test
    void f6_withdrawingAnImportedCase_unpublishesItsImportedPictures() {
        long caseId = jdbc.sql("select id from aid_case where code = 'HELP-901'").query(Long.class).single();
        assertThat(count("select count(*) from media_asset m join aid_case c on c.cover_media_id = m.id where c.id = " + caseId + " and m.published"))
                .isEqualTo(1);
        long cover = jdbc.sql("select cover_media_id from aid_case where id = :id").param("id", caseId).query(Long.class).single();
        assertThat(admin().browser().post(path("HELP-901", "/withdraw"), body(map("confirm", true))).status()).isEqualTo(200);
        assertThat(jdbc.sql("select published from media_asset where id = :id").param("id", cover).query(Boolean.class).single()).isFalse();
        assertThat(count("select count(*) from case_photo where case_id = " + caseId)).isZero();
        assertThat(publicCase("HELP-901").at("/case/photoUrl").isNull()).isTrue();
    }

    @Test
    void f6_theImportedPictureOfARemovedUpdate_staysUnpublished() {
        long caseId = jdbc.sql("select id from aid_case where code = 'HELP-901'").query(Long.class).single();
        long photo = jdbc.sql("select media_id from case_photo where case_id = :id limit 1").param("id", caseId).query(Long.class).single();
        // An imported update with an imported picture (development data), then removed.
        jdbc.sql("delete from case_photo where media_id = :m").param("m", photo).update();
        String update = jdbc.sql("select public_id from case_update where case_id = :id limit 1").param("id", caseId).query(String.class).single();
        jdbc.sql("update case_update set photo_media_id = :m, photo_alt_en = 'A bag', photo_alt_fr = 'Un sac' where public_id = :u")
                .param("m", photo).param("u", update).update();
        assertThat(postEmpty(admin(), path("HELP-901", "/updates/" + update + "/remove")).status()).isEqualTo(200);
        // A consent change refreshes the case's pictures: the removed update's picture is not published again.
        consent(theOwner(), "HELP-901", true, true, true, false);
        assertThat(jdbc.sql("select published from media_asset where id = :id").param("id", photo).query(Boolean.class).single()).isFalse();
    }

    @Test
    void f6_aOneLanguageSummaryOnAnImportedCase_isIncomplete_notAnError(CapturedOutput output) {
        int from = output.getAll().length();
        Map<String, Object> texts = texts("School supplies for a new term", "Des fournitures pour la rentrée",
                "A summary in English only, for this fictional case.", null, STORY_EN, STORY_FR);
        Browser.Answer refused = theOwner().browser().post(path("HELP-901", ""), body(texts));
        assertThat(refused.code()).as(refused.body()).isEqualTo("case_incomplete");
        assertThat(refused.body()).contains("summary.fr");
        assertThat(output.getAll().substring(from)).doesNotContain(" ERROR ");
    }

    // ------------------------------------------------------------------ the owner's decisions of 2026-12-02

    @Test
    void owner_anyAdministratorMayRefileTheSameScopes_onlyWideningNeedsTheReviewer() {
        String code = published(true);
        Map<String, Object> same = map("story", true, "name", false, "pictures", true, "picturesInEmails", false, "guardian", true,
                "consentGivenOn", "2026-11-20");
        assertThat(secondAdmin().browser().post(path(code, "/consent"), body(same)).status()).isEqualTo(200);
        assertThat(consent(secondAdmin(), code, true, false, true, true).code()).isEqualTo("forbidden");
    }

    @Test
    void owner_approvalNeedsEveryPictureDescribed_evenOneThatWouldStayPrivate() {
        String code = draft(admin(), complete());
        uploadJpeg(admin(), path(code, "/photos"));
        postEmpty(admin(), path(code, "/submit"));
        consent(theOwner(), code, true, false, false, false);
        Browser.Answer refused = postEmpty(theOwner(), path(code, "/approve"));
        assertThat(refused.code()).isEqualTo("case_incomplete");
        assertThat(refused.body()).contains(".alt.en").contains(".alt.fr");
    }

    // ------------------------------------------------------------------ notes 7 to 9

    @Test
    void note8_featuredRanksAreRenumberedWithoutAGap() {
        String a = published(false);
        String b = published(false);
        String c = published(false);
        admin().browser().post("/api/admin/featured", body(map("codes", List.of(a, b, c))));
        postEmpty(admin(), path(b, "/pause"));
        assertThat(publicCase(a).at("/case/featuredRank").asInt()).isEqualTo(1);
        assertThat(publicCase(c).at("/case/featuredRank").asInt()).isEqualTo(2);
        assertThat(admin().browser().get("/api/admin/featured").json().get("codes").toString()).isEqualTo("[\"" + a + "\",\"" + c + "\"]");
    }

    @Test
    void note7_note9_theHelpDeliveredEmail_namesTheSiteByItsOrigin_andFindsItsUpdateByItsLink() {
        String code = published(false);
        guestGift(code, 4000, "linked.donor@example.org");
        admin().browser().post(path(code, "/deliver"), body(map("handoverText", map("en", "The fees were paid today, with the family.", "fr", null),
                "useHandoverPhoto", false, "handoverPhotoAlt", null)));
        // The job's instant no longer equals the update's: the link finds the update all the same.
        jdbc.sql("update case_email_job set created_at = created_at - interval '1 minute', due_at = due_at - interval '31 minutes' "
                + "where kind = 'case_help_delivered'").update();
        outboxWorker.sendDue();
        MailCatcher.Mail mail = MailCatcher.to("linked.donor@example.org").stream().filter(m -> m.subject().contains("The help has reached"))
                .findFirst().orElseThrow();
        assertThat(mail.text()).contains("The fees were paid today, with the family.")
                .contains("open the case on " + java.net.URI.create(MailCatcher.ORIGIN).getHost().replaceFirst("^www\\.", "") + ".");
    }

    @Test
    void n1_twoFeaturedCasesPausedAtOnce_neverDeadlock_andTheRanksStayWithoutAGap() {
        List<String> codes = new java.util.ArrayList<>();
        for (int i = 0; i < 4; i++) {
            codes.add(published(false));
        }
        Browser first = admin().browser();
        Browser second = secondAdmin().browser();
        for (int round = 0; round < 12; round++) {
            assertThat(admin().browser().post("/api/admin/featured", body(map("codes", codes))).status()).isEqualTo(200);
            String a = codes.get(round % 2);
            String b = codes.get(2 + round % 2);
            List<Browser.Answer> answers = together(List.<java.util.concurrent.Callable<Browser.Answer>>of(
                    () -> first.postEmpty(path(a, "/pause")), () -> second.postEmpty(path(b, "/pause"))));
            assertThat(answers).as("round " + round).allMatch(answer -> answer.status() == 200);
            // Since 5B only the paused case's own row changes (money-out.md 13, test 4.10): the ranks shown stay without a gap.
            List<String> left = codes.stream().filter(code -> !code.equals(a) && !code.equals(b)).toList();
            assertThat(left.stream().map(code -> detail(admin(), code).get("featuredRank").asInt()).toList()).as("round " + round)
                    .containsExactly(1, 2);
            assertThat(jdbc.sql("select code from aid_case where featured_rank is not null order by featured_rank").query(String.class).list())
                    .as("round " + round).isEqualTo(left);
            postEmpty(admin(), path(a, "/resume"));
            postEmpty(admin(), path(b, "/resume"));
        }
        assertThat(audits("case.change_refused")).doesNotContain("pause");
    }

    @Test
    void nit_aJobDroppedDuringItsHold_isCountedAsAJob() {
        String code = published(false);
        admin().browser().post(path(code, "/withdraw"), body(map("confirm", true)));
        assertThat(audits("case.email_abandoned")).contains("\"kind\": \"case_new\"").contains("\"jobs\": \"1\"")
                .doesNotContain("\"kind\": \"case_new\", \"recipients\"");
    }
}
