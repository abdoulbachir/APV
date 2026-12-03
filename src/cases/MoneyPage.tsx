// A case's money, for staff (contract/money-out.md): totals and surplus, the help handed over with
// its private proof and corrections, transfers and their undoing. Every form that records money goes
// through the confirmation of MO 7.1: a summary in words (and a warning about a possible duplicate),
// then a second, explicit press; the Idempotency-Key is made with the summary and kept for that one
// action (MO 7.2), so a double press or a resend records once. Nothing is resent by the page.
import { useCallback, useEffect, useId, useRef, useState, type FormEvent, type ReactNode } from 'react';
import { Link, useParams } from 'react-router-dom';
import { caseAdmin, type CaseAdminError, type StaffCase } from '../api/case-admin-client';
import { newIdempotencyKey } from '../api/donation-client';
import type { Account } from '../api/generated/identity-api';
import { money, type CaseMoney, type CorrectionReason, type DisbursementMethod, type StaffDisbursement, type StaffTransfer } from '../api/money-client';
import type { Locale } from '../api/public-types';
import { useI18n } from '../i18n/I18nContext';
import { formatDate, formatMoney } from '../utils/format';
import { moneyCopy, type MoneyCopy } from './money-copy';
import { asError, Field, fill, Staff, textOf, useAction } from './shared';
import '../donations/donations.css';
import '../team/team.css';
import './cases.css';

const METHODS: DisbursementMethod[] = ['cash', 'mobile_money', 'bank_transfer', 'in_kind', 'other'];
const WRONG: CorrectionReason[] = ['recorded_in_error', 'wrong_amount', 'wrong_case', 'other'];
const WEEK = 7 * 24 * 3600 * 1000;
/** The organisation's zone: the server's "today" and the day an entry was recorded on. */
const ORG_ZONE = 'America/Chicago';

/**
 * Dollars as typed to cents, or null when it is not an amount. Digits, then at most one decimal
 * separator, a dot or a comma (the French decimal key), and one or two digits; spaces and "$" are
 * ignored. A thousands separator is refused rather than guessed: "1,200" could be 1.20 or 1200.
 */
export const cents = (text: string | null) => {
  const m = /^(\d{1,8})(?:[.,](\d{1,2}))?$/.exec((text ?? '').replace(/[\s$]/g, ''));
  if (!m) return null;
  const value = Number(m[1]) * 100 + Number((m[2] ?? '').padEnd(2, '0'));
  return value > 0 ? value : null;
};
/** Cents as a form would hold them, with the language's decimal separator: "120", "3,50". */
const typed = (value: number, locale: Locale) => { const s = (value / 100).toFixed(2).replace(/\.00$/, ''); return locale === 'fr' ? s.replace('.', ',') : s; };
/** A calendar day (yyyy-mm-dd), and the day an instant falls on in the organisation's zone. */
const day = (date: string, locale: Locale) => formatDate(date, locale, true);
const dayOf = (instant: string, locale: Locale) =>
  new Intl.DateTimeFormat(locale === 'fr' ? 'fr-FR' : 'en-US', { month: 'long', day: 'numeric', year: 'numeric', timeZone: ORG_ZONE }).format(new Date(instant));
/** An id prefix unique to this form, usable in ids and selectors. */
const useFormId = () => 'money' + useId().replace(/[^a-zA-Z0-9]/g, '');
/** After "Yes, record it": no answer, or a server or proxy failure, says nothing about whether it was recorded. */
const unknownOutcome = (e: CaseAdminError) => e.status === 0 || e.status >= 500;

function MoneyProblem({ c, error, write = false }: { c: MoneyCopy; error: CaseAdminError | null; write?: boolean }) {
  if (!error) return null;
  const fields = error.fields.map(f => f.name).join(', ') || '?';
  const text = write && unknownOutcome(error) ? c.errors.unknownOutcome! : c.errors[error.code] ?? c.errors.generic!;
  return <p className="identity-error" role="alert">{fill(text, { fields })}</p>;
}

type Pending = { summary: string; warning: string | null; extra: string[] };
/**
 * The two-step confirmation (MO 7.1). A form validates itself, keeps the request built from the
 * summary's own values, and shows the summary and a possible-duplicate warning; nothing is sent
 * until "Yes, record it". The key is made when the summary is shown. Once an answer arrives it is
 * dropped (MO 10), except when the answer was lost: then it is kept with the values it was sent
 * with, and reviewing the same values again reuses it, so the server answers the first attempt
 * instead of recording a second time. A kept key is forgotten only when an answer arrives for that
 * key itself: a refusal of other values says nothing about it.
 */
function useConfirm() {
  const [pending, setPending] = useState<Pending | null>(null);
  const [back, setBack] = useState(0); const [lost, setLost] = useState(0);
  const key = useRef<string | null>(null); const body = useRef('');
  /** The keys whose answer was lost, by the values they were sent with. */
  const unsure = useRef(new Map<string, string>());
  const round = useRef(0); const sending = useRef(false);
  const form = useRef<HTMLFormElement>(null);
  // Back on the form after an answer: the keyboard continues from its button.
  useEffect(() => { if (back) form.current?.querySelector<HTMLButtonElement>('button[type=submit]')?.focus(); }, [back]);
  return {
    pending, key, form, sending, lost,
    /** A review starts; a change to the form while it runs makes it stale. */
    begin: () => ++round.current,
    show(r: number, p: Pending, request: unknown) {
      if (r !== round.current) return;
      body.current = JSON.stringify(request);
      key.current = unsure.current.get(body.current) ?? newIdempotencyKey(); setPending(p);
    },
    cancel() { round.current++; key.current = null; setPending(null); },
    settle(outcome: 'done' | 'refused' | 'unknown', sent: string) {
      if (outcome === 'unknown') { unsure.current.set(body.current, sent); setLost(n => n + 1); return; }
      if (unsure.current.get(body.current) === sent) unsure.current.delete(body.current);
      round.current++; key.current = null; setPending(null); setBack(n => n + 1);
    },
  };
}
type Confirm = ReturnType<typeof useConfirm>;

/** "Yes, record it": one request with the summary's key; the page's money is read again whatever the answer. */
async function attempt<T>(confirm: Confirm, run: ReturnType<typeof useAction>['run'], send: (key: string, token: string) => Promise<T>, reload: () => void) {
  const key = confirm.key.current; if (!key || confirm.sending.current) return false;
  confirm.sending.current = true; const seen: { failure: CaseAdminError | null } = { failure: null };
  try {
    const done = await run(async token => { try { return await send(key, token); } catch (caught) { seen.failure = asError(caught); throw caught; } });
    confirm.settle(done ? 'done' : seen.failure && unknownOutcome(seen.failure) ? 'unknown' : 'refused', key);
    reload();
    return !!done;
  } finally { confirm.sending.current = false; }
}

function ConfirmBox({ c, confirm, busy, onYes }: { c: MoneyCopy; confirm: Confirm; busy: boolean; onYes: () => void }) {
  const p = confirm.pending; const id = useFormId(); const summary = useRef<HTMLParagraphElement>(null); const yes = useRef<HTMLButtonElement>(null);
  // The summary takes the focus, so a screen reader reads it as it appears.
  useEffect(() => { if (p) summary.current?.focus(); }, [p]);
  // After a lost answer the keyboard is back on "Yes, record it", which is safe to press again.
  const lostSeen = useRef(confirm.lost);
  useEffect(() => { if (confirm.lost !== lostSeen.current) { lostSeen.current = confirm.lost; yes.current?.focus(); } }, [confirm.lost]);
  if (!p) return null;
  return <div className="money-confirm" role="group" aria-labelledby={id + '-summary'}>
    {p.warning && <p className="donation-note" role="alert">{fill(c.confirm.duplicate, { what: p.warning })}</p>}
    <p id={id + '-summary'} className="money-summary" ref={summary} tabIndex={-1}><strong>{p.summary}</strong></p>
    {p.extra.map(line => <p key={line} className="donation-note">{line}</p>)}
    <div className="team-buttons">
      <button ref={yes} type="button" className="identity-primary" disabled={busy} onClick={onYes}>{busy ? c.confirm.sending : c.confirm.yes}</button>
      <button type="button" className="donation-secondary" disabled={busy} onClick={confirm.cancel}>{c.confirm.change}</button>
    </div>
  </div>;
}

/** The codes among these that name a withdrawn case: a transfer's reason becomes the neutral notice (MO 3.4). */
async function withdrawnAmong(codes: string[], locale: Locale) {
  const found: string[] = [];
  for (const code of [...new Set(codes)].filter(code => code !== 'FUND')) {
    try { if ((await caseAdmin.get(code, locale)).withdrawnAt) found.push(code); } catch { /* an unknown code is refused by the server itself */ }
  }
  return found;
}

export function MoneyPage() {
  const { locale } = useI18n();
  return <Staff permission="disbursements.record" denied={moneyCopy(locale).noPermission}>{account => <Money account={account} />}</Staff>;
}

function Money({ account }: { account: Account }) {
  const { code = '' } = useParams(); const { locale } = useI18n(); const c = moneyCopy(locale);
  const upper = code.toUpperCase(); const isFund = upper === 'FUND';
  const [view, setView] = useState<CaseMoney | null>(null); const [item, setItem] = useState<StaffCase | null>(null);
  const [error, setError] = useState<CaseAdminError | null>(null);
  const load = useCallback(() => {
    setError(null);
    money.get(upper, locale).then(setView, caught => setError(asError(caught)));
    if (!isFund) caseAdmin.get(upper, locale).then(setItem, () => undefined);
  }, [upper, isFund, locale]);
  useEffect(() => { load(); }, [load]);
  useEffect(() => { document.title = fill(c.titleOf, { code: upper }); }, [c, upper]);
  const name = (code: string) => code === 'FUND' ? c.fund : code === upper && item ? `${code} (${item.publicName || item.title[locale] || item.title.en || item.title.fr || code})` : code;
  const can = (p: string) => account.permissions.includes(p as Account['permissions'][number]);
  return <section className="donation-admin-panel">
    <p className="identity-eyebrow">{isFund ? <Link to="/admin/fund">{c.backFund}</Link> : <Link to={`/admin/cases/${encodeURIComponent(upper)}`}>{c.back}</Link>}</p>
    <h1>{fill(c.titleOf, { code: isFund ? c.fund : upper })}</h1>
    <MoneyProblem c={c} error={error} />
    {error && <button type="button" className="donation-secondary" onClick={load}>{c.retry}</button>}
    {!view && !error && <p>{c.loading}</p>}
    {view && <>
      <Totals c={c} view={view} />
      {item?.withdrawnAt && <p className="donation-note">{c.withdrawn}</p>}
      {!isFund && can('disbursements.record') && <DisburseForm c={c} view={view} caseName={name(upper)} onDone={load} />}
      {isFund && <p className="donation-note">{c.disburse.fundNever}</p>}
      {can('funds.transfer') && <TransferForm c={c} view={view} name={name} onDone={load} />}
      <Disbursements c={c} view={view} account={account} caseName={name(upper)} onDone={load} />
      <Transfers c={c} view={view} name={name} canUndo={can('funds.transfer')} onDone={load} />
    </>}
  </section>;
}

function Totals({ c, view }: { c: MoneyCopy; view: CaseMoney }) {
  const { locale } = useI18n(); const m = (v: number) => formatMoney(v, locale);
  return <section className="donation-action" aria-labelledby="money-totals"><h2 id="money-totals" className="case-subheading">{c.title}</h2>
    <dl className="money-totals">
      <div><dt>{c.totals.goal}</dt><dd>{view.goal === null ? c.totals.none : m(view.goal)}</dd></div>
      <div><dt>{c.totals.received}</dt><dd>{m(view.received)}</dd></div>
      <div><dt>{c.totals.delivered}</dt><dd>{m(view.delivered)}</dd></div>
      <div><dt>{c.totals.available}</dt><dd>{m(view.available)}</dd></div>
      <div><dt>{c.totals.surplus}</dt><dd>{view.surplus > 0 ? m(view.surplus) : c.totals.none}</dd></div>
    </dl>
    {view.hasShortfall && <p className="donation-note" role="status">{c.totals.shortfall}</p>}
  </section>;
}

// ---------------------------------------------------------------- recording help handed over

function DisburseForm({ c, view, caseName, onDone }: { c: MoneyCopy; view: CaseMoney; caseName: string; onDone: () => void }) {
  const { locale } = useI18n(); const { busy, error, run } = useAction(); const confirm = useConfirm(); const id = useFormId();
  const [local, setLocal] = useState<[string, string][]>([]); const [note, setNote] = useState('');
  // The request is built from the summary's own values, so nothing typed after the summary is sent.
  const sent = useRef<Parameters<typeof money.disburse>[1] | null>(null);
  function review(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); setNote(''); const r = confirm.begin();
    const data = new FormData(event.currentTarget); const amount = cents(textOf(data, 'amount')); const date = textOf(data, 'deliveredOn'); const method = String(data.get('method') ?? '') as DisbursementMethod;
    const problems: [string, string][] = [];
    if (amount === null) problems.push(['amount', c.errors.amount!]); if (!date) problems.push(['deliveredOn', c.errors.required!]);
    setLocal(problems); if (problems.length) return;
    sent.current = { amount: amount!, deliveredOn: date!, method, note: textOf(data, 'note') };
    const recent = view.disbursements.find(d => d.amount === amount && d.standing > 0 && Date.now() - Date.parse(d.recordedAt) < WEEK);
    confirm.show(r, { summary: fill(c.disburse.summary, { amount: formatMoney(amount!, locale), case: caseName, date: day(date!, locale), method: c.methods[method]! }),
      warning: recent ? fill(c.disburse.duplicate, { amount: formatMoney(amount!, locale), date: dayOf(recent.recordedAt, locale) }) : null, extra: [] }, sent.current);
  }
  async function record() {
    const body = sent.current; if (!body) return;
    if (await attempt(confirm, run, (key, token) => money.disburse(view.code, body, key, token, locale), onDone)) { confirm.form.current?.reset(); setNote(c.confirm.done); }
  }
  const problems = new Map(local);
  return <form ref={confirm.form} className="donation-action" onSubmit={review} onChange={() => { if (confirm.pending) confirm.cancel(); }}><fieldset disabled={busy}>
    <legend>{c.disburse.title}</legend>
    <Field prefix={id} name="amount" label={c.disburse.amount} hint={c.disburse.amountHint} initial="" problems={problems} options={{ inputMode: 'decimal', required: true }} />
    <Field prefix={id} name="deliveredOn" label={c.disburse.date} initial="" problems={problems} options={{ type: 'date', required: true }} />
    <div className="identity-field"><label htmlFor={id + '-method'}>{c.disburse.method}</label>
      <select id={id + '-method'} name="method" defaultValue="cash">{METHODS.map(m => <option key={m} value={m}>{c.methodLabels[m]}</option>)}</select></div>
    <Field prefix={id} name="note" label={c.disburse.note} hint={c.disburse.noteHint} initial="" problems={problems} options={{ max: 500, rows: 3 }} />
    {!confirm.pending && <button type="submit" className="identity-primary">{c.disburse.review}</button>}
    <ConfirmBox c={c} confirm={confirm} busy={busy} onYes={() => void record()} />
    <MoneyProblem c={c} error={error} write />
    <p role="status" className="donation-ok">{note}</p>
  </fieldset></form>;
}

// ---------------------------------------------------------------- transfers

const between = (x: StaffTransfer, a: string, b: string) => (x.fromCode === a && x.toCode === b) || (x.fromCode === b && x.toCode === a);

function TransferForm({ c, view, name, onDone }: { c: MoneyCopy; view: CaseMoney; name: (code: string) => string; onDone: () => void }) {
  const { locale } = useI18n(); const { busy, error, run } = useAction(); const confirm = useConfirm(); const id = useFormId();
  const [local, setLocal] = useState<[string, string][]>([]); const [note, setNote] = useState(''); const [prefill, setPrefill] = useState(0);
  const sent = useRef<Parameters<typeof money.transfer>[0] | null>(null);
  async function review(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); setNote(''); const r = confirm.begin();
    const data = new FormData(event.currentTarget); const t = (n: string) => textOf(data, n);
    const amount = cents(t('amount')); const from = (t('fromCode') ?? '').toUpperCase(); const to = (t('toCode') ?? '').toUpperCase(); const date = t('transferredOn');
    const reason = { en: t('reason.en'), fr: t('reason.fr') };
    const problems: [string, string][] = [];
    if (!from) problems.push(['fromCode', c.errors.required!]); if (!to) problems.push(['toCode', c.errors.required!]);
    if (amount === null) problems.push(['amount', c.errors.amount!]); if (!date) problems.push(['transferredOn', c.errors.required!]);
    if (!reason.en && !reason.fr) problems.push(['reason.en', c.errors.reasonNeeded!]);
    setLocal(problems); if (problems.length) return;
    const body = { fromCode: from, toCode: to, amount: amount!, transferredOn: date!, reason }; sent.current = body;
    // A transfer between two other cases is checked against the source's own list (MO 7.1 item 2).
    let list = view.transfers;
    if (from !== view.code && to !== view.code) { try { list = (await money.get(from, locale)).transfers; } catch { /* the page's list */ } }
    const recent = list.find(x => between(x, from, to) && x.amount === amount && x.standing > 0 && Date.now() - Date.parse(x.recordedAt) < WEEK);
    const withdrawn = await withdrawnAmong([from, to], locale);
    confirm.show(r, { summary: fill(c.transfer.summary, { amount: formatMoney(amount!, locale), from: name(from), to: name(to), date: day(date!, locale) }),
      warning: recent ? fill(c.transfer.duplicate, { amount: formatMoney(amount!, locale), date: dayOf(recent.recordedAt, locale) }) : null,
      extra: withdrawn.length ? [fill(c.transfer.withdrawnReason, { codes: withdrawn.join(', ') })] : [c.confirm.publicReason] }, body);
  }
  async function record() {
    const body = sent.current; if (!body) return;
    if (await attempt(confirm, run, (key, token) => money.transfer(body, key, token, locale), onDone)) { confirm.form.current?.reset(); setNote(c.confirm.done); }
  }
  const problems = new Map(local);
  return <form ref={confirm.form} key={prefill} className="donation-action" onSubmit={event => void review(event)} onChange={() => { if (confirm.pending) confirm.cancel(); else confirm.begin(); }}><fieldset disabled={busy}>
    <legend>{c.transfer.title}</legend>
    {view.surplus > 0 && !confirm.pending && <p><button type="button" className="donation-secondary" onClick={() => setPrefill(view.surplus)}>{c.transfer.surplus} ({formatMoney(view.surplus, locale)})</button></p>}
    <Field prefix={id} name="fromCode" label={c.transfer.from} hint={c.transfer.codeHint} initial={view.code} problems={problems} options={{ max: 12, required: true }} />
    <Field prefix={id} name="toCode" label={c.transfer.to} initial={prefill ? 'FUND' : ''} problems={problems} options={{ max: 12, required: true }} />
    <Field prefix={id} name="amount" label={c.transfer.amount} hint={c.amountFormat} initial={prefill ? typed(prefill, locale) : ''} problems={problems} options={{ inputMode: 'decimal', required: true }} />
    <Field prefix={id} name="transferredOn" label={c.transfer.date} initial="" problems={problems} options={{ type: 'date', required: true }} />
    <Field prefix={id} name="reason.en" label={c.transfer.reasonEn} hint={c.transfer.reasonHint} initial="" problems={problems} options={{ max: 300, rows: 2, lang: 'en' }} />
    <Field prefix={id} name="reason.fr" label={c.transfer.reasonFr} initial="" problems={problems} options={{ max: 300, rows: 2, lang: 'fr' }} />
    {!confirm.pending && <button type="submit" className="identity-primary">{c.transfer.review}</button>}
    <ConfirmBox c={c} confirm={confirm} busy={busy} onYes={() => void record()} />
    <MoneyProblem c={c} error={error} write />
    <p role="status" className="donation-ok">{note}</p>
  </fieldset></form>;
}

// ---------------------------------------------------------------- lists

function Disbursements({ c, view, account, caseName, onDone }: { c: MoneyCopy; view: CaseMoney; account: Account; caseName: string; onDone: () => void }) {
  const { locale } = useI18n();
  return <section className="donation-action" aria-labelledby="money-disbursements"><h2 id="money-disbursements" className="case-subheading">{c.list.disbursements}</h2>
    {view.disbursements.length === 0 && <p>{c.list.none}</p>}
    <ol className="case-updates">{view.disbursements.map(d => <li key={d.id}>
      <p><strong>{formatMoney(d.amount, locale)}</strong> · {day(d.deliveredOn, locale)}{d.method ? ` · ${c.methodLabels[d.method]}` : ''}</p>
      {d.note && <p dir="auto" className="case-text">{d.note}</p>}
      <small>{d.recordedBy ? fill(c.list.by, { name: d.recordedBy.displayName }) : c.list.imported} · {fill(c.list.standing, { amount: formatMoney(d.standing, locale) })}</small>
      {d.corrections.length > 0 && <div><h3 className="case-subheading">{c.list.corrections}</h3><ul>{d.corrections.map(k =>
        <li key={k.id}>−{formatMoney(k.amount, locale)}{k.reason ? ` · ${c.list.reasonOf[k.reason]}` : ''}{k.note ? <> · <bdi>{k.note}</bdi></> : null} · {dayOf(k.at, locale)}</li>)}</ul></div>}
      <ProofSection c={c} d={d} account={account} onDone={onDone} />
      {account.permissions.includes('disbursements.correct') && d.standing > 0 && <CorrectForm c={c} d={d} caseName={caseName} onDone={onDone} />}
    </li>)}</ol>
  </section>;
}

function ProofSection({ c, d, account, onDone }: { c: MoneyCopy; d: StaffDisbursement; account: Account; onDone: () => void }) {
  const { locale } = useI18n(); const { busy, error, run } = useAction(); const [note, setNote] = useState(''); const input = useRef<HTMLInputElement>(null); const id = useFormId();
  const canTouch = account.permissions.includes('disbursements.record') || account.permissions.includes('donations.confirm');
  async function upload() { const f = input.current?.files?.[0]; if (!f) return; const done = await run(token => money.uploadProof(d.id, f, token, locale)); if (done) { setNote(c.proof.added); onDone(); } }
  async function remove() { const done = await run(token => money.deleteProof(d.id, token, locale)); if (done) { setNote(c.proof.removed); onDone(); } }
  return <details><summary>{c.proof.title}{d.proof ? '' : ` · ${c.proof.none}`}</summary><div className="case-subform">
    {d.proof && <ProofPicture c={c} d={d} />}
    {canTouch && <><div className="identity-field"><label htmlFor={id + '-file'}>{c.proof.choose}</label>
      <input ref={input} id={id + '-file'} type="file" accept="image/jpeg,image/png" aria-describedby={id + '-hint'} />
      <small id={id + '-hint'}>{c.proof.hint}</small></div>
      <div className="team-buttons"><button type="button" className="donation-secondary" disabled={busy} onClick={() => void upload()}>{d.proof ? c.proof.replace : c.proof.upload}</button>
        {d.proof && <button type="button" className="donation-secondary" disabled={busy} onClick={() => void remove()}>{c.proof.remove}</button>}</div></>}
    <MoneyProblem c={c} error={error} /><p role="status" className="donation-ok">{note}</p>
  </div></details>;
}

/** The private proof, fetched with the session and drawn on a canvas: never a stored copy. */
function ProofPicture({ c, d }: { c: MoneyCopy; d: StaffDisbursement }) {
  const { locale } = useI18n(); const canvas = useRef<HTMLCanvasElement>(null); const [state, setState] = useState<'loading' | 'shown' | 'failed'>('loading');
  useEffect(() => { let alive = true; (async () => {
    try { const bitmap = await createImageBitmap(await money.proof(d.id, locale)); const t = canvas.current; if (!alive || !t) { bitmap.close(); return; }
      t.width = 320; t.height = Math.round(320 * bitmap.height / bitmap.width); t.getContext('2d')?.drawImage(bitmap, 0, 0, t.width, t.height); bitmap.close(); setState('shown'); }
    catch { if (alive) setState('failed'); } })(); return () => { alive = false; }; }, [d.id, d.proof?.uploadedAt, locale]);
  return <>{state !== 'failed' && <canvas ref={canvas} className="case-picture-preview" role="img" aria-label={fill(c.proof.label, { date: day(d.deliveredOn, locale) })} data-state={state} />}
    {state === 'failed' && <p role="alert">{c.proof.failed}</p>}</>;
}

function CorrectForm({ c, d, caseName, onDone }: { c: MoneyCopy; d: StaffDisbursement; caseName: string; onDone: () => void }) {
  const { locale } = useI18n(); const { busy, error, run } = useAction(); const confirm = useConfirm(); const id = useFormId();
  const [returned, setReturned] = useState<boolean | null>(null); const [local, setLocal] = useState<[string, string][]>([]); const [done, setDone] = useState('');
  const sent = useRef<Parameters<typeof money.correct>[1] | null>(null);
  function review(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); setDone(''); const r = confirm.begin();
    const data = new FormData(event.currentTarget); const amount = cents(textOf(data, 'amount')); const note = textOf(data, 'note');
    const reason = (returned ? 'money_returned' : String(data.get('reason') ?? 'recorded_in_error')) as CorrectionReason;
    const problems: [string, string][] = []; if (amount === null) problems.push(['amount', c.errors.amount!]); if (!note) problems.push(['note', c.errors.required!]);
    setLocal(problems); if (problems.length) return;
    sent.current = { amount: amount!, reason, note: note! };
    confirm.show(r, { summary: fill(c.correct.summary, { amount: formatMoney(amount!, locale), date: day(d.deliveredOn, locale), case: caseName, reason: c.list.reasonOf[reason]! }), warning: null, extra: [] }, sent.current);
  }
  async function record() {
    const body = sent.current; if (!body) return;
    if (await attempt(confirm, run, (key, token) => money.correct(d.id, body, key, token, locale), onDone)) setDone(c.confirm.done);
  }
  const problems = new Map(local);
  return <details><summary>{c.correct.open}</summary>
    <form ref={confirm.form} className="case-subform" onSubmit={review} onChange={() => { if (confirm.pending) confirm.cancel(); }}><fieldset disabled={busy}>
      <legend>{c.correct.title}</legend>
      <p id={id + '-question'}>{c.correct.question}</p>
      <div className="team-buttons" role="radiogroup" aria-labelledby={id + '-question'}>
        <label className="team-check"><input type="radio" name="returned" checked={returned === true} onChange={() => setReturned(true)} /><span>{c.correct.yes}</span></label>
        <label className="team-check"><input type="radio" name="returned" checked={returned === false} onChange={() => setReturned(false)} /><span>{c.correct.no}</span></label>
      </div>
      {returned !== null && <>
        {returned === false && <div className="identity-field"><label htmlFor={id + '-reason'}>{c.correct.reason}</label>
          <select id={id + '-reason'} name="reason" defaultValue="recorded_in_error">{WRONG.map(r => <option key={r} value={r}>{c.list.reasonOf[r]}</option>)}</select></div>}
        <Field prefix={id} name="amount" label={c.correct.amount} hint={c.amountFormat} initial={typed(d.standing, locale)} problems={problems} options={{ inputMode: 'decimal', required: true }} />
        <Field prefix={id} name="note" label={c.correct.note} hint={c.correct.noteHint} initial="" problems={problems} options={{ max: 500, rows: 2, required: true }} />
        {!confirm.pending && <button type="submit" className="identity-primary">{c.correct.review}</button>}
        <ConfirmBox c={c} confirm={confirm} busy={busy} onYes={() => void record()} />
      </>}
      <MoneyProblem c={c} error={error} write /><p role="status" className="donation-ok">{done}</p>
    </fieldset></form></details>;
}

function Transfers({ c, view, name, canUndo, onDone }: { c: MoneyCopy; view: CaseMoney; name: (code: string) => string; canUndo: boolean; onDone: () => void }) {
  const { locale } = useI18n();
  const reasons = (reason: StaffTransfer['reason']) => reason && (['en', 'fr'] as const).filter(l => reason[l]).map(l => <p key={l} lang={l} dir="auto" className="case-text">{reason[l]}</p>);
  return <section className="donation-action" aria-labelledby="money-transfers"><h2 id="money-transfers" className="case-subheading">{c.list.transfers}</h2>
    {view.transfers.length === 0 && <p>{c.list.none}</p>}
    <ol className="case-updates">{view.transfers.map(x => <li key={x.id}>
      <p><strong>{formatMoney(x.amount, locale)}</strong> · {fill(c.list.from, { from: name(x.fromCode), to: name(x.toCode) })} · {day(x.transferredOn, locale)}</p>
      {reasons(x.reason)}
      <small>{x.recordedBy ? fill(c.list.by, { name: x.recordedBy.displayName }) : c.list.imported} · {fill(c.list.standing, { amount: formatMoney(x.standing, locale) })}</small>
      {x.reversals.length > 0 && <ul>{x.reversals.map(r => <li key={r.id}>{c.list.reversals}: −{formatMoney(r.amount, locale)} · {dayOf(r.at, locale)}{reasons(r.reason)}</li>)}</ul>}
      {canUndo && x.standing > 0 && <UndoForm c={c} x={x} name={name} onDone={onDone} />}
    </li>)}</ol>
  </section>;
}

function UndoForm({ c, x, name, onDone }: { c: MoneyCopy; x: StaffTransfer; name: (code: string) => string; onDone: () => void }) {
  const { locale } = useI18n(); const { busy, error, run } = useAction(); const confirm = useConfirm(); const id = useFormId();
  const [local, setLocal] = useState<[string, string][]>([]); const [done, setDone] = useState(''); const sent = useRef<Parameters<typeof money.undo>[1] | null>(null);
  async function review(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); setDone(''); const r = confirm.begin();
    const data = new FormData(event.currentTarget); const amount = cents(textOf(data, 'amount')); const reason = { en: textOf(data, 'reason.en'), fr: textOf(data, 'reason.fr') };
    const problems: [string, string][] = []; if (amount === null) problems.push(['amount', c.errors.amount!]); if (!reason.en && !reason.fr) problems.push(['reason.en', c.errors.reasonNeeded!]);
    setLocal(problems); if (problems.length) return;
    const body = { amount: amount!, reason }; sent.current = body;
    const withdrawn = await withdrawnAmong([x.fromCode, x.toCode], locale);
    confirm.show(r, { summary: fill(c.transfer.undoSummary, { amount: formatMoney(amount!, locale), from: name(x.fromCode), to: name(x.toCode) }), warning: null,
      extra: withdrawn.length ? [fill(c.transfer.withdrawnReason, { codes: withdrawn.join(', ') })] : [c.confirm.publicReason] }, body);
  }
  async function record() {
    const body = sent.current; if (!body) return;
    if (await attempt(confirm, run, (key, token) => money.undo(x.id, body, key, token, locale), onDone)) setDone(c.confirm.done);
  }
  const problems = new Map(local);
  return <details><summary>{c.transfer.undo}</summary>
    <form ref={confirm.form} className="case-subform" onSubmit={event => void review(event)} onChange={() => { if (confirm.pending) confirm.cancel(); else confirm.begin(); }}><fieldset disabled={busy}>
      <legend>{c.transfer.undoTitle}</legend>
      <Field prefix={id} name="amount" label={c.transfer.undoAmount} hint={c.amountFormat} initial={typed(x.standing, locale)} problems={problems} options={{ inputMode: 'decimal', required: true }} />
      <Field prefix={id} name="reason.en" label={c.transfer.reasonEn} hint={c.transfer.reasonHint} initial="" problems={problems} options={{ max: 300, rows: 2, lang: 'en' }} />
      <Field prefix={id} name="reason.fr" label={c.transfer.reasonFr} initial="" problems={problems} options={{ max: 300, rows: 2, lang: 'fr' }} />
      {!confirm.pending && <button type="submit" className="identity-primary">{c.transfer.review}</button>}
      <ConfirmBox c={c} confirm={confirm} busy={busy} onYes={() => void record()} />
      <MoneyProblem c={c} error={error} write /><p role="status" className="donation-ok">{done}</p>
    </fieldset></form></details>;
}

export function MoneyLink({ code, children }: { code: string; children: ReactNode }) {
  return <p><Link className="donation-secondary team-link-button" to={`/admin/cases/${encodeURIComponent(code)}/money`}>{children}</Link></p>;
}
