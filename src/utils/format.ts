import type { Locale } from '../i18n/translations';

export function formatDate(iso: string, locale: Locale, long = false) {
  return new Intl.DateTimeFormat(locale === 'fr' ? 'fr-FR' : 'en-US', {
    month: long ? 'long' : 'short', day: 'numeric', year: long ? 'numeric' : undefined,
    ...(/^\d{4}-\d{2}-\d{2}$/.test(iso) ? { timeZone: 'UTC' } : {}),
  }).format(new Date(iso));
}
