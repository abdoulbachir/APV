// Donation review screens of milestone 2B (donation-lifecycle.md sections 6 to 8): the queue, one
// gift with everything recorded about it, confirm, reject, reopen, reversal, refund, restricting
// the listing, deleting evidence, and manual entry. They are private screens: they render only
// for a fully signed-in session, the server checks donations.confirm on every request, and a
// refused request is never resent by the page. Amounts and cases are typed by the reviewer and
// never prefilled (6.3).
import { createContext, useContext, useEffect, useRef, useState, type FormEvent, type ReactNode } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { donationAdmin, readToken, DonationAdminError, type DonationDetail, type DonationPage } from '../api/donation-admin-client';
import { donations, newIdempotencyKey } from '../api/donation-client';
import { superAdmin } from '../api/super-admin-client';
import { Guard } from '../identity/IdentityPages';
import { useIdentitySession } from '../identity/SessionProvider';
import { useI18n } from '../i18n/I18nContext';
import { formatDate } from '../utils/format';
import { CURRENCIES, formatExact, formatRate, isCurrency, oneUnit, parseAmount, toXof, type CurrencyCode } from '../money/currency';
import { rateIn, useCurrency } from '../money/CurrencyContext';
import { ErrorSummary, FieldError, invalidProps, noProblems, type FieldErrors, type Problems } from '../forms/FieldErrors';
import { donationCopy } from './copy';
import { adminCopy } from './admin-copy';
import { dayIn, useOrganizationZone } from '../forms/dates';
import { RequiredMark, RequiredNote } from '../forms/Required';
import './donations.css';
import { colon } from '../i18n/typography';

type Copy = ReturnType<typeof adminCopy>;
const PERMISSION = 'donations.confirm';
const fill = (text: string, values: Record<string, string>) => text.replace(/\{(\w+)\}/g, (_, key) => values[key] ?? '');
const text = (data: FormData, name: string) => String(data.get(name) ?? '').trim();
const optional = (data: FormData, name: string) => { const value = text(data, name); return value ? { [name]: value } : {}; };
/** An amount typed by the reviewer, in the minor unit of the gift's currency (currencies.md 4.2); NaN when it is not one. */
const minorIn = (value: string, code: CurrencyCode) => parseAmount(value, code) ?? NaN;

function errorMessage(c: Copy, error: DonationAdminError): string {
  if (error.code === 'validation_error') return fill(c.errors.validation_error, { fields: error.fields.map(f => `${f.name} (${f.code})`).join(', ') || '?' });
  return c.errors[error.code] ?? c.errors.generic;
}

// The token of the session a review screen was opened with. It is read once, when the screen
// opens and before anything is typed, and every POST from that screen carries it: a form is never
// sent with a token fetched at the last moment for whatever session the browser then has (I&S 9.1).
const TokenContext = createContext<{ current: Promise<string> | null }>({ current: null });

/** Runs one request at a time; an error that says the session changed makes the session re-read itself. */
function useAction(ids: Record<string, string> = {}) {
  const { refresh } = useIdentitySession(); const lease = useContext(TokenContext);
  const { locale } = useI18n();
  const [busy, setBusy] = useState(false); const working = useRef(false);
  // The last refusal, for a caller that answers one code itself (exchange_rate_changed, CU 4.3).
  const last = useRef<DonationAdminError | null>(null);
  const [error, setError] = useState<DonationAdminError | null>(null);
  const [problems, setProblems] = useState<Problems>(noProblems);
  const form = useRef<HTMLFormElement | null>(null);
  /** The labels of the form's fields, for the summary. */
  const labels = (): Record<string, string> => {
    const found: Record<string, string> = {};
    form.current?.querySelectorAll('label[for]').forEach(label => { found[label.getAttribute('for') ?? ''] = (label.textContent ?? '').trim(); });
    return found;
  };
  const [shownLabels, setShownLabels] = useState<Record<string, string>>({});
  /** Every empty required field and every date after its limit, all at once, before anything is sent. */
  function check(target: HTMLFormElement, extra: FieldErrors = {}): boolean {
    form.current = target; const k = adminCopy(locale).check; const found: FieldErrors = { ...extra };
    target.querySelectorAll<HTMLInputElement | HTMLSelectElement>('input[required], select[required]').forEach(field => {
      if (!field.id || field.disabled || found[field.id]) return;
      if (!field.value.trim()) found[field.id] = k.required;
      else if (field instanceof HTMLInputElement && field.type === 'date' && field.max && field.value > field.max) found[field.id] = k.dateLate;
    });
    target.querySelectorAll<HTMLInputElement>('input[data-amount]').forEach(field => {
      if (!field.id || found[field.id] || !field.value.trim()) return;
      const code = isCurrency(field.dataset.currency) ? field.dataset.currency : 'XOF';
      const value = field.value.replace(/[\s\u00a0\u202f]/g, '');
      if (!(code === 'XOF' ? /^\d+$/ : /^\d+([.,]\d{1,2})?$/).test(value)) found[field.id] = k.amountIn[code];
      else if (Number(value.replace(',', '.')) <= 0) found[field.id] = k.amountPositive;
    });
    if (Object.keys(found).length === 0) { setProblems(noProblems); return true; }
    setError(null); setShownLabels(labels()); setProblems({ fields: found, general: null, shown: Date.now() });
    return false;
  }
  async function run<T>(work: (token: string) => Promise<T>): Promise<T | undefined> {
    // The ref stops a second press that arrives before the disabled state is drawn.
    if (busy || working.current) return undefined;
    working.current = true; setBusy(true); setError(null); setProblems(noProblems); last.current = null;
    try { if (!lease.current) throw new DonationAdminError('csrf_invalid', '', 403); return await work(await lease.current); }
    catch (caught) {
      const problem = caught instanceof DonationAdminError ? caught : new DonationAdminError('network_error', '', 0);
      last.current = problem; setError(problem);
      // A refusal that names fields is shown on those fields, in words, never as raw names and codes.
      const said = donationCopy(locale).fieldProblems; const fields: FieldErrors = {};
      for (const f of problem.fields) {
        const id = ids[f.name] ?? f.name;
        const words = said[f.code] ?? said.invalid_value;
        fields[id] = f.code === 'card_number' ? adminCopy(locale).check.card : words.charAt(0).toUpperCase() + words.slice(1);
      }
      if (Object.keys(fields).length) { setShownLabels(labels()); setProblems({ fields, general: null, shown: Date.now() }); }
      if (problem.status === 401 || problem.code === 'csrf_invalid') void refresh();
      return undefined;
    } finally { working.current = false; setBusy(false); }
  }
  return { busy, error, run, check, problems, labels: shownLabels, last };
}

function Lease({ children }: { children: ReactNode }) {
  const { locale } = useI18n(); const lease = useRef<{ current: Promise<string> | null }>({ current: null });
  if (!lease.current.current) { const reading = readToken(locale); reading.catch(() => { lease.current.current = null; }); lease.current.current = reading; }
  return <TokenContext.Provider value={lease.current}>{children}</TokenContext.Provider>;
}
function Staff({ children }: { children: (account: { permissions: readonly string[] }) => ReactNode }) {
  const { locale } = useI18n(); const c = adminCopy(locale);
  return <Guard allowed={['authenticated']}>{account => account && (account.permissions.includes(PERMISSION)
    ? <Lease><div className="donation-admin">{children(account)}</div></Lease>
    : <div className="donation-wrap"><section className="identity-panel"><p role="alert">{c.noPermission}</p><Link to="/account">{c.nav.account}</Link></section></div>)}</Guard>;
}

/** The problems of the form a field belongs to; each form provides its own. */
const FieldsContext = createContext<FieldErrors>({});
function Field({ name, label, hint, type = 'text', required = false, defaultValue, max, amount = false, currency = 'XOF' }: { name: string; label: string; hint?: string; type?: string; required?: boolean; defaultValue?: string; max?: string; amount?: boolean; currency?: CurrencyCode }) {
  const fields = useContext(FieldsContext);
  return <div className="identity-field"><label htmlFor={name}>{label}{required && <RequiredMark />}</label>
    <input id={name} name={name} type={type} required={required} defaultValue={defaultValue} max={max} autoComplete="off" inputMode={amount ? (currency === 'XOF' ? 'numeric' : 'decimal') : undefined} data-amount={amount ? '' : undefined} data-currency={amount ? currency : undefined} {...invalidProps(name, fields, hint ? name + '-hint' : undefined)} />
    <FieldError id={name} fields={fields} />
    {hint && <small id={name + '-hint'}>{hint}</small>}</div>;
}
function Choice({ name, label, options, required = true, defaultValue = '' }: { name: string; label: string; options: Array<[string, string]>; required?: boolean; defaultValue?: string }) {
  const fields = useContext(FieldsContext);
  return <div className="identity-field"><label htmlFor={name}>{label}{required && <RequiredMark />}</label>
    <select id={name} name={name} required={required} defaultValue={defaultValue} {...invalidProps(name, fields)}>
      <option value="" disabled>—</option>{options.map(([value, shown]) => <option key={value} value={value}>{shown}</option>)}
    </select>
    <FieldError id={name} fields={fields} /></div>;
}
/** A day the money moved: not after tomorrow where the organization is, as the server judges it. */
function DayField({ name, label }: { name: string; label: string }) {
  const { locale } = useI18n(); const zone = useOrganizationZone(locale);
  return <Field name={name} label={label} type="date" required max={dayIn(zone, 1)} />;
}
/** A refusal: on its fields with a summary when it names fields, otherwise one sentence. */
function Problem({ c, error, action }: { c: Copy; error: DonationAdminError | null; action?: { problems: Problems; labels: Record<string, string> } }) {
  if (action && (action.problems.general || Object.keys(action.problems.fields).length)) return <ErrorSummary problems={action.problems} title={c.check.title} labels={action.labels} />;
  return error ? <p className="identity-error" role="alert">{errorMessage(c, error)}</p> : null;
}

// ---------------------------------------------------------------- queue

export function ReviewQueuePage() { return <Staff>{() => <Queue />}</Staff>; }

function Queue() {
  const { locale } = useI18n(); const c = adminCopy(locale);
  const [params, setParams] = useSearchParams();
  const status = (['reported', 'confirmed', 'rejected', 'all'] as const).find(s => s === params.get('status')) ?? 'reported';
  const page = Math.max(1, Number(params.get('page')) || 1);
  const reference = params.get('reference') ?? '';
  const [searchError, setSearchError] = useState<string | null>(null);
  const [data, setData] = useState<DonationPage | null>(null);
  const [error, setError] = useState<DonationAdminError | null>(null);
  useEffect(() => { document.title = c.queue.title; }, [c]);
  useEffect(() => {
    let alive = true; setData(null); setError(null);
    donationAdmin.list({ status, page, ...(reference ? { reference } : {}) }, locale).then(value => { if (alive) setData(value); },
      caught => { if (alive) setError(caught instanceof DonationAdminError ? caught : new DonationAdminError('network_error', '', 0)); });
    return () => { alive = false; };
  }, [status, page, reference, locale]);
  /** A reference as a donor may write it: any case, spaces, the whole tracking code, O for 0, I or L for 1. */
  function search(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const typed = String(new FormData(event.currentTarget).get('reference') ?? '').toUpperCase().replace(/[^0-9A-Z]/g, '').replace(/O/g, '0').replace(/[IL]/g, '1');
    if (!/^[0-9A-HJKMNP-TV-Z]{8}/.test(typed)) { setSearchError(c.queue.searchInvalid); return; }
    setSearchError(null); setParams({ status: 'all', reference: typed.slice(0, 4) + '-' + typed.slice(4, 8) });
  }

  return <section className="donation-admin-panel">
    <h1>{c.queue.title}</h1>
    {data && <p className="donation-pending" role="status">{fill(c.queue.pending, { count: String(data.pendingCount) })}</p>}
    <nav className="donation-tabs" aria-label={c.queue.title}>
      {(['reported', 'confirmed', 'rejected', 'all'] as const).map(s =>
        <button key={s} type="button" aria-pressed={status === s} onClick={() => setParams({ status: s })}>{c.queue[s]}</button>)}
    </nav>
    <form className="donation-search" role="search" onSubmit={search} noValidate>
      <div className="identity-field"><label htmlFor="reference">{c.queue.search}</label>
        <input id="reference" name="reference" defaultValue={reference} key={reference} autoComplete="off" autoCapitalize="characters" spellCheck={false}
          aria-invalid={searchError ? true : undefined} aria-describedby={searchError ? 'reference-error reference-hint' : 'reference-hint'} />
        {searchError && <p id="reference-error" className="identity-field-error">{searchError}</p>}
        <small id="reference-hint">{c.queue.searchHint}</small></div>
      <p className="donation-search-actions"><button type="submit" className="donation-secondary">{c.queue.searchSubmit}</button>
        {reference && <button type="button" className="identity-link" onClick={() => setParams({ status })}>{c.queue.searchClear}</button>}</p>
    </form>
    {reference && <p role="status">{fill(c.queue.searching, { reference })}</p>}
    <Problem c={c} error={error} />
    {!data && !error && <p role="status">{c.busy}</p>}
    {data && data.items.length === 0 && <p>{c.queue.empty}</p>}
    {data && data.items.length > 0 && <ul className="donation-list">{data.items.map(item => <li key={item.id}>
      <Link to={`/admin/donations/${encodeURIComponent(item.id)}`}>
        <strong>{item.reference}</strong>
        <span>{formatExact(item.confirmedAmount ?? item.reportedAmount ?? 0, item.currency ?? 'XOF', locale)}{item.counted != null ? ` (${formatExact(item.counted, 'XOF', locale)})` : ''} · {item.caseCode}</span>
        <span>{c.state[item.state]} · {formatDate(item.decidedAt ?? item.reportedAt, locale, true)}</span>
        {item.payerName && <span>{item.payerName}</span>}
        <span className="donation-flags">
          {item.origin === 'staff_entry' && <em>{c.queue.staffEntry}</em>}
          {item.evidence === 'attached' && <em>{c.queue.evidence}</em>}
          {item.flags.map(flag => <em key={flag}>{c.flags[flag]}</em>)}
        </span>
      </Link></li>)}</ul>}
    {data && data.totalPages > 1 && <p className="donation-pager">
      <button type="button" disabled={page <= 1} onClick={() => setParams({ status, page: String(page - 1) })}>{c.queue.previous}</button>
      <span>{fill(c.queue.page, { page: String(data.page), pages: String(data.totalPages) })}</span>
      <button type="button" disabled={page >= data.totalPages} onClick={() => setParams({ status, page: String(page + 1) })}>{c.queue.next}</button>
    </p>}
    <p><Link to="/admin/donations/new">{c.nav.enter}</Link></p>
    <p><Link to="/admin">{c.nav.dashboard}</Link></p>
  </section>;
}

// ---------------------------------------------------------------- one gift

export function GiftPage() { return <Staff>{account => <Gift allNames={account.permissions.includes('payment_methods.manage')} />}</Staff>; }

function Gift({ allNames }: { allNames: boolean }) {
  const { locale } = useI18n(); const c = adminCopy(locale);
  const { donationId = '' } = useParams();
  const [gift, setGift] = useState<DonationDetail | null>(null);
  const [loadError, setLoadError] = useState<DonationAdminError | null>(null);
  const [done, setDone] = useState(0);
  useEffect(() => {
    let alive = true; setGift(null); setLoadError(null);
    donationAdmin.get(donationId, locale).then(value => { if (alive) setGift(value); },
      caught => { if (alive) setLoadError(caught instanceof DonationAdminError ? caught : new DonationAdminError('network_error', '', 0)); });
    return () => { alive = false; };
  }, [donationId, locale]);
  useEffect(() => { if (gift) document.title = fill(c.detail.title, { reference: gift.reference }); }, [gift, c]);
  // The method's current names (super-administration.md 3.3). Whoever manages payment methods reads
  // every method's names, one no longer offered included (GET /admin/payment-methods); anyone else
  // has the public list, which names the active methods, and sees a method no longer offered by its
  // identifier alone.
  const [names, setNames] = useState<Record<string, string>>({});
  useEffect(() => {
    let alive = true;
    const named = (list: { methods: readonly { id: string; labels: { en: string; fr: string } }[] }) => {
      if (alive) setNames(Object.fromEntries(list.methods.map(m => [m.id, m.labels[locale]])));
    };
    (allNames ? superAdmin.methods(locale).catch(() => donations.listMethods(locale)) : donations.listMethods(locale)).then(named, () => undefined);
    return () => { alive = false; };
  }, [locale, allNames]);
  // Every successful action answers the gift as it now is; the forms are remounted with new keys.
  const accept = (next: DonationDetail) => { setGift(next); setDone(n => n + 1); };

  if (loadError) return <section className="donation-admin-panel"><Problem c={c} error={loadError} /><Link to="/admin/donations">{c.nav.queue}</Link></section>;
  if (!gift) return <section className="donation-admin-panel"><p role="status">{c.busy}</p></section>;
  // The gift's own amounts, exactly, in its currency; what it counted for in FCFA beside them (CU 4.5).
  const money = (value: number | null) => value === null ? '—' : formatExact(value, gift.currency ?? 'XOF', locale);
  const xof = (value: number) => formatExact(value, 'XOF', locale);
  const date = (value: string | null) => value ? formatDate(value, locale, true) : '—';

  return <section className="donation-admin-panel">
    <p><Link to="/admin/donations">{c.nav.queue}</Link></p>
    <h1>{fill(c.detail.title, { reference: gift.reference })}</h1>
    <p className="donation-state"><strong>{c.state[gift.state]}</strong>
      <span className="donation-flags">{gift.origin === 'staff_entry' && <em>{c.queue.staffEntry}</em>}{gift.flags.map(flag => <em key={flag}>{c.flags[flag]}</em>)}</span></p>
    {done > 0 && <p className="donation-ok" role="status">{c.done}</p>}

    <h2>{c.detail.reported}</h2>
    <dl className="donation-facts">
      {gift.reported && <><dt>{c.detail.case}</dt><dd>{gift.reported.caseCode}</dd>
        <dt>{c.detail.amount}</dt><dd>{money(gift.reported.amount)}</dd>
        <dt>{c.detail.paidOn}</dt><dd>{date(gift.reported.paidOn)}</dd>
        <dt>{c.detail.reportedAt}</dt><dd>{date(gift.reported.at)}</dd></>}
      <dt>{c.detail.method}</dt><dd>{gift.method.id ? <>{names[gift.method.id] && <>{names[gift.method.id]} </>}<code>{gift.method.id}</code></> : gift.method.description ?? '—'}</dd>
      <dt>{c.detail.payer}</dt><dd>{gift.payerName ?? '—'}</dd>
      <dt>{c.detail.paymentReference}</dt><dd>{gift.paymentReference ?? '—'}</dd>
      <dt>{c.detail.contact}</dt><dd>{gift.contact ?? '—'}</dd>
      <dt>{c.detail.display}</dt><dd>{c.display[gift.display.mode]}{gift.display.publicName ? ` · ${gift.display.publicName}` : ''}</dd>
    </dl>
    {gift.linkedAccount && <p className="donation-note">{c.detail.linked}</p>}
    {gift.privateDetailsErasedAt && <p className="donation-note">{fill(c.detail.erased, { date: date(gift.privateDetailsErasedAt) })}</p>}
    {gift.shownDetails && <><h3>{c.detail.shown}</h3>
      <dl className="donation-facts">{gift.shownDetails.recipient.map((field, i) => <div key={i}><dt>{field.labels[locale]}</dt><dd>{field.value}</dd></div>)}</dl>
      {!gift.shownDetails.current && <p className="donation-note">{c.detail.supersededNote}</p>}</>}

    {gift.evidence !== 'none' && <><h2>{c.detail.evidence}</h2>
      {gift.evidence === 'attached' ? <Evidence c={c} gift={gift} onDone={accept} /> : <p className="donation-note">{c.detail.evidenceDeleted}</p>}</>}

    {gift.decision && <><h2>{c.detail.decision}</h2>
      {gift.decision.state === 'confirmed'
        ? <p>{fill(c.detail.confirmedFor, { amount: money(gift.decision.amount), case: gift.decision.caseCode ?? '—' })}</p>
        : <p>{fill(c.detail.rejectedBecause, { reason: gift.decision.rejectionReason ? c.reasons[gift.decision.rejectionReason] : '—' })}</p>}
      <dl className="donation-facts">
        {gift.decision.receivedOn && <><dt>{c.detail.receivedOn}</dt><dd>{date(gift.decision.receivedOn)}</dd></>}
        {gift.decision.providerReference && <><dt>{c.detail.providerReference}</dt><dd>{gift.decision.providerReference}</dd></>}
        {gift.decision.note && <><dt>{c.detail.note}</dt><dd>{gift.decision.note}</dd></>}
      </dl>
      <p className="donation-note">{fill(c.detail.by, { name: gift.decision.by.displayName, date: date(gift.decision.at) })}</p></>}

    {gift.state === 'confirmed' && <><h2>{c.detail.money}</h2>
      <p><strong>{c.detail.net}{colon(locale)}{money(gift.netAmount)}</strong></p>
      {gift.currency && gift.counted != null && gift.rate && <p>{fill(c.counted.at, { amount: xof(gift.counted), one: oneUnit(gift.currency, locale), rate: formatRate(gift.rate, locale) })}{gift.netCounted != null ? ' · ' + fill(c.counted.net, { amount: xof(gift.netCounted) }) : ''}</p>}
      {gift.corrections.length > 0 && <><h3>{c.detail.corrections}</h3><ul className="donation-plain">{gift.corrections.map(correction =>
        <li key={correction.ledgerEntryId}>{c.kinds[correction.kind]} · {money(correction.amount)}{correction.counted != null ? ` (−${xof(correction.counted)})` : ''} · {date(correction.at)}{correction.reason ? ` · ${(c.reasons as Record<string, string>)[correction.reason] ?? correction.reason}` : ''}</li>)}</ul></>}</>}

    {(gift.reentryOf || gift.reenteredAs) && <p className="donation-note">
      {gift.reentryOf && <>{c.detail.reentryOf} <Link to={`/admin/donations/${encodeURIComponent(gift.reentryOf)}`}>{gift.reentryOf}</Link></>}
      {gift.reenteredAs && <> {c.detail.reenteredAs} <Link to={`/admin/donations/${encodeURIComponent(gift.reenteredAs)}`}>{gift.reenteredAs}</Link></>}</p>}

    {gift.possibleDuplicates.length > 0 && <><h2>{c.detail.duplicates}</h2><ul className="donation-plain">{gift.possibleDuplicates.map(other =>
      <li key={other.id}><Link to={`/admin/donations/${encodeURIComponent(other.id)}`}>{other.reference}</Link> · {formatExact(other.amount, other.currency ?? 'XOF', locale)} · {c.state[other.state]} · {date(other.reportedAt)}</li>)}</ul></>}

    {gift.state === 'reported' && <><ConfirmForm key={'c' + done} c={c} gift={gift} onDone={accept} /><RejectForm key={'r' + done} c={c} gift={gift} onDone={accept} /></>}
    {gift.state === 'rejected' && <ReopenForm c={c} gift={gift} onDone={accept} />}
    {gift.state === 'confirmed' && (gift.netAmount ?? 0) > 0 && <CorrectionForms key={'x' + done} c={c} gift={gift} onDone={accept} />}
    {gift.state === 'confirmed' && gift.display.mode !== 'hidden' && <ListingForm key={'l' + done} c={c} gift={gift} onDone={accept} />}
    {gift.linkedAccount && gift.display.mode === 'named' && <PictureRemoval key={'p' + done} c={c} gift={gift} />}

    <h2>{c.detail.history}</h2>
    <ul className="donation-plain">{gift.history.map((entry, i) => <li key={i}>{date(entry.at)} · {c.history[entry.action]}{entry.by ? ` · ${entry.by.displayName}` : ''}</li>)}</ul>
  </section>;
}

type FormProps = { c: Copy; gift: DonationDetail; onDone: (gift: DonationDetail) => void };

/** Offered only where a picture can be shown: a gift listed by name and linked to an account. */
function PictureRemoval({ c, gift }: { c: Copy; gift: DonationDetail }) {
  const { locale } = useI18n(); const action = useAction({ reason: 'pictureReason' }); const { busy, error, run } = action;
  const [removed, setRemoved] = useState(false);
  async function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); setRemoved(false); if (!action.check(event.currentTarget)) return;
    const reason = text(new FormData(event.currentTarget), 'pictureReason') as 'offensive' | 'impersonation' | 'other';
    const done = await run(async token => { await donationAdmin.removePicture(gift.id, reason, token, locale); return true; }); if (done) setRemoved(true);
  }
  return <form className="donation-action" onSubmit={onSubmit} noValidate><FieldsContext.Provider value={action.problems.fields}><fieldset disabled={busy}><legend>{c.picture.title}</legend><RequiredNote /><p>{c.picture.body}</p>
    <Choice name="pictureReason" label={c.picture.reason} options={[['offensive', c.picture.offensive], ['impersonation', c.picture.impersonation], ['other', c.picture.other]]} />
    <Problem c={c} error={error} action={action} />
    {removed && <p className="identity-notice" role="status">{c.picture.done}</p>}
    <button className="donation-secondary" type="submit">{busy ? c.busy : c.picture.submit}</button></fieldset></FieldsContext.Provider></form>;
}

function Evidence({ c, gift, onDone }: FormProps) {
  const { locale } = useI18n(); const { busy, error, run } = useAction();
  return <div className="donation-evidence-view">
    <p className="donation-note">{c.detail.evidenceWarning}</p>
    {/* Always from the authenticated route, never from a stored copy (donation-lifecycle 16). */}
    <img src={donationAdmin.evidenceUrl(gift.id)} alt={c.detail.evidenceAlt} />
    <Problem c={c} error={error} />
    <button type="button" className="donation-secondary" disabled={busy} onClick={async () => { const next = await run(token => donationAdmin.deleteEvidence(gift.id, token, locale)); if (next) onDone(next); }}>{c.detail.deleteEvidence}</button>
  </div>;
}

type ConfirmBody = Parameters<typeof donationAdmin.confirm>[1];
type EntryBody = Parameters<typeof donationAdmin.enter>[0];

/**
 * The second step for money in another currency (currencies.md 4.3): the rate now, or the replaced
 * gift's for a re-entry (4.6), and a summary in words naming it. The request then carries that rate.
 */
function useRateReview<B>(c: Copy) {
  const { locale } = useI18n(); const { reload } = useCurrency();
  const [pending, setPending] = useState<{ body: B; summary: string } | null>(null);
  const [problem, setProblem] = useState<string | null>(null);
  async function show(code: CurrencyCode, minor: number, fixed: string | null, make: (rate: string, counted: string, one: string) => { body: B; summary: string }) {
    setProblem(null);
    let rate = fixed;
    if (!rate) {
      const list = await reload();
      if (!list) { setPending(null); setProblem(c.ratesUnread); return; }
      rate = rateIn(list, code);
      if (!rate) { setPending(null); setProblem(c.errors.exchange_rate_missing); return; }
    }
    setPending(make(rate, formatExact(toXof(minor, code, rate) ?? 0, 'XOF', locale), oneUnit(code, locale)));
  }
  return { pending, problem, show, fail: (text: string) => { setPending(null); setProblem(text); }, clear: () => { setPending(null); setProblem(null); } };
}

/** The summary in words, which takes the focus, with "Yes" and "Change". */
function RateSummary({ summary, yes, change, busy, busyText, onYes, onChange }: { summary: string; yes: string; change: string; busy: boolean; busyText: string; onYes: () => void; onChange: () => void }) {
  const shown = useRef<HTMLParagraphElement>(null);
  useEffect(() => { shown.current?.focus(); }, [summary]);
  return <div className="donation-summary">
    <p ref={shown} tabIndex={-1}><strong>{summary}</strong></p>
    <p className="donation-search-actions"><button type="button" className="identity-primary" disabled={busy} onClick={onYes}>{busy ? busyText : yes}</button>
      <button type="button" className="donation-secondary" disabled={busy} onClick={onChange}>{change}</button></p>
  </div>;
}

function ConfirmForm({ c, gift, onDone }: FormProps) {
  const { locale } = useI18n(); const action = useAction({ expectedRate: 'confirmedAmount' }); const { busy, error, run } = action; const key = useRef(newIdempotencyKey());
  // A gift is confirmed in its own currency; one in dollars or euros is counted in FCFA (CU 4.3).
  const code: CurrencyCode = gift.currency ?? 'XOF';
  const review = useRateReview<ConfirmBody>(c);
  async function ask(body: ConfirmBody) {
    await review.show(code, body.confirmedAmount, null, (rate, counted, one) => ({ body: { ...body, expectedRate: rate },
      summary: fill(c.confirm.summary, { amount: formatExact(body.confirmedAmount, code, locale), case: body.caseCode, counted, one, rate: formatRate(rate, locale) }) }));
  }
  async function send(body: ConfirmBody) {
    const next = await run(token => donationAdmin.confirm(gift.id, body, key.current, token, locale));
    if (next) { review.clear(); onDone(next); return; }
    // The rate changed between the summary and "Yes": nothing was recorded; a new summary (CU 4.3).
    // A new summary is a new intended action, with its own key (money-out.md 7).
    if (action.last.current?.code === 'exchange_rate_changed') { key.current = newIdempotencyKey(); const { expectedRate: _, ...rest } = body; await ask(rest); }
  }
  async function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); if (review.pending || !action.check(event.currentTarget)) return; const data = new FormData(event.currentTarget);
    const body: ConfirmBody = {
      caseCode: text(data, 'caseCode').toUpperCase(), confirmedAmount: minorIn(text(data, 'confirmedAmount'), code), receivedOn: text(data, 'receivedOn'),
      listing: text(data, 'listing') as 'as_requested' | 'anonymous' | 'hidden', ...optional(data, 'providerReference'), ...optional(data, 'note'),
    };
    if (code === 'XOF') await send(body); else await ask(body);
  }
  return <form className="donation-action" onSubmit={onSubmit} noValidate><FieldsContext.Provider value={action.problems.fields}><fieldset disabled={busy || !!review.pending}><legend>{c.confirm.title}</legend><RequiredNote />
    <p className="donation-keep">{c.confirm.duty}</p>
    <Field name="caseCode" label={c.confirm.caseCode} hint={c.confirm.caseCodeHint} required />
    <Field name="confirmedAmount" label={fill(c.confirm.amount, { currency: c.currencyName[code] })} required amount currency={code} />
    <DayField name="receivedOn" label={c.confirm.receivedOn} />
    <Field name="providerReference" label={c.confirm.providerReference} />
    <Choice name="listing" label={c.confirm.listing} defaultValue="as_requested" options={[['as_requested', c.confirm.as_requested], ['anonymous', c.confirm.anonymous], ['hidden', c.confirm.hidden]]} />
    <Field name="note" label={c.confirm.note} hint={c.confirm.noteHint} />
    <Problem c={c} error={error} action={action} />
    {!review.pending && <button className="identity-primary" type="submit">{busy ? c.busy : code === 'XOF' ? c.confirm.submit : c.confirm.review}</button>}
  </fieldset>
  {review.problem && <p className="identity-error" role="alert">{review.problem}</p>}
  {review.pending && <RateSummary summary={review.pending.summary} yes={c.confirm.yes} change={c.confirm.change} busy={busy} busyText={c.busy}
    onYes={() => { if (review.pending) void send(review.pending.body); }} onChange={review.clear} />}
  </FieldsContext.Provider></form>;
}

function RejectForm({ c, gift, onDone }: FormProps) {
  const { locale } = useI18n(); const action = useAction({ note: 'rejectNote' }); const { busy, error, run } = action;
  async function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); if (!action.check(event.currentTarget)) return; const data = new FormData(event.currentTarget);
    // notifyDonor defaults to true on the server; it is sent only when the box is ticked (email.md 6.2).
    const next = await run(token => donationAdmin.reject(gift.id, { reason: text(data, 'reason') as 'not_received' | 'duplicate' | 'other', ...(text(data, 'rejectNote') ? { note: text(data, 'rejectNote') } : {}), ...(data.get('silent') === 'on' ? { notifyDonor: false } : {}) }, token, locale));
    if (next) onDone(next);
  }
  return <form className="donation-action" onSubmit={onSubmit} noValidate><FieldsContext.Provider value={action.problems.fields}><fieldset disabled={busy}><legend>{c.reject.title}</legend><RequiredNote />
    <Choice name="reason" label={c.reject.reason} options={[['not_received', c.reasons.not_received], ['duplicate', c.reasons.duplicate], ['other', c.reasons.other]]} />
    <Field name="rejectNote" label={c.reject.note} hint={c.reject.noteHint} />
    <label className="identity-check"><input type="checkbox" name="silent" aria-describedby="silent-hint" /><span>{c.reject.silent}</span></label>
    <small className="identity-check-hint" id="silent-hint">{c.reject.silentHint}</small>
    <Problem c={c} error={error} action={action} />
    <button className="donation-secondary" type="submit">{busy ? c.busy : c.reject.submit}</button>
  </fieldset></FieldsContext.Provider></form>;
}

function ReopenForm({ c, gift, onDone }: FormProps) {
  const { locale } = useI18n(); const { busy, error, run } = useAction();
  return <div className="donation-action"><h2>{c.reopen.title}</h2><p>{c.reopen.body}</p><Problem c={c} error={error} />
    <button className="identity-primary" type="button" disabled={busy} onClick={async () => { const next = await run(token => donationAdmin.reopen(gift.id, token, locale)); if (next) onDone(next); }}>{busy ? c.busy : c.reopen.submit}</button></div>;
}

/** The question comes first: did money go back? Two forms with different required fields (8.1). */
function CorrectionForms({ c, gift, onDone }: FormProps) {
  const { locale } = useI18n(); const [kind, setKind] = useState<'reversal' | 'refund' | null>(null);
  // Typed in the gift's own currency; the FCFA effect uses the gift's own rate (CU 4.4).
  const code: CurrencyCode = gift.currency ?? 'XOF';
  const amountLabel = fill(c.correct.amount, { currency: c.currencyName[code] });
  const reversal = useAction({ amount: 'reversalAmount', reason: 'reversalReason', note: 'reversalNote' });
  const refund = useAction({ amount: 'refundAmount', note: 'refundNote', providerReference: 'refundReference' }); const key = useRef(newIdempotencyKey());
  async function onReversal(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); if (!reversal.check(event.currentTarget)) return; const data = new FormData(event.currentTarget);
    const next = await reversal.run(token => donationAdmin.reverse(gift.id, { amount: minorIn(text(data, 'reversalAmount'), code), reason: text(data, 'reversalReason') as 'duplicate_confirmation' | 'wrong_amount' | 'wrong_case' | 'not_received' | 'other', note: text(data, 'reversalNote') }, key.current, token, locale));
    if (next) onDone(next);
  }
  async function onRefund(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); if (!refund.check(event.currentTarget)) return; const data = new FormData(event.currentTarget);
    const reference = text(data, 'refundReference');
    const next = await refund.run(token => donationAdmin.refund(gift.id, { amount: minorIn(text(data, 'refundAmount'), code), refundedOn: text(data, 'refundedOn'), note: text(data, 'refundNote'), ...(reference ? { providerReference: reference } : {}) }, key.current, token, locale));
    if (next) onDone(next);
  }
  return <div className="donation-action"><h2>{c.correct.title}</h2><p>{c.correct.intro}</p><fieldset className="donation-display"><legend>{c.correct.question}</legend>
      <label className="donation-method"><input type="radio" name="correction" checked={kind === 'reversal'} onChange={() => { setKind('reversal'); key.current = newIdempotencyKey(); }} /><span>{c.correct.reversalTitle}</span></label>
      <label className="donation-method"><input type="radio" name="correction" checked={kind === 'refund'} onChange={() => { setKind('refund'); key.current = newIdempotencyKey(); }} /><span>{c.correct.refundTitle}</span></label>
    </fieldset>
    {kind === 'reversal' && <form onSubmit={onReversal} noValidate><FieldsContext.Provider value={reversal.problems.fields}><fieldset disabled={reversal.busy}><p>{c.correct.reversalBody}</p><RequiredNote />
      <Field name="reversalAmount" label={amountLabel} required amount currency={code} />
      <Choice name="reversalReason" label={c.correct.reason} options={[['duplicate_confirmation', c.reasons.duplicate_confirmation], ['wrong_amount', c.reasons.wrong_amount], ['wrong_case', c.reasons.wrong_case], ['not_received', c.reasons.not_received], ['other', c.reasons.other]]} />
      <Field name="reversalNote" label={c.correct.note} required />
      <Problem c={c} error={reversal.error} action={reversal} />
      <button className="identity-primary" type="submit">{reversal.busy ? c.busy : c.correct.submitReversal}</button></fieldset></FieldsContext.Provider></form>}
    {kind === 'refund' && <form onSubmit={onRefund} noValidate><FieldsContext.Provider value={refund.problems.fields}><fieldset disabled={refund.busy}><p>{c.correct.refundBody}</p><RequiredNote />
      <Field name="refundAmount" label={amountLabel} required amount currency={code} />
      <DayField name="refundedOn" label={c.correct.refundedOn} />
      <Field name="refundReference" label={c.correct.providerReference} />
      <Field name="refundNote" label={c.correct.note} required />
      <Problem c={c} error={refund.error} action={refund} />
      <button className="identity-primary" type="submit">{refund.busy ? c.busy : c.correct.submitRefund}</button></fieldset></FieldsContext.Provider></form>}
  </div>;
}

function ListingForm({ c, gift, onDone }: FormProps) {
  const { locale } = useI18n(); const action = useAction({ listing: 'restrict' }); const { busy, error, run } = action;
  async function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); if (!action.check(event.currentTarget)) return; const listing = text(new FormData(event.currentTarget), 'restrict') as 'anonymous' | 'hidden';
    const next = await run(token => donationAdmin.restrictListing(gift.id, { listing }, token, locale)); if (next) onDone(next);
  }
  const options: Array<[string, string]> = gift.display.mode === 'named' ? [['anonymous', c.listing.anonymous], ['hidden', c.listing.hidden]] : [['hidden', c.listing.hidden]];
  return <form className="donation-action" onSubmit={onSubmit} noValidate><FieldsContext.Provider value={action.problems.fields}><fieldset disabled={busy}><legend>{c.listing.title}</legend><RequiredNote /><p>{c.listing.body}</p>
    <Choice name="restrict" label={c.listing.choice} options={options} />
    <Problem c={c} error={error} action={action} />
    <button className="donation-secondary" type="submit">{busy ? c.busy : c.listing.submit}</button></fieldset></FieldsContext.Provider></form>;
}

// ---------------------------------------------------------------- manual entry

export function ManualEntryPage() { return <Staff>{() => <ManualEntry />}</Staff>; }

const OTHER_WAY = '__other';

function ManualEntry() {
  const { locale } = useI18n(); const c = adminCopy(locale); const navigate = useNavigate();
  const action = useAction({ 'method.id': 'methodId', 'method.description': 'methodDescription', method: 'methodId', 'display.publicName': 'publicName', currency: 'entryCurrency', expectedRate: 'reentryOf' });
  const { busy, error, run } = action; const key = useRef(newIdempotencyKey());
  const review = useRateReview<EntryBody>(c);
  // Money that came another way names its currency; a method has its own (currencies.md 4.1).
  const [otherCurrency, setOtherCurrency] = useState<CurrencyCode>('XOF');
  const [mode, setMode] = useState<'named' | 'anonymous' | 'hidden'>('anonymous');
  // The active methods, by name. Money that came another way is described instead.
  const [methods, setMethods] = useState<Awaited<ReturnType<typeof donations.listMethods>>['methods']>([]); const [way, setWay] = useState('');
  useEffect(() => { let alive = true; donations.listMethods(locale).then(r => { if (alive) setMethods(r.methods); }, () => undefined); return () => { alive = false; }; }, [locale]);
  useEffect(() => { document.title = c.entry.title; }, [c]);
  const code: CurrencyCode = way === OTHER_WAY ? otherCurrency : (methods.find(m => m.id === way)?.currency ?? 'XOF');
  async function ask(body: EntryBody) {
    // A re-entry counts at the rate of the gift it replaces, read from its staff detail (CU 4.6).
    let fixed: string | null = null;
    if (body.reentryOf) {
      try { fixed = (await donationAdmin.get(body.reentryOf, locale)).rate ?? null; } catch { review.fail(c.entry.reentryUnread); return; }
    }
    const template = body.reentryOf && fixed ? c.entry.reentrySummary : c.entry.summary;
    await review.show(code, body.amount, fixed, (rate, counted, one) => ({ body: { ...body, expectedRate: rate },
      summary: fill(template, { amount: formatExact(body.amount, code, locale), case: body.caseCode, counted, one, rate: formatRate(rate, locale) }) }));
  }
  async function send(body: EntryBody) {
    const created = await run(token => donationAdmin.enter(body, key.current, token, locale));
    if (created) { navigate(`/admin/donations/${encodeURIComponent(created.id)}`); return; }
    // The rate changed between the summary and "Yes": nothing was recorded; a new summary (CU 4.3).
    // A new summary is a new intended action, with its own key (money-out.md 7).
    if (action.last.current?.code === 'exchange_rate_changed') { key.current = newIdempotencyKey(); const { expectedRate: _, ...rest } = body; await ask(rest); }
  }
  async function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); if (review.pending || !action.check(event.currentTarget)) return; const data = new FormData(event.currentTarget);
    const methodId = way === OTHER_WAY ? '' : text(data, 'methodId'); const description = way === OTHER_WAY ? text(data, 'methodDescription') : '';
    const body: EntryBody = {
      caseCode: text(data, 'caseCode').toUpperCase(), amount: minorIn(text(data, 'amount'), code), receivedOn: text(data, 'receivedOn'),
      method: methodId ? { id: methodId } : { description }, ...(way === OTHER_WAY && code !== 'XOF' ? { currency: code } : {}), payerName: text(data, 'payerName'),
      display: mode === 'named' ? { mode, publicName: text(data, 'publicName') } : { mode },
      note: text(data, 'note'), ...optional(data, 'providerReference'), ...optional(data, 'reentryOf'),
    };
    if (code === 'XOF') await send(body); else await ask(body);
  }
  return <section className="donation-admin-panel">
    <p><Link to="/admin/donations">{c.nav.queue}</Link></p>
    <h1>{c.entry.title}</h1><p className="donation-keep">{c.entry.intro}</p>
    <form className="donation-action" onSubmit={onSubmit} noValidate><FieldsContext.Provider value={action.problems.fields}><fieldset disabled={busy || !!review.pending}>
      <RequiredNote />
      <Field name="caseCode" label={c.entry.caseCode} required />
      <Field name="amount" label={fill(c.entry.amount, { currency: c.currencyName[code] })} required amount currency={code} />
      <DayField name="receivedOn" label={c.entry.receivedOn} />
      <div className="identity-field"><label htmlFor="methodId">{c.entry.methodId}<RequiredMark /></label>
        <select id="methodId" name="methodId" required value={way} onChange={event => setWay(event.target.value)} {...invalidProps('methodId', action.problems.fields)}>
          <option value="" disabled>—</option>
          {methods.map(m => <option key={m.id} value={m.id}>{m.labels[locale]} ({c.currencyName[m.currency ?? 'XOF']})</option>)}
          <option value={OTHER_WAY}>{c.entry.otherWay}</option>
        </select>
        <FieldError id="methodId" fields={action.problems.fields} /></div>
      {way === OTHER_WAY && <Field name="methodDescription" label={c.entry.methodDescription} required />}
      {way === OTHER_WAY && <div className="identity-field"><label htmlFor="entryCurrency">{c.entry.currency}<RequiredMark /></label>
        <select id="entryCurrency" name="entryCurrency" required value={otherCurrency} onChange={event => { if (isCurrency(event.target.value)) setOtherCurrency(event.target.value); }} {...invalidProps('entryCurrency', action.problems.fields, 'entryCurrency-hint')}>
          {CURRENCIES.map(x => <option key={x} value={x}>{c.currencyName[x]}</option>)}
        </select>
        <FieldError id="entryCurrency" fields={action.problems.fields} />
        <small id="entryCurrency-hint">{c.entry.currencyHint}</small></div>}
      <Field name="payerName" label={c.entry.payerName} required />
      <Field name="providerReference" label={c.entry.providerReference} hint={c.entry.providerReferenceHint} />
      <fieldset className="donation-display"><legend>{c.entry.display}<RequiredMark /></legend>
        {(['named', 'anonymous', 'hidden'] as const).map(m => <label key={m} className="donation-method"><input type="radio" name="display" required checked={mode === m} onChange={() => setMode(m)} /><span>{c.display[m]}</span></label>)}
        {mode === 'named' && <Field name="publicName" label={c.entry.publicName} required />}
      </fieldset>
      <Field name="note" label={c.entry.note} hint={c.entry.noteHint} required />
      <details className="donation-reentry"><summary>{c.entry.correcting}</summary>
        <p>{c.entry.correctingBody}</p>
        <Field name="reentryOf" label={c.entry.reentryOf} />
      </details>
      <Problem c={c} error={error} action={action} />
      {!review.pending && <button className="identity-primary" type="submit">{busy ? c.busy : code === 'XOF' ? c.entry.submit : c.entry.review}</button>}
    </fieldset>
    {review.problem && <p className="identity-error" role="alert">{review.problem}</p>}
    {review.pending && <RateSummary summary={review.pending.summary} yes={c.entry.yes} change={c.entry.change} busy={busy} busyText={c.busy}
      onYes={() => { if (review.pending) void send(review.pending.body); }} onChange={review.clear} />}
    </FieldsContext.Provider></form>
  </section>;
}
