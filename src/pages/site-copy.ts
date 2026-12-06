// Wording of the About and Contact pages. The members of the About page come from the server
// (GET /team); no name is written in the code. Nothing a visitor types is sent anywhere. The wording needs the owner's approval; no
// sentence may call the initiative a charity or say that a gift is tax-deductible.
import type { Locale } from '../api/public-types';
import { typeset } from '../i18n/typography';

/** The public address of the organisers. It is published on purpose. */
export const CONTACT_EMAIL = 'info@apv.life';

const copy = {
  en: {
    nav: { about: 'About', contact: 'Contact', track: 'Track a gift' },
    about: {
      title: 'About us', eyebrow: 'Who we are',
      lead: 'Help a parent, and you help a whole family.',
      body: [
        'APV stands for Aide au Parent Vulnérable: help for the vulnerable parent. We support mothers and fathers in Niger who are carrying more than anyone should have to carry alone.',
        'Behind every parent in difficulty there are children. When a single mother can feed her family again, or a father gets back on his feet, the children are the first to feel it. That is why we start with the parent.',
        'It began simply. We saw how many families in Niger were struggling and decided not to look away. We started small, helping where we could. This site exists so that anyone who shares that wish can help too.',
        'Each case is one parent and one clear need. Every confirmed gift and every amount delivered is shown in a public record anyone can read. The site does not take payments: you send your gift directly with one of the methods shown, then report it here, and it is listed once the organisers have verified it by hand.',
        'APV-GAKASINAY makes the final decision on how funds are used. Gifts are not tax-deductible.',
      ],
      team: 'The people behind it', retry: 'Try again', contactLead: 'A question about a case or a gift?', contactLink: 'Contact us',
      teamUnavailable: 'The team could not be loaded.',
    },
    contact: {
      title: 'Contact us', eyebrow: 'Reach the organisers',
      lead: 'Write to us with this form or by email. We read every message and answer as soon as we can.',
      emailLabel: 'Email', copy: 'Copy address', copied: 'Copied',
      giftTitle: 'Writing about a gift?',
      gift: 'Give the reference of your gift: the first two groups of your tracking code, such as ABCD-2345. Do not send the whole tracking code.',
      safetyTitle: 'For your safety',
      safety: 'Never send a card number, a bank password or a verification code by email. We will never ask for them.',
      aboutLink: 'About us',
      form: {
        title: 'Write to us here', intro: 'Every field is required, except the gift reference. We answer by email, at the address you give. We never send anything else to it.',
        name: 'Your name', email: 'Your email address', emailHint: 'We answer at this address.',
        topic: 'What is it about?', choose: 'Choose…', topics: { gift: 'A gift', case: 'A case', giving: 'Giving another way', other: 'Something else' },
        reference: 'Gift reference (optional)', referenceHint: 'The first two groups of your tracking code, such as ABCD-2345. Never the whole code.',
        message: 'Your message', messageHint: '10 to 2,000 characters.', website: 'Website (leave empty)',
        send: 'Send the message', sending: 'Sending…', problems: 'The message was not sent. Check these fields:',
        sent: 'Your message was sent. The organisers will answer by email at the address you gave.',
        nameInvalid: 'Write your name, at most 80 characters.', nameChars: 'Remove the control characters, and the characters that are invisible or change the direction of text.',
        nameCard: 'A name cannot be a card number.',
        emailInvalid: 'Write an email address, such as name@example.org.', topicInvalid: 'Choose what your message is about.',
        referenceInvalid: 'Write the reference as two groups of four characters, such as ABCD-2345.',
        referenceWhole: 'This is a whole tracking code. Give only its first two groups, such as ABCD-2345: the whole code is a secret.',
        messageShort: 'Write at least 10 characters.', messageLong: 'Write at most 2,000 characters.',
        messageChars: 'Remove the tabs and control characters. Line breaks are fine.',
        messageCard: 'Your message seems to contain a card number. Never send one.', messageCode: 'Your message seems to contain a whole tracking code. Give only its first two groups, such as ABCD-2345.',
        longNumber: 'If it is not a card number, put a dot or a slash between groups of digits, or give only the last four.',
        unknown: 'The form was refused. Reload the page and try again.',
        tooMany: 'You have sent several messages already. Try again later, or write to info@apv.life.',
        paused: 'The form is closed for the moment. Write to info@apv.life.',
        lost: 'The message may not have been sent: the answer was lost. Try again in a moment, or write to info@apv.life.',
        session: 'Your session changed. Send the message again.',
      },
    },
  },
  fr: typeset({
    nav: { about: 'À propos', contact: 'Contact', track: 'Suivre un don' },
    about: {
      title: 'À propos', eyebrow: 'Qui nous sommes',
      lead: 'Aider un parent, c’est aider toute une famille.',
      body: [
        'APV signifie Aide au Parent Vulnérable. Nous accompagnons les mères et les pères au Niger qui font face à des difficultés qu’aucun parent ne devrait avoir à surmonter seul.',
        'Derrière chaque parent en difficulté, il y a des enfants. Quand une mère seule peut de nouveau nourrir sa famille, ou qu’un père se relève, ce sont les enfants qui le ressentent en premier. C’est pourquoi nous commençons par le parent.',
        'Tout a commencé simplement. Nous avons vu combien de familles souffraient au Niger et avons décidé de ne pas détourner le regard. Nous avons débuté modestement, en aidant là où nous le pouvions. Ce site existe pour que toute personne qui partage ce souhait puisse aider à son tour.',
        'Chaque cas, c’est un parent et un besoin clair. Chaque don confirmé comme chaque montant remis figure dans un registre public que tout le monde peut consulter. Le site n’encaisse aucun paiement : vous envoyez votre don directement par l’un des moyens indiqués, puis vous le déclarez ici. Celui-ci sera publié après vérification par les organisateurs.',
        'APV-GAKASINAY décide en dernier ressort de l’utilisation des fonds. Les dons ne sont pas déductibles des impôts.',
      ],
      team: 'L’équipe d’APV', retry: 'Réessayer', contactLead: 'Une question sur un cas ou un don ?', contactLink: 'Nous contacter',
      teamUnavailable: 'Impossible d’afficher l’équipe pour le moment.',
    },
    contact: {
      title: 'Nous contacter', eyebrow: 'Joindre les organisateurs',
      lead: 'Écrivez-nous avec ce formulaire ou par e-mail. Nous lisons chaque message et répondons dès que possible.',
      emailLabel: 'E-mail', copy: 'Copier l’adresse', copied: 'Copié',
      giftTitle: 'Votre message concerne un don ?',
      gift: 'Indiquez la référence de votre don : les deux premiers groupes de votre code de suivi, par exemple ABCD-2345. N’envoyez pas le code de suivi complet.',
      safetyTitle: 'Pour votre sécurité',
      safety: 'N’envoyez jamais de numéro de carte, de mot de passe bancaire ni de code de vérification par e-mail. Nous ne vous les demanderons jamais.',
      aboutLink: 'À propos',
      form: {
        title: 'Nous écrire ici', intro: 'Tous les champs sont obligatoires, sauf la référence du don. Nous répondons par e-mail, à l’adresse indiquée. Nous n’y envoyons rien d’autre.',
        name: 'Votre nom', email: 'Votre adresse e-mail', emailHint: 'Nous répondons à cette adresse.',
        topic: 'À quel sujet ?', choose: 'Choisir…', topics: { gift: 'Un don', case: 'Un cas', giving: 'Donner autrement', other: 'Autre chose' },
        reference: 'Référence du don (facultatif)', referenceHint: 'Les deux premiers groupes de votre code de suivi, par exemple ABCD-2345. Jamais le code complet.',
        message: 'Votre message', messageHint: '10 à 2 000 caractères.', website: 'Site web (laisser vide)',
        send: 'Envoyer le message', sending: 'Envoi…', problems: 'Le message n’a pas été envoyé. Vérifiez ces champs :',
        sent: 'Votre message a été envoyé. Les organisateurs répondront par e-mail à l’adresse indiquée.',
        nameInvalid: 'Écrivez votre nom, 80 caractères au plus.', nameChars: 'Retirez les caractères de contrôle, et les caractères invisibles ou qui changent le sens du texte.',
        nameCard: 'Un nom ne peut pas être un numéro de carte.',
        emailInvalid: 'Écrivez une adresse e-mail, comme nom@exemple.org.', topicInvalid: 'Choisissez le sujet de votre message.',
        referenceInvalid: 'Écrivez la référence en deux groupes de quatre caractères, comme ABCD-2345.',
        referenceWhole: 'C’est un code de suivi complet. N’en donnez que les deux premiers groupes, comme ABCD-2345 : le code complet est secret.',
        messageShort: 'Écrivez au moins 10 caractères.', messageLong: 'Écrivez 2 000 caractères au plus.',
        messageChars: 'Retirez les tabulations et les caractères de contrôle. Les retours à la ligne sont acceptés.',
        messageCard: 'Votre message semble contenir un numéro de carte. N’en envoyez jamais.', messageCode: 'Votre message semble contenir un code de suivi complet. N’en donnez que les deux premiers groupes, comme ABCD-2345.',
        longNumber: 'Si ce n’est pas un numéro de carte, mettez un point ou une barre oblique entre les groupes de chiffres, ou n’en donnez que les quatre derniers.',
        unknown: 'Le formulaire a été refusé. Rechargez la page, puis réessayez.',
        tooMany: 'Vous avez déjà envoyé plusieurs messages. Réessayez plus tard, ou écrivez à info@apv.life.',
        paused: 'Le formulaire est fermé pour le moment. Écrivez à info@apv.life.',
        lost: 'Le message n’a peut-être pas été envoyé : la réponse a été perdue. Réessayez dans un moment, ou écrivez à info@apv.life.',
        session: 'Votre session a changé. Envoyez de nouveau le message.',
      },
    },
  }),
} as const;
export const siteCopy = (locale: Locale) => copy[locale];
