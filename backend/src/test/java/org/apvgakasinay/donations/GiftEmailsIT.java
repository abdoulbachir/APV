package org.apvgakasinay.donations;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.apvgakasinay.donations.internal.GiftEmails;
import org.apvgakasinay.identity.Browser;
import org.apvgakasinay.support.MailCatcher;
import org.apvgakasinay.support.MailCatcher.Mail;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Section 5 of contract/tests/email-acceptance.md: gift emails (contract/email.md 6). The donor is
 * emailed after the 10-minute hold, about what a super administrator did, in the language of the
 * report or of the account, never with the tracking code, a name, or an amount the reporter typed.
 */
class GiftEmailsIT extends DonationIntegration {

    private static final String GUEST = "quillon.marrowfield@example.org";
    private static final String ORIGIN = MailCatcher.ORIGIN;

    @Autowired
    private GiftEmails giftEmails;

    private String details;

    /** The payment details every report of a test names: one method, made once. */
    private String details() {
        if (details == null) {
            details = zelle();
        }
        return details;
    }

    /** A guest reports a gift asking for emails, in a language. */
    private Reported guestReport(String caseCode, long amount, String language) {
        Browser guest = browser();
        guest.extraHeaders.put("Accept-Language", language);
        guest.csrf();
        Map<String, Object> report = new java.util.LinkedHashMap<>(reportOf(caseCode, amount, details()));
        report.put("updatesEmail", GUEST);
        report.put("payerName", "Ottoline Brambleworth");
        report.put("display", map("mode", "named", "publicName", "Ottoline B."));
        report.put("contact", "ottoline.contact@example.org");
        report.put("paymentReference", "ZL-55550001");
        return reported(post(guest, "/api/donations", body(report), key()));
    }

    /** The hold passes, the gift events are handled, and the outbox is sent. */
    private void afterTheHold() {
        advance(Duration.ofMinutes(10).plusSeconds(1));
        giftEmails.handleDue();
        outboxWorker.sendDue();
    }

    private String path(Reported gift, String operation) {
        return "/api/admin/donations/" + giftId(gift.reference()) + operation;
    }

    @Test
    void e5_1_e5_2_aGuestsConfirmedGift_theApprovedEmail_withNothingPrivate() {
        Reported gift = guestReport("HELP-904", 5000, "en");
        Staff owner = owner();
        confirm(owner, gift, "HELP-904", 4500);
        // Nothing before the hold ends.
        giftEmails.handleDue();
        outboxWorker.sendDue();
        assertThat(MailCatcher.to(GUEST)).isEmpty();

        afterTheHold();
        Mail mail = MailCatcher.newest(GUEST);
        assertThat(mail.subject()).isEqualTo("Your donation is confirmed · " + gift.reference());
        assertThat(mail.text()).contains("We have confirmed your donation of " + org.apvgakasinay.support.Xof.en("4,500") + ".").contains("Reference: " + gift.reference())
                .contains("(HELP-904)").contains(ORIGIN + "/cases/HELP-904").contains(ORIGIN + "/track")
                .contains(ORIGIN + "/email/opt-out#").contains("not tax-deductible");
        String all = mail.text() + mail.html() + MailCatcher.raw(mail.id());
        for (String secret : List.of(gift.trackingCode(), gift.trackingCode().substring(10), "Ottoline", "Brambleworth", "ottoline.contact",
                "ZL-55550001", org.apvgakasinay.support.Xof.en("5,000"), "Sample Owner", "/account")) {
            assertThat(all).as(secret).doesNotContain(secret);
        }
    }

    @Test
    void e5_3_e5_3a_rejectedWithAndWithoutTellingTheDonor_neverAnAmount() {
        Staff owner = owner();
        Reported told = guestReport("HELP-904", 9999, "en");
        assertThat(owner.browser().post(path(told, "/reject"), body(map("reason", "not_received"))).status()).isEqualTo(200);
        Reported silent = guestReport("HELP-901", 7777, "en");
        assertThat(owner.browser().post(path(silent, "/reject"), body(map("reason", "duplicate", "notifyDonor", false))).status()).isEqualTo(200);
        afterTheHold();
        List<Mail> mails = MailCatcher.to(GUEST);
        assertThat(mails).hasSize(1);
        Mail mail = mails.get(0);
        assertThat(mail.subject()).contains(told.reference());
        assertThat(mail.text()).contains("We found no matching payment.").contains("(HELP-904)")
                .doesNotContain("99.99").doesNotContain("$").doesNotContain("9,999");
        assertThat(count("select count(*) from audit_event where event_type = 'donation.rejected' and details ->> 'notify_donor' = 'false'"))
                .isEqualTo(1);
    }

    @Test
    void e5_3_refundAndReversal_emailTheRecordedAmounts() {
        Staff owner = owner();
        Reported gift = guestReport("HELP-904", 5000, "en");
        confirm(owner, gift, "HELP-904", 5000);
        afterTheHold();
        MailCatcher.clear();
        assertThat(post(owner.browser(), path(gift, "/refunds"), body(map("amount", 2000, "refundedOn", TODAY, "note", "Asked back.")), key())
                .status()).isEqualTo(200);
        afterTheHold();
        Mail refund = MailCatcher.newest(GUEST);
        assertThat(refund.text()).contains("Refunded: " + org.apvgakasinay.support.Xof.en("2,000")).contains("Still counted: " + org.apvgakasinay.support.Xof.en("3,000"));
        MailCatcher.clear();
        assertThat(post(owner.browser(), path(gift, "/reversals"), body(map("amount", 1000, "reason", "wrong_amount", "note", "Typo.")), key())
                .status()).isEqualTo(200);
        afterTheHold();
        Mail reversal = MailCatcher.newest(GUEST);
        assertThat(reversal.text()).contains("Still counted: " + org.apvgakasinay.support.Xof.en("2,000")).contains("No money was moved").doesNotContain("Typo").doesNotContain("wrong_amount");
    }

    @Test
    void e5_4_aReversalFollowedByItsReEntry_oneEmailAboutTheReEntry() {
        Staff owner = owner();
        Reported gift = guestReport("HELP-904", 5000, "en");
        String original = confirm(owner, gift, "HELP-904", 5000).get("id").asText();
        afterTheHold();
        MailCatcher.clear();
        assertThat(post(owner.browser(), "/api/admin/donations/" + original + "/reversals",
                body(map("amount", 5000, "reason", "wrong_case", "note", "Wrong case.")), key()).status()).isEqualTo(200);
        advance(Duration.ofMinutes(3));
        Map<String, Object> entry = map("caseCode", "FUND", "amount", 5000, "receivedOn", TODAY, "method", map("id", "zelle"),
                "payerName", "Sample Donor", "display", map("mode", "anonymous"), "note", "Replaces it.", "reentryOf", original);
        assertThat(post(owner.browser(), "/api/admin/donations", body(entry), key()).status()).isEqualTo(201);
        afterTheHold();
        List<Mail> mails = MailCatcher.to(GUEST);
        assertThat(mails).hasSize(1);
        assertThat(mails.get(0).text()).contains("general fund").contains("Fund: General fund").contains(ORIGIN + "/fund")
                .doesNotContain("HELP-904").doesNotContain("family");
    }

    @Test
    void e5_5_aRejectionReopenedAtOnce_noEmail() {
        Staff owner = owner();
        Reported gift = guestReport("HELP-904", 5000, "en");
        owner.browser().post(path(gift, "/reject"), body(map("reason", "not_received")));
        advance(Duration.ofMinutes(2));
        assertThat(owner.browser().postEmpty(path(gift, "/reopen")).status()).isEqualTo(200);
        afterTheHold();
        assertThat(MailCatcher.to(GUEST)).isEmpty();
    }

    /** E7 of the email review: a reversal and its re-entry in the same instant behave as two a moment apart, one email. */
    @Test
    void e5_4a_aReversalAndItsReEntryInTheSameInstant_oneEmailAboutTheReEntry() {
        Staff owner = owner();
        Reported gift = guestReport("HELP-904", 5000, "en");
        String original = confirm(owner, gift, "HELP-904", 5000).get("id").asText();
        afterTheHold();
        MailCatcher.clear();
        assertThat(post(owner.browser(), "/api/admin/donations/" + original + "/reversals",
                body(map("amount", 5000, "reason", "wrong_case", "note", "Wrong case.")), key()).status()).isEqualTo(200);
        Map<String, Object> entry = map("caseCode", "FUND", "amount", 6500, "receivedOn", TODAY, "method", map("id", "zelle"),
                "payerName", "Sample Donor", "display", map("mode", "anonymous"), "note", "Replaces it.", "reentryOf", original);
        assertThat(post(owner.browser(), "/api/admin/donations", body(entry), key()).status()).isEqualTo(201);
        assertThat(count("select count(distinct created_at) from gift_email_event where kind in ('reversed', 'reentered')")).isEqualTo(1);
        afterTheHold();
        List<Mail> mails = MailCatcher.to(GUEST);
        assertThat(mails).hasSize(1);
        assertThat(mails.get(0).text()).contains(org.apvgakasinay.support.Xof.en("6,500")).contains("Fund: General fund").doesNotContain("No money was moved");
    }

    /** E7 of the email review: a rejection reopened in the same instant sends nothing, as one reopened two minutes later. */
    @Test
    void e5_5a_aRejectionReopenedInTheSameInstant_noEmail() {
        Staff owner = owner();
        Reported gift = guestReport("HELP-904", 5000, "en");
        assertThat(owner.browser().post(path(gift, "/reject"), body(map("reason", "not_received"))).status()).isEqualTo(200);
        assertThat(owner.browser().postEmpty(path(gift, "/reopen")).status()).isEqualTo(200);
        assertThat(count("select count(distinct created_at) from gift_email_event")).isEqualTo(1);
        afterTheHold();
        assertThat(MailCatcher.to(GUEST)).isEmpty();
    }

    @Autowired
    private org.apvgakasinay.identity.internal.email.OutboxCipher cipher;

    @Autowired
    private org.apvgakasinay.identity.internal.email.EmailSettings emailSettings;

    @Autowired
    private org.apvgakasinay.audit.AuditService audit;

    @Autowired
    private org.apvgakasinay.identity.GiftNames giftNames;

    /**
     * E6 of the email review, contract/email.md 10: a gift email the mail server refuses for good
     * is abandoned and recorded in the audit log with the gift and the kind, never the address.
     */
    @Test
    void e5_15_aGiftEmailRefusedForGood_isAbandonedAndAudited_withoutTheAddress() {
        Staff owner = owner();
        Reported gift = guestReport("HELP-904", 5000, "en");
        confirm(owner, gift, "HELP-904", 5000);
        advance(Duration.ofMinutes(10).plusSeconds(1));
        giftEmails.handleDue();
        org.apvgakasinay.identity.internal.email.SmtpTransport refusing = new org.apvgakasinay.identity.internal.email.SmtpTransport(emailSettings) {
            @Override
            public Result send(jakarta.mail.internet.MimeMessage message) {
                return Result.PERMANENT;
            }
        };
        new org.apvgakasinay.identity.internal.email.OutboxWorker(jdbc, transactions, cipher, refusing, emailSettings, clock::now, audit, giftNames,
                null).sendDue();
        assertThat(count("select count(*) from email_outbox where abandon_reason = 'permanent_failure' and kind = 'gift_confirmed'")).isEqualTo(1);
        // R3 of the re-check: the gift by its public identifier, as every gift audit record has it.
        String publicId = jdbc.sql("select public_id from donation where reference = :reference").param("reference", gift.reference())
                .query(String.class).single();
        assertThat(publicId).startsWith("don_");
        assertThat(count("select count(*) from audit_event where event_type = 'email.abandoned' and outcome = 'failure'"
                + " and details ->> 'kind' = 'gift_confirmed' and details ->> 'reason' = 'permanent_failure' and details ->> 'gift' = '" + publicId + "'"))
                .isEqualTo(1);
        assertThat(jdbc.sql("select details::text from audit_event where event_type = 'email.abandoned'").query(String.class).single())
                .doesNotContain("@").doesNotContain("quillon");
        assertThat(MailCatcher.to(GUEST)).isEmpty();
    }

    @Test
    void e5_6_e5_7_noAddressNoEmail_andASignedInReportMayNotCarryOne() {
        Staff owner = owner();
        Reported plain = report("HELP-904", 5000, details());
        confirm(owner, plain, "HELP-904", 5000);
        afterTheHold();
        // No gift email. The only messages are the owner's security notices of the operator's changes to zelle
        // (contract/super-administration.md 5.1, D10).
        assertThat(MailCatcher.all().stream().map(Mail::subject).toList())
                .containsExactlyInAnyOrder("Payment method Zelle created", "New recipient details for Zelle", "Zelle offered to donors");
        assertThat(MailCatcher.to(owner.email())).hasSize(3);

        Browser donor = donor("signed.in.giver@example.org");
        Map<String, Object> report = new java.util.LinkedHashMap<>(reportOf("HELP-904", 5000, details()));
        report.put("updatesEmail", GUEST);
        assertFieldError(post(donor, "/api/donations", body(report), key()), "updatesEmail", "invalid_value");
    }

    @Test
    void e5_8_anAccountsGift_toItsProvedAddress_unlessItTurnedThemOff() {
        String email = "signed.in.giver@example.org";
        Browser donor = donor(email);
        Staff owner = owner();
        Reported first = reported(post(donor, "/api/donations", body(reportOf("HELP-904", 5000, details())), key()));
        confirm(owner, first, "HELP-904", 5000);
        afterTheHold();
        Mail mail = MailCatcher.newest(email);
        assertThat(mail.text()).contains(ORIGIN + "/account/gifts").contains("Manage email preferences").contains(ORIGIN + "/account")
                .doesNotContain("/email/opt-out").doesNotContain("/track");

        MailCatcher.clear();
        assertThat(donor.post("/api/me/email-preferences", "{\"giftEmails\":false}").json().get("giftEmails").asBoolean()).isFalse();
        assertThat(donor.get("/api/me/email-preferences").json().get("giftEmails").asBoolean()).isFalse();
        Reported second = reported(post(donor, "/api/donations", body(reportOf("HELP-904", 3000, details())), key()));
        confirm(owner, second, "HELP-904", 3000);
        afterTheHold();
        assertThat(MailCatcher.to(email)).isEmpty();

        donor.post("/api/me/email-preferences", "{\"giftEmails\":true}");
        jdbc.sql("update account set email_verified = false where email_normalized = :email").param("email", email).update();
        Reported third = reported(post(donor, "/api/donations", body(reportOf("HELP-904", 2000, details())), key()));
        confirm(owner, third, "HELP-904", 2000);
        afterTheHold();
        assertThat(MailCatcher.to(email)).isEmpty();
    }

    @Test
    void e5_9_aClaimedGuestGift_goesToTheAccount_andTheGuestAddressIsErased() {
        Reported gift = guestReport("HELP-904", 5000, "en");
        String email = "claiming.donor@example.org";
        Browser donor = donor(email);
        assertThat(donor.post("/api/me/donations/claim", body(map("trackingCode", gift.trackingCode()))).status()).isEqualTo(200);
        assertThat(count("select count(*) from donation where updates_email is not null")).isZero();
        confirm(owner(), gift, "HELP-904", 5000);
        afterTheHold();
        assertThat(MailCatcher.to(GUEST)).isEmpty();
        assertThat(MailCatcher.newest(email).subject()).startsWith("Your donation is confirmed");
    }

    @Test
    void e5_10_aGuestsOptOutStopsEveryGiftEmailToTheAddress_forGood() {
        Staff owner = owner();
        Reported first = guestReport("HELP-904", 5000, "en");
        confirm(owner, first, "HELP-904", 5000);
        afterTheHold();
        String token = MailCatcher.newest(GUEST).token("/email/opt-out");
        Browser visitor = visitor();
        assertThat(visitor.post("/api/email/opt-out", body(map("token", token))).status()).isEqualTo(204);
        assertThat(visitor.post("/api/email/opt-out", body(map("token", token))).status()).isEqualTo(204);
        assertThat(count("select count(*) from email_suppression")).isEqualTo(1);
        // R3 of the re-check: the audit record names the gift by its public identifier, never its database number.
        String publicId = jdbc.sql("select public_id from donation where reference = :reference").param("reference", first.reference())
                .query(String.class).single();
        assertThat(jdbc.sql("select details ->> 'gift' from audit_event where event_type = 'email.opt_out' and outcome = 'success'")
                .query(String.class).list()).containsExactly(publicId, publicId);
        MailCatcher.clear();
        Reported second = guestReport("HELP-901", 3000, "fr");
        confirm(owner, second, "HELP-901", 3000);
        assertThat(post(owner.browser(), path(first, "/refunds"), body(map("amount", 1000, "refundedOn", TODAY, "note", "Back.")), key())
                .status()).isEqualTo(200);
        afterTheHold();
        assertThat(MailCatcher.to(GUEST)).isEmpty();
    }

    @Test
    void theReviewDetailShowsTheGuestAddressOnlyWhenOneIsSet() {
        Staff owner = owner();
        Reported asked = guestReport("HELP-904", 5000, "en");
        Browser.Answer withAddress = owner.browser().get(path(asked, ""));
        assertThat(withAddress.json().get("updatesEmail").asText()).isEqualTo(GUEST);
        Reported plain = report("HELP-904", 5000, details());
        assertThat(owner.browser().get(path(plain, "")).json().has("updatesEmail")).isFalse();
    }

    @Test
    void e5_11_listUnsubscribeCarriesTheOptOutLink() {
        Reported gift = guestReport("HELP-904", 5000, "en");
        confirm(owner(), gift, "HELP-904", 5000);
        afterTheHold();
        Mail mail = MailCatcher.newest(GUEST);
        assertThat(MailCatcher.raw(mail.id())).contains("List-Unsubscribe: <" + ORIGIN + "/email/opt-out#");
    }

    @Test
    void e5_12_fiveGiftEmailsADayToOneGuestAddress_theSixthWaits() {
        Staff owner = owner();
        for (int i = 0; i < 6; i++) {
            Reported gift = guestReport("HELP-904", 1000 + i, "en");
            confirm(owner, gift, "HELP-904", 1000 + i);
        }
        afterTheHold();
        assertThat(MailCatcher.to(GUEST)).hasSize(5);
        assertThat(count("select count(*) from gift_email_event where handled_at is null")).isEqualTo(1);
        advance(Duration.ofDays(1).plusMinutes(1));
        giftEmails.handleDue();
        outboxWorker.sendDue();
        assertThat(MailCatcher.to(GUEST)).hasSize(6);
    }

    @Test
    void e5_13_inTheLanguageOfTheReport() {
        Reported gift = guestReport("HELP-904", 5000, "fr-FR,fr;q=0.9");
        confirm(owner(), gift, "HELP-904", 5000);
        afterTheHold();
        Mail mail = MailCatcher.newest(GUEST);
        assertThat(mail.subject()).isEqualTo("Votre don est confirmé · " + gift.reference());
        assertThat(mail.text()).contains("Voir le cas").contains("Ne plus recevoir d'e-mails sur les dons").doesNotContain("Dossier");
        assertThat(MailCatcher.raw(mail.id())).contains("Content-Language: fr");
    }

    @Test
    void e5_14_afterErasureNoMoreEmail_andTheOptOutLinkIsDead() {
        Staff owner = owner();
        Reported gift = guestReport("HELP-904", 5000, "en");
        confirm(owner, gift, "HELP-904", 5000);
        afterTheHold();
        String token = MailCatcher.newest(GUEST).token("/email/opt-out");
        long id = jdbc.sql("select id from donation where reference = :r").param("r", gift.reference()).query(Long.class).single();
        jdbc.sql("update donation set decided_at = decided_at - interval '25 months' where id = :id").param("id", id).update();
        assertThat(retention.erasePrivateDetails(id)).isTrue();
        assertThat(count("select count(*) from donation where updates_email is not null")).isZero();
        assertError(visitor().post("/api/email/opt-out", body(map("token", token))), 400, "credential_invalid");
    }

    @Autowired
    private org.apvgakasinay.donations.internal.Retention retention;
}
