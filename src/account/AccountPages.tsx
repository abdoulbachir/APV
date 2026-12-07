// The signed-in person's own screens of milestone 3 (contract/donor-accounts.md): my gifts and
// claiming a guest gift, my picture with its description and consent, and deleting a donor
// account. Private screens: they render only for a fully signed-in session holding the operation's
// permission, the server checks it again on every request, and a refused request is never resent.
// The tracking code and the password are never kept: their fields are emptied once sent (DL 16).
import { createContext, useContext, useEffect, useRef, useState, type FormEvent, type ReactNode } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { account, accountEmail, readAccountToken, AccountError, type MyDonation, type MyDonationPage, type ProfilePicture } from '../api/account-client';
import { emailCopy } from '../identity/email-copy';
import type { Permission } from '../api/generated/identity-api';
import { Guard } from '../identity/IdentityPages';
import { useIdentitySession } from '../identity/SessionProvider';
import { useI18n } from '../i18n/I18nContext';
import { formatDate } from '../utils/format';
import { useMoney } from '../money/CurrencyContext';
import { RequiredMark, RequiredNote } from '../forms/Required';
import { addressAsTyped, isEmailAddress } from '../forms/text-rules';
import { accountCopy, type AccountCopy } from './copy';
import './account.css';

const fill = (text: string, values: Record<string, string>) => text.replace(/\{(\w+)\}/g, (_, key) => values[key] ?? '');
const message = (c: AccountCopy, error: AccountError) => c.errors[error.code] ?? c.errors.generic;
const codePoints = (value: string) => [...value].length;

// The token of the session a screen was opened with, read once when it opens (I&S 9.1).
const TokenContext = createContext<{ current: Promise<string> | null }>({ current: null });
function Lease({ children }: { children: ReactNode }) {
  const { locale } = useI18n(); const lease = useRef<{ current: Promise<string> | null }>({ current: null });
  if (!lease.current.current) { const reading = readAccountToken(locale); reading.catch(() => { lease.current.current = null; }); lease.current.current = reading; }
  return <TokenContext.Provider value={lease.current}>{children}</TokenContext.Provider>;
}

/** A private screen for a signed-in account holding `permission`. */
function Screen({ permission, title, children }: { permission: Permission; title: string; children: ReactNode }) {
  const { locale } = useI18n(); const c = accountCopy(locale);
  useEffect(() => { document.title = title; }, [title]);
  return <Guard allowed={['authenticated']}>{person => person && <section className="identity-wrap account-wrap"><div className="identity-panel">
    <p className="identity-eyebrow"><Link to="/account">{c.back}</Link></p><h1>{title}</h1>
    {person.permissions.includes(permission) ? <Lease>{children}</Lease> : <p role="alert">{c.errors.forbidden}</p>}
  </div></section>}</Guard>;
}

/** One request at a time; an answer that says the session changed makes the session re-read itself. */
function useRun() {
  const { refresh } = useIdentitySession(); const lease = useContext(TokenContext);
  const [busy, setBusy] = useState(false); const working = useRef(false);
  const [error, setError] = useState<AccountError | null>(null);
  async function run<T>(work: (token: string) => Promise<T>): Promise<{ value: T } | undefined> {
    if (working.current) return undefined;
    working.current = true; setBusy(true); setError(null);
    try { if (!lease.current) throw new AccountError('csrf_invalid', '', 403); return { value: await work(await lease.current) }; }
    catch (caught) {
      const problem = caught instanceof AccountError ? caught : new AccountError('network_error', '', 0);
      setError(problem);
      // A wrong password is also 401, but about the secret only: the session is as it was (I&S 4.7).
      if ((problem.status === 401 && problem.code !== 'invalid_credentials') || problem.code === 'csrf_invalid') void refresh();
      return undefined;
    } finally { working.current = false; setBusy(false); }
  }
  return { busy, error, setError, run };
}

/** A field's problem from the server, in words, tied to the field. */
function fieldMessage(c: AccountCopy, error: AccountError | null, name: string): string | null {
  const field = error?.fields.find(f => f.name === name);
  return field ? (c.fields[field.code] ?? c.fields.invalid_value) : null;
}
function Problem({ c, error, shownOnField = [] }: { c: AccountCopy; error: AccountError | null; shownOnField?: string[] }) {
  if (!error) return null;
  if (error.fields.length && error.fields.every(f => shownOnField.includes(f.name))) return null;
  return <p className="identity-error" role="alert" tabIndex={-1}>{message(c, error)}</p>;
}

// ---------------------------------------------------------------- my gifts and claims

export function MyGiftsPage() {
  const { locale } = useI18n(); const c = accountCopy(locale);
  return <Screen permission="donations.read_own" title={c.gifts.title}><MyGifts /></Screen>;
}

function MyGifts() {
  const { locale } = useI18n(); const c = accountCopy(locale);
  const [params, setParams] = useSearchParams();
  const page = Math.max(1, Number(params.get('page')) || 1);
  const [data, setData] = useState<MyDonationPage | null>(null);
  const [error, setError] = useState<AccountError | null>(null);
  const [version, setVersion] = useState(0);
  useEffect(() => {
    let alive = true; setData(null); setError(null);
    account.gifts(page, locale).then(value => { if (alive) setData(value); },
      caught => { if (alive) setError(caught instanceof AccountError ? caught : new AccountError('network_error', '', 0)); });
    return () => { alive = false; };
  }, [page, locale, version]);
  const go = (n: number) => { const next = new URLSearchParams(params); if (n > 1) next.set('page', String(n)); else next.delete('page'); setParams(next); };
  return <>
    <p>{c.gifts.intro}</p>
    <ClaimForm onClaimed={() => { if (page === 1) setVersion(v => v + 1); else go(1); }} />
    <h2 className="account-subheading">{c.gifts.title}</h2>
    {error ? <><p role="alert">{message(c, error)}</p><button type="button" className="identity-primary" onClick={() => setVersion(v => v + 1)}>{c.retry}</button></>
      : !data ? <p role="status">{c.loading}</p>
      : data.items.length === 0 ? <p>{c.gifts.empty}</p>
      : <>
        <ul className="account-gifts">{data.items.map(gift => <GiftItem key={gift.reference + gift.recordedAt} gift={gift} />)}</ul>
        {data.totalPages > 1 && <nav className="account-pages" aria-label={c.gifts.pagination}>
          <button type="button" disabled={page <= 1} onClick={() => go(page - 1)}>{c.gifts.previous}</button>
          <span>{fill(c.gifts.page, { page: String(page), pages: String(data.totalPages) })}</span>
          <button type="button" disabled={page >= data.totalPages} onClick={() => go(page + 1)}>{c.gifts.next}</button>
        </nav>}
      </>}
  </>;
}

function GiftItem({ gift }: { gift: MyDonation }) {
  const { locale } = useI18n(); const c = accountCopy(locale);
  // A gift's own amounts, exactly, in its currency; once confirmed, what it counted for (CU 4.5).
  const own = useMoney();
  const money = (minor: number) => own.paid(minor, gift.currency);
  const counted = own.counted(gift.currency, gift.counted, gift.rate);
  const day = (instant: string) => formatDate(instant, locale, true);
  const applied = gift.state === 'confirmed' && gift.confirmedCaseTitle ? gift.confirmedCaseTitle : gift.caseTitle;
  return <li className="account-gift">
    <p className="account-gift-head"><strong>{gift.state === 'confirmed' ? fill(c.gifts.confirmedFor, { case: applied }) : fill(c.gifts.reportedFor, { case: gift.caseTitle })}</strong>
      <span className={'account-state account-state-' + gift.state}>{c.gifts.state[gift.state]}</span></p>
    <dl>
      <div><dt>{c.gifts.reference}</dt><dd><code>{gift.reference}</code></dd></div>
    </dl>
    <ul className="account-gift-lines">
      {gift.reportedAmount !== null && <li>{fill(c.gifts.reported, { amount: money(gift.reportedAmount), date: day(gift.recordedAt) })}</li>}
      {gift.state === 'confirmed' && gift.confirmedAmount !== null && gift.decidedAt && <li>{fill(c.gifts.confirmed, { amount: money(gift.confirmedAmount), date: day(gift.decidedAt) })}{counted ? ` (${counted})` : ''}</li>}
      {gift.corrections.map((k, i) => <li key={i}>{fill(k.kind === 'refund' ? c.gifts.refund : c.gifts.reversal, { amount: money(k.amount), date: day(k.at) })}</li>)}
      {gift.corrections.length > 0 && gift.netAmount !== null && <li><strong>{fill(c.gifts.net, { amount: money(gift.netAmount) })}</strong></li>}
      {gift.state === 'rejected' && gift.rejectionReason && <li>{fill(c.gifts.rejected, { reason: c.gifts.reasons[gift.rejectionReason] })}</li>}
      {gift.listing && <li>{fill(c.gifts.listing, { mode: c.gifts.modes[gift.listing] })}</li>}
      {gift.reentryOf && <li>{fill(c.gifts.reentryOf, { reference: gift.reentryOf })}</li>}
      {gift.evidenceAttached && <li>{c.gifts.evidence}</li>}
      {gift.linkedBy === 'claim' && <li>{c.gifts.claimed}</li>}
    </ul>
  </li>;
}

function ClaimForm({ onClaimed }: { onClaimed: () => void }) {
  const { locale } = useI18n(); const c = accountCopy(locale);
  const { busy, error, run } = useRun();
  const [done, setDone] = useState<string | null>(null);
  const field = useRef<HTMLInputElement>(null);
  async function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); setDone(null);
    const input = field.current; if (!input) return;
    const code = input.value.trim(); input.value = '';
    if (!code) { input.focus(); return; }
    const result = await run(token => account.claim(code, token, locale));
    if (result) { setDone(fill(c.claim.done, { reference: result.value.reference })); onClaimed(); }
    else field.current?.focus();
  }
  return <form className="account-section" onSubmit={onSubmit}><fieldset disabled={busy}>
    <legend>{c.claim.title}</legend><p>{c.claim.intro}</p>
    <div className="identity-field"><label htmlFor="trackingCode">{c.claim.code}</label>
      <input ref={field} id="trackingCode" name="trackingCode" required autoComplete="off" autoCapitalize="characters" spellCheck={false}
        aria-invalid={error ? true : undefined} aria-describedby={error ? 'trackingCode-error' : undefined} />
      {error && <p className="identity-field-error" id="trackingCode-error" role="alert">{message(c, error)}</p>}</div>
    <button className="identity-primary" type="submit">{busy ? c.busy : c.claim.submit}</button>
    {done && <p className="identity-notice" role="status">{done}</p>}
  </fieldset></form>;
}

// ---------------------------------------------------------------- my picture

export function MyPicturePage() {
  const { locale } = useI18n(); const c = accountCopy(locale);
  return <Screen permission="account.picture" title={c.picture.title}><MyPicture /></Screen>;
}

function MyPicture() {
  const { locale } = useI18n(); const c = accountCopy(locale);
  const [picture, setPicture] = useState<ProfilePicture | null | undefined>(undefined);
  const [loadError, setLoadError] = useState<AccountError | null>(null);
  const [attempt, setAttempt] = useState(0);
  // Counts the pictures stored or changed from this screen, so the preview is read again.
  const [version, setVersion] = useState(0);
  const [note, setNote] = useState('');
  useEffect(() => {
    let alive = true; setLoadError(null);
    account.picture(locale).then(value => { if (alive) setPicture(value); },
      caught => { if (alive) setLoadError(caught instanceof AccountError ? caught : new AccountError('network_error', '', 0)); });
    return () => { alive = false; };
  }, [locale, attempt]);
  const changed = (next: ProfilePicture | null, said: string) => { setPicture(next); setVersion(v => v + 1); setNote(said); };
  if (loadError) return <><p role="alert">{message(c, loadError)}</p><button type="button" className="identity-primary" onClick={() => setAttempt(n => n + 1)}>{c.retry}</button></>;
  if (picture === undefined) return <p role="status">{c.loading}</p>;
  return <>
    <p>{c.picture.intro}</p>
    {note && <p className="identity-notice" role="status">{note}</p>}
    {picture ? <>
      <Preview key={version} />
      <p className="account-picture-state">{picture.shown ? c.picture.isShown : c.picture.isHidden}</p>
      <SettingsForm key={'s' + version} picture={picture} onSaved={next => changed(next, c.picture.saved)} />
    </> : <p>{c.picture.none}</p>}
    <UploadForm replacing={!!picture} onStored={next => changed(next, c.picture.uploaded)} />
    {picture && <DeletePicture onDeleted={() => changed(null, c.picture.removed)} />}
  </>;
}

/** The stored picture, drawn from the private read; framed, never cropped. */
function Preview() {
  const { locale } = useI18n(); const c = accountCopy(locale);
  const canvas = useRef<HTMLCanvasElement>(null);
  const [state, setState] = useState<'loading' | 'shown' | 'failed'>('loading');
  useEffect(() => {
    let alive = true;
    (async () => {
      try {
        const bitmap = await createImageBitmap(await account.pictureFile(locale));
        const target = canvas.current; if (!alive || !target) { bitmap.close(); return; }
        const side = 256; target.width = side; target.height = side;
        const scale = Math.min(side / bitmap.width, side / bitmap.height, 1); const w = bitmap.width * scale, h = bitmap.height * scale;
        target.getContext('2d')?.drawImage(bitmap, (side - w) / 2, (side - h) / 2, w, h); bitmap.close(); setState('shown');
      } catch { if (alive) setState('failed'); }
    })();
    return () => { alive = false; };
  }, [locale]);
  return <>
    <canvas ref={canvas} className="account-picture" role="img" aria-label={c.picture.current} data-state={state} hidden={state === 'failed'} />
    {state === 'failed' && <p role="alert">{c.picture.failed}</p>}
  </>;
}

function UploadForm({ replacing, onStored }: { replacing: boolean; onStored: (picture: ProfilePicture) => void }) {
  const { locale } = useI18n(); const c = accountCopy(locale);
  const { busy, error, run } = useRun();
  const input = useRef<HTMLInputElement>(null);
  async function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const file = input.current?.files?.[0]; if (!file) { input.current?.focus(); return; }
    const result = await run(token => account.upload(file, token, locale));
    if (result) { if (input.current) input.current.value = ''; onStored(result.value); }
  }
  return <form className="account-section" onSubmit={onSubmit}><fieldset disabled={busy}>
    <legend>{replacing ? c.picture.replace : c.picture.choose}</legend>
    <div className="identity-field"><label htmlFor="pictureFile">{c.picture.choose}</label>
      <input ref={input} id="pictureFile" name="pictureFile" type="file" accept="image/jpeg,image/png" required aria-describedby="pictureFile-hint" />
      <small id="pictureFile-hint">{c.picture.chooseHint}</small></div>
    <Problem c={c} error={error} />
    <button className="identity-primary" type="submit">{busy ? c.busy : c.picture.upload}</button>
  </fieldset></form>;
}

function SettingsForm({ picture, onSaved }: { picture: ProfilePicture; onSaved: (picture: ProfilePicture) => void }) {
  const { locale } = useI18n(); const c = accountCopy(locale);
  const { busy, error, run } = useRun();
  const [local, setLocal] = useState<string | null>(null);
  const textError = local ?? fieldMessage(c, error, 'description.text') ?? fieldMessage(c, error, 'description');
  async function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); setLocal(null);
    const data = new FormData(event.currentTarget);
    const text = String(data.get('description') ?? '');
    const language = data.get('language') === 'fr' ? 'fr' : 'en';
    const shown = data.get('shown') === 'on';
    const length = codePoints(text.trim());
    if (shown && length === 0) { setLocal(c.picture.needDescription); return; }
    if (length > 0 && length < 2) { setLocal(c.fields.too_short); return; }
    if (length > 160) { setLocal(c.fields.too_long); return; }
    // The text is sent as typed: the server refuses surrounding spaces rather than repairing them.
    const result = await run(token => account.settings({ shown, description: length ? { text, language } : null }, token, locale));
    if (result) onSaved(result.value);
  }
  return <form className="account-section" onSubmit={onSubmit} noValidate><fieldset disabled={busy}>
    <legend>{c.picture.settings}</legend>
    <div className="identity-field"><label htmlFor="description">{c.picture.description}</label>
      <input id="description" name="description" defaultValue={picture.description?.text ?? ''} maxLength={200} autoComplete="off"
        aria-invalid={textError ? true : undefined} aria-describedby={'description-hint' + (textError ? ' description-error' : '')} />
      <small id="description-hint">{c.picture.descriptionHint}</small>
      {textError && <p className="identity-field-error" id="description-error" role="alert">{textError}</p>}</div>
    <div className="identity-field"><label htmlFor="language">{c.picture.language}</label>
      <select id="language" name="language" defaultValue={picture.description?.language ?? locale}><option value="en">{c.picture.english}</option><option value="fr">{c.picture.french}</option></select></div>
    <label className="account-check"><input type="checkbox" name="shown" defaultChecked={picture.shown} aria-describedby="shown-hint" /><span>{c.picture.shown}</span></label>
    <small id="shown-hint" className="account-hint">{c.picture.shownHint}</small>
    <Problem c={c} error={error} shownOnField={['description', 'description.text']} />
    <button className="identity-primary" type="submit">{busy ? c.busy : c.picture.save}</button>
  </fieldset></form>;
}

function DeletePicture({ onDeleted }: { onDeleted: () => void }) {
  const { locale } = useI18n(); const c = accountCopy(locale);
  const { busy, error, run } = useRun();
  return <div className="account-section">
    <Problem c={c} error={error} />
    <button type="button" className="identity-secondary" disabled={busy} onClick={async () => { if (await run(token => account.deletePicture(token, locale))) onDeleted(); }}>{busy ? c.busy : c.picture.remove}</button>
  </div>;
}

// ---------------------------------------------------------------- delete my account

export function DeleteAccountPage() {
  const { locale } = useI18n(); const c = accountCopy(locale);
  return <Screen permission="account.delete_own" title={c.remove.title}><DeleteAccount /></Screen>;
}

function DeleteAccount() {
  const { locale } = useI18n(); const c = accountCopy(locale);
  const { refresh, setNotice } = useIdentitySession(); const navigate = useNavigate();
  const { busy, error, run } = useRun();
  const [missing, setMissing] = useState<string[]>([]);
  const password = useRef<HTMLInputElement>(null);
  const passwordError = error?.code === 'invalid_credentials' ? message(c, error) : fieldMessage(c, error, 'currentPassword');
  async function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = event.currentTarget; const data = new FormData(form);
    const names = data.get('names'); const typed = String(data.get('currentPassword') ?? '');
    const empty = [!names ? 'names' : null, !typed ? 'currentPassword' : null, data.get('confirm') !== 'on' ? 'confirm' : null].filter((x): x is string => !!x);
    setMissing(empty);
    if (empty.length) { form.querySelector<HTMLElement>('#' + (empty[0] === 'names' ? 'names-keep' : empty[0]))?.focus(); return; }
    if (password.current) password.current.value = '';
    const result = await run(token => account.remove(typed, names === 'hide', token, locale));
    if (result) { setNotice('accountDeleted'); await refresh(true); navigate('/sign-in', { replace: true }); }
    else password.current?.focus();
  }
  const required = (name: string) => missing.includes(name) ? <p className="identity-field-error" id={name + '-error'} role="alert">{c.fields.required}</p> : null;
  return <>
    <p><strong>{c.remove.intro}</strong></p>
    <p>{c.remove.removed}</p>
    <p>{c.remove.kept}</p>
    <form onSubmit={onSubmit} noValidate><fieldset disabled={busy} className="account-delete"><RequiredNote />
      <fieldset className="account-choice" aria-describedby={missing.includes('names') ? 'names-error' : undefined}>
        <legend>{c.remove.names}<RequiredMark /></legend>
        <label className="account-check"><input type="radio" id="names-keep" name="names" value="keep" required /><span>{c.remove.keepNames}</span></label>
        <label className="account-check"><input type="radio" name="names" value="hide" required /><span>{c.remove.hideNames}</span></label>
        {required('names')}
      </fieldset>
      <div className="identity-field"><label htmlFor="currentPassword">{c.remove.password}<RequiredMark /></label>
        <input ref={password} id="currentPassword" name="currentPassword" type="password" autoComplete="current-password" required
          aria-invalid={passwordError || missing.includes('currentPassword') ? true : undefined}
          aria-describedby={passwordError ? 'currentPassword-server' : missing.includes('currentPassword') ? 'currentPassword-error' : undefined} />
        {required('currentPassword')}
        {passwordError && <p className="identity-field-error" id="currentPassword-server" role="alert">{passwordError}</p>}</div>
      <label className="account-check"><input type="checkbox" id="confirm" name="confirm" required aria-describedby={missing.includes('confirm') ? 'confirm-error' : undefined} /><span>{c.remove.confirm}<RequiredMark /></span></label>
      {required('confirm')}
      {error && error.code !== 'invalid_credentials' && !fieldMessage(c, error, 'currentPassword') && <Problem c={c} error={error} />}
      <button className="account-danger" type="submit">{busy ? c.busy : c.remove.submit}</button>
    </fieldset></form>
  </>;
}

// ---------------------------------------------------------------- email settings (contract/email.md)

export function EmailSettingsPage() {
  const { locale } = useI18n(); const e = emailCopy(locale);
  return <Screen permission="account.change_email" title={e.settings}><EmailSettings /></Screen>;
}

function EmailSettings() {
  const { locale } = useI18n(); const e = emailCopy(locale);
  const { snapshot } = useIdentitySession();
  const person = snapshot.reading.status === 'authenticated' ? snapshot.reading.account : null;
  if (!person) return null;
  return <>
    <p>{fill(e.settingsIntro, { email: person.email })}<br />{person.emailVerified ? e.verifiedNote : e.unverifiedNote}</p>
    {!person.emailVerified && <ProveAddress />}
    {person.permissions.includes('donations.read_own') && <GiftEmails />}
    <ChangeAddress />
  </>;
}

/** For accounts made before addresses were proved (email.md 7.3). */
function ProveAddress() {
  const { locale } = useI18n(); const c = accountCopy(locale); const e = emailCopy(locale);
  const { busy, error, run } = useRun(); const [sent, setSent] = useState(false);
  async function send() { setSent(false); if (await run(token => accountEmail.proveCurrent(token, locale))) setSent(true); }
  return <div className="account-section">
    <Problem c={c} error={error} />
    {sent && <p className="identity-notice" role="status">{e.proofSent}</p>}
    <button type="button" className="identity-secondary" disabled={busy} onClick={() => void send()}>{busy ? c.busy : e.proofSubmit}</button>
  </div>;
}

/**
 * The email switches (email.md 6.3; case-administration.md 12.1): gift emails, on by default, and
 * new-case emails, an opt-in. Read when the screen opens, saved when changed; each change sends the
 * other switch as the server last answered it.
 */
function GiftEmails() {
  const { locale } = useI18n(); const c = accountCopy(locale); const e = emailCopy(locale);
  const [prefs, setPrefs] = useState<{ giftEmails: boolean; newCaseEmails: boolean } | null>(null); const [failed, setFailed] = useState(false);
  const { busy, error, run } = useRun(); const [saved, setSaved] = useState<'gift' | 'cases' | null>(null);
  useEffect(() => {
    let alive = true;
    accountEmail.preferences(locale).then(p => { if (alive) setPrefs({ giftEmails: p.giftEmails, newCaseEmails: p.newCaseEmails ?? false }); }, () => { if (alive) setFailed(true); });
    return () => { alive = false; };
  }, [locale]);
  async function change(next: { giftEmails: boolean; newCaseEmails: boolean }, which: 'gift' | 'cases') {
    setSaved(null);
    const result = await run(token => accountEmail.setPreferences(next, token, locale));
    if (result) { setPrefs({ giftEmails: result.value.giftEmails, newCaseEmails: result.value.newCaseEmails ?? next.newCaseEmails }); setSaved(which); }
  }
  return <>
    <section className="account-section" aria-labelledby="gift-emails-title">
      <h2 id="gift-emails-title">{e.giftsTitle}</h2>
      {failed ? <p role="alert">{c.errors.generic}</p> : prefs === null ? <p role="status">{c.loading}</p> : <>
        <label className="account-check"><input type="checkbox" checked={prefs.giftEmails} disabled={busy} aria-describedby="gift-emails-hint" onChange={ev => void change({ ...prefs, giftEmails: ev.currentTarget.checked }, 'gift')} /><span>{e.giftsLabel}</span></label>
        <small id="gift-emails-hint">{e.giftsHint}</small>
        {saved === 'gift' && <p className="identity-notice" role="status">{e.giftsSaved}</p>}
      </>}
    </section>
    {prefs && <section className="account-section" aria-labelledby="new-case-emails-title">
      <h2 id="new-case-emails-title">{e.newCasesTitle}</h2>
      <label className="account-check"><input type="checkbox" checked={prefs.newCaseEmails} disabled={busy} aria-describedby="new-case-emails-hint" onChange={ev => void change({ ...prefs, newCaseEmails: ev.currentTarget.checked }, 'cases')} /><span>{e.newCasesLabel}</span></label>
      <small id="new-case-emails-hint">{e.newCasesHint}</small>
      {saved === 'cases' && <p className="identity-notice" role="status">{e.giftsSaved}</p>}
    </section>}
    <Problem c={c} error={error} />
  </>;
}

/** Changing the address: the current password, then a link to the new one (email.md 7.1). */
function ChangeAddress() {
  const { locale } = useI18n(); const c = accountCopy(locale); const e = emailCopy(locale);
  const { busy, error, setError, run } = useRun(); const [sent, setSent] = useState(false);
  const [missing, setMissing] = useState<string[]>([]); const [badEmail, setBadEmail] = useState(false);
  const password = useRef<HTMLInputElement>(null);
  const passwordError = error?.code === 'invalid_credentials' ? message(c, error) : fieldMessage(c, error, 'currentPassword');
  const emailField = error?.fields.find(f => f.name === 'newEmail');
  const emailError = emailField ? (emailField.code === 'same_as_current' ? e.sameAsCurrent : fieldMessage(c, error, 'newEmail')) : null;
  async function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); setSent(false);
    const form = event.currentTarget; const data = new FormData(form);
    const newEmail = addressAsTyped(data.get('newEmail')); const typed = String(data.get('currentPassword') ?? '');
    const empty = [!newEmail ? 'newEmail' : null, !typed ? 'currentPassword' : null].filter((x): x is string => !!x);
    setMissing(empty); setBadEmail(false);
    if (empty.length) { form.querySelector<HTMLElement>('#' + empty[0])?.focus(); return; }
    // The address rule (I&S 2.1) before anything is sent, in the words of the server's refusal.
    if (!isEmailAddress(newEmail)) { setError(null); setBadEmail(true); form.querySelector<HTMLElement>('#newEmail')?.focus(); return; }
    if (password.current) password.current.value = '';
    const result = await run(token => accountEmail.change(typed, newEmail, token, locale));
    if (result) { setSent(true); form.reset(); }
    else if (password.current) password.current.focus();
  }
  const required = (name: string) => missing.includes(name) ? <p className="identity-field-error" id={name + '-error'} role="alert">{c.fields.required}</p> : null;
  const describe = (name: string, server: string | null) => server ? name + '-server' : missing.includes(name) ? name + '-error' : undefined;
  return <section className="account-section" aria-labelledby="change-email-title">
    <h2 id="change-email-title">{e.changeTitle}</h2>
    <p>{e.changeIntro}</p>
    {sent && <p className="identity-notice" role="status">{e.changeSent}</p>}
    <form onSubmit={onSubmit} noValidate><fieldset disabled={busy}><RequiredNote />
      <div className="identity-field"><label htmlFor="newEmail">{e.newEmail}<RequiredMark /></label>
        <input id="newEmail" name="newEmail" type="text" inputMode="email" autoComplete="email" required spellCheck={false} autoCapitalize="none" dir="ltr"
          aria-invalid={emailError || missing.includes('newEmail') || badEmail ? true : undefined} aria-describedby={describe('newEmail', emailError) ?? (badEmail ? 'newEmail-error' : undefined)} />
        {required('newEmail')}
        {badEmail && <p className="identity-field-error" id="newEmail-error" role="alert">{c.fields.invalid_format}</p>}
        {emailError && <p className="identity-field-error" id="newEmail-server" role="alert">{emailError}</p>}</div>
      <div className="identity-field"><label htmlFor="currentPassword">{e.currentPassword}<RequiredMark /></label>
        <input ref={password} id="currentPassword" name="currentPassword" type="password" autoComplete="current-password" required
          aria-invalid={passwordError || missing.includes('currentPassword') ? true : undefined} aria-describedby={describe('currentPassword', passwordError)} />
        {required('currentPassword')}
        {passwordError && <p className="identity-field-error" id="currentPassword-server" role="alert">{passwordError}</p>}</div>
      {error && error.code !== 'invalid_credentials' && !passwordError && !emailError && <Problem c={c} error={error} />}
      <button className="identity-primary" type="submit">{busy ? c.busy : e.changeSubmit}</button>
    </fieldset></form>
  </section>;
}
