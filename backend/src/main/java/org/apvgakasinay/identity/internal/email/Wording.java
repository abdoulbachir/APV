package org.apvgakasinay.identity.internal.email;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.apvgakasinay.identity.GiftMail;
import org.apvgakasinay.identity.internal.email.EmailMessage.Action;
import org.apvgakasinay.identity.internal.email.EmailMessage.Mark;
import org.apvgakasinay.identity.internal.email.EmailMessage.Row;
import org.apvgakasinay.shared.Language;

/**
 * The words of every email, in English and French, in the frame of contract/email.md 2.5.
 *
 * <p>The confirmed-gift email (6.5) is the owner's approved wording, word for word. Its subject
 * and preview text, and every other email (section 16), are written in the same frame and wait
 * for the owner's translation review.
 *
 * <p>Nothing here greets a person by name, and nothing typed by a person who has not proved the
 * address goes into an email to it: no display name, no payer name, no public name, and no
 * amount a reporter typed (2.5). A rejection therefore shows no amount at all.
 */
public final class Wording {

    private final String origin;

    public Wording(String origin) {
        this.origin = origin;
    }

    private static boolean fr(Language language) {
        return language == Language.FR;
    }

    private static String pick(Language language, String en, String fr) {
        return fr(language) ? fr : en;
    }

    private String at(String path) {
        return origin + path;
    }

    // ------------------------------------------------------------------ gifts (6.5, 16.1)

    /** Who receives a gift email: an account (its preferences page) or a guest (an opt-out link for the whole address). */
    public record Recipient(boolean account, String optOutUrl) {

        /** Never the opt-out link: it carries a token. */
        @Override
        public String toString() {
            return "Recipient[not shown]";
        }

        public static Recipient ofAccount() {
            return new Recipient(true, null);
        }

        public static Recipient ofGuest(String optOutUrl) {
            return new Recipient(false, optOutUrl);
        }
    }

    public EmailMessage gift(GiftMail.Gift gift, Language language, Recipient recipient) {
        return switch (gift.kind()) {
            case CONFIRMED -> confirmed(gift, language, recipient);
            case REJECTED -> rejected(gift, language, recipient);
            case REFUNDED -> refunded(gift, language, recipient);
            case REVERSED -> reversed(gift, language, recipient);
        };
    }

    /** Section 6.5: approved wording. */
    EmailMessage confirmed(GiftMail.Gift gift, Language language, Recipient recipient) {
        String amount = EmailFormats.money(gift.amountMinor(), gift.currency(), language);
        // A gift in another currency adds what it counted for in F CFA (contract/currencies.md 8).
        String counted = gift.countedXof() == null ? null : EmailFormats.money(gift.countedXof(), "XOF", language);
        String givenEn = counted == null ? amount : amount + ", counted as " + counted;
        String givenFr = counted == null ? amount : amount + ", compté pour " + counted + ",";
        String message = gift.fund()
                ? pick(language,
                        "Thank you for your generosity. We have confirmed your donation of " + givenEn + ". Your contribution will help support vulnerable parents and their families through our general fund.",
                        "Merci pour votre générosité. Votre don de " + givenFr + " a été confirmé. Grâce à notre fonds général, votre contribution permettra de soutenir les parents vulnérables et leurs familles.")
                : pick(language,
                        "Thank you for your generosity. We have confirmed your donation of " + givenEn + ". Your contribution is now counted toward the family's fundraising goal.",
                        "Merci pour votre générosité. Votre don de " + givenFr + " a été confirmé et contribue désormais à l'objectif de collecte de la famille.");
        List<Row> panel = new ArrayList<>();
        panel.add(new Row(pick(language, "Amount", "Montant"), amount, true));
        if (counted != null) {
            panel.add(new Row(pick(language, "Counted as", "Compté pour"), counted, false));
        }
        panel.add(new Row(pick(language, "Reference", "Référence"), gift.reference(), false));
        panel.add(destination(gift, language));
        panel.add(new Row(pick(language, "Confirmed on", "Confirmé le"), EmailFormats.date(gift.day(), language), false));
        return new EmailMessage(language,
                pick(language, "Your donation is confirmed · ", "Votre don est confirmé · ") + gift.reference(),
                pick(language, "Thank you. Your donation of " + amount + " has been verified.", "Merci. Votre don de " + amount + " a été vérifié."),
                Mark.SUCCESS,
                pick(language, "Your donation is confirmed", "Votre don est confirmé"),
                List.of(message), panel, view(gift, language), track(language, recipient),
                pick(language,
                        "This email confirms your contribution. It is not a tax receipt. Contributions to APV-GAKASINAY are not tax-deductible.",
                        "Ce message confirme votre don. Il ne constitue pas un reçu fiscal. Les dons à APV-GAKASINAY ne sont pas déductibles fiscalement."),
                footer(language, recipient));
    }

    /** Section 16.1. No amount: the reported amount was typed by the reporter (2.5). */
    EmailMessage rejected(GiftMail.Gift gift, Language language, Recipient recipient) {
        String reason = switch (gift.rejectionReason()) {
            case "not_received" -> pick(language, "We found no matching payment.", "Nous n'avons trouvé aucun paiement correspondant.");
            case "duplicate" -> pick(language, "This payment is already recorded in another report.", "Ce paiement est déjà enregistré dans une autre déclaration.");
            default -> pick(language, "Please contact us so we can look at it together.", "Contactez-nous afin que nous puissions l'examiner ensemble.");
        };
        String heading = pick(language, "We could not confirm your donation", "Nous n'avons pas pu confirmer votre don");
        return new EmailMessage(language, heading + " · " + gift.reference(),
                pick(language, "We could not confirm the donation with reference " + gift.reference() + ".",
                        "Nous n'avons pas pu confirmer le don portant la référence " + gift.reference() + "."),
                Mark.NEUTRAL, heading,
                List.of(pick(language, "We checked the payment account by hand and could not confirm the donation with this reference.",
                        "Nous avons vérifié le compte de paiement et n'avons pas pu confirmer le don portant cette référence."), reason),
                List.of(new Row(pick(language, "Reference", "Référence"), gift.reference(), false), destination(gift, language)),
                new Action(pick(language, "Contact us", "Nous contacter"), at("/contact")), track(language, recipient),
                pick(language, "If you have already paid, keep your payment confirmation and quote the reference when you write to us.",
                        "Si vous avez déjà payé, conservez la confirmation de paiement et indiquez la référence en nous écrivant."),
                footer(language, recipient));
    }

    /** Section 16.1. The amounts were recorded by the super administrator. */
    EmailMessage refunded(GiftMail.Gift gift, Language language, Recipient recipient) {
        String refunded = EmailFormats.money(gift.refundedMinor(), gift.currency(), language);
        String net = EmailFormats.money(gift.netMinor(), gift.currency(), language);
        String heading = pick(language, "A refund was recorded", "Un remboursement a été enregistré");
        return new EmailMessage(language,
                pick(language, "A refund was recorded for your donation · ", "Un remboursement a été enregistré pour votre don · ") + gift.reference(),
                pick(language, "A refund of " + refunded + " was recorded for your donation.", "Un remboursement de " + refunded + " a été enregistré pour votre don."),
                Mark.NEUTRAL, heading,
                List.of(pick(language, "We have recorded a refund of " + refunded + " for your donation.",
                        "Nous avons enregistré un remboursement de " + refunded + " pour votre don.")),
                List.of(new Row(pick(language, "Refunded", "Remboursé"), refunded, true),
                        new Row(pick(language, "Still counted", "Toujours comptabilisé"), net, false),
                        new Row(pick(language, "Reference", "Référence"), gift.reference(), false),
                        destination(gift, language)),
                view(gift, language), track(language, recipient), null, footer(language, recipient));
    }

    /** Section 16.1. */
    EmailMessage reversed(GiftMail.Gift gift, Language language, Recipient recipient) {
        String net = EmailFormats.money(gift.netMinor(), gift.currency(), language);
        String heading = pick(language, "Your donation's record was corrected", "L'enregistrement de votre don a été corrigé");
        return new EmailMessage(language, heading + " · " + gift.reference(),
                pick(language, "We corrected the record of your donation.", "Nous avons corrigé l'enregistrement de votre don."),
                Mark.NEUTRAL, heading,
                List.of(pick(language, "We corrected the record of your donation. No money was moved by this correction.",
                        "Nous avons corrigé l'enregistrement de votre don. Cette correction n'a déplacé aucun argent.")),
                List.of(new Row(pick(language, "Still counted", "Toujours comptabilisé"), net, true),
                        new Row(pick(language, "Reference", "Référence"), gift.reference(), false),
                        destination(gift, language)),
                new Action(pick(language, "Contact us", "Nous contacter"), at("/contact")), track(language, recipient), null,
                footer(language, recipient));
    }

    /** The case row, or the general fund's: a fund email never names a case, a family or a goal (6.2). */
    private static Row destination(GiftMail.Gift gift, Language language) {
        if (gift.fund()) {
            return new Row(pick(language, "Fund", "Fonds"), pick(language, "General fund", "Fonds général"), false);
        }
        String title = fr(language) ? gift.titleFr() : gift.titleEn();
        return new Row(pick(language, "Case", "Cas"), title + " (" + gift.caseCode() + ")", false);
    }

    private Action view(GiftMail.Gift gift, Language language) {
        return gift.fund()
                ? new Action(pick(language, "View the general fund", "Voir le fonds général"), at("/fund"))
                : new Action(pick(language, "View the case", "Voir le cas"), at("/cases/" + gift.caseCode()));
    }

    /** Where to follow the gift: the account's gifts, or the tracking page where a guest types the code from the receipt. */
    private Action track(Language language, Recipient recipient) {
        return recipient.account()
                ? new Action(pick(language, "Track your donations", "Suivre mes dons"), at("/account/gifts"))
                : new Action(pick(language, "Track this donation", "Suivre ce don"), at("/track"));
    }

    private Action footer(Language language, Recipient recipient) {
        return recipient.account()
                ? new Action(pick(language, "Manage email preferences", "Gérer mes préférences de notification"), at("/account"))
                : new Action(pick(language, "Stop gift emails to this address", "Ne plus recevoir d'e-mails sur les dons"), recipient.optOutUrl());
    }

    // ------------------------------------------------------------------ sign-up and password (16.2)

    /**
     * The sign-up email (16.2, contract 0.8.1): the owner's English wording, approved on 2026-11-30;
     * the French waits for the owner's review. No name, nothing typed by the requester, no opt-out.
     */
    public EmailMessage confirmSignUp(Language language, String link) {
        return new EmailMessage(language,
                pick(language, "Complete your APV registration", "Finalisez votre inscription à APV"),
                pick(language, "Verify your email address and join the APV community.",
                        "Vérifiez votre adresse e-mail et rejoignez la communauté APV."),
                Mark.ENVELOPE,
                pick(language, "Welcome to APV", "Bienvenue chez APV"),
                List.of(pick(language, "Thank you for your interest in joining our community.",
                                "Merci de l'intérêt que vous portez à notre communauté."),
                        pick(language,
                                "You're one step away from creating your account and becoming part of a community dedicated to helping vulnerable parents and their families in Niger.",
                                "Plus qu'une étape pour créer votre compte et rejoindre une communauté engagée aux côtés des parents vulnérables et de leurs familles au Niger.")),
                List.of(), new Action(pick(language, "Complete my registration", "Finaliser mon inscription"), link), null,
                pick(language, "If you did not request to create an APV account, you can safely ignore this email. No account will be created.",
                        "Si vous n'avez pas demandé la création d'un compte APV, vous pouvez ignorer cet e-mail en toute sécurité. Aucun compte ne sera créé."),
                null,
                pick(language, "For your security, this link expires in 24 hours.", "Pour votre sécurité, ce lien expire dans 24 heures."));
    }

    public EmailMessage alreadyRegistered(Language language, boolean donor) {
        String heading = pick(language, "You already have an account", "Vous avez déjà un compte");
        return new EmailMessage(language, heading,
                pick(language, "An account already exists for this address.", "Un compte existe déjà pour cette adresse."),
                Mark.NEUTRAL, heading,
                List.of(pick(language,
                        "Someone, perhaps you, tried to create an account with this address. An account already exists for it, and nothing has changed.",
                        "Quelqu'un, peut-être vous, a essayé de créer un compte avec cette adresse. Un compte existe déjà pour elle, et rien n'a changé.")),
                List.of(), new Action(pick(language, "Sign in", "Se connecter"), at("/sign-in")),
                donor ? new Action(pick(language, "Forgot your password?", "Mot de passe oublié ?"), at("/sign-in")) : null,
                pick(language, "If it was not you, you can ignore this email.", "Si ce n'était pas vous, vous pouvez ignorer cet e-mail."),
                null);
    }

    public EmailMessage resetPassword(Language language, String link) {
        String heading = pick(language, "Reset your password", "Réinitialisez votre mot de passe");
        return new EmailMessage(language, heading,
                pick(language, "Choose a new password. The link works for 30 minutes.", "Choisissez un nouveau mot de passe. Le lien est valable 30 minutes."),
                Mark.NEUTRAL, heading,
                List.of(pick(language,
                        "We received a request to reset the password of your APV-GAKASINAY account. The link works for 30 minutes and only once.",
                        "Nous avons reçu une demande de réinitialisation du mot de passe de votre compte APV-GAKASINAY. Le lien est valable 30 minutes et une seule fois.")),
                List.of(), new Action(pick(language, "Choose a new password", "Choisir un nouveau mot de passe"), link), null,
                pick(language, "If you did not ask for this, ignore this email: your password stays as it is.",
                        "Si vous n'êtes pas à l'origine de cette demande, ignorez cet e-mail : votre mot de passe reste inchangé."),
                null);
    }

    public EmailMessage staffReset(Language language) {
        String heading = pick(language, "Team accounts are reset by the organisers", "Les comptes de l'équipe sont réinitialisés par les organisateurs");
        return new EmailMessage(language,
                pick(language, "Password reset for a team account", "Réinitialisation du mot de passe d'un compte de l'équipe"),
                pick(language, "Team passwords are not reset by email.", "Ces mots de passe ne sont pas réinitialisés par e-mail."),
                Mark.NEUTRAL, heading,
                List.of(pick(language,
                        "Someone asked to reset the password of this team account. Team passwords are not reset by email. If it was you, contact the organisers.",
                        "Quelqu'un a demandé la réinitialisation du mot de passe de ce compte de l'équipe. Ces mots de passe ne sont pas réinitialisés par e-mail. Si c'était vous, contactez les organisateurs.")),
                List.of(), null, null, pick(language, "If it was not you, nothing has changed.", "Si ce n'était pas vous, rien n'a changé."), null);
    }

    // ------------------------------------------------------------------ the address (16.3)

    public EmailMessage confirmNewAddress(Language language, String link) {
        String heading = pick(language, "Confirm your new email address", "Confirmez votre nouvelle adresse e-mail");
        return new EmailMessage(language, heading,
                pick(language, "Nothing changes until the link is opened.", "Rien ne change tant que le lien n'est pas ouvert."),
                Mark.NEUTRAL, heading,
                List.of(pick(language,
                        "Someone asked to use this address for their APV-GAKASINAY account. Nothing changes until the link is opened. The link works for 24 hours.",
                        "Quelqu'un a demandé à utiliser cette adresse pour son compte APV-GAKASINAY. Rien ne change tant que le lien n'est pas ouvert. Le lien est valable 24 heures.")),
                List.of(), new Action(pick(language, "Confirm this address", "Confirmer cette adresse"), link), null,
                pick(language, "If you did not ask for this, ignore this email.", "Si vous n'êtes pas à l'origine de cette demande, ignorez cet e-mail."),
                null);
    }

    public EmailMessage proveAddress(Language language, String link) {
        String heading = pick(language, "Confirm your email address", "Confirmez votre adresse e-mail");
        return new EmailMessage(language, heading,
                pick(language, "Open the link to confirm that this address is yours.", "Ouvrez le lien pour confirmer que cette adresse est bien la vôtre."),
                Mark.NEUTRAL, heading,
                List.of(pick(language, "Open the link to confirm that this address is yours. The link works for 24 hours.",
                        "Ouvrez le lien pour confirmer que cette adresse est bien la vôtre. Le lien est valable 24 heures.")),
                List.of(), new Action(pick(language, "Confirm this address", "Confirmer cette adresse"), link), null,
                pick(language, "If you did not ask for this, ignore this email.", "Si vous n'êtes pas à l'origine de cette demande, ignorez cet e-mail."),
                null);
    }

    // ------------------------------------------------------------------ security notices (16.4)

    public EmailMessage passwordChanged(Language language, LocalDate day) {
        String heading = pick(language, "Your password was changed", "Votre mot de passe a été modifié");
        String date = EmailFormats.date(day, language);
        return notice(language, heading,
                pick(language,
                        "The password of your APV-GAKASINAY account was changed on " + date + ". If it was you, there is nothing to do. If it was not, reset your password now and contact us.",
                        "Le mot de passe de votre compte APV-GAKASINAY a été modifié le " + date + ". Si c'était vous, il n'y a rien à faire. Sinon, réinitialisez votre mot de passe sans attendre et contactez-nous."),
                new Action(pick(language, "Reset my password", "Réinitialiser mon mot de passe"), at("/sign-in")));
    }

    public EmailMessage passwordReset(Language language, LocalDate day) {
        String heading = pick(language, "Your password was reset", "Votre mot de passe a été réinitialisé");
        String date = EmailFormats.date(day, language);
        return notice(language, heading,
                pick(language,
                        "The password of your APV-GAKASINAY account was reset with a link sent to this address on " + date + ". You have been signed out everywhere. If it was not you, contact us.",
                        "Le mot de passe de votre compte APV-GAKASINAY a été réinitialisé le " + date + " grâce à un lien envoyé à cette adresse. Vous avez été déconnecté partout. Si ce n'était pas vous, contactez-nous."),
                new Action(pick(language, "Contact us", "Nous contacter"), at("/contact")));
    }

    public EmailMessage addressChanged(Language language, LocalDate day, String maskedNewAddress) {
        String heading = pick(language, "Your email address was changed", "Votre adresse e-mail a été modifiée");
        String date = EmailFormats.date(day, language);
        return notice(language, heading,
                pick(language,
                        "On " + date + ", the email address of your APV-GAKASINAY account was changed to " + maskedNewAddress + ". If it was not you, contact us: we will check who you are before restoring it.",
                        "Le " + date + ", l'adresse e-mail de votre compte APV-GAKASINAY a été remplacée par " + maskedNewAddress + ". Si ce n'était pas vous, contactez-nous : nous vérifierons votre identité avant de la rétablir."),
                new Action(pick(language, "Contact us", "Nous contacter"), at("/contact")));
    }

    public EmailMessage accountDeleted(Language language, LocalDate day) {
        String heading = pick(language, "Your account was deleted", "Votre compte a été supprimé");
        String date = EmailFormats.date(day, language);
        return notice(language, heading,
                pick(language,
                        "Your APV-GAKASINAY account was deleted on " + date + ". Your donations remain counted, without being linked to an account. If it was not you, contact us.",
                        "Votre compte APV-GAKASINAY a été supprimé le " + date + ". Vos dons restent comptabilisés, sans être liés à un compte. Si ce n'était pas vous, contactez-nous."),
                new Action(pick(language, "Contact us", "Nous contacter"), at("/contact")));
    }

    private static EmailMessage notice(Language language, String heading, String message, Action primary) {
        return new EmailMessage(language, heading, message, Mark.NEUTRAL, heading, List.of(message), List.of(), primary, null, null, null);
    }

    /** The operator's test message (email-test). */
    public EmailMessage test(Language language) {
        String heading = pick(language, "Test message", "Message de test");
        return new EmailMessage(language, heading + " · APV-GAKASINAY", heading, Mark.SUCCESS, heading,
                List.of(pick(language, "This message was sent by the operator command email-test. Email works on this server.",
                        "Ce message a été envoyé par la commande d'exploitation email-test. L'envoi d'e-mails fonctionne sur ce serveur.")),
                List.of(), null, null, null, null);
    }
}
