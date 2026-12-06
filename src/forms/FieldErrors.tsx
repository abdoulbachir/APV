// One way to show a refused form, for every form outside the identity screens: each field that is
// not acceptable gets a red edge and its own sentence under it, and a summary at the top lists every
// problem with a link to its field. The summary takes the focus, so the page scrolls to it and a
// screen reader reads it. Nothing here is sent anywhere.
import { useEffect, useRef } from 'react';
import { useI18n } from '../i18n/I18nContext';
import { colon } from '../i18n/typography';

/** Problems by the id of the input they belong to. */
export type FieldErrors = Record<string, string>;
export type Problems = { fields: FieldErrors; general: string | null; shown: number };
export const noProblems: Problems = { fields: {}, general: null, shown: 0 };

/** Props for an input: marks it invalid and ties it to its sentence. */
export function invalidProps(id: string, fields: FieldErrors, hintId?: string) {
  const error = fields[id];
  const describedBy = [error ? id + '-error' : null, hintId ?? null].filter(Boolean).join(' ');
  return { 'aria-invalid': error ? true : undefined, 'aria-describedby': describedBy || undefined } as const;
}

export function FieldError({ id, fields }: { id: string; fields: FieldErrors }) {
  return fields[id] ? <p id={id + '-error'} className="identity-field-error">{fields[id]}</p> : null;
}

/** The summary. `shown` changes on every refusal, so the focus moves to it each time. */
export function ErrorSummary({ problems, title, labels }: { problems: Problems; title: string; labels: Record<string, string> }) {
  const box = useRef<HTMLDivElement>(null); const { locale } = useI18n();
  const entries = Object.entries(problems.fields);
  useEffect(() => {
    if (problems.shown && box.current) { box.current.focus({ preventScroll: true }); box.current.scrollIntoView({ block: 'center' }); }
  }, [problems.shown]);
  if (!problems.general && entries.length === 0) return null;
  return <div ref={box} className="identity-error" role="alert" tabIndex={-1}>
    <p>{problems.general ?? title}</p>
    {entries.length > 0 && <ul>{entries.map(([id, message]) =>
      <li key={id}><a href={'#' + id} onClick={event => { event.preventDefault(); const field = document.getElementById(id); field?.focus(); field?.scrollIntoView({ block: 'center' }); }}>
        {labels[id] ? `${labels[id]}${colon(locale)}${message}` : message}</a></li>)}</ul>}
  </div>;
}

/** The server's card rule (lifecycle 3.3): 13 to 19 digits once spaces and dashes are removed, with a valid check digit. */
export function looksLikeCardNumber(text: string): boolean {
  const digits = text.replace(/[\s-]/g, '');
  if (!/^\d{13,19}$/.test(digits)) return false;
  let sum = 0;
  for (let i = 0; i < digits.length; i++) {
    let d = Number(digits[digits.length - 1 - i]);
    if (i % 2 === 1) { d *= 2; if (d > 9) d -= 9; }
    sum += d;
  }
  return sum % 10 === 0;
}

/** Length in characters as the server counts them (code points). */
export const length = (text: string) => [...text].length;
