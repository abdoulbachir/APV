// French typography. French puts a space before two-part punctuation, and that space must not
// break, or the mark wraps onto a line of its own: a narrow no-break space before ; ? ! and a
// normal one before : and inside « ». The French copy is written with ordinary spaces, which are
// easier to read and edit, and passes through typeset() once when it is loaded.
import type { Locale } from './translations';

const NARROW = ' ';
const NBSP = ' ';

export function frenchSpacing(text: string): string {
  return text
    .replace(/\s+([;?!])/g, `${NARROW}$1`)
    .replace(/\s+:/g, `${NBSP}:`)
    .replace(/«\s+/g, `«${NBSP}`)
    .replace(/\s+»/g, `${NBSP}»`);
}

/** Applies frenchSpacing to every string of a copy object, keeping its shape and type. */
export function typeset<T>(value: T): T {
  if (typeof value === 'string') return frenchSpacing(value) as T;
  if (Array.isArray(value)) return value.map(item => typeset(item)) as T;
  if (value && typeof value === 'object') {
    return Object.fromEntries(Object.entries(value).map(([key, item]) => [key, typeset(item)])) as T;
  }
  return value;
}

/** The separator between a label and its value, for colons written by the code rather than the copy. */
export const colon = (locale: Locale) => (locale === 'fr' ? `${NBSP}: ` : ': ');
