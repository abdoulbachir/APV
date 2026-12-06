// Shared parts of the site administration screens (contract/site-administration.md 10). No change here
// asks for the re-check (SI 1, C1): a change is sent once with the screen's token, through M7's
// useChange. After an answer that says something changed meanwhile, or that leaves the result unknown,
// the page reads what is true now. After each change, focus goes to the line that says what happened.
import { useEffect, useRef, useState, type ReactNode } from 'react';
import type { Locale } from '../api/public-types';
import type { SiteAdminError } from '../api/site-admin-client';
import { superAdminCopy } from './super-admin-copy';
import { fill, SuperAdmin } from './super-admin-shared';
import type { SiteAdminCopy } from './site-admin-copy';
import type { Permission } from '../api/generated/identity-api';

export { fill };

/** The page for the super administrator with this permission, its token read once (as in M7). */
export function SiteAdmin({ permission, s, locale, children }: { permission: Permission; s: SiteAdminCopy; locale: Locale; children: ReactNode }) {
  const sa = superAdminCopy(locale);
  return <SuperAdmin permission={permission} c={{ ...sa, noPermission: s.noPermission }}>{children}</SuperAdmin>;
}

/** Whether the answer leaves the result unknown: no answer, or a server failure. */
export const lostAnswer = (error: SiteAdminError) => error.status === 0 || error.status >= 500;
/** Whether the page must read what is true now: something changed meanwhile, is gone, or the answer was lost. */
export const readAgain = (error: SiteAdminError) => error.status === 404 || error.status === 409 || lostAnswer(error);

/** An error in words (SI 10: "each 409 shown in words"). */
export function errorWords(s: SiteAdminCopy, locale: Locale, error: SiteAdminError, values: Record<string, string> = {}): string {
  if (error.status === 429 || error.code === 'rate_limited') return fill(s.errors.rate_limited!, { minutes: String(Math.max(1, Math.ceil((error.retryAfter ?? 60) / 60))) });
  if (lostAnswer(error)) return s.lost;
  if (s.errors[error.code]) return fill(s.errors[error.code]!, values);
  const sa = superAdminCopy(locale);
  return sa.errors[error.code] ?? sa.errors.generic!;
}

export type Said = { text: string; tone: 'ok' | 'error'; where: string; n: number };

/**
 * The line that says what happened, shown where it happened (`where`), and focused each time it is
 * set: the control that was used may be gone or have changed, and focus would otherwise fall to the
 * top of the page (test 6.7, as M7's test 7.7).
 */
export function useSaid() {
  const [said, setSaid] = useState<Said | null>(null);
  const line = useRef<HTMLParagraphElement | null>(null);
  useEffect(() => { if (said) line.current?.focus(); }, [said]);
  const say = (text: string, tone: 'ok' | 'error', where: string) => setSaid(previous => ({ text, tone, where, n: (previous?.n ?? 0) + 1 }));
  /** The line, where `at` names the place it belongs to; nothing elsewhere. */
  const show = (at: string) => !said || said.where !== at ? null
    : <p ref={line} tabIndex={-1} className={said.tone === 'ok' ? 'donation-ok' : 'identity-error'} role={said.tone === 'ok' ? 'status' : 'alert'}>{said.text}</p>;
  return { said, say, clear: () => setSaid(null), show };
}

/** The server's field problems (400), by field name, as the given words. */
export function serverFields(error: SiteAdminError, words: (name: string, code: string) => string | null): Record<string, string> {
  const found: Record<string, string> = {};
  for (const field of error.fields) { const said = words(field.name, field.code); if (said) found[field.name] = said; }
  return found;
}

/** A date and time in the organization's time zone (SI 10), in the reader's language. */
export function zonedTime(iso: string, locale: Locale, zone: string | undefined, withSeconds = false) {
  const options: Intl.DateTimeFormatOptions = { dateStyle: 'medium', timeStyle: withSeconds ? 'medium' : 'short', timeZone: zone };
  try { return new Intl.DateTimeFormat(locale === 'fr' ? 'fr-FR' : 'en-US', options).format(new Date(iso)); }
  catch { return new Intl.DateTimeFormat(locale === 'fr' ? 'fr-FR' : 'en-US', { ...options, timeZone: undefined }).format(new Date(iso)); }
}
