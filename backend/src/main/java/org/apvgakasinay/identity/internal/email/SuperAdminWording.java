package org.apvgakasinay.identity.internal.email;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import org.apvgakasinay.identity.SuperAdminMail;
import org.apvgakasinay.identity.internal.email.EmailMessage.Action;
import org.apvgakasinay.identity.internal.email.EmailMessage.Mark;
import org.apvgakasinay.identity.internal.email.EmailMessage.Row;
import org.apvgakasinay.shared.Language;

/**
 * The emails of contract/super-administration.md 5 in both languages, worded as section 9 gives
 * them. Every one names who made the change (a display name, or the operator command) and when,
 * in the organization's time zone, ends with what to do if it was not expected, and links to the
 * screen. Everything typed by staff is a plain value: the layout escapes it (EM 2.5). No message
 * here ever carries a password, a code, a one-time credential or a link to set a password.
 */
public final class SuperAdminWording {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter TIME_FR = DateTimeFormatter.ofPattern("HH' h 'mm");

    private final String origin;
    private final Instant when;
    private final ZoneId zone;

    /**
     * @param when the instant of the change
     * @param zone the organization's time zone
     */
    public SuperAdminWording(String origin, Instant when, ZoneId zone) {
        this.origin = origin;
        this.when = when;
        this.zone = zone;
    }

    private static boolean fr(Language language) {
        return language == Language.FR;
    }

    private static String pick(Language language, String en, String fr) {
        return fr(language) ? fr : en;
    }

    /** A value typed by staff, made safe for a subject line: never a line break or another control character. */
    private static String oneLine(String value) {
        StringBuilder out = new StringBuilder();
        value.codePoints().forEach(c -> out.appendCodePoint(Character.isISOControl(c) ? ' ' : c));
        return out.toString();
    }

    /** Who made the change, at the start of a sentence or inside one. Null is the operator command. */
    private static String who(Language language, String who, boolean start) {
        if (who != null) {
            return who;
        }
        String en = start ? "The operator command" : "the operator command";
        String fr = start ? "La commande d'administration du serveur" : "la commande d'administration du serveur";
        return pick(language, en, fr);
    }

    /** When the change was made, in the organization's time zone: "December 4, 2026, 14:05 (Niamey time)". */
    String time(Language language) {
        ZonedDateTime local = when.atZone(zone);
        String day = EmailFormats.date(local.toLocalDate(), language);
        String id = zone.getId();
        String city = (id.contains("/") ? id.substring(id.lastIndexOf('/') + 1) : id).replace('_', ' ');
        return fr(language)
                ? day + " à " + local.format(TIME_FR) + " (heure de " + city + ")"
                : day + ", " + local.format(TIME) + " (" + city + " time)";
    }

    private static String name(Language language, SuperAdminMail.Method method) {
        return pick(language, method.nameEn(), method.nameFr());
    }

    /** Both names of a method, once when they are the same. */
    private static String bothNames(SuperAdminMail.Method method) {
        return method.nameEn().equals(method.nameFr()) ? method.nameEn() : method.nameEn() + " / " + method.nameFr();
    }

    /** A currency as contract/currencies.md 1 writes it: FCFA in one word; the others named. */
    static String currency(Language language, String code) {
        return switch (code) {
            case "XOF" -> "FCFA";
            case "USD" -> pick(language, "US dollars (USD)", "dollars américains (USD)");
            case "EUR" -> pick(language, "euros (EUR)", "euros (EUR)");
            default -> code;
        };
    }

    private EmailMessage toSuperAdmins(Language language, String subject, List<String> paragraphs, List<Row> rows, String screen) {
        List<Row> panel = new ArrayList<>(rows);
        panel.add(new Row(pick(language, "When", "Quand"), time(language), false));
        Action action = screen.equals("/admin/staff")
                ? new Action(pick(language, "Open the staff screen", "Ouvrir l'écran du personnel"), origin + screen)
                : new Action(pick(language, "Open the payment methods", "Ouvrir les moyens de paiement"), origin + screen);
        String safe = oneLine(subject);
        return new EmailMessage(language, safe, paragraphs.get(0), Mark.NEUTRAL, safe, paragraphs, panel, action, null, null, null);
    }

    private static String unexpectedMethod(Language language, SuperAdminMail.Method method) {
        String name = name(language, method);
        return pick(language, "If you did not expect this, deactivate " + name + " at once and check its details.",
                "Si vous ne vous y attendiez pas, désactivez " + name + " tout de suite et vérifiez ses coordonnées.");
    }

    private static String unexpectedStaff(Language language, String person) {
        return pick(language, "If you did not expect this, disable the account of " + person + ".",
                "Si vous ne vous y attendiez pas, désactivez le compte de " + person + ".");
    }

    // ------------------------------------------------------------------ payment methods (3)

    public EmailMessage methodCreated(Language language, String who, SuperAdminMail.Method method, String currencyCode) {
        String name = name(language, method);
        return toSuperAdmins(language,
                pick(language, "Payment method " + name + " created", "Moyen de paiement " + name + " créé"),
                List.of(pick(language,
                                who(language, who, true) + " created the payment method " + name + " (" + method.id() + "), in "
                                        + currency(language, currencyCode) + ". It is not offered to donors until it has recipient details and is activated.",
                                who(language, who, true) + " a créé le moyen de paiement " + name + " (" + method.id() + "), en "
                                        + currency(language, currencyCode) + ". Il n'est proposé aux donateurs qu'une fois ses coordonnées publiées et activé."),
                        unexpectedMethod(language, method)),
                List.of(), "/admin/payment-methods");
    }

    public EmailMessage methodRenamed(Language language, String who, SuperAdminMail.Method before, SuperAdminMail.Method after) {
        return toSuperAdmins(language,
                pick(language, "Payment method " + after.id() + " renamed", "Moyen de paiement " + after.id() + " renommé"),
                List.of(pick(language,
                                who(language, who, true) + " renamed it from \"" + bothNames(before) + "\" to \"" + bothNames(after) + "\".",
                                who(language, who, true) + " l'a renommé de « " + bothNames(before) + " » en « " + bothNames(after) + " »."),
                        unexpectedMethod(language, after)),
                List.of(), "/admin/payment-methods");
    }

    public EmailMessage methodsReordered(Language language, String who, List<SuperAdminMail.Method> order) {
        StringBuilder list = new StringBuilder();
        for (int i = 0; i < order.size(); i++) {
            list.append(i == 0 ? "" : ", ").append(i + 1).append(". ").append(name(language, order.get(i)));
        }
        return toSuperAdmins(language,
                pick(language, "Payment methods reordered", "Ordre des moyens de paiement modifié"),
                List.of(pick(language,
                                who(language, who, true) + " changed the order donors see: " + list + ".",
                                who(language, who, true) + " a changé l'ordre affiché aux donateurs : " + list + "."),
                        pick(language, "If you did not expect this, check the payment methods at once.",
                                "Si vous ne vous y attendiez pas, vérifiez les moyens de paiement tout de suite.")),
                List.of(), "/admin/payment-methods");
    }

    public EmailMessage currencyChanged(Language language, String who, SuperAdminMail.Method method, String before, String after) {
        String name = name(language, method);
        return toSuperAdmins(language,
                pick(language, "Currency of " + name + " changed", "Devise de " + name + " modifiée"),
                List.of(pick(language,
                                who(language, who, true) + " changed the currency of " + name + " from " + currency(language, before) + " to "
                                        + currency(language, after) + ".",
                                who(language, who, true) + " a changé la devise de " + name + " : " + currency(language, before) + " devient "
                                        + currency(language, after) + "."),
                        unexpectedMethod(language, method)),
                List.of(), "/admin/payment-methods");
    }

    /** D7: the new details in full, beside the previous ones. */
    public EmailMessage detailsPublished(Language language, String who, SuperAdminMail.Method method, SuperAdminMail.Details newer,
                                        SuperAdminMail.Details before) {
        String name = name(language, method);
        List<Row> rows = new ArrayList<>();
        for (SuperAdminMail.Field field : newer.fields()) {
            rows.add(new Row(pick(language, "New · ", "Nouvelles · ") + pick(language, field.labelEn(), field.labelFr()), field.value(), false));
        }
        if (before == null) {
            rows.add(new Row(pick(language, "Before", "Avant"), pick(language, "none", "aucune"), false));
        } else {
            for (SuperAdminMail.Field field : before.fields()) {
                rows.add(new Row(pick(language, "Before · ", "Avant · ") + pick(language, field.labelEn(), field.labelFr()), field.value(), false));
            }
        }
        return toSuperAdmins(language,
                pick(language, "New recipient details for " + name, "Nouvelles coordonnées pour " + name),
                List.of(pick(language,
                                who(language, who, true) + " published new recipient details for " + name + ". Donors see them from now on.",
                                who(language, who, true) + " a publié de nouvelles coordonnées pour " + name + ". Les donateurs les voient dès maintenant."),
                        unexpectedMethod(language, method)),
                rows, "/admin/payment-methods");
    }

    public EmailMessage methodActivated(Language language, String who, SuperAdminMail.Method method, SuperAdminMail.Attestation attestation) {
        String name = name(language, method);
        String checked = attestation == null
                ? pick(language, "No eligibility attestation was given (development or test server).",
                        "Aucune attestation des conditions n'a été donnée (serveur de développement ou de test).")
                : pick(language,
                        "Eligibility checked by " + attestation.checkedBy() + " on " + EmailFormats.date(attestation.checkedOn(), language) + ": "
                                + attestation.notes(),
                        "Conditions vérifiées par " + attestation.checkedBy() + " le " + EmailFormats.date(attestation.checkedOn(), language) + " : "
                                + attestation.notes());
        return toSuperAdmins(language,
                pick(language, name + " offered to donors", name + " proposé aux donateurs"),
                List.of(pick(language, who(language, who, true) + " activated " + name + ". " + checked,
                                who(language, who, true) + " a activé " + name + ". " + checked),
                        unexpectedMethod(language, method)),
                List.of(), "/admin/payment-methods");
    }

    public EmailMessage methodDeactivated(Language language, String who, SuperAdminMail.Method method) {
        String name = name(language, method);
        return toSuperAdmins(language,
                pick(language, name + " no longer offered", name + " n'est plus proposé"),
                List.of(pick(language, who(language, who, true) + " deactivated " + name + ". Gifts already reported keep it.",
                        who(language, who, true) + " a désactivé " + name + ". Les dons déjà déclarés le gardent.")),
                List.of(), "/admin/payment-methods");
    }

    // ------------------------------------------------------------------ staff (4)

    public EmailMessage staffAdded(Language language, String who, String person, String email, boolean superAdministrator, boolean canDisburse) {
        if (superAdministrator) {
            return toSuperAdmins(language,
                    pick(language, "Super administrator added: " + person, "Super administrateur ajouté : " + person),
                    List.of(pick(language,
                                    "The operator command added " + person + " (" + email + ") as a super administrator. "
                                            + "An activation credential was printed by the operator command, valid 60 minutes.",
                                    "La commande d'administration du serveur a ajouté " + person + " (" + email + ") comme super administrateur. "
                                            + "Un code d'activation a été affiché par la commande, valable 60 minutes."),
                            pick(language, "If you did not expect this, ask the operator to disable the account at once.",
                                    "Si vous ne vous y attendiez pas, demandez à l'exploitant du serveur de désactiver ce compte tout de suite.")),
                    List.of(), "/admin/staff");
        }
        String shown = who == null
                ? pick(language, "An activation credential was printed by the operator command, valid 60 minutes.",
                        "Un code d'activation a été affiché par la commande d'administration du serveur, valable 60 minutes.")
                : pick(language, "An activation link was shown to " + who + ", valid 60 minutes.",
                        "Un lien d'activation a été montré à " + who + ", valable 60 minutes.");
        return toSuperAdmins(language,
                pick(language, "Administrator added: " + person, "Administrateur ajouté : " + person),
                List.of(pick(language,
                                who(language, who, true) + " added " + person + " (" + email + ") as an administrator"
                                        + (canDisburse ? ", allowed to record help handed over" : "") + ". " + shown,
                                who(language, who, true) + " a ajouté " + person + " (" + email + ") comme administrateur"
                                        + (canDisburse ? ", autorisé à enregistrer l'aide remise" : "") + ". " + shown),
                        unexpectedStaff(language, person)),
                List.of(), "/admin/staff");
    }

    /** D12: a staff member completed activation. */
    public EmailMessage staffActivated(Language language, String person, boolean superAdministrator) {
        return toSuperAdmins(language,
                pick(language, person + " can now sign in", person + " peut maintenant se connecter"),
                List.of(pick(language, person + " set a password and an authenticator.",
                                person + " a choisi un mot de passe et configuré son application d'authentification."),
                        superAdministrator
                                ? pick(language, "If you did not expect this, ask the operator to disable the account at once.",
                                        "Si vous ne vous y attendiez pas, demandez à l'exploitant du serveur de désactiver ce compte tout de suite.")
                                : unexpectedStaff(language, person)),
                List.of(), "/admin/staff");
    }

    /** 4.5: a new activation link. Section 9 gives no wording for it; this follows "Administrator added". */
    public EmailMessage activationLinkIssued(Language language, String who, String person) {
        return toSuperAdmins(language,
                pick(language, "New activation link for " + person, "Nouveau lien d'activation pour " + person),
                List.of(pick(language,
                                who(language, who, true) + " issued a new activation link for " + person + ", valid 60 minutes. Earlier links no longer work.",
                                who(language, who, true) + " a émis un nouveau lien d'activation pour " + person
                                        + ", valable 60 minutes. Les liens précédents ne fonctionnent plus."),
                        unexpectedStaff(language, person)),
                List.of(), "/admin/staff");
    }

    /** 4.6, 4.7: a reset or a recovery, with the identity check quoted. */
    public EmailMessage linkIssued(Language language, String who, String person, boolean recovery, String identityCheck, boolean superAdministrator) {
        String what = recovery ? pick(language, "Access recovery", "Récupération de l'accès") : pick(language, "Password reset", "Réinitialisation du mot de passe");
        String kind = recovery ? pick(language, "an access recovery", "récupération de l'accès") : pick(language, "a password reset", "réinitialisation du mot de passe");
        List<String> paragraphs = new ArrayList<>();
        paragraphs.add(pick(language,
                who(language, who, true) + " issued " + kind + " link for " + person + ". Identity confirmed by: \"" + identityCheck + "\"."
                        + (recovery ? " Their authenticator and password were removed." : ""),
                who(language, who, true) + " a émis un lien de " + kind + " pour " + person + ". Identité confirmée par : « " + identityCheck + " »."
                        + (recovery ? " Son application d'authentification et son mot de passe ont été retirés." : "")));
        paragraphs.add(superAdministrator
                ? pick(language, "If you did not expect this, ask the operator to disable the account at once.",
                        "Si vous ne vous y attendiez pas, demandez à l'exploitant du serveur de désactiver ce compte tout de suite.")
                : unexpectedStaff(language, person));
        return toSuperAdmins(language, pick(language, what + " for " + person, what + " pour " + person), paragraphs, List.of(), "/admin/staff");
    }

    public EmailMessage canDisburseChanged(Language language, String who, String person, boolean canDisburse) {
        return toSuperAdmins(language,
                canDisburse ? pick(language, person + " can now record help handed over", person + " peut maintenant enregistrer l'aide remise")
                        : pick(language, person + " can no longer record help handed over", person + " ne peut plus enregistrer l'aide remise"),
                List.of(pick(language, who(language, who, true) + " changed it.", "Changement fait par " + who(language, who, false) + "."),
                        unexpectedStaff(language, person)),
                List.of(), "/admin/staff");
    }

    public EmailMessage enabledChanged(Language language, String who, String person, boolean enabled, boolean superAdministrator) {
        String subject = enabled ? pick(language, person + "'s account enabled", "Compte de " + person + " réactivé")
                : pick(language, person + "'s account disabled", "Compte de " + person + " désactivé");
        String body = enabled
                ? pick(language, who(language, who, true) + " enabled the account of " + person + ".",
                        who(language, who, true) + " a réactivé le compte de " + person + ".")
                : pick(language, who(language, who, true) + " disabled the account of " + person + ".",
                        who(language, who, true) + " a désactivé le compte de " + person + ".");
        String unexpected = !enabled
                ? pick(language, "If you did not expect this, check with the other super administrators.",
                        "Si vous ne vous y attendiez pas, vérifiez auprès des autres super administrateurs.")
                : superAdministrator
                        ? pick(language, "If you did not expect this, ask the operator to disable the account at once.",
                                "Si vous ne vous y attendiez pas, demandez à l'exploitant du serveur de désactiver ce compte tout de suite.")
                        : unexpectedStaff(language, person);
        return toSuperAdmins(language, subject, List.of(body, unexpected), List.of(), "/admin/staff");
    }

    // ------------------------------------------------------------------ to the administrator concerned (5.2)

    private EmailMessage toPerson(Language language, String heading, String message) {
        String safe = oneLine(heading);
        return new EmailMessage(language, safe, message, Mark.NEUTRAL, safe, List.of(message),
                List.of(new Row(pick(language, "When", "Quand"), time(language), false)),
                new Action(pick(language, "Contact us", "Nous contacter"), origin + "/contact"), null, null, null);
    }

    public EmailMessage yourCanDisburseChanged(Language language, String who, boolean canDisburse) {
        return toPerson(language,
                pick(language, "Your permission to record help handed over changed", "Votre autorisation d'enregistrer l'aide remise a changé"),
                canDisburse
                        ? pick(language, who(language, who, true) + " gave you the permission to record help handed over.",
                                who(language, who, true) + " vous a donné l'autorisation d'enregistrer l'aide remise.")
                        : pick(language, who(language, who, true) + " removed the permission to record help handed over.",
                                who(language, who, true) + " vous a retiré l'autorisation d'enregistrer l'aide remise."));
    }

    public EmailMessage yourAccountEnabled(Language language, String who) {
        return toPerson(language, pick(language, "Your account was enabled again", "Votre compte a été réactivé"),
                pick(language, "Your account was enabled again by " + who(language, who, false) + ".",
                        "Votre compte a été réactivé par " + who(language, who, false) + "."));
    }

    public EmailMessage yourLinkIssued(Language language, String who, boolean recovery) {
        String kind = recovery ? pick(language, "an access recovery", "récupération de l'accès") : pick(language, "a password reset", "réinitialisation du mot de passe");
        return toPerson(language,
                recovery ? pick(language, "An access recovery link was issued for your account", "Un lien de récupération de l'accès a été émis pour votre compte")
                        : pick(language, "A password reset link was issued for your account", "Un lien de réinitialisation du mot de passe a été émis pour votre compte"),
                pick(language, who(language, who, true) + " issued " + kind + " link for your account. If you did not ask for it, tell the organisers at once.",
                        who(language, who, true) + " a émis un lien de " + kind + " pour votre compte. Si vous ne l'avez pas demandé, prévenez les organisateurs tout de suite."));
    }
}
