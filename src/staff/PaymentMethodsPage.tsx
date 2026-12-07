// Payment methods (contract/super-administration.md 3 and 8): the list in the order donors see it,
// and one method with its recipient details and their history. Every change ends with the re-check,
// is emailed to every super administrator and takes effect at once. Publishing asks three times
// before the re-check (D5): new beside current, as donors will see them, the identifier typed again.
// Needs payment_methods.manage; with email off, the screens show no changes (D16).
import { useCallback, useEffect, useRef, useState, type FormEvent } from 'react';
import { Link, useParams } from 'react-router-dom';
import type { Locale } from '../api/public-types';
import { superAdmin, SuperAdminError, type AdminMethod, type AdminMethodList, type Attestation, type DetailsBody, type MethodCreate, type MethodCurrency, type MethodNames } from '../api/super-admin-client';
import { Recipient } from '../donations/DonationPages';
import { dayIn, useOrganizationZone } from '../forms/dates';
import { useI18n } from '../i18n/I18nContext';
import { looksLikeCardNumber } from '../forms/FieldErrors';
import { breaksNameRule, CONTROL, CONTROL_BUT_LINE_BREAK, length } from '../forms/text-rules';
import { formatDate } from '../utils/format';
import { fill, Flow, formatTime, SuperAdmin, Text, typed, useEmailOn, useFocusFirst, type Refused } from './super-admin-shared';
import { superAdminCopy, type SuperAdminCopy } from './super-admin-copy';
import '../donations/donations.css';
import './staff.css';

const PERMISSION = 'payment_methods.manage';
const CURRENCIES: MethodCurrency[] = ['XOF', 'USD', 'EUR'];
const ID_PATTERN = /^[a-z][a-z0-9_]{1,31}$/;
const oneLine = (text: string) => text.trim().normalize('NFC');
/**
 * A one-line text's own problem, or null when it may be sent: its length (code points, as the server
 * counts), then the name rule of contract/site-administration.md 6.1 (control characters, U+2028,
 * U+2029, and the characters that change the direction of text or show as nothing), then a card
 * number where the field refuses one (6.2). Method names, recipient labels and values.
 */
function lineProblem(c: SuperAdminCopy, text: string, max: number, invalid: string, card: string | null = null): string | null {
  if (length(text) < 1 || length(text) > max) return invalid;
  if (breaksNameRule(text)) return c.chars;
  return card && looksLikeCardNumber(text) ? card : null;
}
/** A text of several lines (instructions, notes): line breaks allowed, no other control character; then a card number where the field refuses one (6.2). */
function blockProblem(c: SuperAdminCopy, text: string, max: number, invalid: string, card: string | null = null): string | null {
  if (length(text) < 1 || length(text) > max) return invalid;
  if (CONTROL_BUT_LINE_BREAK.test(text)) return c.blockChars;
  return card && looksLikeCardNumber(text) ? card : null;
}

/** The input a server refusal of the recipient details names: instructions.en, recipient[0].labels.fr, recipient[0].value. */
function detailsInput(name: string): string | null {
  const instructions = /^instructions\.(en|fr)$/.exec(name);
  if (instructions) return `details-${instructions[1]}`;
  const field = /^recipient\[([0-5])\]\.(?:labels\.(en|fr)|value)$/.exec(name);
  return field ? `details-${field[1]}-${field[2] ?? 'value'}` : null;
}
/** A server card_number on the instructions, a label or a value (SI 6.2): shown on that field, with the details as sent (SI 6.3). */
const cardRefusal = (error: SuperAdminError) => error.status === 400 && error.fields.length > 0
  && error.fields.every(f => f.code === 'card_number' && detailsInput(f.name) !== null);

function safeLink(value: string): boolean {
  try { const url = new URL(value); return url.protocol === 'https:' && !url.username && !url.password; } catch { return false; }
}
const nameOf = (method: Pick<AdminMethod, 'labels'>, locale: Locale) => method.labels[locale];
const currencyName = (c: SuperAdminCopy, code: string) => c.currencies[code] ?? code;

function useMethods(locale: Locale) {
  const [list, setList] = useState<AdminMethodList | null>(null); const [failed, setFailed] = useState(false);
  const load = useCallback(() => superAdmin.methods(locale).then(value => { setList(value); setFailed(false); }, () => setFailed(true)), [locale]);
  useEffect(() => { void load(); }, [load]);
  return { list, failed, load };
}

export function PaymentMethodsPage() {
  const { locale } = useI18n(); const c = superAdminCopy(locale);
  useEffect(() => { document.title = c.methods.title; }, [c]);
  return <SuperAdmin permission={PERMISSION} c={c}><MethodList c={c} locale={locale} /></SuperAdmin>;
}

function MethodList({ c, locale }: { c: SuperAdminCopy; locale: Locale }) {
  const { list, failed, load } = useMethods(locale); const emailOn = useEmailOn();
  const methods = list?.methods ?? [];
  return <>
    <p><Link to="/admin">{c.back}</Link></p>
    <h1>{c.methods.title}</h1>
    <p>{c.methods.intro}</p>
    {emailOn === false && <p className="identity-notice" role="status">{c.emailOff}</p>}
    {!list && failed && <p className="identity-error" role="alert">{c.unread}</p>}
    {list && <div className="sa-scroll"><table className="sa-table">
      <thead><tr><th scope="col">{c.methods.name}</th><th scope="col">{c.methods.id}</th><th scope="col">{c.methods.currency}</th><th scope="col">{c.methods.state}</th><th scope="col">{c.methods.details}</th><th scope="col"><span className="screen-reader-only">{c.methods.open}</span></th></tr></thead>
      <tbody>{methods.map(m => <tr key={m.id}>
        <td>{nameOf(m, locale)}</td><td><code>{m.id}</code></td><td>{currencyName(c, m.currency)}</td>
        <td>{m.active ? c.methods.active : c.methods.inactive}</td>
        <td>{m.current ? fill(c.methods.revision, { n: String(m.current.revision), date: formatDate(m.current.publishedAt, locale, true), who: m.current.publishedBy ?? c.operator }) : c.methods.none}</td>
        <td><Link to={'/admin/payment-methods/' + encodeURIComponent(m.id)} aria-label={c.methods.open + ': ' + nameOf(m, locale)}>{c.methods.open}</Link></td>
      </tr>)}</tbody>
    </table></div>}
    {list && emailOn && <div className="staff-grid">
      <section className="staff-card"><h2>{c.methods.add}</h2>
        <Flow<MethodCreate, AdminMethod> label={c.methods.add} primary c={c}
          form={submit => <CreateForm c={c} submit={submit} />}
          summary={v => fill(c.methods.createSummary, { name: v.labels[locale], id: v.id, currency: currencyName(c, v.currency) })}
          send={(v, reauth, token) => superAdmin.createMethod(v, reauth, token, locale)}
          okText={c.methods.created} onDone={() => void load()} /></section>
      {methods.length > 1 && <section className="staff-card"><h2>{c.methods.order}</h2>
        <Flow<string[], AdminMethodList> label={c.methods.order} c={c}
          form={submit => <OrderForm methods={methods} c={c} locale={locale} submit={submit} />}
          summary={ids => fill(c.methods.orderSummary, { list: ids.map(id => nameOf(methods.find(m => m.id === id) ?? { labels: { en: id, fr: id } }, locale)).join(', ') })}
          send={(ids, reauth, token) => superAdmin.setOrder(ids, reauth, token, locale)}
          okText={c.methods.orderSaved} onDone={() => void load()} /></section>}
    </div>}
  </>;
}

function CreateForm({ c, submit }: { c: SuperAdminCopy; submit: (value: MethodCreate) => void }) {
  const [problems, setProblems] = useState<Record<string, string>>({}); const focusFirst = useFocusFirst(problems);
  function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); const data = new FormData(event.currentTarget);
    const id = typed(data, 'id'); const en = oneLine(typed(data, 'nameEn')); const fr = oneLine(typed(data, 'nameFr'));
    const currency = String(data.get('currency')) as MethodCurrency;
    const found: Record<string, string> = {};
    if (!ID_PATTERN.test(id)) found.id = c.methods.idInvalid;
    const enProblem = lineProblem(c, en, 40, c.methods.nameInvalid, c.methods.nameCard); if (enProblem) found.nameEn = enProblem;
    const frProblem = lineProblem(c, fr, 40, c.methods.nameInvalid, c.methods.nameCard); if (frProblem) found.nameFr = frProblem;
    setProblems(found);
    if (Object.keys(found).length === 0) submit({ id, labels: { en, fr }, currency });
    else focusFirst([found.id && 'method-new-id', found.nameEn && 'method-new-en', found.nameFr && 'method-new-fr'].filter((x): x is string => !!x));
  }
  return <form onSubmit={onSubmit} noValidate>
    <Text id="method-new-id" name="id" label={c.methods.idLabel} hint={c.methods.idHint} max={32} problem={problems.id} />
    <Text id="method-new-en" name="nameEn" label={c.methods.nameEn} hint={c.methods.nameHint} max={40} lang="en" problem={problems.nameEn} />
    <Text id="method-new-fr" name="nameFr" label={c.methods.nameFr} hint={c.methods.nameHint} max={40} lang="fr" problem={problems.nameFr} />
    <div className="identity-field"><label htmlFor="method-new-currency">{c.methods.currency}</label>
      <select id="method-new-currency" name="currency" defaultValue="XOF">{CURRENCIES.map(code => <option key={code} value={code}>{currencyName(c, code)}</option>)}</select></div>
    <button type="submit" className="identity-primary">{c.cont}</button>
  </form>;
}

function OrderForm({ methods, c, locale, submit }: { methods: AdminMethod[]; c: SuperAdminCopy; locale: Locale; submit: (ids: string[]) => void }) {
  const [order, setOrder] = useState(() => methods.map(m => m.id));
  const [problem, setProblem] = useState<string | null>(null);
  const name = (id: string) => nameOf(methods.find(m => m.id === id) ?? { labels: { en: id, fr: id } }, locale);
  function move(index: number, by: -1 | 1) {
    setProblem(null);
    setOrder(current => { const next = [...current]; const [item] = next.splice(index, 1); next.splice(index + by, 0, item!); return next; });
  }
  const same = order.every((id, i) => id === methods[i]?.id);
  return <div>
    <ol className="sa-order">{order.map((id, i) => <li key={id}><span>{name(id)}</span>
      <button type="button" className="donation-secondary" disabled={i === 0} aria-label={c.methods.up + ': ' + name(id)} onClick={() => move(i, -1)}>{c.methods.up}</button>
      <button type="button" className="donation-secondary" disabled={i === order.length - 1} aria-label={c.methods.down + ': ' + name(id)} onClick={() => move(i, 1)}>{c.methods.down}</button>
    </li>)}</ol>
    {problem && <p className="identity-error" role="alert">{problem}</p>}
    <button type="button" className="identity-primary" onClick={() => same ? setProblem(c.methods.orderSame) : submit(order)}>{c.cont}</button>
  </div>;
}

export function PaymentMethodPage() {
  const { locale } = useI18n(); const c = superAdminCopy(locale); const { methodId = '' } = useParams();
  return <SuperAdmin permission={PERMISSION} c={c}><MethodView methodId={methodId} c={c} locale={locale} /></SuperAdmin>;
}

function MethodView({ methodId, c, locale }: { methodId: string; c: SuperAdminCopy; locale: Locale }) {
  const [method, setMethod] = useState<AdminMethod | null>(null); const [error, setError] = useState<SuperAdminError | null>(null);
  const emailOn = useEmailOn();
  const load = useCallback(() => superAdmin.method(methodId, locale).then(value => { setMethod(value); setError(null); },
    caught => setError(caught instanceof SuperAdminError ? caught : new SuperAdminError('network_error', '', 0))), [methodId, locale]);
  useEffect(() => { void load(); }, [load]);
  useEffect(() => { document.title = method ? nameOf(method, locale) : c.methods.title; }, [method, locale, c]);
  const reload = () => void load();
  if (!method) return <>
    <p><Link to="/admin/payment-methods">{c.method.list}</Link></p>
    {error && <p className="identity-error" role="alert">{error.status === 404 ? c.method.notFound : c.unread}</p>}
  </>;
  const name = nameOf(method, locale);
  const history = (method.history ?? []).filter(v => v.detailsId !== method.current?.detailsId);
  return <>
    <p><Link to="/admin/payment-methods">{c.method.list}</Link></p>
    <h1>{name} <code className="sa-id">{method.id}</code></h1>
    {emailOn === false && <p className="identity-notice" role="status">{c.emailOff}</p>}
    <div className="staff-grid">
      <section className="staff-card"><h2>{c.method.status}</h2>
        <p>{method.active ? c.method.on : c.method.off}</p>
        {method.attestation && <p>{fill(c.method.checked, { by: method.attestation.checkedBy, on: formatDate(method.attestation.checkedOn, locale, true), notes: method.attestation.notes })}</p>}
        {emailOn && (method.active
          ? <Flow<true, AdminMethod> label={c.method.deactivate} c={c} immediate
            summary={() => fill(c.method.deactivateSummary, { name })}
            send={(_, reauth, token) => superAdmin.deactivate(method.id, reauth, token, locale)} okText={c.method.deactivated} onDone={reload} />
          : <Flow<Attestation, AdminMethod> label={c.method.activate} primary c={c}
            form={submit => <AttestationForm c={c} locale={locale} submit={submit} />}
            summary={() => fill(c.method.activateSummary, { name })}
            send={(attestation, reauth, token) => superAdmin.activate(method.id, attestation, reauth, token, locale)} okText={c.method.activated} onDone={reload} />)}
      </section>
      <section className="staff-card"><h2>{c.method.names}</h2>
        <p lang="en">{method.labels.en}</p><p lang="fr">{method.labels.fr}</p>
        {emailOn && <Flow<MethodNames, AdminMethod> label={c.method.rename} c={c}
          form={submit => <NamesForm method={method} c={c} submit={submit} />}
          summary={v => fill(c.method.renameSummary, { id: method.id, en: v.en, fr: v.fr })}
          send={(labels, reauth, token) => superAdmin.renameMethod(method.id, labels, reauth, token, locale)} okText={c.method.renamed} onDone={reload} />}
      </section>
      <section className="staff-card"><h2>{c.method.currency}</h2>
        <p>{currencyName(c, method.currency)}</p>
        {!method.currencyChangeable && <p className="sa-hint">{c.method.fixed}</p>}
        {emailOn && method.currencyChangeable && <Flow<MethodCurrency, AdminMethod> label={c.method.setCurrency} c={c}
          form={submit => <CurrencyForm method={method} c={c} submit={submit} />}
          summary={v => fill(c.method.currencySummary, { name, old: currencyName(c, method.currency), new: currencyName(c, v) })}
          send={(currency, reauth, token) => superAdmin.setCurrency(method.id, currency, reauth, token, locale)} okText={c.method.currencySet} onDone={reload} />}
      </section>
    </div>
    <section className="staff-card"><h2>{c.method.current}</h2>
      {method.current
        ? <><p className="sa-hint">{fill(c.method.published, { n: String(method.current.revision), date: formatTime(method.current.publishedAt, locale), who: method.current.publishedBy ?? c.operator })}</p><DetailsView details={method.current} c={c} /></>
        : <p>{c.method.noDetails}</p>}
      {emailOn && <Flow<DetailsBody, AdminMethod> label={c.method.publish} primary c={c} onFields={cardRefusal}
        form={(submit, refused) => <DetailsForm method={method} c={c} locale={locale} submit={submit} refused={refused} />}
        summary={() => fill(c.method.publishSummary, { name })}
        send={(body, reauth, token) => superAdmin.publish(method.id, body, reauth, token, locale)} okText={c.method.publishedOk} onDone={reload} />}
    </section>
    {history.length > 0 && <section className="staff-card"><h2>{c.method.history}</h2>
      <ol className="sa-history">{history.map(v => <li key={v.detailsId}>
        <p className="sa-hint">{fill(c.method.published, { n: String(v.revision), date: formatTime(v.publishedAt, locale), who: v.publishedBy ?? c.operator })}{v.supersededAt ? '. ' + fill(c.method.replaced, { date: formatTime(v.supersededAt, locale) }) : ''}</p>
        <DetailsView details={v} c={c} />
      </li>)}</ol>
    </section>}
  </>;
}

/** Details as stored, in both languages, so nothing is hidden by the screen's language. */
function DetailsView({ details, c }: { details: Pick<DetailsBody, 'instructions' | 'recipient'>; c: SuperAdminCopy }) {
  return <div className="sa-details">
    <p><strong>{c.method.instructions}</strong></p>
    <p lang="en" className="sa-pre">{details.instructions.en}</p>
    <p lang="fr" className="sa-pre">{details.instructions.fr}</p>
    <dl>{details.recipient.map((field, i) => <div key={i}>
      <dt><span lang="en">{field.labels.en}</span> / <span lang="fr">{field.labels.fr}</span> ({field.format === 'link' ? c.method.link : c.method.text})</dt>
      <dd className="donation-value">{field.value}</dd>
    </div>)}</dl>
  </div>;
}

function NamesForm({ method, c, submit }: { method: AdminMethod; c: SuperAdminCopy; submit: (value: MethodNames) => void }) {
  const [problems, setProblems] = useState<Record<string, string>>({}); const focusFirst = useFocusFirst(problems);
  function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); const data = new FormData(event.currentTarget);
    const en = oneLine(typed(data, 'nameEn')); const fr = oneLine(typed(data, 'nameFr'));
    const found: Record<string, string> = {};
    const enProblem = lineProblem(c, en, 40, c.methods.nameInvalid, c.methods.nameCard); if (enProblem) found.nameEn = enProblem;
    const frProblem = lineProblem(c, fr, 40, c.methods.nameInvalid, c.methods.nameCard); if (frProblem) found.nameFr = frProblem;
    if (!found.nameEn && !found.nameFr && en === method.labels.en && fr === method.labels.fr) found.nameEn = c.method.renameSame;
    setProblems(found);
    if (Object.keys(found).length === 0) submit({ en, fr });
    else focusFirst([found.nameEn && 'method-name-en', found.nameFr && 'method-name-fr'].filter((x): x is string => !!x));
  }
  return <form onSubmit={onSubmit} noValidate>
    <Text id="method-name-en" name="nameEn" label={c.methods.nameEn} hint={c.methods.nameHint} initial={method.labels.en} max={40} lang="en" problem={problems.nameEn} />
    <Text id="method-name-fr" name="nameFr" label={c.methods.nameFr} hint={c.methods.nameHint} initial={method.labels.fr} max={40} lang="fr" problem={problems.nameFr} />
    <button type="submit" className="identity-primary">{c.cont}</button>
  </form>;
}

function CurrencyForm({ method, c, submit }: { method: AdminMethod; c: SuperAdminCopy; submit: (value: MethodCurrency) => void }) {
  const others = CURRENCIES.filter(code => code !== method.currency);
  function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); submit(String(new FormData(event.currentTarget).get('currency')) as MethodCurrency);
  }
  return <form onSubmit={onSubmit} noValidate>
    <div className="identity-field"><label htmlFor="method-currency">{c.method.currency}</label>
      <select id="method-currency" name="currency" defaultValue={others[0]}>{others.map(code => <option key={code} value={code}>{currencyName(c, code)}</option>)}</select></div>
    <button type="submit" className="identity-primary">{c.cont}</button>
  </form>;
}

function AttestationForm({ c, locale, submit }: { c: SuperAdminCopy; locale: Locale; submit: (value: Attestation) => void }) {
  const zone = useOrganizationZone(locale); const today = dayIn(zone);
  // Each field shows its own problem (SI 6.3): who checked, the day, what was checked.
  const [problems, setProblems] = useState<Record<string, string>>({}); const focusFirst = useFocusFirst(problems);
  function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); const data = new FormData(event.currentTarget);
    const checkedBy = oneLine(typed(data, 'checkedBy')); const checkedOn = typed(data, 'checkedOn'); const notes = typed(data, 'notes');
    const found: Record<string, string> = {};
    if (length(checkedBy) < 1 || length(checkedBy) > 120) found['attest-by'] = c.method.byInvalid;
    else if (CONTROL.test(checkedBy)) found['attest-by'] = c.controlChars;
    if (!/^\d{4}-\d{2}-\d{2}$/.test(checkedOn) || checkedOn > today) found['attest-on'] = c.method.onInvalid;
    const notesProblem = blockProblem(c, notes, 1000, c.method.notesInvalid); if (notesProblem) found['attest-notes'] = notesProblem;
    setProblems(found);
    if (Object.keys(found).length) { focusFirst(Object.keys(found)); return; }
    submit({ checkedBy, checkedOn, notes });
  }
  const on = problems['attest-on'];
  return <form onSubmit={onSubmit} noValidate>
    <p>{c.method.activateIntro}</p>
    <Text id="attest-by" name="checkedBy" label={c.method.checkedBy} max={120} problem={problems['attest-by']} />
    <div className="identity-field"><label htmlFor="attest-on">{c.method.checkedOn}</label>
      <input id="attest-on" name="checkedOn" type="date" max={today} aria-invalid={on ? true : undefined} aria-describedby={on ? 'attest-on-error' : undefined} />
      {on && <p className="identity-field-error" id="attest-on-error">{on}</p>}</div>
    <Text id="attest-notes" name="notes" label={c.method.notes} hint={c.method.notesHint} max={1000} rows={4} problem={problems['attest-notes']} />
    <button type="submit" className="identity-primary">{c.cont}</button>
  </form>;
}

type DraftField = { en: string; fr: string; value: string; format: 'text' | 'link' };
type Draft = { en: string; fr: string; fields: DraftField[] };
type Step = 'edit' | 'compare' | 'preview' | 'confirm';

function draftOf(details: Pick<DetailsBody, 'instructions' | 'recipient'> | null): Draft {
  if (!details) return { en: '', fr: '', fields: [{ en: '', fr: '', value: '', format: 'text' }] };
  return { en: details.instructions.en, fr: details.instructions.fr, fields: details.recipient.map(f => ({ en: f.labels.en, fr: f.labels.fr, value: f.value, format: f.format })) };
}

/**
 * The three looks before the re-check (SA 3.5, D5). The new version names the one it replaces. After
 * a server card_number (SI 6.2) the form comes back with the details as sent, the refusal on its field.
 */
function DetailsForm({ method, c, locale, submit, refused }: { method: AdminMethod; c: SuperAdminCopy; locale: Locale; submit: (value: DetailsBody) => void; refused: Refused<DetailsBody> | null }) {
  const [draft, setDraft] = useState<Draft>(() => draftOf(refused?.v ?? method.current));
  const [step, setStep] = useState<Step>('edit'); const [problem, setProblem] = useState<string | null>(null);
  // Each field's own problem, by the id of its input (SI 6.3); cleared when fields are added or removed.
  const [problems, setProblems] = useState<Record<string, string>>(() => Object.fromEntries((refused?.error.fields ?? [])
    .map(f => [detailsInput(f.name), c.method.valueCard] as const).filter((entry): entry is [string, string] => entry[0] !== null)));
  const focusFirst = useFocusFirst(problems);
  const heading = useRef<HTMLHeadingElement>(null);
  useEffect(() => { if (step !== 'edit') heading.current?.focus(); }, [step]);
  // The server's refusal: its first field takes focus once shown.
  useEffect(() => { const first = Object.keys(problems)[0]; if (refused && first) document.getElementById(first)?.focus(); }, []); // once, when the form comes back
  const body = (): DetailsBody => ({
    replaces: method.current?.detailsId ?? null,
    instructions: { en: draft.en.replace(/\r\n?/g, '\n').trim().normalize('NFC'), fr: draft.fr.replace(/\r\n?/g, '\n').trim().normalize('NFC') },
    recipient: draft.fields.map(f => ({ labels: { en: oneLine(f.en), fr: oneLine(f.fr) }, value: oneLine(f.value), format: f.format })),
  });
  function check(): Record<string, string> {
    const b = body(); const found: Record<string, string> = {};
    const note = (id: string, said: string | null) => { if (said) found[id] = said; };
    // A card number is refused in the instructions and the labels as in a value, in the same words (SI 6.2).
    note('details-en', blockProblem(c, b.instructions.en, 2000, c.method.instrOne, c.method.valueCard));
    note('details-fr', blockProblem(c, b.instructions.fr, 2000, c.method.instrOne, c.method.valueCard));
    b.recipient.forEach((f, i) => {
      note(`details-${i}-en`, lineProblem(c, f.labels.en, 60, c.method.labelInvalid, c.method.valueCard));
      note(`details-${i}-fr`, lineProblem(c, f.labels.fr, 60, c.method.labelInvalid, c.method.valueCard));
      note(`details-${i}-value`, lineProblem(c, f.value, 200, c.method.valueInvalid, c.method.valueCard) ?? (f.format === 'link' && !safeLink(f.value) ? c.method.linkInvalid : null));
    });
    return found;
  }
  /** Props that mark a field invalid and tie it to its own sentence, and that sentence. */
  const invalid = (id: string, hint?: string) => ({ 'aria-invalid': problems[id] ? true : undefined, 'aria-describedby': [hint, problems[id] ? id + '-error' : null].filter(Boolean).join(' ') || undefined });
  const said = (id: string) => problems[id] ? <p className="identity-field-error" id={id + '-error'}>{problems[id]}</p> : null;
  const setField = (index: number, change: Partial<DraftField>) => setDraft(d => ({ ...d, fields: d.fields.map((f, i) => i === index ? { ...f, ...change } : f) }));
  if (step === 'compare') return <div className="sa-steps">
    <h3 ref={heading} tabIndex={-1}>{c.method.step1}</h3>
    <div className="sa-compare">
      <div><h4>{c.method.now}</h4>{method.current ? <DetailsView details={method.current} c={c} /> : <p>{c.method.nothing}</p>}</div>
      <div><h4>{c.method.next}</h4><DetailsView details={body()} c={c} /></div>
    </div>
    <p className="donation-search-actions"><button type="button" className="identity-primary" onClick={() => setStep('preview')}>{c.method.right}</button>
      <button type="button" className="donation-secondary" onClick={() => setStep('edit')}>{c.change}</button></p>
  </div>;
  if (step === 'preview') return <div className="sa-steps">
    <h3 ref={heading} tabIndex={-1}>{c.method.step2}</h3>
    {(['en', 'fr'] as const).map(lang => <div key={lang} lang={lang}><h4>{fill(c.method.step2Lang, { lang: lang === 'en' ? c.method.english : c.method.french })}</h4><Recipient method={body()} readAt={null} lang={lang} /></div>)}
    <p className="donation-search-actions"><button type="button" className="identity-primary" onClick={() => setStep('confirm')}>{c.method.right}</button>
      <button type="button" className="donation-secondary" onClick={() => setStep('edit')}>{c.change}</button></p>
  </div>;
  if (step === 'confirm') return <form className="sa-steps" noValidate onSubmit={event => {
    event.preventDefault();
    if (typed(new FormData(event.currentTarget), 'confirmId') !== method.id) { setProblem(c.method.step3Wrong); return; }
    setProblem(null); submit(body());
  }}>
    <h3 ref={heading} tabIndex={-1}>{fill(c.method.step3, { id: method.id })}</h3>
    <Text id="details-confirm-id" name="confirmId" label={c.method.step3Label} max={32} problem={problem} />
    <p className="donation-search-actions"><button type="submit" className="identity-primary">{c.cont}</button>
      <button type="button" className="donation-secondary" onClick={() => { setProblem(null); setStep('edit'); }}>{c.change}</button></p>
  </form>;
  return <form className="sa-steps" noValidate onSubmit={event => {
    event.preventDefault(); const found = check(); setProblems(found);
    if (Object.keys(found).length) { focusFirst(Object.keys(found)); return; }
    setStep('compare');
  }}>
    <div className="identity-field"><label htmlFor="details-en">{c.method.instrEn}</label>
      <textarea id="details-en" rows={4} lang="en" dir="auto" maxLength={2000} value={draft.en} {...invalid('details-en', 'details-instr-hint')} onChange={e => setDraft(d => ({ ...d, en: e.target.value }))} />{said('details-en')}</div>
    <div className="identity-field"><label htmlFor="details-fr">{c.method.instrFr}</label>
      <textarea id="details-fr" rows={4} lang="fr" dir="auto" maxLength={2000} value={draft.fr} {...invalid('details-fr', 'details-instr-hint')} onChange={e => setDraft(d => ({ ...d, fr: e.target.value }))} />
      <small id="details-instr-hint">{c.method.instrHint}</small>{said('details-fr')}</div>
    <p className="sa-hint">{c.method.fieldsHint}</p>
    {draft.fields.map((field, i) => <fieldset key={i} className="sa-field">
      <legend>{fill(c.method.field, { n: String(i + 1) })}</legend>
      <div className="identity-field"><label htmlFor={`details-${i}-en`}>{c.method.labelEn}</label>
        <input id={`details-${i}-en`} lang="en" dir="auto" maxLength={60} value={field.en} {...invalid(`details-${i}-en`, 'details-label-hint')} onChange={e => setField(i, { en: e.target.value })} />{said(`details-${i}-en`)}</div>
      <div className="identity-field"><label htmlFor={`details-${i}-fr`}>{c.method.labelFr}</label>
        <input id={`details-${i}-fr`} lang="fr" dir="auto" maxLength={60} value={field.fr} {...invalid(`details-${i}-fr`, 'details-label-hint')} onChange={e => setField(i, { fr: e.target.value })} />{said(`details-${i}-fr`)}</div>
      <div className="identity-field"><label htmlFor={`details-${i}-value`}>{c.method.value}</label>
        <input id={`details-${i}-value`} dir="ltr" maxLength={200} autoComplete="off" value={field.value} {...invalid(`details-${i}-value`, `details-${i}-value-hint`)} onChange={e => setField(i, { value: e.target.value })} />
        <small id={`details-${i}-value-hint`}>{c.method.valueHint}</small>{said(`details-${i}-value`)}</div>
      <div className="identity-field"><label htmlFor={`details-${i}-format`}>{c.method.format}</label>
        <select id={`details-${i}-format`} value={field.format} onChange={e => setField(i, { format: e.target.value === 'link' ? 'link' : 'text' })}>
          <option value="text">{c.method.text}</option><option value="link">{c.method.link}</option></select></div>
      {draft.fields.length > 1 && <button type="button" className="donation-secondary" onClick={() => { setProblems({}); setDraft(d => ({ ...d, fields: d.fields.filter((_, j) => j !== i) })); }}>{c.method.removeField}</button>}
    </fieldset>)}
    <small id="details-label-hint" className="sa-hint">{c.method.labelHint}</small>
    {draft.fields.length < 6 && <p><button type="button" className="donation-secondary" onClick={() => { setProblems({}); setDraft(d => ({ ...d, fields: [...d.fields, { en: '', fr: '', value: '', format: 'text' }] })); }}>{c.method.addField}</button></p>}
    <button type="submit" className="identity-primary">{c.cont}</button>
  </form>;
}
