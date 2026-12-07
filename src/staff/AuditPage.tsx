// The audit log (contract/site-administration.md 3 and 10): every recorded event, newest first, 50 at a
// time. The filters are kept in this page only, never in its address, and travel in the POST body
// (SI 3.1, D7): an email address never goes in a URL. "Older" sends the filters of the recorded first
// page with `before`; a 400 on `before` starts the search again. Opening an event reads it (and is
// recorded, SI 3.3): its details, client address and request identifier show there only. Needs audit.read.
import { useCallback, useEffect, useRef, useState, type FormEvent, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import type { Locale } from '../api/public-types';
import { siteAdmin, type AuditActor, type AuditEvent, type AuditEventDetail, type AuditFilters, type AuditKind, type AuditOutcome, type AuditTarget, type SiteAdminError } from '../api/site-admin-client';
import { useOrganizationZone } from '../forms/dates';
import { addressAsTyped, isEmailAddress } from '../forms/text-rules';
import { useI18n } from '../i18n/I18nContext';
import { colon } from '../i18n/typography';
import { superAdminCopy } from './super-admin-copy';
import { useChange, useFocusFirst } from './super-admin-shared';
import { siteAdminCopy, type SiteAdminCopy } from './site-admin-copy';
import { errorWords, fill, SiteAdmin, useSaid, zonedTime } from './site-admin-shared';
import '../donations/donations.css';
import './staff.css';

const KINDS: AuditKind[] = ['access', 'email', 'staff', 'cases', 'money', 'payment_methods', 'team', 'categories', 'contact', 'audit', 'other'];
const OUTCOMES: AuditOutcome[] = ['success', 'failure', 'refused'];
const DAY = /^\d{4}-\d{2}-\d{2}$/;
type Draft = { from: string; to: string; kind: string; person: string; outcome: string };
const EMPTY: Draft = { from: '', to: '', kind: '', person: '', outcome: '' };

export function AuditPage() {
  const { locale } = useI18n(); const s = siteAdminCopy(locale);
  useEffect(() => { document.title = s.audit.title; }, [s]);
  return <SiteAdmin permission="audit.read" s={s} locale={locale}><AuditView s={s} locale={locale} /></SiteAdmin>;
}

/** The filters as sent: only those given (SI 3.1: every filter is optional). */
function filtersOf(draft: Draft): AuditFilters {
  return {
    ...(draft.from ? { from: draft.from } : {}), ...(draft.to ? { to: draft.to } : {}),
    ...(draft.kind ? { kind: draft.kind as AuditKind } : {}), ...(addressAsTyped(draft.person) ? { person: addressAsTyped(draft.person) } : {}),
    ...(draft.outcome ? { outcome: draft.outcome as AuditOutcome } : {}),
  };
}

/** Who acted or was acted on, in words (SI 3.1): an account's name and address, the operator, the system with its task, or a deleted account. */
export function personWords(s: SiteAdminCopy, who: AuditActor | AuditTarget, event: Pick<AuditEvent, 'details'>): ReactNode {
  const a = s.audit;
  if (!who) return null;
  if (who.kind === 'account') return <><bdi>{who.displayName}</bdi> (<bdi>{who.email}</bdi>)</>;
  if (who.kind === 'deleted') return a.deleted;
  if (who.kind === 'operator') return fill(a.operator, { user: who.operator });
  const task = event.details.find(d => d.name === 'task')?.value;
  return task ? fill(a.systemTask, { task }) : a.system;
}

/** The event type in words, or as recorded when this screen does not know it (SI 3.1). */
export const eventWords = (s: SiteAdminCopy, type: string): ReactNode => s.audit.events[type] ?? <code>{type}</code>;

function AuditView({ s, locale }: { s: SiteAdminCopy; locale: Locale }) {
  const a = s.audit; const sa = superAdminCopy(locale); const zone = useOrganizationZone(locale);
  const [draft, setDraft] = useState<Draft>(EMPTY); const [problems, setProblems] = useState<Partial<Record<keyof Draft, string>>>({}); const focusFirst = useFocusFirst(problems);
  const [searched, setSearched] = useState<AuditFilters>({});
  const [events, setEvents] = useState<AuditEvent[] | null>(null); const [next, setNext] = useState<string | null>(null);
  const [summary, setSummary] = useState(''); const [shown, setShown] = useState(0);
  const { busy, run } = useChange(); const said = useSaid();
  const summaryLine = useRef<HTMLParagraphElement>(null); const firstNew = useRef<number | null>(null);
  useEffect(() => { if (shown) summaryLine.current?.focus(); }, [shown]);
  useEffect(() => {
    const id = firstNew.current; firstNew.current = null;
    if (id !== null) document.getElementById(`audit-${id}-open`)?.focus();
  }, [events]);

  const describe = (count: number) => count === 0 ? a.none : count === 1 ? a.foundOne : fill(a.found, { n: String(count) });
  /** A first page: a recorded search (SI 3.4). `asked` moves focus to what was found. */
  const search = useCallback(async (filters: AuditFilters, asked: boolean, note = '') => {
    const outcome = await run(token => siteAdmin.searchAudit(filters, null, token, locale));
    if (!outcome.ok) { said.say(errorWords(s, locale, outcome.error), 'error', 'results'); return; }
    said.clear(); setSearched(filters); setEvents(outcome.value.events); setNext(outcome.value.next);
    setSummary((note ? note + ' ' : '') + describe(outcome.value.events.length));
    if (asked) setShown(n => n + 1);
  }, [locale, s]);
  const first = useRef(true);
  useEffect(() => { if (first.current) { first.current = false; void search({}, false); } }, [search]);

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const found: Partial<Record<keyof Draft, string>> = {};
    if (draft.from && !DAY.test(draft.from)) found.from = a.dayInvalid;
    if (draft.to && !DAY.test(draft.to)) found.to = a.dayInvalid;
    if (!found.from && !found.to && draft.from && draft.to && draft.from > draft.to) found.from = a.fromAfterTo;
    const person = addressAsTyped(draft.person);
    if (person && !isEmailAddress(person)) found.person = a.personInvalid;
    setProblems(found);
    if (Object.keys(found).length) { focusFirst(Object.keys(found).map(key => 'audit-' + key)); return; }
    void search(filtersOf(draft), true);
  }
  function clear() { setDraft(EMPTY); setProblems({}); void search({}, true); }

  async function older() {
    if (!next) return;
    const outcome = await run(token => siteAdmin.searchAudit(searched, next, token, locale));
    if (outcome.ok) {
      firstNew.current = outcome.value.events[0]?.id ?? null;
      setEvents(current => [...(current ?? []), ...outcome.value.events]); setNext(outcome.value.next);
      return;
    }
    // A cursor the server does not take (SI 3.1): start the search again, with the same filters.
    if (outcome.error.status === 400 && outcome.error.fields.some(f => f.name === 'before')) { void search(searched, true, a.restarted); return; }
    said.say(errorWords(s, locale, outcome.error), 'error', 'results');
  }

  const field = (key: keyof Draft) => ({
    id: 'audit-' + key, name: key, value: draft[key],
    'aria-invalid': problems[key] ? true : undefined,
    'aria-describedby': [problems[key] ? `audit-${key}-error` : null, key === 'from' || key === 'to' ? 'audit-days' : key === 'person' ? 'audit-person-hint' : null].filter(Boolean).join(' ') || undefined,
    onChange: (e: { target: { value: string } }) => setDraft(d => ({ ...d, [key]: e.target.value })),
  });
  const error = (key: keyof Draft) => problems[key] ? <p className="identity-field-error" id={`audit-${key}-error`}>{problems[key]}</p> : null;

  return <>
    <p><Link to="/admin">{sa.back}</Link></p>
    <h1>{a.title}</h1>
    <p>{a.intro}</p>
    <form className="staff-card audit-filters" onSubmit={submit} noValidate role="search" aria-labelledby="audit-filters-title">
      <h2 id="audit-filters-title">{a.filters}</h2>
      <fieldset disabled={busy}>
        <legend className="screen-reader-only">{a.filters}</legend>
        <div className="audit-days">
          <div className="identity-field"><label htmlFor="audit-from">{a.from}</label><input type="date" {...field('from')} />{error('from')}</div>
          <div className="identity-field"><label htmlFor="audit-to">{a.to}</label><input type="date" {...field('to')} />{error('to')}</div>
        </div>
        <small id="audit-days" className="sa-hint">{fill(a.days, { zone: zone ?? '…' })}</small>
        <div className="identity-field"><label htmlFor="audit-kind">{a.kind}</label>
          <select {...field('kind')}><option value="">{a.anyKind}</option>{KINDS.map(kind => <option key={kind} value={kind}>{a.kinds[kind]}</option>)}</select></div>
        <div className="identity-field"><label htmlFor="audit-person">{a.person}</label>
          <input type="text" inputMode="email" autoComplete="off" spellCheck={false} autoCapitalize="none" dir="ltr" {...field('person')} />
          <small id="audit-person-hint">{a.personHint}</small>{error('person')}</div>
        <div className="identity-field"><label htmlFor="audit-outcome">{a.outcome}</label>
          <select {...field('outcome')}><option value="">{a.anyOutcome}</option>{OUTCOMES.map(o => <option key={o} value={o}>{a.outcomes[o]}</option>)}</select></div>
        <p className="donation-search-actions"><button type="submit" className="identity-primary">{busy ? a.busy : a.search}</button>
          <button type="button" className="donation-secondary" onClick={clear}>{a.clear}</button></p>
      </fieldset>
    </form>
    <section className="audit-results" aria-labelledby="audit-results-title">
      <h2 id="audit-results-title" className="screen-reader-only">{a.title}</h2>
      {said.show('results')}
      {events && <p ref={summaryLine} tabIndex={-1} role="status">{summary}{zone ? ' ' + fill(a.times, { zone }) : ''}</p>}
      {events && events.length > 0 && <ol className="audit-list">{events.map(event => <EventLine key={event.id} event={event} s={s} locale={locale} zone={zone} />)}</ol>}
      {events && next && <p><button type="button" className="donation-secondary" disabled={busy} onClick={() => void older()}>{busy ? a.busy : a.more}</button></p>}
      {events && events.length > 0 && !next && <p className="sa-hint">{a.noMore}</p>}
    </section>
  </>;
}

function EventLine({ event, s, locale, zone }: { event: AuditEvent; s: SiteAdminCopy; locale: Locale; zone: string | undefined }) {
  const a = s.audit;
  const [open, setOpen] = useState(false);
  const [detail, setDetail] = useState<AuditEventDetail | null>(null); const [problem, setProblem] = useState<SiteAdminError | null>(null);
  const reading = useRef(false);
  function toggle() {
    const opening = !open;
    setOpen(opening);
    // Read only when the line is opened, and once per line: each reading is recorded (SI 3.3, B4).
    // A first read that failed is tried again on the next opening, never on closing.
    if (!opening || detail || reading.current) return;
    reading.current = true; setProblem(null);
    siteAdmin.auditEvent(event.id, locale).then(setDetail, caught => setProblem(caught as SiteAdminError)).finally(() => { reading.current = false; });
  }
  const target = personWords(s, event.target, event);
  return <li className="audit-line">
    <p className="audit-head"><span>{zonedTime(event.occurredAt, locale, zone)}</span> <strong>{eventWords(s, event.type)}</strong> <span className={'audit-outcome audit-' + event.outcome}>{a.outcomes[event.outcome]}</span></p>
    <p className="sa-hint">{a.who}{colon(locale)}{personWords(s, event.actor, event)}{target && <>. {a.about}{colon(locale)}{target}</>}</p>
    <p><button type="button" id={`audit-${event.id}-open`} className="donation-secondary" aria-expanded={open} aria-controls={`audit-${event.id}-details`}
      aria-label={fill(a.detailsLabel, { id: String(event.id) })} onClick={toggle}>{a.details}</button></p>
    <div id={`audit-${event.id}-details`} hidden={!open}>
      {open && !detail && !problem && <p role="status">{a.reading}</p>}
      {open && problem && <p className="identity-error" role="alert">{errorWords(s, locale, problem)}</p>}
      {open && detail && <dl className="sa-facts audit-detail">
        <div><dt>{a.number}</dt><dd>{detail.id}</dd></div>
        <div><dt>{a.type}</dt><dd><code>{detail.type}</code></dd></div>
        <div><dt>{a.kindLabel}</dt><dd>{a.kinds[detail.kind] ?? detail.kind}</dd></div>
        <div><dt>{a.when}</dt><dd>{zonedTime(detail.occurredAt, locale, zone, true)}</dd></div>
        <div><dt>{a.who}</dt><dd>{personWords(s, detail.actor, detail)}</dd></div>
        {detail.target && <div><dt>{a.about}</dt><dd>{personWords(s, detail.target, detail)}</dd></div>}
        <div><dt>{a.outcomeLabel}</dt><dd>{a.outcomes[detail.outcome] ?? detail.outcome}</dd></div>
        <div><dt>{a.clientAddress}</dt><dd>{detail.clientAddress ? <bdi className="donation-value">{detail.clientAddress}</bdi> : a.noneRecorded}</dd></div>
        <div><dt>{a.requestId}</dt><dd>{detail.requestId ? <code>{detail.requestId}</code> : a.noneRecorded}</dd></div>
        <div><dt>{a.recorded}</dt><dd>{detail.details.length === 0 ? a.noDetails
          : <dl className="audit-values">{detail.details.map((d, i) => <div key={i}><dt><code>{d.name}</code></dt><dd><bdi>{d.value}</bdi></dd></div>)}</dl>}</dd></div>
      </dl>}
    </div>
  </li>;
}
