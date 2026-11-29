// Wording and content of the About and Contact pages. Fixed content: nothing here is read from the
// server, and nothing a visitor types is sent anywhere. The wording needs the owner's approval; no
// sentence may call the initiative a charity or say that a gift is tax-deductible.
import type { Locale } from '../api/public-types';

/** The public address of the organisers. It is published on purpose. */
export const CONTACT_EMAIL = 'info@apv.life';

type Text = Record<Locale, string>;
/** A member shown on the About page. `photo` is an imported picture; `bio` is shown when given. Each person agreed to appear. */
export interface Member { name: string; role: Text; bio?: Text; photo?: string }

export const MEMBERS: Member[] = [
  { name: 'Abdoul Bachir Zabeirou', role: { en: 'Founder', fr: 'Fondateur' } },
  { name: 'Salim Zabeirou', role: { en: 'Co-founder', fr: 'Cofondateur' } },
];

const copy = {
  en: {
    nav: { about: 'About', contact: 'Contact' },
    about: {
      title: 'About us', eyebrow: 'Who we are',
      lead: 'A small circle with a public record.',
      body: [
        'APV-GAKASINAY supports people in need, one case at a time. Each case is published with its goal, and every confirmed gift and every amount delivered is shown in a public record anyone can read.',
        'The site does not take payments. A gift is sent directly with one of the methods shown, then reported here; it is listed only after the organisers have verified it by hand.',
        'APV-GAKASINAY makes the final decision on how funds are used. Gifts are not tax-deductible.',
      ],
      team: 'The people behind it', contactLead: 'A question about a case or a gift?', contactLink: 'Contact us',
      photoOf: 'Portrait of {name}',
    },
    contact: {
      title: 'Contact us', eyebrow: 'Reach the organisers',
      lead: 'Write to us by email. We read every message and answer as soon as we can.',
      emailLabel: 'Email', copy: 'Copy address', copied: 'Copied',
      giftTitle: 'Writing about a gift?',
      gift: 'Give the reference of your gift: the first two groups of your tracking code, such as ABCD-2345. Do not send the whole tracking code.',
      safetyTitle: 'For your safety',
      safety: 'Never send a card number, a bank password or a verification code by email. We will never ask for them.',
      aboutLink: 'About us',
    },
  },
  fr: {
    nav: { about: 'À propos', contact: 'Contact' },
    about: {
      title: 'À propos', eyebrow: 'Qui nous sommes',
      lead: 'Un petit cercle avec un registre public.',
      body: [
        'APV-GAKASINAY soutient des personnes dans le besoin, un cas à la fois. Chaque cas est publié avec son objectif, et chaque don confirmé comme chaque montant remis figure dans un registre public que tout le monde peut consulter.',
        'Le site n’encaisse aucun paiement. Un don est envoyé directement par l’un des moyens indiqués, puis déclaré ici ; il n’apparaît qu’après vérification manuelle par les organisateurs.',
        'APV-GAKASINAY décide en dernier ressort de l’utilisation des fonds. Les dons ne sont pas déductibles des impôts.',
      ],
      team: 'Les personnes derrière l’initiative', contactLead: 'Une question sur un cas ou un don ?', contactLink: 'Nous contacter',
      photoOf: 'Portrait de {name}',
    },
    contact: {
      title: 'Nous contacter', eyebrow: 'Joindre les organisateurs',
      lead: 'Écrivez-nous par e-mail. Nous lisons chaque message et répondons dès que possible.',
      emailLabel: 'E-mail', copy: 'Copier l’adresse', copied: 'Copié',
      giftTitle: 'Votre message concerne un don ?',
      gift: 'Indiquez la référence de votre don : les deux premiers groupes de votre code de suivi, par exemple ABCD-2345. N’envoyez pas le code de suivi complet.',
      safetyTitle: 'Pour votre sécurité',
      safety: 'N’envoyez jamais un numéro de carte, un mot de passe bancaire ou un code de vérification par e-mail. Nous ne vous les demanderons jamais.',
      aboutLink: 'À propos',
    },
  },
} as const;
export const siteCopy = (locale: Locale) => copy[locale];
