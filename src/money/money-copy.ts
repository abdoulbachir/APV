// Wording of currencies (contract/currencies.md 6): the switch, converted amounts and the rate note.
// French wording is reviewed with everything else before production.
import type { CurrencyCode } from './currency';

const en = {
  switchLabel: 'Currency',
  options: { XOF: 'FCFA', USD: 'USD', EUR: 'EUR' } as Record<CurrencyCode, string>,
  names: { XOF: 'FCFA', USD: 'dollars', EUR: 'euros' } as Record<CurrencyCode, string>,
  lessThan: 'less than {amount}',
  note: 'Amounts in {name} are converted from FCFA at {one} = {rate}\u00a0FCFA (rate of {date}) and rounded.',
  unavailable: 'Amounts are in FCFA: the exchange rates could not be read just now.',
  counted: 'counted as {amount}',
  countedAt: 'counted as {amount} ({one} = {rate}\u00a0FCFA)',
  paidCounted: '{paid}, counted as {amount}',
};

const fr: typeof en = {
  switchLabel: 'Devise',
  options: { XOF: 'FCFA', USD: 'USD', EUR: 'EUR' },
  names: { XOF: 'FCFA', USD: 'dollars', EUR: 'euros' },
  lessThan: 'moins de {amount}',
  note: 'Les montants en {name} sont convertis depuis le FCFA à {one} = {rate}\u00a0FCFA (taux du {date}) et arrondis.',
  unavailable: 'Montants en FCFA : les taux de change n’ont pas pu être lus pour l’instant.',
  counted: 'compté {amount}',
  countedAt: 'compté {amount} ({one} = {rate}\u00a0FCFA)',
  paidCounted: '{paid}, compté {amount}',
};

export const moneyCopy = (locale: 'en' | 'fr') => (locale === 'fr' ? fr : en);
