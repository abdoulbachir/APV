// The donor giving flow of milestone 2B (first slice): report a gift, read the receipt with the
// reference and the one-time tracking code, optionally attach a screenshot, and look up a gift by
// its tracking code. All four operations take any session state and no account. Staff review and
// correction screens are a later slice. No payment is ever taken here.
import { useEffect, useRef, useState, useSyncExternalStore, type FormEvent } from 'react';
import { ErrorSummary, FieldError, invalidProps, length, looksLikeCardNumber, noProblems, type FieldErrors, type Problems } from '../forms/FieldErrors';
import { addressAsTyped, isEmailAddress } from '../forms/text-rules';
import { Link, useSearchParams } from 'react-router-dom';
import { ApiError, api } from '../api/client';
import { donations, newIdempotencyKey, DonationError } from '../api/donation-client';
import type { DonationOperations } from '../api/generated/identity-api';
import type { Locale } from '../api/public-types';
import { useAsync } from '../hooks/useAsync';
import { fill, useI18n } from '../i18n/I18nContext';
import { formatDate } from '../utils/format';
import { formatExact, formatWhole, fromXof, type CurrencyCode } from '../money/currency';
import { RateNote, rateIn, useCurrency, useMoney } from '../money/CurrencyContext';
import { moneyCopy } from '../money/money-copy';
import { LoadingState } from '../components/States';
import { donationCopy } from './copy';
import { siteCopy } from '../pages/site-copy';
import { dayIn, useOrganizationZone } from '../forms/dates';
import { RequiredMark, RequiredNote } from '../forms/Required';
import { APP_CONFIG } from '../config';
import { createIdentityClient } from '../api/identity-client';
import { readSignedIn, subscribeSignedIn } from '../identity/signed-in-signal';
import './donations.css';

type Method = DonationOperations['listPaymentMethods']['response']['methods'][number];
type Receipt = DonationOperations['reportDonation']['response'];
type Status = DonationOperations['getDonationStatus']['response'];
type Report = DonationOperations['reportDonation']['request'];

const FUND = 'FUND';
const identity = createIdentityClient();

/** Whether this server sends email (email.md 2.4). Absent, unknown or failed reads count as no. */
function useEmailAvailable(locale: 'en' | 'fr'): boolean {
  const [available, setAvailable] = useState(false);
  useEffect(() => {
    if (APP_CONFIG.apiMode !== 'real') return;
    let alive = true;
    identity.read('getAuthOptions', locale).then(o => { if (alive) setAvailable(o.emailAvailable === true); }, () => undefined);
    return () => { alive = false; };
  }, [locale]);
  return available;
}

export function CopyButton({ value, label, done }: { value: string; label: string; done: string }) {
  const [copied, setCopied] = useState(false);
  return <button type="button" className="donation-copy" onClick={async () => {
    try { await navigator.clipboard.writeText(value); setCopied(true); setTimeout(() => setCopied(false), 1500); } catch { /* ignore */ }
  }}>{copied ? done : label}</button>;
}

/** Recipient details as donors see them; `lang` shows them in another language (the super administrator's preview, SA 3.5). */
export function Recipient({ method, readAt, lang }: { method: Pick<Method, 'instructions' | 'recipient'>; readAt: Date | null; lang?: Locale }) {
  const { locale: pageLocale } = useI18n(); const locale = lang ?? pageLocale; const c = donationCopy(locale);
  return <div className="donation-recipient">
    <p className="donation-instructions">{method.instructions[locale]}</p>
    <dl>{method.recipient.map((field, i) => <div key={i}>
      <dt>{field.labels[locale]}</dt>
      <dd>
        {field.format === 'link'
          ? <a href={field.value} target="_blank" rel="noopener noreferrer">{c.give.openLink}</a>
          : <><span className="donation-value">{field.value}</span><CopyButton value={field.value} label={c.give.copy} done={c.give.copied} /></>}
      </dd>
    </div>)}</dl>
    {readAt && <p className="donation-note">{c.give.detailsRead.replace('{time}', new Intl.DateTimeFormat(locale === 'fr' ? 'fr-FR' : 'en-US', { hour: 'numeric', minute: '2-digit' }).format(readAt))}</p>}
    <p className="donation-note">{c.give.noCardNote}</p>
  </div>;
}

/** The report form and, once reported, the receipt shown in place (the tracking code never leaves memory). */
export function GivingPage() {
  const { t, locale } = useI18n(); const c = donationCopy(locale);
  const [params] = useSearchParams();
  const caseParam = (params.get('case') ?? '').trim().toUpperCase();
  const target = caseParam && caseParam !== FUND ? caseParam : FUND;
  const methods = useAsync(() => donations.listMethods(locale), [locale]);
  // The server judges the date against today where the organization is; the form uses the same day.
  const zone = useOrganizationZone(locale);
  const idempotencyKey = useRef(newIdempotencyKey());
  // Read when the form opens, before anything is typed; read again only after the server refused it.
  const token = useRef<Promise<string> | null>(null);
  const lease = () => { if (!token.current) { const reading = donations.token(locale); reading.catch(() => { token.current = null; }); token.current = reading; } return token.current; };
  useEffect(() => { void lease().catch(() => undefined); }, []);
  const [methodId, setMethodId] = useState<string | null>(null);
  const [mode, setMode] = useState<'named' | 'anonymous' | 'hidden'>('anonymous');
  // Gift emails for a guest (email.md 6.1): an opt-in, unticked by default, offered only when the
  // server sends email and nobody is signed in (a signed-in report follows the account's setting).
  const emailAvailable = useEmailAvailable(locale);
  const signedIn = useSyncExternalStore(subscribeSignedIn, readSignedIn, readSignedIn);
  const [wantsEmail, setWantsEmail] = useState(false);
  const offerEmail = emailAvailable && !signedIn;
  const [error, setError] = useState<ApiError | null>(null);
  const [problems, setProblems] = useState<Problems>(noProblems);
  const [busy, setBusy] = useState(false);
  // A second press in the same instant arrives before the disabled state is drawn; this stops it.
  const sending = useRef(false);
  const [receipt, setReceipt] = useState<Receipt | null>(null);
  // Whether the report that produced the receipt asked for gift emails; never the address itself.
  const sentEmail = useRef(false);
  // The recipient details are read again before a report is sent (lifecycle section 16). When they
  // changed, the new ones replace the list and the report waits for the person's answer.
  const [fresh, setFresh] = useState<{ methods: Method[]; at: Date } | null>(null);
  const [firstRead, setFirstRead] = useState<Date | null>(null);
  const [pending, setPending] = useState<Report | null>(null);
  // Only to say that a funded case still welcomes gifts, and what it still needs (currencies.md
  // 6.4); the form does not depend on this read.
  const goal = useAsync(async () => {
    if (target === FUND) return null;
    try { const item = (await api.getCase(target, locale)).case; return item.goal !== null && item.goal > 0 ? { goal: item.goal, received: item.received } : null; } catch { return null; }
  }, [target, locale]);
  const funded = { data: !!goal.data && goal.data.received >= goal.data.goal };
  const { rates } = useCurrency();

  useEffect(() => { document.title = c.give.title; }, [c]);
  useEffect(() => { if (methods.data) setFirstRead(new Date()); }, [methods.data]);
  const list = fresh?.methods ?? methods.data?.methods ?? [];
  useEffect(() => { if (list.length && !list.some(m => m.id === methodId) && !pending) setMethodId(list[0].id); }, [list, methodId, pending]);

  if (methods.loading && !methods.data) return <div className="donation-wrap"><LoadingState /></div>;
  if (receipt) return <ReceiptView receipt={receipt} target={target} emailed={sentEmail.current} />;

  const chosen = list.find(m => m.id === methodId) ?? null;
  // A gift is in its method's currency (currencies.md 4.1): FCFA when the method names none.
  const giftCurrency: CurrencyCode = chosen?.currency ?? 'XOF';
  const currencyOf = (m: Method): CurrencyCode => m.currency ?? 'XOF';
  /**
   * What the case still needs, in the chosen method's currency, as a hint (CU 6.2, 6.4): exact in
   * FCFA; converted, "about", in another currency, and "less than $1" when it rounds to nothing.
   */
  const needs = (() => {
    if (!goal.data || goal.data.received >= goal.data.goal) return null;
    const left = goal.data.goal - goal.data.received;
    if (giftCurrency === 'XOF') return fill(c.give.caseNeedsExact, { amount: formatExact(left, 'XOF', locale) });
    const units = fromXof(left, rateIn(rates, giftCurrency));
    if (units === null) return null;
    return units === 0
      ? fill(c.give.caseNeedsExact, { amount: fill(moneyCopy(locale).lessThan, { amount: formatWhole(1, giftCurrency, locale) }) })
      : fill(c.give.caseNeeds, { amount: formatWhole(units, giftCurrency, locale) });
  })();
  /** The typed amount in the gift currency's minor unit (currencies.md 4.2). */
  const minorOf = (text: string) => giftCurrency === 'XOF' ? Number(text) : Math.round(Number(text.replace(',', '.')) * 100);

  if (methods.error) return <div className="donation-wrap"><section className="identity-panel">
    <p className="identity-eyebrow">{c.give.title}</p><h1>{c.give.title}</h1>
    <p className="identity-error" role="alert">{c.errors.loadMethods}</p>
    <button className="identity-primary" type="button" onClick={methods.retry}>{t.nav.give}</button>
  </section></div>;

  async function send(body: Report) {
    sending.current = true; setBusy(true); setError(null); setProblems(noProblems);
    try { const made = await donations.report(body, idempotencyKey.current, await lease(), locale); sentEmail.current = body.updatesEmail !== undefined; setReceipt(made); setPending(null); }
    catch (e) {
      const problem = e instanceof ApiError ? e : new ApiError('network_error', '', 0); setError(problem); setProblems(refusal(problem));
      // The refused report is not sent again. A new token is read for the next time the person submits.
      if (problem.code === 'csrf_invalid') { token.current = null; void lease().catch(() => undefined); }
    }
    finally { sending.current = false; setBusy(false); }
  }
  const changedPrompt = pending && <div className="identity-error donation-changed" role="alert">
    <p><strong>{chosen ? c.give.changed : c.give.changedGone}</strong></p><p>{c.give.changedAsk}</p>
    <p className="donation-changed-actions">
      <button type="button" className="identity-primary" disabled={busy} onClick={() => { if (!sending.current) void send(pending); }}>{c.give.changedYes}</button>
      <button type="button" className="donation-copy" disabled={busy} onClick={() => setPending(null)}>{c.give.changedNo}</button>
    </p>
    {error && <p>{errorText(c, error.code)}</p>}
  </div>;

  if (list.length === 0 && pending) return <div className="donation-wrap"><section className="identity-panel">
    <p className="identity-eyebrow">{c.give.title}</p><h1>{c.give.title}</h1>{changedPrompt}
  </section></div>;

  if (list.length === 0) return <div className="donation-wrap"><section className="identity-panel">
    <p className="identity-eyebrow">{c.give.title}</p><h1>{c.give.title}</h1><p>{c.give.notOpen}</p>
    <p className="donation-other"><strong>{c.give.other}</strong> {c.give.otherNote} <Link to="/contact?topic=giving">{c.give.otherLink}</Link></p>
    <Link to="/cases">{t.nav.explore}</Link>
  </section></div>;

  const labels: Record<string, string> = { method: c.fieldNames.paymentDetailsId, amount: c.fieldNames.amount, paidOn: c.fieldNames.paidOn, payerName: c.fieldNames.payerName,
    paymentReference: c.fieldNames.paymentReference, contact: c.fieldNames.contact, updatesEmail: c.fieldNames.updatesEmail, display: c.fieldNames.display, publicName: c.fieldNames['display.publicName'] };
  const n = (text: string, count: number) => text.replace('{n}', String(count));
  /** Every problem the page can see before sending, all at once. The server checks again. */
  function check(data: FormData): FieldErrors {
    const found: FieldErrors = {}; const k = c.check;
    const textOf = (name: string) => String(data.get(name) ?? '').trim();
    if (!chosen) found.method = k.method;
    const amountText = textOf('amount').replace(/[\s\u00a0\u202f]/g, '');
    if (!amountText) found.amount = k.amountRequired;
    else if (!/^\d+([.,]\d*)?$/.test(amountText)) found.amount = k.amountNumberIn[giftCurrency];
    else if (giftCurrency === 'XOF' && /[.,]/.test(amountText)) found.amount = k.amountWhole;
    else if (/[.,]\d{3,}$/.test(amountText)) found.amount = k.amountCents;
    else { const minor = minorOf(amountText); if (minor < 1) found.amount = k.amountPositive; else if (minor > 10_000_000_000) found.amount = k.amountMax; }
    const paidOn = textOf('paidOn');
    if (!paidOn) found.paidOn = k.dateRequired; else if (paidOn > dayIn(zone, 1)) found.paidOn = k.dateLate; else if (paidOn < dayIn(zone, -90)) found.paidOn = k.dateEarly;
    const textRule = (id: string, min: number, max: number, required: string | null) => {
      const value = textOf(id);
      if (!value) { if (required) found[id] = required; return; }
      if (looksLikeCardNumber(value)) found[id] = k.card;
      else if (length(value) < min) found[id] = n(k.min, min);
      else if (length(value) > max) found[id] = n(k.max, max);
    };
    textRule('payerName', 2, 80, k.payerRequired);
    textRule('paymentReference', 1, 64, null);
    textRule('contact', 3, 120, null);
    if (offerEmail && wantsEmail) {
      const address = addressAsTyped(data.get('updatesEmail'));
      if (!address) found.updatesEmail = k.emailRequired;
      else if (!isEmailAddress(address)) found.updatesEmail = k.emailFormat;
    }
    if (mode === 'named') textRule('publicName', 2, 60, k.publicRequired);
    return found;
  }
  /** A refusal from the server, shown the same way: on its fields when it names them. */
  function refusal(problem: ApiError): Problems {
    const fields: FieldErrors = {};
    if (problem instanceof DonationError) for (const f of problem.fields) {
      const id = f.name === 'display.publicName' ? 'publicName' : f.name === 'paymentDetailsId' ? 'method' : f.name;
      const said = c.fieldProblems[f.code] ?? c.fieldProblems.invalid_value;
      if (id in labels) fields[id] = f.code === 'card_number' ? c.check.card : said.charAt(0).toUpperCase() + said.slice(1);
    }
    const named = Object.keys(fields).length > 0;
    return { fields, general: named ? null : errorText(c, problem.code), shown: Date.now() };
  }

  async function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); if (busy || sending.current) return;
    const form = event.currentTarget; const data = new FormData(form);
    const checked = check(data);
    if (Object.keys(checked).length) { setError(null); setProblems({ fields: checked, general: null, shown: Date.now() }); return; }
    setProblems(noProblems);
    if (!chosen) return;
    const amount = minorOf(String(data.get('amount')).replace(/[\s\u00a0\u202f]/g, ''));
    const body = {
      caseCode: target, amount, paymentDetailsId: chosen.detailsId,
      paidOn: String(data.get('paidOn')), payerName: String(data.get('payerName')).trim(),
      ...(String(data.get('paymentReference')).trim() ? { paymentReference: String(data.get('paymentReference')).trim() } : {}),
      ...(String(data.get('contact')).trim() ? { contact: String(data.get('contact')).trim() } : {}),
      // Read again at sending: a report made while signed in never carries it (email.md 6.1).
      ...(offerEmail && wantsEmail && !readSignedIn() ? { updatesEmail: addressAsTyped(data.get('updatesEmail')) } : {}),
      display: mode === 'named' ? { mode, publicName: String(data.get('publicName')).trim() } : { mode },
    };
    // Read the details again first. Nothing is sent when they changed: the person is asked.
    sending.current = true; setBusy(true); setError(null); setPending(null);
    let now: Method[];
    try { now = (await donations.listMethods(locale)).methods; }
    catch (e) { setError(e instanceof ApiError ? e : new ApiError('network_error', '', 0)); sending.current = false; setBusy(false); return; }
    if (now.find(m => m.id === chosen.id)?.detailsId !== chosen.detailsId) {
      setFresh({ methods: now, at: new Date() }); setPending(body); sending.current = false; setBusy(false); return;
    }
    await send(body);
  }

  return <div className="donation-wrap"><section className="identity-panel">
    <p className="identity-eyebrow">{c.give.title}</p>
    <h1>{c.give.title} {target === FUND ? c.give.toFund : target}</h1>
    <p>{c.give.intro}</p>
    <p className="donation-switch">{target === FUND
      ? <Link to="/cases">{c.give.switchToCase}</Link>
      : <Link to="/give">{c.give.switchToFund}</Link>}
      <span aria-hidden="true"> · </span><Link to="/track">{c.give.alreadyGave}</Link></p>
    {funded.data && <p className="donation-note" role="note">{c.give.overGoal}</p>}
    {changedPrompt}
    {!pending && <ErrorSummary problems={problems} title={c.check.title} labels={labels} />}
    <form onSubmit={onSubmit} noValidate><fieldset disabled={busy}>
      <RequiredNote />
      <fieldset className="donation-methods"><legend>{c.give.chooseMethod}<RequiredMark /></legend>
        {list.map((m, i) => <label key={m.id} className="donation-method">
          <input id={i === 0 ? 'method' : undefined} type="radio" name="method" required value={m.id} checked={methodId === m.id} onChange={() => setMethodId(m.id)} />
          <span>{m.labels[locale]} <small className="donation-currency">{c.give.currencyOf[currencyOf(m)]}</small></span>
        </label>)}
      </fieldset>
      {/* "Another way" is not a payment method: it sends no report and leads to the contact page (lifecycle 2.3). */}
      <p className="donation-other"><strong>{c.give.other}</strong> {c.give.otherNote} <Link to="/contact?topic=giving">{c.give.otherLink}</Link></p>
      {chosen && <Recipient method={chosen} readAt={fresh?.at ?? firstRead} />}

      <div className="identity-field"><label htmlFor="amount">{c.give.amount}<RequiredMark /></label>
        <input id="amount" name="amount" inputMode={giftCurrency === 'XOF' ? 'numeric' : 'decimal'} required autoComplete="off" {...invalidProps('amount', problems.fields, 'amount-hint')} />
        <FieldError id="amount" fields={problems.fields} />
        <small id="amount-hint">{c.give.amountHintIn[giftCurrency]}{needs ? ' ' + needs : ''}</small>
        {needs && giftCurrency !== 'XOF' && <RateNote code={giftCurrency} />}</div>

      <div className="identity-field"><label htmlFor="paidOn">{c.give.paidOn}<RequiredMark /></label>
        <input id="paidOn" name="paidOn" type="date" required defaultValue={dayIn(undefined)} min={dayIn(zone, -90)} max={dayIn(zone, 1)} {...invalidProps('paidOn', problems.fields)} />
        <FieldError id="paidOn" fields={problems.fields} /></div>

      <div className="identity-field"><label htmlFor="payerName">{c.give.payerName}<RequiredMark /></label>
        <input id="payerName" name="payerName" required autoComplete="name" {...invalidProps('payerName', problems.fields, 'payerName-hint')} />
        <FieldError id="payerName" fields={problems.fields} />
        <small id="payerName-hint">{c.give.payerNameHint}</small></div>

      <div className="identity-field"><label htmlFor="paymentReference">{c.give.reference}</label>
        <input id="paymentReference" name="paymentReference" autoComplete="off" {...invalidProps('paymentReference', problems.fields, 'paymentReference-hint')} />
        <FieldError id="paymentReference" fields={problems.fields} />
        <small id="paymentReference-hint">{c.give.referenceHint}</small></div>

      <div className="identity-field"><label htmlFor="contact">{c.give.contact}</label>
        <input id="contact" name="contact" autoComplete="off" {...invalidProps('contact', problems.fields, 'contact-hint')} />
        <FieldError id="contact" fields={problems.fields} />
        <small id="contact-hint">{c.give.contactHint}</small></div>

      {offerEmail && <div className="donation-updates">
        <label className="identity-check"><input type="checkbox" checked={wantsEmail} onChange={e => setWantsEmail(e.currentTarget.checked)} aria-describedby="updates-hint" /><span>{c.give.updates}</span></label>
        <small className="identity-check-hint" id="updates-hint">{c.give.updatesHint}</small>
        {wantsEmail && <div className="identity-field"><label htmlFor="updatesEmail">{c.give.updatesEmail}<RequiredMark /></label>
          <input id="updatesEmail" name="updatesEmail" type="text" inputMode="email" autoComplete="email" required spellCheck={false} autoCapitalize="none" dir="ltr" {...invalidProps('updatesEmail', problems.fields)} />
          <FieldError id="updatesEmail" fields={problems.fields} /></div>}
      </div>}

      <fieldset className="donation-display"><legend>{c.give.display}<RequiredMark /></legend>
        {(['named', 'anonymous', 'hidden'] as const).map((m, i) => <label key={m} className="donation-method">
          <input id={i === 0 ? 'display' : undefined} type="radio" name="display" required value={m} checked={mode === m} onChange={() => setMode(m)} />
          <span>{c.give[m]}</span>
        </label>)}
        {mode === 'named' && <div className="identity-field"><label htmlFor="publicName">{c.give.namedField}<RequiredMark /></label>
          <input id="publicName" name="publicName" required maxLength={60} {...invalidProps('publicName', problems.fields, 'publicName-hint')} />
          <FieldError id="publicName" fields={problems.fields} />
          <small id="publicName-hint">{c.give.namedConsent}</small></div>}
      </fieldset>

      <button className="identity-primary" type="submit">{busy ? c.give.submitting : c.give.submit}</button>
    </fieldset></form>
  </section></div>;
}

function ReceiptView({ receipt, target, emailed }: { receipt: Receipt; target: string; emailed: boolean }) {
  const { locale } = useI18n(); const c = donationCopy(locale);
  const [file, setFile] = useState<File | null>(null);
  const [state, setState] = useState<'idle' | 'busy' | 'done' | 'failed'>('idle');
  useEffect(() => { document.title = c.receipt.title; }, [c]);

  async function attach() {
    if (!file || !receipt.evidenceUpload) return;
    setState('busy');
    try { await donations.attachEvidence(receipt.evidenceUpload.token, file, locale); setState('done'); }
    catch { setState('failed'); }
  }

  return <div className="donation-wrap"><section className="identity-panel">
    <p className="identity-eyebrow">{target === FUND ? c.give.toFund : c.give.toCase}</p>
    <h1>{c.receipt.title}</h1>
    <p>{emailed ? c.receipt.bodyEmail : c.receipt.body}</p>
    <dl className="donation-codes">
      <div><dt>{c.receipt.reference}</dt><dd><code>{receipt.reference}</code></dd></div>
      <div><dt>{c.receipt.trackingCode}</dt><dd><code className="donation-tracking">{receipt.trackingCode}</code>
        <CopyButton value={receipt.trackingCode} label={c.receipt.copyCode} done={c.receipt.copied} /></dd></div>
    </dl>
    <p className="donation-keep" role="note">{c.receipt.keepCode}</p>

    {receipt.evidenceUpload && state !== 'done' && <div className="donation-evidence">
      <p>{c.receipt.evidenceOffer}</p>
      <input type="file" accept="image/jpeg,image/png" aria-label={c.receipt.chooseFile} onChange={e => setFile(e.target.files?.[0] ?? null)} />
      <button type="button" className="identity-primary" disabled={!file || state === 'busy'} onClick={attach}>
        {state === 'busy' ? c.receipt.attaching : c.receipt.attach}</button>
      {state === 'failed' && <p className="identity-error" role="alert">{c.receipt.evidenceFailed}</p>}
    </div>}
    {state === 'done' && <p className="donation-ok" role="status">{c.receipt.attached}</p>}

    <p><Link to="/track">{c.receipt.trackLink}</Link></p>
    <p><Link to="/">{c.receipt.done}</Link></p>
  </section></div>;
}

export function StatusPage() {
  const { locale } = useI18n(); const c = donationCopy(locale);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<ApiError | null>(null);
  const [status, setStatus] = useState<Status | null>(null);
  useEffect(() => { document.title = c.status.title; }, [c]);

  async function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); if (busy) return;
    const code = String(new FormData(event.currentTarget).get('code')).trim();
    setBusy(true); setError(null); setStatus(null);
    try { setStatus(await donations.status(code, locale)); }
    catch (e) { setError(e instanceof ApiError ? e : new ApiError('network_error', '', 0)); }
    finally { setBusy(false); }
  }

  return <div className="donation-wrap"><section className="identity-panel">
    <p className="identity-eyebrow">{c.status.title}</p><h1>{c.status.title}</h1><p>{c.status.intro}</p>
    <form onSubmit={onSubmit}><fieldset disabled={busy}>
      <div className="identity-field"><label htmlFor="code">{c.status.code}</label>
        <input id="code" name="code" required autoComplete="off" autoCapitalize="characters" spellCheck={false}
          aria-invalid={error ? true : undefined} aria-describedby={error ? 'code-error' : undefined} /></div>
      {error && <p className="identity-field-error" id="code-error" role="alert">{errorText(c, error.code)}</p>}
      <button className="identity-primary" type="submit">{busy ? c.status.checking : c.status.check}</button>
    </fieldset></form>
    {status && <StatusResult status={status} />}
  </section></div>;
}

function StatusResult({ status }: { status: Status }) {
  const { locale } = useI18n(); const c = donationCopy(locale);
  const fmt = (s: string, v: Record<string, string>) => s.replace(/\{(\w+)\}/g, (_, k) => v[k] ?? '');
  // The gift's own amounts, exactly, in its currency; once confirmed, what it counted for (CU 4.5).
  const money = useMoney();
  const paid = (minor: number) => money.paid(minor, status.currency);
  const counted = money.counted(status.currency, status.counted, status.rate);
  return <div className="donation-status" role="status">
    <p className="donation-reference">{fmt(c.status.reportedAmount, { amount: paid(status.reportedAmount) })} · {status.reference}</p>
    {status.state === 'reported' && <p>{c.status.reported}</p>}
    {status.state === 'confirmed' && <>
      <p>{fmt(c.status.confirmedOn, { date: status.decidedAt ? formatDate(status.decidedAt, locale, true) : '', amount: paid(status.confirmedAmount ?? 0) })}{counted ? ` (${counted})` : ''}</p>
      {status.confirmedCaseCode && <p>{status.confirmedCaseCode !== status.caseCode
        ? fmt(c.status.bothCases, { reported: status.caseCode, case: status.confirmedCaseCode })
        : fmt(c.status.confirmedCase, { case: status.confirmedCaseCode })}</p>}
      {status.netAmount !== null && status.netAmount !== status.confirmedAmount && <p>{fmt(c.status.net, { amount: paid(status.netAmount) })}</p>}
    </>}
    {status.state === 'rejected' && <>
      <p>{c.status.rejected}</p>
      <p>{status.rejectionReason ? c.status[`reason_${status.rejectionReason}` as const] : c.status.reason_other}</p>
    </>}
    {status.evidenceAttached && <p className="donation-note">{c.status.evidenceAttached}</p>}
    <p className="donation-note">{c.status.contact} <Link to="/contact">{siteCopy(locale).nav.contact}</Link></p>
  </div>;
}

// Any error code resolves to a message, falling back to the generic one, as the contract says a
// client should treat an unknown code as a generic failure for its status.
function errorText(c: ReturnType<typeof donationCopy>, code: string): string {
  return c.errors[code] ?? c.errors.generic;
}
