// Shared parts of the case administration screens (contract/case-administration.md). Private screens:
// they render only for a fully signed-in session holding cases.manage, nothing is stored in the
// browser, and a refused request is never resent by the page. The server decides every permission;
// the screens only hide what the table of CA 13 says the account cannot do.
import { createContext, useCallback, useContext, useEffect, useRef, useState, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { CaseAdminError, caseAdmin, readCaseToken, type StaffCase } from '../api/case-admin-client';
import type { Account, Permission } from '../api/generated/identity-api';
import { Guard } from '../identity/IdentityPages';
import { useIdentitySession } from '../identity/SessionProvider';
import { useI18n } from '../i18n/I18nContext';
import { RequiredMark } from '../forms/Required';
import { caseCopy, type CaseCopy } from './copy';

export const fill = (text: string, values: Record<string, string>) => text.replace(/\{(\w+)\}/g, (_, key) => values[key] ?? '');
export const asError = (caught: unknown) => caught instanceof CaseAdminError ? caught : new CaseAdminError('network_error', '', 0);
export const PUBLISHED = ['active', 'funded', 'delivered', 'closed'];

export function errorMessage(c: CaseCopy, error: CaseAdminError): string {
  const fields = error.fields.map(f => `${f.name} (${c.fieldCodes[f.code] ?? f.code})`).join(', ') || '?';
  return fill(c.errors[error.code] ?? c.errors.generic!, { fields });
}
export function Problem({ error }: { error: CaseAdminError | null }) {
  const { locale } = useI18n();
  return error ? <p className="identity-error" role="alert">{errorMessage(caseCopy(locale), error)}</p> : null;
}

/** What the signed-in account may do on a case, from the table of CA 13. The server checks again. */
export function rights(account: Account, item: StaffCase) {
  const reviewer = account.permissions.includes('cases.review');
  const isAuthor = item.author?.id === account.id;
  const live = !item.withdrawnAt;
  const published = PUBLISHED.includes(item.state);
  const editable = live && (item.state === 'draft' ? isAuthor || reviewer : reviewer);
  return {
    reviewer, isAuthor, published, editable,
    submit: item.state === 'draft' && isAuthor,
    takeBack: item.state === 'in_review' && isAuthor,
    review: item.state === 'in_review' && reviewer,
    consent: live && (item.state === 'draft' ? isAuthor || reviewer : item.state === 'in_review' ? reviewer : true),
    removePictures: live && (editable || published),
    lifecycle: live && published,
    updates: live && published && account.permissions.includes('case_updates.post'),
    withdraw: live && published,
    remove: item.state === 'draft' && (isAuthor || reviewer),
  };
}

// The token of the session the screen was opened with: read once, before anything is typed, and
// sent with every POST from that screen (I&S 9.1).
const TokenContext = createContext<{ current: Promise<string> | null }>({ current: null });
function Lease({ children }: { children: ReactNode }) {
  const { locale } = useI18n(); const lease = useRef<{ current: Promise<string> | null }>({ current: null });
  if (!lease.current.current) { const reading = readCaseToken(locale); reading.catch(() => { lease.current.current = null; }); lease.current.current = reading; }
  return <TokenContext.Provider value={lease.current}>{children}</TokenContext.Provider>;
}

/** Runs one request at a time; an error that says the session changed makes the session re-read itself. Never resends. */
export function useAction() {
  const { refresh } = useIdentitySession(); const lease = useContext(TokenContext);
  const [busy, setBusy] = useState(false); const working = useRef(false);
  const [error, setError] = useState<CaseAdminError | null>(null);
  async function run<T>(work: (token: string) => Promise<T>): Promise<{ value: T } | undefined> {
    if (busy || working.current) return undefined;
    working.current = true; setBusy(true); setError(null);
    try { if (!lease.current) throw new CaseAdminError('csrf_invalid', '', 403); return { value: await work(await lease.current) }; }
    catch (caught) {
      const problem = asError(caught); setError(problem);
      if (problem.status === 401 || problem.code === 'csrf_invalid') void refresh();
      return undefined;
    } finally { working.current = false; setBusy(false); }
  }
  return { busy, error, run, clear: () => setError(null), setError };
}

export function Staff({ permission = 'cases.manage', denied, children }: { permission?: Permission; denied?: string; children: (account: Account) => ReactNode }) {
  const { locale } = useI18n(); const c = caseCopy(locale);
  return <Guard allowed={['authenticated']}>{account => account && (account.permissions.includes(permission)
    ? <Lease><div className="donation-admin">{children(account)}</div></Lease>
    : <div className="donation-wrap"><section className="identity-panel"><p role="alert">{denied ?? c.noPermission}</p><Link to="/account">{c.account}</Link></section></div>)}</Guard>;
}

/** The case as the server has it now. */
export function useCase(code: string) {
  const { locale } = useI18n();
  const [item, setItem] = useState<StaffCase | null>(null);
  const [error, setError] = useState<CaseAdminError | null>(null);
  const load = useCallback(() => { setError(null); return caseAdmin.get(code, locale).then(setItem, caught => setError(asError(caught))); }, [code, locale]);
  useEffect(() => { void load(); }, [load]);
  return { item, setItem, error, load };
}

/** One labelled field with its hint and the server's problem tied to it. A page with several forms
 * using the same names gives each form its own `prefix`, so every id stays unique. */
export function Field({ name, label, hint, initial, problems, options, prefix = 'case' }: {
  name: string; label: string; hint?: string | null; initial: string; problems: Map<string, string>; prefix?: string;
  options: { required?: boolean; max?: number; min?: number; lang?: 'en' | 'fr'; rows?: number; type?: string; inputMode?: 'decimal' | 'numeric' };
}) {
  const id = prefix + '-' + name.replace(/\./g, '-'); const problem = problems.get(name);
  const described = [hint ? id + '-hint' : null, problem ? id + '-error' : null].filter(Boolean).join(' ') || undefined;
  const shared = { id, name, required: options.required, maxLength: options.max, defaultValue: initial, lang: options.lang, dir: 'auto' as const, autoComplete: 'off',
    'aria-invalid': problem ? true : undefined, 'aria-describedby': described };
  return <div className="identity-field"><label htmlFor={id}>{label}{options.required && <RequiredMark />}</label>
    {options.rows ? <textarea rows={options.rows} {...shared} /> : <input type={options.type ?? 'text'} inputMode={options.inputMode} min={options.min} {...shared} />}
    {hint && <small id={id + '-hint'}>{hint}</small>}
    {problem && <p className="identity-field-error" id={id + '-error'}>{problem}</p>}</div>;
}

/** Field problems from the server, by request name, in the screen's words. */
export function problemsOf(c: CaseCopy, error: CaseAdminError | null, local: [string, string][] = []) {
  const problems = new Map<string, string>(local);
  for (const f of error?.fields ?? []) problems.set(f.name, c.fieldCodes[f.code] ?? f.code);
  return problems;
}

/** Text as typed: trimmed, NFC, line endings as \n. Empty is null. */
export const textOf = (data: FormData, name: string) => {
  const value = String(data.get(name) ?? '').replace(/\r\n?/g, '\n').trim().normalize('NFC');
  return value === '' ? null : value;
};

/**
 * A stored picture, fetched from the staff route with the session each time it is shown and drawn
 * on a canvas: never a stored copy. (The content policy allows pictures from this site only, so the
 * fetched bytes cannot be shown through a blob address.)
 */
export function StaffPicture({ code, pictureId, label }: { code: string; pictureId: string; label: string }) {
  const { locale } = useI18n(); const c = caseCopy(locale);
  const canvas = useRef<HTMLCanvasElement>(null);
  const [state, setState] = useState<'loading' | 'shown' | 'failed'>('loading');
  useEffect(() => {
    let alive = true;
    (async () => {
      try {
        const bitmap = await createImageBitmap(await caseAdmin.picture(code, pictureId, locale));
        const target = canvas.current; if (!alive || !target) { bitmap.close(); return; }
        const w = 320, h = Math.round(320 * bitmap.height / bitmap.width); target.width = w; target.height = h;
        target.getContext('2d')?.drawImage(bitmap, 0, 0, w, h); bitmap.close(); setState('shown');
      } catch { if (alive) setState('failed'); }
    })();
    return () => { alive = false; };
  }, [code, pictureId, locale]);
  return <>
    <canvas ref={canvas} className="case-picture-preview" role="img" aria-label={label} data-state={state} hidden={state === 'failed'} />
    {state === 'failed' && <p role="alert">{c.pictures.failed}</p>}
  </>;
}
