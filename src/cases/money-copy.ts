// Wording of the money screens (contract/money-out.md), English and French. The confirmation
// summaries of MO 7.1 are sentences with the amount already formatted in its currency.
import type { Locale } from '../api/public-types';
import { typeset } from '../i18n/typography';

const en = {
  title: 'Money', titleOf: 'Money of {code}', fund: 'the general fund', back: 'Back to the case', backFund: 'Back to the fund text', loading: 'Loading…', retry: 'Try again',
  open: 'Money: disbursements and transfers', noPermission: 'This account cannot record the money of cases.',
  amountFormat: 'Digits, with a dot or a comma before the cents: 1200 or 300.50. No thousands separator.',
  totals: { goal: 'Goal', received: 'Received', delivered: 'Handed over', available: 'Available', surplus: 'Above goal', none: 'none', shortfall: 'This case has handed over more than it holds. New disbursements and transfers out wait until money comes in.' },
  confirm: { yes: 'Yes, record it', change: 'Change', sending: 'Recording…', duplicate: 'Check first: {what}', publicReason: 'The reason will be public on both ledgers.', done: 'Recorded.' },
  withdrawn: 'This case was withdrawn: a note you write is not kept, and a transfer’s reason is replaced by the neutral notice.',
  methods: { cash: 'in cash', mobile_money: 'by mobile money', bank_transfer: 'by bank transfer', in_kind: 'in kind', other: 'another way' } as Record<string, string>,
  methodLabels: { cash: 'Cash', mobile_money: 'Mobile money', bank_transfer: 'Bank transfer', in_kind: 'In kind', other: 'Other' } as Record<string, string>,
  disburse: {
    title: 'Record help handed over', amount: 'Amount in dollars', amountHint: 'What was handed over, not more than what is available. Digits, with a dot or a comma before the cents: 1200 or 300.50.', date: 'Day it was handed over', method: 'How',
    note: 'Private note', noteHint: 'Optional, at most 500 characters. Staff only; never on the site.', review: 'Review before recording',
    summary: 'Record {amount} handed over to {case} on {date}, {method}?',
    duplicate: 'a disbursement of {amount} was recorded on {date}.', fundNever: 'The general fund never hands money over directly: transfer it to a case first.',
  },
  list: { disbursements: 'Help handed over', transfers: 'Transfers', none: 'Nothing yet.', by: 'recorded by {name}', imported: 'recorded before this version', standing: 'Still stands: {amount}',
    corrections: 'Corrections', reasonOf: { recorded_in_error: 'recorded in error', wrong_amount: 'wrong amount', wrong_case: 'wrong case', money_returned: 'money came back', other: 'other' } as Record<string, string>,
    from: 'From {from} to {to}', reversals: 'Undone' },
  proof: { title: 'Proof', none: 'No proof.', choose: 'Choose a photo or receipt', hint: 'JPEG or PNG, at most 5 MB. Private: staff only, never on the site. The server keeps its own copy without location or device data.',
    upload: 'Attach the proof', replace: 'Replace the proof', remove: 'Remove the proof', failed: 'The proof could not be loaded.', label: 'Proof of the disbursement of {date}', added: 'Proof attached.', removed: 'Proof removed.' },
  correct: {
    title: 'Correct this disbursement', question: 'Did money come back from the beneficiary?', yes: 'Yes, money came back', no: 'No, the record is wrong',
    reason: 'What is wrong', amount: 'Amount to correct, in dollars', note: 'Private note', noteHint: 'Required, at most 500 characters. Why.', review: 'Review before recording',
    summary: 'Correct {amount} of the disbursement of {date} on {case}: {reason}?', open: 'Correct', super: 'Only the super administrator corrects a disbursement.',
  },
  transfer: {
    title: 'Move money', surplus: 'Transfer the surplus', from: 'From', to: 'To', codeHint: 'A case code, or FUND for the general fund.', amount: 'Amount in dollars', date: 'Day of the transfer',
    reasonEn: 'Reason, English', reasonFr: 'Reason, French', reasonHint: 'Public, on both ledgers. One language is enough; 10 to 300 characters. Name no private detail. If a case involved was withdrawn, the neutral notice replaces it.', review: 'Review before recording',
    withdrawnReason: '{codes}: withdrawn. The neutral notice will be the public reason, not what you wrote.',
    summary: 'Move {amount} from {from} to {to} on {date}?', duplicate: 'a transfer of {amount} between these two was recorded on {date}.',
    undo: 'Undo', undoTitle: 'Undo this transfer', undoAmount: 'Amount to move back, in dollars', undoSummary: 'Move {amount} back from {to} to {from}?',
  },
  errors: {
    generic: 'Something went wrong.', network_error: 'Could not reach the server. Check the connection and try again.',
    unknownOutcome: 'The answer did not arrive, so this may have been recorded. The lists below are read again: check them. Pressing “Yes, record it” again is safe: it is never recorded twice.',
    validation_error: 'Some values were refused: {fields}.', case_not_found: 'No such case.', disbursement_not_found: 'This disbursement no longer exists.', transfer_not_found: 'This transfer no longer exists.',
    case_state_conflict: 'This case does not allow this now.', money_exceeds_available: 'That is more than what is available. Nothing was recorded.',
    correction_exceeds_remaining: 'That is more than what still stands.', idempotency_key_reused: 'This was already sent with other values. Review it again.',
    proof_invalid: 'This file is not a JPEG or PNG the server can read.', proof_not_found: 'There is no proof.', payload_too_large: 'The file is larger than 5 MB.',
    unsupported_media_type: 'Only JPEG and PNG pictures are accepted.', forbidden: 'This account cannot do this.', rate_limited: 'Too many requests. Wait a little.',
    csrf_invalid: 'Your session changed. Nothing was sent again; check the page and try once more.', unauthenticated: 'You are signed out. Sign in again.', unavailable: 'The server is busy. Try again in a moment.',
    amount: 'Write an amount such as 1200 or 300.50, without a thousands separator.', required: 'Fill this in.', reasonNeeded: 'Write the reason in at least one language.',
  } as Record<string, string>,
};

const fr: typeof en = typeset({
  title: 'Argent', titleOf: 'Argent de {code}', fund: 'le fonds général', back: 'Retour au cas', backFund: 'Retour au texte du fonds', loading: 'Chargement…', retry: 'Réessayer',
  open: 'Argent : remises et transferts', noPermission: 'Ce compte ne peut pas enregistrer l’argent des cas.',
  amountFormat: 'Des chiffres, avec une virgule ou un point avant les centimes : 1200 ou 300,50. Sans séparateur de milliers.',
  totals: { goal: 'Objectif', received: 'Reçu', delivered: 'Remis', available: 'Disponible', surplus: 'Au-dessus de l’objectif', none: 'aucun', shortfall: 'Ce cas a remis plus qu’il ne détient. Les nouvelles remises et les transferts sortants attendent que de l’argent arrive.' },
  confirm: { yes: 'Oui, enregistrer', change: 'Modifier', sending: 'Enregistrement…', duplicate: 'Vérifiez d’abord : {what}', publicReason: 'Le motif sera public sur les deux registres.', done: 'Enregistré.' },
  withdrawn: 'Ce cas a été retiré : une note n’est pas conservée, et le motif d’un transfert est remplacé par l’avis neutre.',
  methods: { cash: 'en espèces', mobile_money: 'par mobile money', bank_transfer: 'par virement', in_kind: 'en nature', other: 'autrement' } as Record<string, string>,
  methodLabels: { cash: 'Espèces', mobile_money: 'Mobile money', bank_transfer: 'Virement', in_kind: 'En nature', other: 'Autre' } as Record<string, string>,
  disburse: {
    title: 'Enregistrer une aide remise', amount: 'Montant en dollars', amountHint: 'Ce qui a été remis, pas plus que le disponible. Des chiffres, avec une virgule ou un point avant les centimes : 1200 ou 300,50.', date: 'Jour de la remise', method: 'Comment',
    note: 'Note privée', noteHint: 'Facultative, 500 caractères au plus. Pour l’équipe seulement ; jamais sur le site.', review: 'Vérifier avant d’enregistrer',
    summary: 'Enregistrer {amount} remis à {case} le {date}, {method} ?',
    duplicate: 'une remise de {amount} a été enregistrée le {date}.', fundNever: 'Le fonds général ne remet jamais d’argent directement : transférez-le d’abord à un cas.',
  },
  list: { disbursements: 'Aides remises', transfers: 'Transferts', none: 'Rien pour l’instant.', by: 'enregistré par {name}', imported: 'enregistré avant cette version', standing: 'Reste valable : {amount}',
    corrections: 'Corrections', reasonOf: { recorded_in_error: 'enregistré par erreur', wrong_amount: 'mauvais montant', wrong_case: 'mauvais cas', money_returned: 'argent rendu', other: 'autre' } as Record<string, string>,
    from: 'De {from} à {to}', reversals: 'Annulé' },
  proof: { title: 'Justificatif', none: 'Aucun justificatif.', choose: 'Choisir une photo ou un reçu', hint: 'JPEG ou PNG, 5 Mo au plus. Privé : pour l’équipe seulement, jamais sur le site. Le serveur garde sa propre copie, sans données de localisation ni d’appareil.',
    upload: 'Joindre le justificatif', replace: 'Remplacer le justificatif', remove: 'Retirer le justificatif', failed: 'Le justificatif n’a pas pu être chargé.', label: 'Justificatif de la remise du {date}', added: 'Justificatif joint.', removed: 'Justificatif retiré.' },
  correct: {
    title: 'Corriger cette remise', question: 'De l’argent est-il revenu du bénéficiaire ?', yes: 'Oui, de l’argent est revenu', no: 'Non, l’enregistrement est faux',
    reason: 'Ce qui est faux', amount: 'Montant à corriger, en dollars', note: 'Note privée', noteHint: 'Obligatoire, 500 caractères au plus. Pourquoi.', review: 'Vérifier avant d’enregistrer',
    summary: 'Corriger {amount} de la remise du {date} sur {case} : {reason} ?', open: 'Corriger', super: 'Seul le super administrateur corrige une remise.',
  },
  transfer: {
    title: 'Transférer de l’argent', surplus: 'Transférer l’excédent', from: 'De', to: 'Vers', codeHint: 'Un code de cas, ou FUND pour le fonds général.', amount: 'Montant en dollars', date: 'Jour du transfert',
    reasonEn: 'Motif, anglais', reasonFr: 'Motif, français', reasonHint: 'Public, sur les deux registres. Une langue suffit ; 10 à 300 caractères. Aucun détail privé. Si l’un des cas a été retiré, l’avis neutre le remplace.', review: 'Vérifier avant d’enregistrer',
    withdrawnReason: '{codes} : retiré. L’avis neutre sera le motif public, et non ce que vous avez écrit.',
    summary: 'Transférer {amount} de {from} vers {to} le {date} ?', duplicate: 'un transfert de {amount} entre ces deux a été enregistré le {date}.',
    undo: 'Annuler', undoTitle: 'Annuler ce transfert', undoAmount: 'Montant à renvoyer, en dollars', undoSummary: 'Renvoyer {amount} de {to} vers {from} ?',
  },
  errors: {
    generic: 'Une erreur est survenue.', network_error: 'Le serveur est injoignable. Vérifiez la connexion et réessayez.',
    unknownOutcome: 'La réponse n’est pas arrivée : ceci a peut-être été enregistré. Les listes ci-dessous sont relues : vérifiez-les. Appuyer de nouveau sur « Oui, enregistrer » est sans risque : rien n’est jamais enregistré deux fois.',
    validation_error: 'Certaines valeurs ont été refusées : {fields}.', case_not_found: 'Ce cas n’existe pas.', disbursement_not_found: 'Cette remise n’existe plus.', transfer_not_found: 'Ce transfert n’existe plus.',
    case_state_conflict: 'Ce cas ne le permet pas pour l’instant.', money_exceeds_available: 'C’est plus que le disponible. Rien n’a été enregistré.',
    correction_exceeds_remaining: 'C’est plus que ce qui reste valable.', idempotency_key_reused: 'Ceci a déjà été envoyé avec d’autres valeurs. Vérifiez à nouveau.',
    proof_invalid: 'Ce fichier n’est pas un JPEG ou un PNG lisible par le serveur.', proof_not_found: 'Il n’y a pas de justificatif.', payload_too_large: 'Le fichier dépasse 5 Mo.',
    unsupported_media_type: 'Seules les images JPEG et PNG sont acceptées.', forbidden: 'Ce compte ne peut pas faire cela.', rate_limited: 'Trop de demandes. Patientez un peu.',
    csrf_invalid: 'Votre session a changé. Rien n’a été renvoyé ; vérifiez la page et réessayez.', unauthenticated: 'Vous êtes déconnecté. Reconnectez-vous.', unavailable: 'Le serveur est occupé. Réessayez dans un instant.',
    amount: 'Écrivez un montant comme 1200 ou 300,50, sans séparateur de milliers.', required: 'Remplissez ce champ.', reasonNeeded: 'Écrivez le motif dans au moins une langue.',
  } as Record<string, string>,
});

export const moneyCopy = (locale: Locale) => (locale === 'fr' ? fr : en);
export type MoneyCopy = typeof en;
