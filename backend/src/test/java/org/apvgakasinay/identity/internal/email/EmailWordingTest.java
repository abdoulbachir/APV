package org.apvgakasinay.identity.internal.email;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.apvgakasinay.identity.CaseMail;
import org.apvgakasinay.identity.GiftMail;
import org.apvgakasinay.shared.Language;
import org.junit.jupiter.api.Test;

/**
 * The confirmed-gift email of contract/email.md 6.5 in its eight combinations, word for word, and
 * the rules every email keeps: nothing typed by an unproved requester, no tracking code, no link
 * outside the configured origin, every value escaped, the same words in both parts.
 */
class EmailWordingTest {

    static final String ORIGIN = "https://www.apv.life";
    static final String REPLY_TO = "info@apv.life";
    static final Wording WORDING = new Wording(ORIGIN);
    static final String OPT_OUT = ORIGIN + "/email/opt-out#Vb8qT2xK9mR4wZ7nP1cL6yH3sD0fJ5gA8eU2iO7tQ4k";

    static GiftMail.Gift confirmed(String caseCode) {
        return new GiftMail.Gift(1, GiftMail.Kind.CONFIRMED, "7K4M-2QXD", caseCode, "School fees for Amina", "Frais de scolarité pour Amina",
                5000, null, null, "USD", null, LocalDate.of(2026, 12, 1));
    }

    static Wording.Recipient recipient(boolean account) {
        return account ? Wording.Recipient.ofAccount() : Wording.Recipient.ofGuest(OPT_OUT);
    }

    @Test
    void theEightCombinationsCarryTheApprovedWording() {
        for (boolean fund : new boolean[] {false, true}) {
            for (boolean account : new boolean[] {true, false}) {
                for (Language language : Language.values()) {
                    EmailMessage message = WORDING.gift(confirmed(fund ? "FUND" : "HELP-014"), language, recipient(account));
                    String text = EmailLayout.text(message, ORIGIN, REPLY_TO);
                    String html = EmailLayout.html(message, ORIGIN, REPLY_TO);
                    String what = (fund ? "fund" : "case") + "/" + (account ? "account" : "guest") + "/" + language;
                    boolean fr = language == Language.FR;

                    assertThat(message.heading()).as(what).isEqualTo(fr ? "Votre don est confirmé" : "Your donation is confirmed");
                    String paragraph = fund
                            ? (fr ? "Merci pour votre générosité. Votre don de " + money("50", fr) + " a été confirmé. Grâce à notre fonds général, votre contribution permettra de soutenir les parents vulnérables et leurs familles."
                                  : "Thank you for your generosity. We have confirmed your donation of $50. Your contribution will help support vulnerable parents and their families through our general fund.")
                            : (fr ? "Merci pour votre générosité. Votre don de " + money("50", fr) + " a été confirmé et contribue désormais à l'objectif de collecte de la famille."
                                  : "Thank you for your generosity. We have confirmed your donation of $50. Your contribution is now counted toward the family's fundraising goal.");
                    assertThat(message.paragraphs()).as(what).containsExactly(paragraph);
                    assertThat(message.notice()).as(what).isEqualTo(fr
                            ? "Ce message confirme votre don. Il ne constitue pas un reçu fiscal. Les dons à APV-GAKASINAY ne sont pas déductibles fiscalement."
                            : "This email confirms your contribution. It is not a tax receipt. Contributions to APV-GAKASINAY are not tax-deductible.");

                    List<String> labels = message.panel().stream().map(EmailMessage.Row::label).toList();
                    assertThat(labels).as(what).containsExactly(fr ? "Montant" : "Amount", fr ? "Référence" : "Reference",
                            fund ? (fr ? "Fonds" : "Fund") : (fr ? "Cas" : "Case"), fr ? "Confirmé le" : "Confirmed on");
                    assertThat(message.panel().get(0).prominent()).isTrue();
                    assertThat(message.panel().get(1).value()).isEqualTo("7K4M-2QXD");
                    assertThat(message.panel().get(2).value()).isEqualTo(fund ? (fr ? "Fonds général" : "General fund")
                            : (fr ? "Frais de scolarité pour Amina (HELP-014)" : "School fees for Amina (HELP-014)"));
                    assertThat(message.panel().get(3).value()).isEqualTo(fr ? "1 décembre 2026" : "December 1, 2026");

                    assertThat(message.primary()).as(what).isEqualTo(fund
                            ? new EmailMessage.Action(fr ? "Voir le fonds général" : "View the general fund", ORIGIN + "/fund")
                            : new EmailMessage.Action(fr ? "Voir le cas" : "View the case", ORIGIN + "/cases/HELP-014"));
                    assertThat(message.secondary()).as(what).isEqualTo(account
                            ? new EmailMessage.Action(fr ? "Suivre mes dons" : "Track your donations", ORIGIN + "/account/gifts")
                            : new EmailMessage.Action(fr ? "Suivre ce don" : "Track this donation", ORIGIN + "/track"));
                    assertThat(message.footerLink()).as(what).isEqualTo(account
                            ? new EmailMessage.Action(fr ? "Gérer mes préférences de notification" : "Manage email preferences", ORIGIN + "/account")
                            : new EmailMessage.Action(fr ? "Ne plus recevoir d'e-mails sur les dons" : "Stop gift emails to this address", OPT_OUT));

                    // A fund email never names a case, a family or a goal; a guest email never links to an account page.
                    if (fund) {
                        assertThat(text + html).as(what).doesNotContain("HELP-014").doesNotContain("Amina").doesNotContain("famil" + "y's")
                                .doesNotContain("goal").doesNotContain("objectif").doesNotContain("/cases/");
                    }
                    if (!account) {
                        assertThat(text + html).as(what).doesNotContain("/account");
                    } else {
                        assertThat(text + html).as(what).doesNotContain("/email/opt-out");
                    }
                    assertThat(text + html).as(what).doesNotContain("Dossier").doesNotContain("dossier");
                    sameWords(message, text, html);
                }
            }
        }
    }

    private static String money(String amount, boolean fr) {
        return EmailFormats.money(Long.parseLong(amount) * 100, "USD", fr ? Language.FR : Language.EN);
    }

    /** Every word shown in the HTML part is in the plain text part, in the same order. */
    static void sameWords(EmailMessage message, String text, String html) {
        List<String> parts = new ArrayList<>();
        parts.add(message.heading());
        parts.addAll(message.paragraphs());
        message.panel().forEach(row -> {
            parts.add(row.label());
            parts.add(row.value());
        });
        for (EmailMessage.Action action : new EmailMessage.Action[] {message.primary(), message.secondary()}) {
            if (action != null) {
                parts.add(action.label());
                if (action == message.primary() && message.actionNote() != null) {
                    parts.add(message.actionNote());
                }
                // The address is written out in the plain text and is the link's target in the HTML.
                assertThat(text).contains(action.url());
                assertThat(html).contains("href=\"" + EmailLayout.escape(action.url()) + "\"");
            }
        }
        if (message.notice() != null) {
            parts.add(message.notice());
        }
        parts.add(EmailLayout.SLOGAN);
        parts.add(EmailLayout.mission(message.language()));
        parts.add(EmailLayout.contact(message.language(), REPLY_TO));
        if (message.footerLink() != null) {
            parts.add(message.footerLink().label());
        }
        int textAt = 0;
        int htmlAt = 0;
        for (String part : parts) {
            int inText = text.indexOf(part, textAt);
            int inHtml = html.indexOf(EmailLayout.escape(part), htmlAt);
            assertThat(inText).as("in the plain text, in order: " + part).isGreaterThanOrEqualTo(0);
            assertThat(inHtml).as("in the HTML, in order: " + part).isGreaterThanOrEqualTo(0);
            textAt = inText;
            htmlAt = inHtml;
        }
    }

    @Test
    void theSignUpEmailCarriesTheOwnersApprovedEnglishWording() {
        EmailMessage message = WORDING.confirmSignUp(Language.EN, ORIGIN + "/auth/verify-email#tok");
        assertThat(message.subject()).isEqualTo("Complete your APV registration");
        assertThat(message.preview()).isEqualTo("Verify your email address and join the APV community.");
        assertThat(message.heading()).isEqualTo("Welcome to APV");
        assertThat(message.paragraphs()).containsExactly("Thank you for your interest in joining our community.",
                "You're one step away from creating your account and becoming part of a community dedicated to helping vulnerable parents and their families in Niger.");
        assertThat(message.primary()).isEqualTo(new EmailMessage.Action("Complete my registration", ORIGIN + "/auth/verify-email#tok"));
        assertThat(message.actionNote()).isEqualTo("For your security, this link expires in 24 hours.");
        assertThat(message.notice()).isEqualTo("If you did not request to create an APV account, you can safely ignore this email. No account will be created.");
        assertThat(message.footerLink()).isNull();
        // Owner decision of 2026-12-01: an envelope, U+2709 with U+FE0E (text presentation), in the pale green circle.
        assertThat(message.mark()).isEqualTo(EmailMessage.Mark.ENVELOPE);
        String text = EmailLayout.text(message, ORIGIN, REPLY_TO);
        String html = EmailLayout.html(message, ORIGIN, REPLY_TO);
        assertThat(html).contains("&#9993;&#65038;").doesNotContain("&#10003;").doesNotContain("<img src=\"cid:apv-envelope");
        // Every other email keeps its mark: the confirmed gift its check.
        assertThat(EmailLayout.html(WORDING.gift(confirmed("HELP-014"), Language.EN, recipient(true)), ORIGIN, REPLY_TO))
                .contains("&#10003;").doesNotContain("&#9993;");
        sameWords(message, text, html);
        // The line under the button comes right after it, in both parts.
        assertThat(text.indexOf("For your security")).isGreaterThan(text.indexOf("Complete my registration"));
        assertThat(html.indexOf("For your security")).isGreaterThan(html.indexOf("Complete my registration"));
        // French: written in the same frame, for the owner's review.
        assertThat(WORDING.confirmSignUp(Language.FR, ORIGIN + "/auth/verify-email#tok").subject()).isEqualTo("Finalisez votre inscription à APV");
    }

    @Test
    void aRejectionNeverShowsAnAmount() {
        GiftMail.Gift rejected = new GiftMail.Gift(1, GiftMail.Kind.REJECTED, "7K4M-2QXD", "HELP-014", "School fees", "Frais", 0, null, null,
                "USD", "not_received", LocalDate.of(2026, 12, 1));
        for (Language language : Language.values()) {
            for (boolean account : new boolean[] {true, false}) {
                EmailMessage message = WORDING.gift(rejected, language, recipient(account));
                String all = EmailLayout.text(message, ORIGIN, REPLY_TO) + EmailLayout.html(message, ORIGIN, REPLY_TO);
                assertThat(all).doesNotContain("$").doesNotContain("USD").doesNotContain("$US");
                assertThat(message.panel()).extracting(EmailMessage.Row::value).containsExactly("7K4M-2QXD",
                        language == Language.FR ? "Frais (HELP-014)" : "School fees (HELP-014)");
            }
        }
        GiftMail.Gift fund = new GiftMail.Gift(1, GiftMail.Kind.REJECTED, "7K4M-2QXD", "FUND", null, null, 0, null, null, "USD", "duplicate",
                LocalDate.of(2026, 12, 1));
        EmailMessage message = WORDING.gift(fund, Language.EN, recipient(false));
        assertThat(message.panel().get(1)).isEqualTo(new EmailMessage.Row("Fund", "General fund", false));
    }

    @Test
    void refundsAndReversalsShowTheRecordedAmountsAndTheFundVariant() {
        GiftMail.Gift refund = new GiftMail.Gift(1, GiftMail.Kind.REFUNDED, "7K4M-2QXD", "FUND", null, null, 5000, 2000L, 3000L, "USD", null,
                LocalDate.of(2026, 12, 1));
        EmailMessage message = WORDING.gift(refund, Language.EN, recipient(true));
        assertThat(message.panel()).extracting(EmailMessage.Row::value).containsExactly("$20", "$30", "7K4M-2QXD", "General fund");
        assertThat(message.primary().url()).isEqualTo(ORIGIN + "/fund");
        GiftMail.Gift reversal = new GiftMail.Gift(1, GiftMail.Kind.REVERSED, "7K4M-2QXD", "HELP-014", "A", "B", 5000, null, 0L, "USD", null,
                LocalDate.of(2026, 12, 1));
        assertThat(WORDING.gift(reversal, Language.FR, recipient(false)).paragraphs().get(0)).contains("n'a déplacé aucun argent");
    }

    @Test
    void everyValueIsEscaped_andALongTitleCannotWidenTheLayout() {
        String hostile = "<b>Bold</b> & \"quoted\" 'single' " + "x".repeat(200);
        GiftMail.Gift gift = new GiftMail.Gift(1, GiftMail.Kind.CONFIRMED, "7K4M-2QXD", "HELP-014", hostile, hostile, 5000, null, null, "USD", null,
                LocalDate.of(2026, 12, 1));
        EmailMessage message = WORDING.gift(gift, Language.EN, recipient(false));
        String html = EmailLayout.html(message, ORIGIN, REPLY_TO);
        assertThat(html).doesNotContain("<b>Bold</b>").contains("&lt;b&gt;Bold&lt;/b&gt; &amp; &quot;quoted&quot; &#39;single&#39;");
        assertThat(html).contains("overflow-wrap:anywhere");
        assertThat(EmailLayout.text(message, ORIGIN, REPLY_TO)).contains("<b>Bold</b>");
    }

    @Test
    void nothingIsLoadedFromOutsideTheMessage() {
        String html = EmailLayout.html(WORDING.gift(confirmed("HELP-014"), Language.EN, recipient(true)), ORIGIN, REPLY_TO);
        assertThat(html).contains("src=\"cid:" + EmailLayout.LOGO_CONTENT_ID + "\"").contains("width=\"300\" height=\"100\"").contains("alt=\"APV-GAKASINAY\"");
        assertThat(html).doesNotContainPattern("src=\"https?:").doesNotContain("data:").doesNotContain("<script").doesNotContain("<link")
                .doesNotContain("@import").doesNotContain("url(").doesNotContain("display:flex").doesNotContain("display:grid");
        // The logo's colours in the divider, navy headings, the site's green for the amount and the button.
        assertThat(html).contains("#0f6e99").contains("#f8a80f").contains("#55a52a").contains("#042747").contains("#087f5b");
    }

    @Test
    void aLinkOutsideTheConfiguredOriginIsRefused() {
        EmailMessage message = new EmailMessage(Language.EN, "s", "p", EmailMessage.Mark.NONE, "h", List.of(), List.of(),
                new EmailMessage.Action("Go", "https://elsewhere.example/x"), null, null, null);
        assertThatThrownBy(() -> EmailLayout.html(message, ORIGIN, REPLY_TO)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> EmailLayout.text(message, ORIGIN, REPLY_TO)).isInstanceOf(IllegalStateException.class);
        EmailMessage sneaky = new EmailMessage(Language.EN, "s", "p", EmailMessage.Mark.NONE, "h", List.of(), List.of(),
                new EmailMessage.Action("Go", ORIGIN + ".evil.example/x"), null, null, null);
        assertThatThrownBy(() -> EmailLayout.html(sneaky, ORIGIN, REPLY_TO)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void theOtherEmailsGreetNobodyAndCarryNoTrackingCode() {
        List<EmailMessage> all = new ArrayList<>();
        for (Language language : Language.values()) {
            all.add(WORDING.confirmSignUp(language, ORIGIN + "/auth/verify-email#tok"));
            all.add(WORDING.alreadyRegistered(language, true));
            all.add(WORDING.alreadyRegistered(language, false));
            all.add(WORDING.resetPassword(language, ORIGIN + "/auth/set-password#tok"));
            all.add(WORDING.staffReset(language));
            all.add(WORDING.confirmNewAddress(language, ORIGIN + "/auth/confirm-email#tok"));
            all.add(WORDING.proveAddress(language, ORIGIN + "/auth/confirm-email#tok"));
            all.add(WORDING.passwordChanged(language, LocalDate.of(2026, 12, 1)));
            all.add(WORDING.passwordReset(language, LocalDate.of(2026, 12, 1)));
            all.add(WORDING.addressChanged(language, LocalDate.of(2026, 12, 1), "n•••@e•••.org"));
            all.add(WORDING.accountDeleted(language, LocalDate.of(2026, 12, 1)));
        }
        for (EmailMessage message : all) {
            String text = EmailLayout.text(message, ORIGIN, REPLY_TO);
            String html = EmailLayout.html(message, ORIGIN, REPLY_TO);
            assertThat(text).doesNotContain("Hello").doesNotContain("Bonjour").doesNotContain("Dear");
            sameWords(message, text, html);
        }
    }
    /** contract/currencies.md 8: a confirmed gift in another currency adds what it counted for in F CFA. */
    @Test
    void cu7_1_aConfirmedGiftInDollars_saysWhatItCountedFor() {
        GiftMail.Gift dollars = new GiftMail.Gift(1, GiftMail.Kind.CONFIRMED, "7K4M-2QXD", "HELP-904", "School fees for Amina",
                "Frais de scolarité pour Amina", 8246, null, null, "USD", null, LocalDate.of(2026, 12, 1), null, 49476L);
        String english = text(WORDING.gift(dollars, Language.EN, recipient(true))).replace('\u00A0', ' ').replace('\u202F', ' ');
        assertThat(english).contains("We have confirmed your donation of $82.46, counted as F CFA 49,476. ")
                .contains("Amount: $82.46").contains("Counted as: F CFA 49,476");
        String french = text(WORDING.gift(dollars, Language.FR, recipient(true))).replace('\u00A0', ' ').replace('\u202F', ' ');
        assertThat(french).contains("Votre don de 82,46 $US, compté pour 49 476 F CFA, a été confirmé")
                .contains("Compté pour : 49 476 F CFA");
        // A gift in F CFA says nothing more.
        GiftMail.Gift francs = new GiftMail.Gift(1, GiftMail.Kind.CONFIRMED, "7K4M-2QXD", "HELP-904", "School fees for Amina",
                "Frais de scolarité pour Amina", 50000, null, null, "XOF", null, LocalDate.of(2026, 12, 1));
        assertThat(text(WORDING.gift(francs, Language.EN, recipient(true)))).doesNotContain("counted as").doesNotContain("Counted as");
    }

    /** contract/currencies.md 8: "help delivered" in F CFA, about as much in the reader's currency when it is another. */
    @Test
    void cu7_2_cu7_3_theAmountHandedOver_isInFCfa_andAboutAsMuchInTheReadersCurrency() {
        CaseWording wording = new CaseWording(ORIGIN);
        CaseMail.CaseCard card = new CaseMail.CaseCard(1L, "HELP-904", "School fees for Amina", "Frais de scolarité pour Amina", "Fees.", "Frais.",
                "Education", "Éducation", 720000L, null, 720000L, 3);
        String dollars = text(wording.helpDelivered(Language.EN, "Sample Person", card, 49476, null, null, null, new CaseWording.Footer(true, null), 720000,
                new CaseWording.About("USD", 1200))).replace('\u00A0', ' ').replace('\u202F', ' ');
        assertThat(dollars).contains("F CFA 720,000, about $1,200, was handed over to the family.");
        String euros = text(wording.helpDelivered(Language.FR, "Sample Person", card, 49476, null, null, null, new CaseWording.Footer(true, null), 720000,
                new CaseWording.About("EUR", 1098))).replace('\u00A0', ' ').replace('\u202F', ' ');
        assertThat(euros).contains("720 000 F CFA, soit environ 1 098 €, ont été remis à la famille.");
        String francs = text(wording.helpDelivered(Language.EN, "Sample Person", card, 49476, null, null, null, new CaseWording.Footer(true, null), 720000,
                null)).replace('\u00A0', ' ').replace('\u202F', ' ');
        assertThat(francs).contains("F CFA 720,000 was handed over to the family.").doesNotContain("about");
    }

    /** The plain-text part of a message. */
    private static String text(org.apvgakasinay.identity.internal.email.EmailMessage message) {
        return EmailLayout.text(message, ORIGIN, REPLY_TO);
    }
}
