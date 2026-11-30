// Wording of the general fund's own page. The fund is not a case: no beneficiary, no goal, no
// deadline, and it never pays anyone directly; its money moves to cases, and each move shows in
// both records. Needs the owner's approval like all public wording.
import type { Locale } from '../api/public-types';
import { typeset } from '../i18n/typography';

const copy = {
  en: {
    eyebrow: 'Not tied to one case', back: 'Home', give: 'Give to the general fund',
    about: 'About the fund', received: 'Received', moved: 'Moved to cases', available: 'Available now',
    moneyNote: 'Received counts confirmed gifts, less any refund. Every move to a case appears in this record and in the record of the case that receives it.',
    rules: [
      'Gifts to the fund are kept until APV-GAKASINAY assigns them to a case: an urgent need, or a case that has not reached its goal.',
      'Every move to a case shows here and on that case’s page.',
      'The fund never pays a beneficiary directly.',
      'A reported gift stays pending and is not counted until it is confirmed.',
    ],
    seeWho: 'See who gave', moving: 'Recent supporters', pause: 'Pause', play: 'Play',
    entryTitle: 'The general fund', entryBody: 'Not sure which case to choose? A gift to the fund goes where it is needed most, and every move to a case is shown.', entryGive: 'Give to the general fund', entrySee: 'About the fund',
    noneOpen: 'There are no open cases right now. You can give to the general fund.',
  },
  fr: typeset({
    eyebrow: 'Pas lié à un seul cas', back: 'Accueil', give: 'Donner au fonds général',
    about: 'À propos du fonds', received: 'Reçu', moved: 'Transféré vers des cas', available: 'Disponible',
    moneyNote: 'Le montant reçu correspond aux dons confirmés, moins les remboursements. Chaque transfert vers un cas figure dans ce registre et dans celui du cas qui le reçoit.',
    rules: [
      'Les dons faits au fonds sont conservés jusqu’à ce qu’APV-GAKASINAY les attribue à un cas : un besoin urgent, ou un cas qui n’a pas atteint son objectif.',
      'Chaque transfert vers un cas apparaît ici et sur la page de ce cas.',
      'Le fonds ne verse jamais d’argent directement à un bénéficiaire.',
      'Un don déclaré reste en attente et n’est compté qu’une fois confirmé.',
    ],
    seeWho: 'Voir qui a donné', moving: 'Donateurs récents', pause: 'Pause', play: 'Reprendre',
    entryTitle: 'Le fonds général', entryBody: 'Vous ne savez pas quel cas choisir ? Un don au fonds va là où il est le plus utile, et chaque transfert vers un cas est affiché.', entryGive: 'Donner au fonds général', entrySee: 'À propos du fonds',
    noneOpen: 'Aucun cas n’est ouvert pour le moment. Vous pouvez donner au fonds général.',
  }),
} satisfies Record<Locale, Record<string, unknown>>;

export const fundCopy = (locale: Locale) => copy[locale];
