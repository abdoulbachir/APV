package org.apvgakasinay.identity.internal.email;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.apvgakasinay.identity.CaseMail;
import org.apvgakasinay.identity.internal.email.EmailMessage.Action;
import org.apvgakasinay.identity.internal.email.EmailMessage.Mark;
import org.apvgakasinay.identity.internal.email.EmailMessage.Row;
import org.apvgakasinay.shared.Language;

/**
 * The words of the emails about cases (contract/case-administration.md 12.2 to 12.4, 12.8), in the
 * frame of contract/email.md 2.5. The English follows the owner's approved structure and samples of
 * M4A-review.md ("Sample wording"); the French is written to the same structure and goes through
 * the translation review of email.md 16 before milestone 4B ships.
 *
 * <p>Never the story, the public name, a payment detail, the private record or a consent detail.
 * Values are plain text: the layout escapes them.
 */
public final class CaseWording {

    /** Case money is kept in FCFA (contract/currencies.md 2). */
    static final String CURRENCY = "XOF";

    /** The order of the currencies in "Your gifts": that of contract/currencies.md 1. */
    private static final List<String> ORDER = List.of("XOF", "USD", "EUR");

    /** Case money in another currency, converted at the current rate and rounded to whole units: "about $1,200" (contract/currencies.md 8). */
    public record About(String currency, long units) {
    }

    /**
     * A recipient's own gifts to the case, as "Your gifts" shows them (contract/currencies.md 8):
     * what still stands of what they paid, by currency, in its minor unit, and the FCFA it counts for.
     */
    public record Gifts(long countedXof, Map<String, Long> paid) {

        public Gifts {
            paid = Map.copyOf(paid);
        }

        /** Gifts in FCFA only. */
        public static Gifts fcfa(long francs) {
            return new Gifts(francs, Map.of(CURRENCY, francs));
        }

        @Override
        public String toString() {
            return "Gifts[not shown]";
        }
    }

    private final String origin;

    public CaseWording(String origin) {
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

    /** A text in the reader's language, or the other one when it has none. */
    private static String localized(Language language, String en, String fr) {
        String wanted = fr(language) ? fr : en;
        return wanted != null ? wanted : (fr(language) ? en : fr);
    }

    private static String money(long cents, Language language) {
        return EmailFormats.money(cents, CURRENCY, language);
    }

    /**
     * "Your gifts" (contract/currencies.md 8): each currency the recipient paid in, exactly, where
     * something still stands, in the order XOF, USD, EUR, joined by "and" / "et", then the FCFA it
     * counts for in brackets: "50,000 FCFA and $62.46 (87,476 FCFA)". FCFA alone needs no brackets.
     */
    static String yourGifts(Gifts gifts, Language language) {
        Map<String, Long> rest = new TreeMap<>(gifts.paid());
        List<String> currencies = new ArrayList<>();
        for (String currency : ORDER) {
            if (rest.remove(currency) != null) {
                currencies.add(currency);
            }
        }
        currencies.addAll(rest.keySet());
        List<String> amounts = new ArrayList<>();
        boolean another = false;
        for (String currency : currencies) {
            long paid = gifts.paid().get(currency);
            if (paid > 0) {
                amounts.add(EmailFormats.money(paid, currency, language));
                another |= !CURRENCY.equals(currency);
            }
        }
        if (amounts.isEmpty()) {
            return money(gifts.countedXof(), language);
        }
        String and = pick(language, " and ", " et ");
        String joined = amounts.size() == 1 ? amounts.get(0)
                : String.join(", ", amounts.subList(0, amounts.size() - 1)) + and + amounts.get(amounts.size() - 1);
        return another ? joined + " (" + money(gifts.countedXof(), language) + ")" : joined;
    }

    /** "Hello {name}," or "Hello," when there is no name to use (a guest). */
    private static String hello(Language language, String name) {
        return name == null || name.isBlank() ? pick(language, "Hello,", "Bonjour,") : pick(language, "Hello " + name + ",", "Bonjour " + name + ",");
    }

    private static String thanks(Language language, String name) {
        return name == null || name.isBlank() ? pick(language, "Thank you.", "Merci.") : pick(language, "Thank you, " + name + ".", "Merci, " + name + ".");
    }

    /** The safety line (CA 12.6), naming the site by the configured public origin's host, as every link does (note 7). */
    private String safety(Language language) {
        String host = java.net.URI.create(origin).getHost();
        String site = host != null && host.startsWith("www.") ? host.substring(4) : (host == null ? origin : host);
        return pick(language, "This email never asks for a payment and contains no payment details. To give, open the case on " + site + ".",
                "Ce message ne demande jamais de paiement et ne contient aucune coordonnée de paiement. Pour donner, ouvrez le cas sur " + site + ".");
    }

    private static Row caseRow(Language language, CaseMail.CaseCard card) {
        return new Row(pick(language, "Case", "Cas"), localized(language, card.titleEn(), card.titleFr()) + " (" + card.code() + ")", false);
    }

    private static EmailMessage.Picture picture(Language language, CaseMail.Picture picture) {
        return picture == null ? null : new EmailMessage.Picture(picture.bytes(), picture.contentType(),
                localized(language, picture.altEn(), picture.altFr()), picture.width(), picture.height());
    }

    // ------------------------------------------------------------------ 12.2 a new case

    public EmailMessage newCase(Language language, String name, CaseMail.CaseCard card, CaseMail.Picture picture) {
        String title = localized(language, card.titleEn(), card.titleFr());
        String summary = localized(language, card.summaryEn(), card.summaryFr());
        List<Row> panel = new ArrayList<>();
        panel.add(new Row(pick(language, "Category", "Catégorie"), localized(language, card.categoryEn(), card.categoryFr()), false));
        panel.add(caseRow(language, card));
        if (summary != null) {
            panel.add(new Row(pick(language, "In short", "En bref"), summary, false));
        }
        if (card.goalCents() != null) {
            panel.add(new Row(pick(language, "Goal", "Objectif"), money(card.goalCents(), language), true));
        }
        if (card.deadline() != null) {
            panel.add(new Row(pick(language, "Open until", "Ouvert jusqu'au"), EmailFormats.date(card.deadline(), language), false));
        }
        String heading = pick(language, "A new family needs our support", "Une nouvelle famille a besoin de notre soutien");
        return new EmailMessage(language, heading + " · " + title, summary != null ? summary : title, Mark.HEART, heading,
                List.of(hello(language, name) + " " + pick(language,
                                "a new case has just been published on APV-GAKASINAY. Together, we can help another family move forward.",
                                "un nouveau cas vient d'être publié sur APV-GAKASINAY. Ensemble, nous pouvons aider une autre famille à aller de l'avant."),
                        pick(language,
                                "Every act of solidarity matters. Whether you give or share this case with someone, you make a difference.",
                                "Chaque geste de solidarité compte. Que vous donniez ou que vous partagiez ce cas, vous faites la différence.")),
                panel,
                new Action(pick(language, "Read the story", "Lire son histoire"), at("/cases/" + card.code())),
                new Action(pick(language, "See all current cases", "Voir tous les cas en cours"), at("/cases")),
                safety(language),
                new Action(pick(language, "Stop new-case emails", "Ne plus recevoir les nouveaux cas"), at("/account")), null,
                picture(language, picture),
                pick(language, "You receive this email because you asked to hear about new cases.",
                        "Vous recevez ce message car vous avez demandé à être informé des nouveaux cas."),
                new Action(pick(language, "Manage email preferences", "Gérer mes préférences de notification"), at("/account")));
    }

    // ------------------------------------------------------------------ 12.3 the collection ended, 12.4 the help delivered

    /** How a donor email ends: the account's preferences, or a guest's opt-out of gift emails. */
    public record Footer(boolean account, String optOutUrl) {

        @Override
        public String toString() {
            return "Footer[not shown]";
        }
    }

    private Action track(Language language, Footer footer) {
        return footer.account()
                ? new Action(pick(language, "Track your donations", "Suivre mes dons"), at("/account/gifts"))
                : new Action(pick(language, "Track this donation", "Suivre ce don"), at("/track"));
    }

    private Action footerLink(Language language, Footer footer) {
        return footer.account()
                ? new Action(pick(language, "Manage email preferences", "Gérer mes préférences de notification"), at("/account"))
                : new Action(pick(language, "Stop gift emails to this address", "Ne plus recevoir d'e-mails sur les dons"), footer.optOutUrl());
    }

    private static String whyDonor(Language language) {
        return pick(language, "You receive this email because you gave to this case.", "Vous recevez ce message car vous avez donné pour ce cas.");
    }

    public EmailMessage collectionEnded(Language language, String name, CaseMail.CaseCard card, boolean goalReached, Gifts own, Footer footer) {
        String title = localized(language, card.titleEn(), card.titleFr());
        String received = money(card.receivedCents(), language);
        List<Row> panel = new ArrayList<>();
        panel.add(caseRow(language, card));
        if (card.goalCents() != null) {
            panel.add(new Row(pick(language, "Raised", "Collecté"), received + " " + pick(language, "of a", "sur un objectif de") + " "
                    + money(card.goalCents(), language) + pick(language, " goal", ""), true));
            long percent = card.goalCents() == 0 ? 0 : Math.min(999, Math.max(0, card.receivedCents()) * 100 / card.goalCents());
            panel.add(new Row(pick(language, "Progress", "Progression"), percent + (fr(language) ? " %" : "%"), false));
        } else {
            panel.add(new Row(pick(language, "Raised", "Collecté"), received, true));
        }
        panel.add(new Row(pick(language, "Gifts received", "Dons reçus"), String.valueOf(card.confirmedGifts()), false));
        panel.add(new Row(pick(language, "Your gifts", "Vos dons"), yourGifts(own, language), false));
        String heading;
        String subject;
        String message;
        if (goalReached) {
            heading = pick(language, "Together, we made it happen", "Ensemble, nous avons réussi");
            subject = pick(language, "Thank you: " + title + " reached its goal", "Merci : " + title + " a atteint son objectif");
            message = thanks(language, name) + " " + pick(language,
                    "Thanks to your generosity and to our community, a case you supported has reached its goal and no longer needs gifts.",
                    "Grâce à votre générosité et à notre communauté, un cas que vous avez soutenu a atteint son objectif et n'a plus besoin de dons.");
        } else {
            heading = pick(language, "The collection has ended", "La collecte est terminée");
            subject = pick(language, "Thank you: the collection for " + title + " has ended", "Merci : la collecte pour " + title + " est terminée");
            String raised = card.goalCents() == null
                    ? pick(language, "Together, donors raised " + received + ".", "Ensemble, les donateurs ont réuni " + received + ".")
                    : pick(language, "Together, donors raised " + received + " of the " + money(card.goalCents(), language) + " goal.",
                            "Ensemble, les donateurs ont réuni " + received + " sur un objectif de " + money(card.goalCents(), language) + ".");
            message = thanks(language, name) + " " + pick(language, "The collection for a case you supported has ended. ",
                    "La collecte pour un cas que vous avez soutenu est terminée. ") + raised;
        }
        String next = pick(language,
                "What happens next: gifts are no longer accepted for this case. Our team now hands the help over to the family and will post updates on the case page. We will write to you once more when the help has been delivered.",
                "Et maintenant ? Les dons ne sont plus acceptés pour ce cas. Notre équipe remet maintenant l'aide à la famille et publiera des nouvelles sur la page du cas. Nous vous écrirons une dernière fois lorsque l'aide aura été remise.");
        return new EmailMessage(language, subject, heading, goalReached ? Mark.SUCCESS : Mark.NEUTRAL, heading, List.of(message, next), panel,
                new Action(pick(language, "Follow the case", "Suivre le cas"), at("/cases/" + card.code())), track(language, footer),
                safety(language), footerLink(language, footer), null, null, whyDonor(language), null);
    }

    public EmailMessage helpDelivered(Language language, String name, CaseMail.CaseCard card, Gifts own, String handoverEn, String handoverFr,
                                      CaseMail.Picture picture, Footer footer, long deliveredCents, About about) {
        String title = localized(language, card.titleEn(), card.titleFr());
        List<Row> panel = new ArrayList<>();
        panel.add(caseRow(language, card));
        panel.add(new Row(pick(language, "Raised", "Collecté"), money(card.receivedCents(), language), true));
        panel.add(new Row(pick(language, "Your gifts", "Vos dons"), yourGifts(own, language), false));
        List<String> paragraphs = new ArrayList<>();
        paragraphs.add(thanks(language, name) + " " + pick(language, "The help for a case you supported has been handed over to the family.",
                "L'aide pour un cas que vous avez soutenu a été remise à la famille."));
        if (deliveredCents > 0) {
            // What still stands of the case's disbursements when the job runs (contract/money-out.md 9.1).
            // In FCFA, then about as much in the currency of the reader's latest standing gift (contract/currencies.md 8).
            String delivered = money(deliveredCents, language);
            if (about != null) {
                String converted = EmailFormats.money(Math.multiplyExact(about.units(), 100L), about.currency(), language);
                delivered = delivered + pick(language, ", about " + converted + ",", ", soit environ " + converted + ",");
            }
            paragraphs.add(pick(language, delivered + " was handed over to the family.", delivered + " ont été remis à la famille."));
        }
        String handover = localized(language, handoverEn, handoverFr);
        if (handover != null) {
            paragraphs.add(handover);
        }
        String heading = pick(language, "The help has been delivered", "L'aide a été remise");
        return new EmailMessage(language, pick(language, "The help has reached the family · ", "L'aide est arrivée à la famille · ") + title,
                heading, Mark.SUCCESS, heading, paragraphs, panel,
                new Action(pick(language, "See the case and its updates", "Voir le cas et ses nouvelles"), at("/cases/" + card.code())),
                track(language, footer), safety(language), footerLink(language, footer), null, picture(language, picture), whyDonor(language), null);
    }

    // ------------------------------------------------------------------ money out: a disbursement recorded (contract/money-out.md 9.2)

    private static String method(Language language, String method) {
        return switch (method) {
            case "cash" -> pick(language, "Cash", "Espèces");
            case "mobile_money" -> pick(language, "Mobile money", "Mobile money");
            case "bank_transfer" -> pick(language, "Bank transfer", "Virement bancaire");
            case "in_kind" -> pick(language, "In kind", "En nature");
            default -> pick(language, "Other", "Autre");
        };
    }

    /** To each super administrator, for an administrator's disbursement: never the note or the proof. */
    public EmailMessage disbursementRecorded(Language language, CaseMail.DisbursementNotice notice) {
        String title = localized(language, notice.titleEn(), notice.titleFr());
        String amount = money(notice.amountCents(), language);
        String heading = pick(language, "A disbursement was recorded", "Une remise d'aide a été enregistrée");
        String who = notice.recordedBy() == null ? pick(language, "An administrator", "Un administrateur") : notice.recordedBy();
        List<Row> panel = new ArrayList<>();
        panel.add(new Row(pick(language, "Case", "Cas"), title + " (" + notice.code() + ")", false));
        panel.add(new Row(pick(language, "Amount", "Montant"), amount, true));
        panel.add(new Row(pick(language, "Handed over on", "Remise le"), EmailFormats.date(notice.deliveredOn(), language), false));
        panel.add(new Row(pick(language, "How", "Comment"), method(language, notice.method()), false));
        panel.add(new Row(pick(language, "Recorded by", "Enregistrée par"), who, false));
        return new EmailMessage(language, heading + " · " + notice.code(), amount + " · " + title, Mark.NEUTRAL, heading,
                List.of(pick(language, who + " recorded help handed over to the beneficiary of " + notice.code() + ". It is public on the case's ledger.",
                        who + " a enregistré une aide remise au bénéficiaire de " + notice.code() + ". Elle est publique dans le registre du cas.")),
                panel,
                new Action(pick(language, "See the case's money", "Voir l'argent du cas"), at("/admin/cases/" + notice.code() + "/money")),
                null, null, null, null);
    }

    // ------------------------------------------------------------------ 12.8 emails to staff about review

    public EmailMessage reviewWaiting(Language language, CaseMail.CaseCard card, String authorName) {
        String title = localized(language, card.titleEn(), card.titleFr());
        String heading = pick(language, "A case is waiting for your review", "Un cas attend votre relecture");
        return new EmailMessage(language, heading + " · " + card.code(), title, Mark.NEUTRAL, heading,
                List.of(pick(language, (authorName == null ? "An administrator" : authorName) + " submitted a case for review.",
                        (authorName == null ? "Un administrateur" : authorName) + " a soumis un cas pour relecture.")),
                List.of(caseRow(language, card)),
                new Action(pick(language, "Review the case", "Relire le cas"), at("/admin/cases/" + card.code())), null, null, null, null);
    }

    public EmailMessage reviewApproved(Language language, CaseMail.CaseCard card) {
        String heading = pick(language, "Your case is approved and published", "Votre cas est approuvé et publié");
        return new EmailMessage(language, heading + " · " + card.code(), localized(language, card.titleEn(), card.titleFr()), Mark.SUCCESS, heading,
                List.of(pick(language, "The case you submitted is now on the public site.", "Le cas que vous avez soumis est maintenant sur le site public.")),
                List.of(caseRow(language, card)),
                new Action(pick(language, "See the case", "Voir le cas"), at("/cases/" + card.code())), null, null, null, null);
    }

    public EmailMessage reviewSentBack(Language language, CaseMail.CaseCard card, String comment) {
        String heading = pick(language, "Your case was sent back", "Votre cas vous a été renvoyé");
        List<String> paragraphs = new ArrayList<>();
        paragraphs.add(pick(language, "The reviewer sent your case back with this comment:", "La personne qui relit les cas vous l'a renvoyé avec ce commentaire :"));
        for (String part : comment.split("\n\n")) {
            paragraphs.add(part);
        }
        return new EmailMessage(language, heading + " · " + card.code(), localized(language, card.titleEn(), card.titleFr()), Mark.NEUTRAL, heading,
                paragraphs, List.of(caseRow(language, card)),
                new Action(pick(language, "Open the draft", "Ouvrir le brouillon"), at("/admin/cases/" + card.code())), null, null, null, null);
    }
}
