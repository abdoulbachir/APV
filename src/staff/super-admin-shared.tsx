// Shared parts of the super administration screens (contract/super-administration.md 8). Every
// change ends with the re-check form (SA 2): the password and a fresh code, kept in the form only
// until the answer, never stored. A change is sent once with the token the screen was opened with
// (I&S 9.1) and never resent; after an answer that leaves the result unknown or says something
// changed meanwhile, the page reads what is true now (SA 2.5, D13).
import { createContext, useContext, useEffect, useRef, useState, type FormEvent, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { CaseAdminError } from '../api/case-admin-client';
import { readToken } from '../api/donation-admin-client';
import type { Permission } from '../api/generated/identity-api';
import type { Locale } from '../api/public-types';
import { SuperAdminError, type Reauth, type StaffLink } from '../api/super-admin-client';
import { APP_CONFIG } from '../config';
import { CopyButton } from '../donations/DonationPages';
import { Guard } from '../identity/IdentityPages';
import { useIdentitySession } from '../identity/SessionProvider';
import { useI18n } from '../i18n/I18nContext';
import type { SuperAdminCopy } from './super-admin-copy';

export const fill = (text: string, values: Record<string, string>) => text.replace(/\{(\w+)\}/g, (_, key) => values[key] ?? '');

/** A date and time in the reader's language, for link expiries and publications. */
export const formatTime = (iso: string, locale: Locale) =>
  new Intl.DateTimeFormat(locale === 'fr' ? 'fr-FR' : 'en-US', { dateStyle: 'long', timeStyle: 'short' }).format(new Date(iso));

const SECRET_CODES = ['invalid_credentials', 'mfa_code_invalid'];

export function errorText(c: SuperAdminCopy, error: SuperAdminError): string {
  if (error.code === 'rate_limited') return fill(c.errors.rate_limited!, { minutes: String(Math.max(1, Math.ceil((error.retryAfter ?? 60) / 60))) });
  if (error.status === 400) return fill(c.errors.validation_error!, { fields: error.fields.map(f => `${f.name} (${c.fieldCodes[f.code] ?? f.code})`).join(', ') || '?' });
  return c.errors[error.code] ?? (error.status === 0 ? c.errors.network_error! : c.errors.generic!);
}
const asError = (caught: unknown) => caught instanceof SuperAdminError ? caught
  : caught instanceof CaseAdminError ? new SuperAdminError(caught.code, caught.message, caught.status, caught.fields)
    : new SuperAdminError('network_error', '', 0);

// The token of the session the screen was opened with: read once when it opens (I&S 9.1).
const TokenContext = createContext<() => Promise<string>>(() => Promise.reject(new SuperAdminError('csrf_invalid', '', 403)));
function TokenLease({ children }: { children: ReactNode }) {
  const { locale } = useI18n(); const lease = useRef<Promise<string> | null>(null);
  const take = useRef(() => {
    if (!lease.current) { const reading = readToken(locale); reading.catch(() => { lease.current = null; }); lease.current = reading; }
    return lease.current;
  }).current;
  useEffect(() => { void take().catch(() => undefined); }, [take]);
  return <TokenContext.Provider value={take}>{children}</TokenContext.Provider>;
}

/** The page for the super administrator only: signed in, with the permission, its token read once. */
export function SuperAdmin({ permission, c, children }: { permission: Permission; c: SuperAdminCopy; children: ReactNode }) {
  return <Guard allowed={['authenticated']}>{account => account && (account.permissions.includes(permission)
    ? <TokenLease><section className="donation-admin-panel staff-dashboard sa-page">{children}</section></TokenLease>
    : <div className="donation-wrap"><section className="identity-panel"><p role="alert">{c.noPermission}</p><Link to="/account">{c.back}</Link></section></div>)}</Guard>;
}

/** Whether this server sends email (EM 2.4). The changes are refused without it (SA 5.4, D16); a
 * failed read leaves the decision to the server. The design preview always shows the forms. */
export function useEmailOn(): boolean | null {
  const { client } = useIdentitySession(); const { locale } = useI18n();
  const [on, setOn] = useState<boolean | null>(APP_CONFIG.apiMode === 'mock' ? true : null);
  useEffect(() => {
    if (APP_CONFIG.apiMode === 'mock') return;
    let alive = true;
    client.read('getAuthOptions', locale).then(o => { if (alive) setOn(o.emailAvailable === true); }, () => { if (alive) setOn(true); });
    return () => { alive = false; };
  }, [client, locale]);
  return on;
}

/** A change the server refused with a 400 that its form shows on its own fields, and the value as sent. */
export type Refused<T> = { v: T; error: SuperAdminError };

type Outcome<T> = { ok: true; value: T } | { ok: false; error: SuperAdminError };

/** Sends one change at a time. A 401 about the session, or a token that is no longer live, makes the session read itself again. */
export function useChange() {
  const { refresh } = useIdentitySession(); const token = useContext(TokenContext);
  const [busy, setBusy] = useState(false); const working = useRef(false);
  const [error, setError] = useState<SuperAdminError | null>(null);
  async function run<T>(work: (token: string) => Promise<T>): Promise<Outcome<T>> {
    if (working.current) return { ok: false, error: new SuperAdminError('busy', '', 0) };
    working.current = true; setBusy(true); setError(null);
    try { return { ok: true, value: await work(await token()) }; }
    catch (caught) {
      const problem = asError(caught); setError(problem);
      if ((problem.status === 401 && !SECRET_CODES.includes(problem.code)) || problem.code === 'csrf_invalid') void refresh();
      return { ok: false, error: problem };
    } finally { working.current = false; setBusy(false); }
  }
  return { busy, error, run, clear: () => setError(null) };
}

/** The re-check form (SA 2, 8): the password and a new code, then the change is sent once. */
function Recheck({ summary, c, busy, error, onConfirm, onCancel }: {
  summary: string; c: SuperAdminCopy; busy: boolean; error: SuperAdminError | null;
  onConfirm: (reauth: Reauth) => Promise<void>; onCancel: () => void;
}) {
  const form = useRef<HTMLFormElement>(null); const heading = useRef<HTMLParagraphElement>(null);
  const [missing, setMissing] = useState(false);
  const id = useRef('recheck-' + Math.random().toString(36).slice(2, 8)).current;
  useEffect(() => { heading.current?.focus(); }, []);
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const data = new FormData(event.currentTarget);
    const currentPassword = String(data.get('currentPassword') ?? '');
    const code = String(data.get('code') ?? '').replace(/[\s ]/g, '');
    if (!currentPassword || !/^[0-9]{6}$/.test(code)) { setMissing(true); return; }
    setMissing(false);
    await onConfirm({ currentPassword, code });
    form.current?.reset(); // the password and the code are kept only until the answer
  }
  const codeError = error?.code === 'mfa_code_invalid';
  return <div className="donation-summary sa-recheck">
    <p ref={heading} tabIndex={-1}><strong>{summary}</strong></p>
    <form ref={form} onSubmit={submit} noValidate>
      <fieldset disabled={busy}>
        <legend>{c.recheck.title}</legend>
        <p className="sa-hint">{c.recheck.why}</p>
        <div className="identity-field"><label htmlFor={id + '-password'}>{c.recheck.password}</label>
          <input id={id + '-password'} name="currentPassword" type="password" autoComplete="current-password" maxLength={128} aria-invalid={error?.code === 'invalid_credentials' ? true : undefined} /></div>
        <div className="identity-field"><label htmlFor={id + '-code'}>{c.recheck.code}</label>
          <input id={id + '-code'} name="code" inputMode="numeric" autoComplete="one-time-code" maxLength={7} aria-describedby={id + '-code-hint'} aria-invalid={codeError ? true : undefined} />
          <small id={id + '-code-hint'}>{codeError ? c.recheck.wait : c.recheck.codeHint}</small></div>
        {missing && <p className="identity-error" role="alert">{c.recheck.missing}</p>}
        {error && <p className="identity-error" role="alert">{errorText(c, error)}</p>}
        <p className="donation-search-actions">
          <button type="submit" className="identity-primary">{busy ? c.busy : c.recheck.confirm}</button>
          <button type="button" className="donation-secondary" onClick={onCancel}>{c.cancel}</button>
        </p>
      </fieldset>
    </form>
  </div>;
}

/**
 * One change: a button opens its form (or goes straight to the re-check when there is nothing to
 * fill), the form prepares the value, the re-check sends it. After a wrong secret or a 429 the
 * re-check stays; after a 400 the form comes back; after anything else (404, 409, 403, a lost or
 * unknown answer) the flow closes and `onDone(null)` makes the page read what is true now. A 400
 * that `onFields` says the form shows on its own fields (SI 6.3) is given back to the form with the
 * value as sent, instead of the general line.
 */
export function Flow<T, R>({ label, c, form, immediate, summary, send, okText, onDone, primary, onFields }: {
  label: string; c: SuperAdminCopy; primary?: boolean;
  form?: (submit: (value: T) => void, refused: Refused<T> | null) => ReactNode; immediate?: T;
  summary: (value: T) => string; send: (value: T, reauth: Reauth, token: string) => Promise<R>;
  okText?: string; onDone: (result: R | null, value: T | null) => void; onFields?: (error: SuperAdminError) => boolean;
}) {
  const [open, setOpen] = useState(false); const [value, setValue] = useState<{ v: T } | null>(null); const [ok, setOk] = useState<string | null>(null);
  const [refused, setRefused] = useState<Refused<T> | null>(null);
  const { busy, error, run, clear } = useChange();
  // A form's own check refused what was typed (SI 6.3): focus goes to the first refused field, whose
  // words are tied to it, as on the other screens. A form that already moved focus to a refused
  // field keeps it; nothing happens when the form went on (to the re-check or its next step).
  const area = useRef<HTMLDivElement>(null); const [checked, setChecked] = useState(0);
  useEffect(() => {
    const box = area.current; if (!checked || !box) return;
    const active = document.activeElement;
    if (active instanceof HTMLElement && box.contains(active) && active.getAttribute('aria-invalid') === 'true') return;
    box.querySelector<HTMLElement>('[aria-invalid="true"]')?.focus();
  }, [checked]);
  // When the re-check closes, the control that had focus is gone and focus would fall to the top of
  // the page (SA 8, test 7.7): it goes to the line that says what happened, unless something else
  // took it first (the link panel's heading). Focus left on a container of that line counts as lost:
  // Safari does not focus a clicked button, so focus sits on <main> (tabIndex -1), not on the body.
  const said = useRef<HTMLParagraphElement>(null); const [settled, setSettled] = useState(0);
  useEffect(() => {
    const active = document.activeElement, line = said.current;
    if (settled && line && (!active || active === document.body || (active !== line && active.contains(line)))) line.focus();
  }, [settled]);
  async function confirm(reauth: Reauth) {
    if (!value) return;
    const outcome = await run(token => send(value.v, reauth, token));
    if (outcome.ok) { setValue(null); setOpen(false); setOk(okText ?? c.staff.done); setSettled(n => n + 1); onDone(outcome.value, value.v); return; }
    const problem = outcome.error;
    if ((problem.status === 401 && SECRET_CODES.includes(problem.code)) || problem.status === 429 || problem.code === 'busy') return;
    setValue(null); setSettled(n => n + 1);
    if (problem.status === 400 && onFields?.(problem)) setRefused({ v: value.v, error: problem });
    if (problem.status !== 400) { setOpen(false); onDone(null, null); }
  }
  function start() {
    setOk(null); clear(); setRefused(null);
    if (form) setOpen(true); else { setOpen(true); setValue({ v: immediate as T }); }
  }
  function close() { setOpen(false); setValue(null); setRefused(null); clear(); }
  return <div className="sa-flow">
    {!open && <button type="button" className={primary ? 'identity-primary' : 'donation-secondary'} onClick={start}>{label}</button>}
    {open && !value && form && <div className="sa-form" ref={area} onSubmit={() => setChecked(n => n + 1)}>
      {form(v => { clear(); setRefused(null); setValue({ v }); }, refused)}
      <button type="button" className="donation-secondary" onClick={close}>{c.cancel}</button>
    </div>}
    {open && value && <Recheck summary={summary(value.v)} c={c} busy={busy} error={error} onConfirm={confirm} onCancel={() => { if (form) { setValue(null); clear(); } else close(); }} />}
    {error && !(open && value) && !refused && <p ref={said} tabIndex={-1} className="identity-error" role="alert">{errorText(c, error)}</p>}
    {ok && <p ref={said} tabIndex={-1} className="donation-ok" role="status">{ok}</p>}
  </div>;
}

/** The one-time link, shown once (SA 4.3): never stored, gone when the page is left. */
export function LinkPanel({ shown, c, locale, onClose }: { shown: { link: StaffLink; name: string }; c: SuperAdminCopy; locale: Locale; onClose: () => void }) {
  const heading = useRef<HTMLHeadingElement>(null);
  useEffect(() => { heading.current?.focus(); }, [shown]);
  const time = formatTime(shown.link.expiresAt, locale);
  return <section className="staff-card sa-link" aria-labelledby="sa-link-title">
    <h2 id="sa-link-title" ref={heading} tabIndex={-1}>{fill(c.staff.panelTitle, { name: shown.name })}</h2>
    <p>{fill(c.staff.panelBody, { name: shown.name, time })}</p>
    <p className="sa-link-value"><code>{shown.link.link}</code></p>
    <p className="staff-actions"><CopyButton value={shown.link.link} label={c.staff.copy} done={c.staff.copied} />
      <button type="button" className="donation-secondary" onClick={onClose}>{c.staff.passed}</button></p>
  </section>;
}

/** A text field of these forms, with its hint and its problem. */
export function Text({ id, name, label, hint, initial, max, problem, rows, type, lang, inputMode, address }: {
  id: string; name: string; label: string; hint?: string; initial?: string; max?: number; problem?: string | null; rows?: number;
  type?: string; lang?: 'en' | 'fr'; inputMode?: 'numeric' | 'email';
  /** An email address: a text field read as typed (addressAsTyped), left to right, with no length cut (I&S 2.1). */
  address?: boolean;
}) {
  const described = [hint ? id + '-hint' : null, problem ? id + '-error' : null].filter(Boolean).join(' ') || undefined;
  const shared = { id, name, maxLength: max, defaultValue: initial, lang, dir: address ? 'ltr' as const : 'auto' as const, autoComplete: 'off', 'aria-invalid': problem ? true : undefined, 'aria-describedby': described };
  return <div className="identity-field"><label htmlFor={id}>{label}</label>
    {rows ? <textarea rows={rows} {...shared} /> : address
      ? <input type="text" inputMode="email" spellCheck={false} autoCapitalize="none" {...shared} />
      : <input type={type ?? 'text'} inputMode={inputMode} {...shared} />}
    {hint && <small id={id + '-hint'}>{hint}</small>}
    {problem && <p className="identity-field-error" id={id + '-error'}>{problem}</p>}</div>;
}

/**
 * After a refusal, focus the first refused field once the page shows its error (SI 6.3): in an effect
 * after the render, never in a later frame that could land while the person types elsewhere. Call the
 * returned function with the field ids, in order, when the problems are set.
 */
export function useFocusFirst(problems: unknown) {
  const wanted = useRef<string[] | null>(null);
  useEffect(() => {
    const ids = wanted.current; wanted.current = null;
    for (const id of ids ?? []) { const field = document.getElementById(id); if (field) { field.focus(); return; } }
  }, [problems]);
  return (ids: string[]) => { wanted.current = ids; };
}

/** Text as typed: trimmed, NFC, line endings as \n. */
export const typed = (data: FormData, name: string) => String(data.get(name) ?? '').replace(/\r\n?/g, '\n').trim().normalize('NFC');
