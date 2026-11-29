// Wording of the About and Contact pages. The members of the About page come from the server
// (GET /team); no name is written in the code. Nothing a visitor types is sent anywhere. The wording needs the owner's approval; no
// sentence may call the initiative a charity or say that a gift is tax-deductible.
import type { Locale } from '../api/public-types';

/** The public address of the organisers. It is published on purpose. */
export const CONTACT_EMAIL = 'info@apv.life';

const copy = {
  en: {
    nav: { about: 'About', contact: 'Contact' },
    about: {
      title: 'About us', eyebrow: 'Who we are',
      lead: 'Help a parent, and you help a whole family.',
      body: [
        'APV stands for Aide au Parent Vulnérable: help for the vulnerable parent. Gakasinay means help in one of Niger’s languages. We support mothers and fathers in Niger who are carrying more than anyone should have to carry alone.',
        'Behind every parent in difficulty there are children. When a single mother can feed her family again, or a father gets back on his feet, the children are the first to feel it. That is why we start with the parent.',
        'It began simply. Abdoul Bachir Zabeirou saw how many families in Niger were struggling and decided not to look away. With his brother Salim he started doing what two people can, and four families had been helped before this site existed. It was built so that anyone who shares that wish can help too.',
        'Each case is one parent and one clear need. Every confirmed gift and every amount delivered is shown in a public record anyone can read. The site does not take payments: you send your gift directly with one of the methods shown, then report it here, and it is listed once the organisers have verified it by hand.',
        'APV-GAKASINAY makes the final decision on how funds are used. Gifts are not tax-deductible.',
      ],
      team: 'The people behind it', retry: 'Try again', contactLead: 'A question about a case or a gift?', contactLink: 'Contact us',
      teamUnavailable: 'The team could not be loaded.',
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
      lead: 'Aider un parent, c’est aider toute une famille.',
      body: [
        'APV signifie Aide au Parent Vulnérable, et gakasinay veut dire « aide » dans l’une des langues du Niger. Nous soutenons des mères et des pères du Niger qui portent plus que ce qu’une personne devrait porter seule.',
        'Derrière chaque parent en difficulté, il y a des enfants. Quand une mère seule peut de nouveau nourrir sa famille, ou qu’un père se relève, ce sont les enfants qui le ressentent en premier. C’est pourquoi nous commençons par le parent.',
        'Tout a commencé simplement. Abdoul Bachir Zabeirou a vu combien de familles souffraient au Niger et a décidé de ne pas détourner le regard. Avec son frère Salim, il a commencé à faire ce que deux personnes peuvent faire, et quatre familles avaient déjà été aidées avant l’existence de ce site. Il a été créé pour que toute personne qui partage ce souhait puisse aider à son tour.',
        'Chaque cas, c’est un parent et un besoin clair. Chaque don confirmé comme chaque montant remis figure dans un registre public que tout le monde peut consulter. Le site n’encaisse aucun paiement : vous envoyez votre don directement par l’un des moyens indiqués, puis vous le déclarez ici, et il apparaît une fois vérifié manuellement par les organisateurs.',
        'APV-GAKASINAY décide en dernier ressort de l’utilisation des fonds. Les dons ne sont pas déductibles des impôts.',
      ],
      team: 'Les personnes derrière l’initiative', retry: 'Réessayer', contactLead: 'Une question sur un cas ou un don ?', contactLink: 'Nous contacter',
      teamUnavailable: 'L’équipe n’a pas pu être chargée.',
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
