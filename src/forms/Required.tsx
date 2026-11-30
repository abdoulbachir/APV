// Required fields carry a red asterisk, and a form that has them says once, at the top, what the
// asterisk means. Both are for the eye only: each required field also has `required` (or
// `aria-required`), which screen readers announce, so the asterisk is hidden from them rather than
// read out as "star". Forms with a single field (a code, a search) are not marked: there is nothing
// to tell apart.
import { useI18n } from '../i18n/I18nContext';

const words = {
  en: ['Fields marked ', ' are required.'],
  fr: ['Les champs marqués d’un ', ' sont obligatoires.'],
} as const;

export function RequiredMark() {
  return <span className="required-mark" aria-hidden="true">*</span>;
}

export function RequiredNote() {
  const { locale } = useI18n(); const [before, after] = words[locale];
  return <p className="required-note" aria-hidden="true">{before}<RequiredMark />{after}</p>;
}
