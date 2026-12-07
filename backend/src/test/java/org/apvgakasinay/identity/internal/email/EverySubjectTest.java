package org.apvgakasinay.identity.internal.email;

import static org.apvgakasinay.identity.internal.email.EncodedWordsTest.decodedOnce;
import static org.apvgakasinay.identity.internal.email.EncodedWordsTest.header;
import static org.apvgakasinay.identity.internal.email.EncodedWordsTest.raw;
import static org.apvgakasinay.identity.internal.email.EncodedWordsTest.wellFormed;
import static org.assertj.core.api.Assertions.assertThat;

import jakarta.mail.internet.MimeMessage;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import org.apvgakasinay.identity.CaseMail;
import org.apvgakasinay.identity.ContactMail;
import org.apvgakasinay.identity.GiftMail;
import org.apvgakasinay.identity.SuperAdminMail;
import org.apvgakasinay.shared.Language;
import org.junit.jupiter.api.Test;

/**
 * Every message the site sends, in English and French, has one Subject path since the M8 cleanup:
 * RFC 2047 encoded words, plain ASCII included, each word whole characters and at most 75
 * characters, every line within 76 (SmtpTransport, EncodedWords). Text typed by staff that looks
 * like an encoded word, a case title, a staff display name, a payment method's name, reads as typed
 * once a mail program decodes the header; what each subject says does not change.
 */
class EverySubjectTest {

    private static final String ORIGIN = "https://www.apv.life";
    private static final LocalDate DAY = LocalDate.of(2026, 12, 1);

    /** What a mail program would show if it decoded the typed text itself. */
    private static final String HIDDEN = "Olive Owner (staff)";
    /** Typed as a B-encoded word: decoded, it would read "Olive Owner (staff)". */
    private static final String TYPED_B = "=?UTF-8?B?" + Base64.getEncoder().encodeToString(HIDDEN.getBytes(StandardCharsets.UTF_8)) + "?=";
    /** Typed as a Q-encoded word: decoded, it would hold a direction override and an accented letter. */
    private static final String TYPED_Q = "=?utf-8?q?Frais_=E2=80=AE_pay=C3=A9s?=";
    private static final String OVERRIDE = Character.toString(0x202E);

    /** A French title of the longest kind (titles are 4 to 90 characters). */
    private static final String LONG_TITLE_FR = "Frais de scolarité, uniformes et fournitures pour les trois enfants d'Aïcha à Niamey, 2027";

    /** One message to check: its name, the message, and the typed text its subject must carry (or null). */
    private record Kind(String name, EmailMessage message, String typed) {
    }

    private static CaseMail.CaseCard card(String titleEn, String titleFr) {
        return new CaseMail.CaseCard(1L, "HELP-904", titleEn, titleFr, "Fees.", "Frais.", "Education", "Éducation", 720000L, null, 720000L, 3);
    }

    /** Every kind of message, in one language, with typed text wherever a subject carries it. */
    private static List<Kind> every(Language language, String titleEn, String titleFr, String person, String methodName) {
        String title = language == Language.FR ? titleFr : titleEn;
        List<Kind> all = new ArrayList<>();
        Wording wording = new Wording(ORIGIN);
        String optOut = ORIGIN + "/email/opt-out#SyntheticTokenForTestsOnly00000000000000000";
        for (GiftMail.Kind kind : GiftMail.Kind.values()) {
            for (String code : List.of("HELP-904", "FUND")) {
                boolean correction = kind == GiftMail.Kind.REFUNDED || kind == GiftMail.Kind.REVERSED;
                GiftMail.Gift gift = new GiftMail.Gift(1, kind, "7K4M-2QXD", code, titleEn, titleFr, 50000, correction ? 20000L : null,
                        correction ? 30000L : null, "XOF", kind == GiftMail.Kind.REJECTED ? "not_received" : null, DAY);
                all.add(new Kind("gift " + kind + " " + code + " account", wording.gift(gift, language, Wording.Recipient.ofAccount()), null));
                all.add(new Kind("gift " + kind + " " + code + " guest", wording.gift(gift, language, Wording.Recipient.ofGuest(optOut)), null));
            }
        }
        String link = ORIGIN + "/auth/verify-email#SyntheticTokenForTestsOnly00000000000000000";
        all.add(new Kind("sign-up", wording.confirmSignUp(language, link), null));
        all.add(new Kind("already registered, donor", wording.alreadyRegistered(language, true), null));
        all.add(new Kind("already registered, staff", wording.alreadyRegistered(language, false), null));
        all.add(new Kind("password reset link", wording.resetPassword(language, link), null));
        all.add(new Kind("staff reset", wording.staffReset(language), null));
        all.add(new Kind("confirm a new address", wording.confirmNewAddress(language, link), null));
        all.add(new Kind("prove the address", wording.proveAddress(language, link), null));
        all.add(new Kind("password changed", wording.passwordChanged(language, DAY), null));
        all.add(new Kind("password reset", wording.passwordReset(language, DAY), null));
        all.add(new Kind("address changed", wording.addressChanged(language, DAY, EmailFormats.masked("new.address@example.org")), null));
        all.add(new Kind("account deleted", wording.accountDeleted(language, DAY), null));
        all.add(new Kind("test", wording.test(language), null));

        CaseWording cases = new CaseWording(ORIGIN);
        CaseMail.CaseCard card = card(titleEn, titleFr);
        CaseWording.Gifts own = CaseWording.Gifts.fcfa(50000);
        CaseWording.Footer footer = new CaseWording.Footer(true, null);
        all.add(new Kind("new case", cases.newCase(language, "Sample Person", card, null), title));
        all.add(new Kind("collection ended, goal reached", cases.collectionEnded(language, "Sample Person", card, true, own, footer), title));
        all.add(new Kind("collection ended", cases.collectionEnded(language, "Sample Person", card, false, own, footer), title));
        all.add(new Kind("help delivered", cases.helpDelivered(language, "Sample Person", card, own, null, null, null, footer, 720000, null), title));
        all.add(new Kind("disbursement recorded", cases.disbursementRecorded(language,
                new CaseMail.DisbursementNotice(1L, "HELP-904", titleEn, titleFr, 1L, 720000L, DAY, "cash", person)), null));
        all.add(new Kind("review waiting", cases.reviewWaiting(language, card, person), null));
        all.add(new Kind("review approved", cases.reviewApproved(language, card), null));
        all.add(new Kind("review sent back", cases.reviewSentBack(language, card, "Please add the school's name."), null));

        SuperAdminWording admins = new SuperAdminWording(ORIGIN, Instant.parse("2026-12-01T12:00:00Z"), ZoneId.of("Africa/Niamey"));
        SuperAdminMail.Method method = new SuperAdminMail.Method("wave_money", methodName, methodName);
        SuperAdminMail.Method other = new SuperAdminMail.Method("orange_money", "Orange Money", "Orange Money");
        SuperAdminMail.Details details = new SuperAdminMail.Details(2, List.of(new SuperAdminMail.Field("Send to", "Envoyer à", "+227 90 00 00 02")));
        for (String who : new String[] {person, null}) {
            String by = who == null ? " (operator)" : "";
            all.add(new Kind("method created" + by, admins.methodCreated(language, who, method, "XOF"), methodName));
            all.add(new Kind("method renamed" + by, admins.methodRenamed(language, who, other, method), null));
            all.add(new Kind("methods reordered" + by, admins.methodsReordered(language, who, List.of(method, other)), null));
            all.add(new Kind("currency changed" + by, admins.currencyChanged(language, who, method, "XOF", "USD"), methodName));
            all.add(new Kind("details published" + by, admins.detailsPublished(language, who, method, details, null), methodName));
            all.add(new Kind("method activated" + by, admins.methodActivated(language, who, method,
                    new SuperAdminMail.Attestation("Sample Checker", DAY, null)), methodName));
            all.add(new Kind("method deactivated" + by, admins.methodDeactivated(language, who, method), methodName));
        }
        all.add(new Kind("super administrator added", admins.staffAdded(language, null, person, "sample.staff@example.org", true, false), person));
        all.add(new Kind("administrator added", admins.staffAdded(language, "Sample Owner", person, "sample.staff@example.org", false, true), person));
        all.add(new Kind("staff activated", admins.staffActivated(language, person, false), person));
        all.add(new Kind("super administrator activated", admins.staffActivated(language, person, true), person));
        all.add(new Kind("activation link issued", admins.activationLinkIssued(language, "Sample Owner", person), person));
        all.add(new Kind("password reset issued", admins.linkIssued(language, "Sample Owner", person, false, "called the number on file", false), person));
        all.add(new Kind("access recovery issued", admins.linkIssued(language, null, person, true, "video call, face known", true), person));
        all.add(new Kind("can record help handed over", admins.canDisburseChanged(language, "Sample Owner", person, true), person));
        all.add(new Kind("can no longer record help handed over", admins.canDisburseChanged(language, "Sample Owner", person, false), person));
        all.add(new Kind("account enabled", admins.enabledChanged(language, "Sample Owner", person, true, false), person));
        all.add(new Kind("account disabled", admins.enabledChanged(language, "Sample Owner", person, false, false), person));
        all.add(new Kind("your permission changed", admins.yourCanDisburseChanged(language, person, true), null));
        all.add(new Kind("your account enabled", admins.yourAccountEnabled(language, person), null));
        all.add(new Kind("your reset link issued", admins.yourLinkIssued(language, person, false), null));
        all.add(new Kind("your recovery link issued", admins.yourLinkIssued(language, person, true), null));

        ContactWording contact = new ContactWording(ORIGIN);
        all.add(new Kind("organisers' copy", contact.organisersCopy(language, new ContactMail.Copy(person, "sample.sender@example.org", "case",
                null, "How are the cases on the site chosen?", language.tag(), null)), person));
        return all;
    }

    /** Builds each message as it is sent; returns what is wrong, by kind, never a message's text. */
    private static List<String> check(List<Kind> kinds, Language language) throws Exception {
        SmtpTransport transport = new SmtpTransport(new EmailSettings(EmailSettingsTest.production()));
        List<String> wrong = new ArrayList<>();
        for (Kind kind : kinds) {
            String name = language.tag() + " " + kind.name();
            String subject = kind.message().subject();
            String replyTo = kind.name().equals("organisers' copy") ? "sample.sender@example.org" : null;
            MimeMessage message = transport.build("someone@example.org", "<m@apv.life>",
                    new OutboxCipher.Rendered(language.tag(), subject, "text", "<p>html</p>", "", null, null, replyTo),
                    Instant.parse("2026-12-01T12:00:00Z"));
            String raw = raw(message);
            String header = header(raw, "Subject");
            try {
                wellFormed("Subject", header);
            } catch (AssertionError badly) {
                wrong.add(name + ": not well formed");
                continue;
            }
            String shown = decodedOnce(header);
            if (!shown.equals(subject)) {
                wrong.add(name + ": decodes to something else than the subject");
            }
            if (!message.getSubject().equals(subject)) {
                wrong.add(name + ": the library reads something else than the subject");
            }
            if (kind.typed() != null && !shown.contains(kind.typed())) {
                wrong.add(name + ": the typed text is not in the subject as typed");
            }
            if (shown.contains(HIDDEN) || shown.contains(OVERRIDE)) {
                wrong.add(name + ": shows what the typed text hides");
            }
            String headers = raw.substring(0, raw.indexOf("\r\n\r\n"));
            if (headers.contains(TYPED_B) || headers.contains(TYPED_Q)) {
                wrong.add(name + ": typed text in a header as it is");
            }
        }
        return wrong;
    }

    @Test
    void aTitleAStaffNameAndAMethodNameTypedAsEncodedWordsReadAsTypedInEveryKind() throws Exception {
        for (Language language : Language.values()) {
            List<Kind> kinds = every(language, TYPED_B, TYPED_Q, TYPED_B, TYPED_B);
            assertThat(check(kinds, language)).as(language.tag()).isEmpty();
            // The kinds whose subject carries typed text: four case emails, eleven staff emails, five
            // payment-method emails twice (by a person, by the operator), the organisers' copy.
            assertThat(kinds.stream().filter(kind -> kind.typed() != null).count()).isEqualTo(4 + 11 + 10 + 1);
        }
    }

    @Test
    void aPlainSubjectDecodesToItselfInEveryKind() throws Exception {
        for (Language language : Language.values()) {
            List<Kind> kinds = every(language, "School fees for a family", "Frais de scolarité pour une famille", "Sample Helper", "Wave");
            assertThat(check(kinds, language)).as(language.tag()).isEmpty();
            assertThat(kinds).hasSizeGreaterThan(60);
        }
        // An ASCII subject: one encoded word, nothing else on the line.
        SmtpTransport transport = new SmtpTransport(new EmailSettings(EmailSettingsTest.production()));
        EmailMessage reset = new Wording(ORIGIN).staffReset(Language.EN);
        MimeMessage message = transport.build("someone@example.org", "<m@apv.life>",
                new OutboxCipher.Rendered("en", reset.subject(), "text", "<p>html</p>", ""), Instant.parse("2026-12-01T12:00:00Z"));
        String header = header(raw(message), "Subject");
        assertThat(header).startsWith("=?UTF-8?Q?").endsWith("?=").doesNotContain("\r\n");
        assertThat(decodedOnce(header)).isEqualTo(reset.subject());
    }

    @Test
    void aLongFrenchSubjectIsFoldedWithinTheLimits() throws Exception {
        assertThat(LONG_TITLE_FR.codePointCount(0, LONG_TITLE_FR.length())).isEqualTo(90);
        List<Kind> kinds = every(Language.FR, "School fees, uniforms and supplies for Aicha's three children in Niamey, for the 2027 year",
                LONG_TITLE_FR, "Marie-Thérèse Éléonore Bénédicte Hélène Zoé Françoise Désirée Noëlle d'Arçonvill", "Wave Money Niger (Aïcha)");
        assertThat(check(kinds, Language.FR)).isEmpty();
        EmailMessage ended = kinds.stream().filter(kind -> kind.name().equals("collection ended")).findFirst().orElseThrow().message();
        assertThat(ended.subject()).isEqualTo("Merci : la collecte pour " + LONG_TITLE_FR + " est terminée");
        SmtpTransport transport = new SmtpTransport(new EmailSettings(EmailSettingsTest.production()));
        MimeMessage message = transport.build("someone@example.org", "<m@apv.life>",
                new OutboxCipher.Rendered("fr", ended.subject(), "text", "<p>html</p>", ""), Instant.parse("2026-12-01T12:00:00Z"));
        String header = header(raw(message), "Subject");
        // Folded over several lines, each within 76, each word within 75 and of whole characters.
        assertThat(header.split("\r\n").length).isGreaterThanOrEqualTo(3);
        wellFormed("Subject", header);
        assertThat(decodedOnce(header)).isEqualTo(ended.subject());
    }
}
