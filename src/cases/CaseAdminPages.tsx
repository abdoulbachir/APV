// Case administration screens (contract/case-administration.md): the list with what waits for
// review, writing a draft, one case with its review, consent, private record, pictures, gifts and
// delivery, updates and withdrawal, the featured cases and the fund text. Every text is placed as
// text with its direction isolated. No consent box is ever ticked for the person.
import { useEffect, useState, type FormEvent } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { caseAdmin, type StaffCaseState, type StaffCaseSummary } from '../api/case-admin-client';
import type { Account } from '../api/generated/identity-api';
import { useI18n } from '../i18n/I18nContext';
import { formatDate } from '../utils/format';
import { formatExact } from '../money/currency';
import { RequiredNote } from '../forms/Required';
import { caseCopy } from './copy';
import { CaseSections } from './CaseSections';
import { CaseTextForm, titleOf } from './CaseTextForm';
import { MoneyLink } from './MoneyPage';
import { moneyCopy } from './money-copy';
import { asError, Field, fill, Problem, problemsOf, Staff, textOf, useAction, useCase } from './shared';
import '../donations/donations.css';
import '../team/team.css';
import './cases.css';

const STATES: StaffCaseState[] = ['draft', 'in_review', 'active', 'funded', 'delivered', 'closed'];

// ---------------------------------------------------------------- list

export function CaseListPage() { return <Staff>{account => <CaseList account={account} />}</Staff>; }

function CaseList({ account }: { account: Account }) {
  const { locale } = useI18n(); const c = caseCopy(locale);
  const reviewer = account.permissions.includes('cases.review');
  const [state, setState] = useState<StaffCaseState | null>(null);
  const [items, setItems] = useState<StaffCaseSummary[] | null>(null);
  const [waiting, setWaiting] = useState<StaffCaseSummary[] | null>(null);
  const [error, setError] = useState<ReturnType<typeof asError> | null>(null);
  useEffect(() => { document.title = c.list.title; }, [c]);
  useEffect(() => {
    let alive = true; setItems(null); setError(null);
    caseAdmin.list(state, 1, locale).then(page => { if (alive) setItems(page.items); }, caught => { if (alive) setError(asError(caught)); });
    if (reviewer) caseAdmin.list('in_review', 1, locale).then(page => { if (alive) setWaiting(page.items); }, () => undefined);
    return () => { alive = false; };
  }, [state, locale, reviewer]);
  const row = (item: StaffCaseSummary) => <li key={item.code}>
    <div className="team-roster-main">
      <strong><Link to={`/admin/cases/${encodeURIComponent(item.code)}`}>{item.code}</Link> · <bdi>{titleOf(item.title, locale)}</bdi></strong>
      <small>{c.states[item.state]}{item.withdrawn ? ` · ${c.list.withdrawn}` : ''}{item.paused ? ` · ${c.list.paused}` : ''}{item.reviewFlag ? ` · ${c.list.flag}` : ''}
        {' · '}{item.author ? <>{c.list.author} <bdi>{item.author.displayName}</bdi></> : c.imported}
        {item.goal !== null ? ` · ${formatExact(Math.max(item.received, 0), 'XOF', locale)} / ${formatExact(item.goal, 'XOF', locale)}` : ''}</small>
    </div>
  </li>;
  return <section className="donation-admin-panel">
    <p className="identity-eyebrow"><Link to="/admin">{c.dashboard}</Link></p>
    <h1>{c.list.title}</h1><p>{c.list.intro}</p>
    <p className="team-buttons"><Link className="identity-primary team-link-button" to="/admin/cases/new">{c.list.add}</Link>
      <Link to="/admin/featured">{c.list.featured}</Link>{account.permissions.includes('fund.manage') && <Link to="/admin/fund">{c.list.fund}</Link>}</p>
    {reviewer && waiting && waiting.length > 0 && <section aria-labelledby="case-waiting"><h2 id="case-waiting">{c.list.waiting}</h2><ul className="team-roster">{waiting.map(row)}</ul></section>}
    <h2>{c.list.mine}</h2>
    <div className="identity-field case-filter"><label htmlFor="case-state">{c.list.filter}</label>
      <select id="case-state" value={state ?? ''} onChange={e => setState((e.target.value || null) as StaffCaseState | null)}>
        <option value="">{c.list.all}</option>{STATES.map(s => <option key={s} value={s}>{c.states[s]}</option>)}</select></div>
    <Problem error={error} />
    {!items && !error && <p>{c.loading}</p>}
    {items && items.length === 0 && <p>{c.list.none}</p>}
    {items && items.length > 0 && <ul className="team-roster">{items.map(row)}</ul>}
  </section>;
}

export function CaseNewPage() { return <Staff>{() => <NewCase />}</Staff>; }
function NewCase() {
  const { locale } = useI18n(); const c = caseCopy(locale); const navigate = useNavigate();
  useEffect(() => { document.title = c.form.newTitle; }, [c]);
  return <section className="donation-admin-panel">
    <p className="identity-eyebrow"><Link to="/admin/cases">{c.back}</Link></p>
    <h1>{c.form.newTitle}</h1>
    <CaseTextForm item={null} onSaved={item => navigate(`/admin/cases/${encodeURIComponent(item.code)}`, { replace: true })} />
  </section>;
}

// ---------------------------------------------------------------- one case

export function CaseOnePage() { return <Staff>{account => <OneCase account={account} />}</Staff>; }
function OneCase({ account }: { account: Account }) {
  const { code = '' } = useParams(); const { locale } = useI18n(); const c = caseCopy(locale);
  const { item, setItem, error, load } = useCase(code);
  useEffect(() => { if (item) document.title = `${item.code} · ${c.list.title}`; }, [item, c]);
  return <section className="donation-admin-panel">
    <p className="identity-eyebrow"><Link to="/admin/cases">{c.back}</Link></p>
    <Problem error={error} />
    {error && <button type="button" className="donation-secondary" onClick={() => void load()}>{c.retry}</button>}
    {!item && !error && <p>{c.loading}</p>}
    {item && <>
      <h1>{item.code} · <bdi>{titleOf(item.title, locale)}</bdi></h1>
      <p className="case-meta"><span className="case-state">{c.states[item.state]}</span>
        {' · '}{item.author ? <>{c.list.author} <bdi>{item.author.displayName}</bdi></> : c.imported}
        {item.withdrawnAt ? ` · ${fill(c.withdraw.isWithdrawn, { date: formatDate(item.withdrawnAt, locale, true) })}` : ''}</p>
      {(account.permissions.includes('disbursements.record') || account.permissions.includes('funds.transfer')) && ['active', 'funded', 'delivered', 'closed'].includes(item.state)
        && <MoneyLink code={item.code}>{moneyCopy(locale).open}</MoneyLink>}
      <CaseSections account={account} item={item} onChanged={setItem} reload={load} />
    </>}
  </section>;
}

// ---------------------------------------------------------------- featured

export function FeaturedPage() { return <Staff>{() => <Featured />}</Staff>; }
function Featured() {
  const { locale } = useI18n(); const c = caseCopy(locale);
  const { busy, error, run } = useAction();
  const [codes, setCodes] = useState<string[] | null>(null); const [saved, setSaved] = useState(false);
  useEffect(() => { document.title = c.featured.title; caseAdmin.featured(locale).then(setCodes, () => setCodes([])); }, [c, locale]);
  async function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); setSaved(false);
    const data = new FormData(event.currentTarget);
    const list = [0, 1, 2, 3].map(i => String(data.get('code' + i) ?? '').trim().toUpperCase()).filter(Boolean);
    const done = await run(token => caseAdmin.setFeatured(list, token, locale));
    if (done) { setCodes(done.value); setSaved(true); }
  }
  return <section className="donation-admin-panel">
    <p className="identity-eyebrow"><Link to="/admin/cases">{c.back}</Link></p>
    <h1>{c.featured.title}</h1><p>{c.featured.intro}</p>
    {!codes ? <p>{c.loading}</p> : <form className="donation-action" onSubmit={onSubmit}><fieldset disabled={busy}>
      <legend>{c.featured.title}</legend>
      {[0, 1, 2, 3].map(i => <Field key={i} name={'code' + i} label={fill(c.featured.code, { n: String(i + 1) })} hint={i === 0 ? c.featured.codeHint : null} initial={codes[i] ?? ''} problems={new Map()} options={{ max: 16 }} />)}
      <Problem error={error} />
      <button className="identity-primary" type="submit">{busy ? c.saving : c.featured.save}</button>
      <p role="status" className="donation-ok">{saved ? c.saved : ''}</p>
    </fieldset></form>}
  </section>;
}

// ---------------------------------------------------------------- fund

export function FundTextPage() { return <Staff permission="fund.manage">{() => <Fund />}</Staff>; }
function Fund() {
  const { locale } = useI18n(); const c = caseCopy(locale);
  const { busy, error, run } = useAction();
  const [text, setText] = useState<Awaited<ReturnType<typeof caseAdmin.fund>> | null>(null); const [saved, setSaved] = useState(false);
  useEffect(() => { document.title = c.fund.title; caseAdmin.fund(locale).then(setText, () => undefined); }, [c, locale]);
  async function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); setSaved(false);
    const data = new FormData(event.currentTarget); const t = (n: string) => textOf(data, n) ?? '';
    const body = { title: { en: t('title.en'), fr: t('title.fr') }, summary: { en: t('summary.en'), fr: t('summary.fr') }, story: { en: t('story.en'), fr: t('story.fr') } };
    const done = await run(token => caseAdmin.setFund(body, token, locale));
    if (done) { setText(done.value); setSaved(true); }
  }
  const problems = problemsOf(c, error);
  return <section className="donation-admin-panel">
    <p className="identity-eyebrow"><Link to="/admin/cases">{c.back}</Link></p>
    <h1>{c.fund.title}</h1><p>{c.fund.intro}</p>
    <MoneyLink code="FUND">{moneyCopy(locale).open}</MoneyLink>
    {!text ? <p>{c.loading}</p> : <form className="donation-action" onSubmit={onSubmit}><fieldset disabled={busy}>
      <legend>{c.fund.title}</legend><RequiredNote />
      {(['title', 'summary', 'story'] as const).flatMap(f => (['en', 'fr'] as const).map(l =>
        <Field key={`${f}.${l}`} name={`${f}.${l}`} label={c.fund[`${f}${l === 'en' ? 'En' : 'Fr'}` as 'titleEn']} initial={text[f][l]} problems={problems}
          options={{ required: true, lang: l, max: f === 'title' ? 90 : f === 'summary' ? 200 : 6000, rows: f === 'story' ? 8 : f === 'summary' ? 3 : undefined }} />))}
      <Problem error={error} />
      <button className="identity-primary" type="submit">{busy ? c.saving : c.fund.save}</button>
      <p role="status" className="donation-ok">{saved ? c.saved : ''}</p>
    </fieldset></form>}
  </section>;
}
