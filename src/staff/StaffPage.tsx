// Staff (contract/super-administration.md 4 and 8): every staff account, super administrators
// first and without actions (they stay with the operator commands, D8). The actions offered come
// from the account's state alone (SA 4.2). An activation, reset or recovery link is shown once on
// this page (4.3), never stored, never emailed; the list is then read again (D15). Needs
// staff.manage; with email off, the page shows no changes (D16).
import { useCallback, useEffect, useRef, useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import type { Locale } from '../api/public-types';
import { superAdmin, type StaffAccount, type StaffCreate, type StaffLink, type StaffList } from '../api/super-admin-client';
import { useI18n } from '../i18n/I18nContext';
import { fill, Flow, formatTime, LinkPanel, SuperAdmin, Text, typed, useEmailOn } from './super-admin-shared';
import { superAdminCopy, type SuperAdminCopy } from './super-admin-copy';
import { breaksNameRule, length } from '../forms/text-rules';
import '../donations/donations.css';
import './staff.css';

const PERMISSION = 'staff.manage';
const EMAIL = /^[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?(\.[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?)+$/;
// The name rule (contract/site-administration.md 6.1): control characters, U+2028, U+2029, and the
// characters that change the direction of text or show as nothing; on the display name and the identity check.
type Shown = { link: StaffLink; name: string; email: string };
const cardHeading = (id: string) => `staff-${id}`;

export function StaffPage() {
  const { locale } = useI18n(); const c = superAdminCopy(locale);
  useEffect(() => { document.title = c.staff.title; }, [c]);
  return <SuperAdmin permission={PERMISSION} c={c}><StaffView c={c} locale={locale} /></SuperAdmin>;
}

function StaffView({ c, locale }: { c: SuperAdminCopy; locale: Locale }) {
  const [list, setList] = useState<StaffList | null>(null); const [failed, setFailed] = useState(false);
  const [shown, setShown] = useState<Shown | null>(null);
  const emailOn = useEmailOn(); const title = useRef<HTMLHeadingElement>(null);
  const load = useCallback(() => superAdmin.staff(locale).then(value => { setList(value); setFailed(false); }, () => setFailed(true)), [locale]);
  useEffect(() => { void load(); }, [load]);
  // A link answer carries the link alone: show it, then read the list for the account (D15).
  const linkDone = (account: StaffAccount) => (link: StaffLink | null) => { if (link) setShown({ link, name: account.displayName, email: account.email }); void load(); };
  // Closing the panel removes the button that has focus: focus goes to the heading of the card the link
  // was issued for (test 7.7, SA 8), found by email on the list as now read (a new account has no id
  // until then); the page's title if the list has not got it.
  const close = () => {
    const email = shown?.email.toLowerCase(); const account = list?.accounts.find(a => a.email.toLowerCase() === email);
    (account && document.getElementById(cardHeading(account.id)) || title.current)?.focus(); setShown(null);
  };
  return <>
    <p><Link to="/admin">{c.back}</Link></p>
    <h1 ref={title} tabIndex={-1}>{c.staff.title}</h1>
    <p>{c.staff.intro}</p>
    {emailOn === false && <p className="identity-notice" role="status">{c.emailOff}</p>}
    {shown && <LinkPanel shown={shown} c={c} locale={locale} onClose={close} />}
    {!list && failed && <p className="identity-error" role="alert">{c.unread}</p>}
    {list && emailOn && <section className="staff-card"><h2>{c.staff.add}</h2>
      <Flow<StaffCreate, StaffLink> label={c.staff.add} primary c={c}
        form={submit => <AddForm c={c} locale={locale} submit={submit} />}
        summary={v => fill(c.staff.addSummary, { name: v.displayName, email: v.email, disburse: v.canDisburse ? c.staff.addDisburse : '' })}
        send={(v, reauth, token) => superAdmin.createStaff(v, reauth, token, locale)}
        onDone={(link, added) => { if (link && added) setShown({ link, name: added.displayName, email: added.email }); void load(); }} /></section>}
    {list && <ul className="staff-grid sa-people">{list.accounts.map(account => <li key={account.id} className="staff-card">
      <Person account={account} c={c} locale={locale} />
      {account.role === 'super_admin'
        ? <p className="sa-hint">{c.staff.operatorOnly}</p>
        : emailOn && <Actions account={account} c={c} locale={locale} linkDone={linkDone(account)} reload={() => void load()} />}
    </li>)}</ul>}
  </>;
}

function Person({ account, c, locale }: { account: StaffAccount; c: SuperAdminCopy; locale: Locale }) {
  return <>
    <h2 id={cardHeading(account.id)} tabIndex={-1}>{account.displayName}</h2>
    <dl className="sa-facts">
      <div><dt>{c.staff.email}</dt><dd className="donation-value">{account.email}</dd></div>
      <div><dt>{c.staff.role}</dt><dd>{c.staff.roles[account.role]}</dd></div>
      <div><dt>{c.staff.state}</dt><dd>{c.staff.states[account.state]}</dd></div>
      {account.role === 'admin' && <div><dt>{c.staff.disburse}</dt><dd>{account.canDisburse ? c.yes : c.no}</dd></div>}
      {account.pendingLink && <div><dt>{c.staff.link}</dt><dd>{fill(c.staff.purposes[account.pendingLink.purpose]!, { time: formatTime(account.pendingLink.expiresAt, locale) })}</dd></div>}
    </dl>
  </>;
}

/** The actions an administrator's state allows (SA 4.5 to 4.8). */
function Actions({ account, c, locale, linkDone, reload }: { account: StaffAccount; c: SuperAdminCopy; locale: Locale; linkDone: (link: StaffLink | null) => void; reload: () => void }) {
  const name = account.displayName; const id = account.id;
  const s = c.staff;
  return <div className="sa-actions">
    {account.state === 'not_activated' && <Flow<true, StaffLink> label={s.activationLink} c={c} immediate
      summary={() => fill(s.activationSummary, { name })}
      send={(_, reauth, token) => superAdmin.activationLink(id, reauth, token, locale)} onDone={linkDone} />}
    {account.state === 'active' && <Flow<string, StaffLink> label={s.reset} c={c}
      form={submit => <IdentityForm id={id + '-reset'} c={c} submit={submit} />}
      summary={() => fill(s.resetSummary, { name })}
      send={(check, reauth, token) => superAdmin.passwordReset(id, check, reauth, token, locale)} onDone={linkDone} />}
    {account.state !== 'disabled' && <Flow<string, StaffLink> label={s.recovery} c={c}
      form={submit => <IdentityForm id={id + '-recovery'} c={c} submit={submit} />}
      summary={() => fill(s.recoverySummary, { name })}
      send={(check, reauth, token) => superAdmin.recovery(id, check, reauth, token, locale)} onDone={linkDone} />}
    {account.state !== 'disabled' && <Flow<boolean, StaffAccount> label={account.canDisburse ? s.stop : s.allow} c={c} immediate={!account.canDisburse}
      summary={allow => fill(allow ? s.allowSummary : s.stopSummary, { name })}
      send={(allow, reauth, token) => superAdmin.setCanDisburse(id, allow, reauth, token, locale)} onDone={reload} />}
    {account.state !== 'disabled'
      ? <Flow<true, StaffAccount> label={s.disable} c={c} immediate
        summary={() => fill(s.disableSummary, { name })}
        send={(_, reauth, token) => superAdmin.disable(id, reauth, token, locale)} onDone={reload} />
      : <Flow<true, StaffAccount> label={s.enable} c={c} immediate
        summary={() => fill(s.enableSummary, { name })}
        send={(_, reauth, token) => superAdmin.enable(id, reauth, token, locale)} onDone={reload} />}
  </div>;
}

function IdentityForm({ id, c, submit }: { id: string; c: SuperAdminCopy; submit: (value: string) => void }) {
  const [problem, setProblem] = useState<string | null>(null);
  function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const check = typed(new FormData(event.currentTarget), 'identityCheck');
    if (length(check) < 1 || length(check) > 200) { setProblem(c.staff.identityInvalid); return; }
    if (breaksNameRule(check)) { setProblem(c.chars); return; }
    setProblem(null); submit(check);
  }
  return <form onSubmit={onSubmit} noValidate>
    <Text id={'identity-' + id} name="identityCheck" label={c.staff.identityCheck} hint={c.staff.identityHint} max={200} problem={problem} />
    <button type="submit" className="identity-primary">{c.cont}</button>
  </form>;
}

function AddForm({ c, locale, submit }: { c: SuperAdminCopy; locale: Locale; submit: (value: StaffCreate) => void }) {
  const [problems, setProblems] = useState<Record<string, string>>({});
  function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); const data = new FormData(event.currentTarget);
    const email = typed(data, 'email'); const displayName = typed(data, 'displayName');
    const found: Record<string, string> = {};
    if (email.length < 6 || email.length > 254 || !EMAIL.test(email)) found.email = c.staff.emailInvalid;
    if (length(displayName) < 1 || length(displayName) > 80) found.displayName = c.staff.displayInvalid;
    else if (breaksNameRule(displayName)) found.displayName = c.chars;
    setProblems(found);
    if (Object.keys(found).length > 0) return;
    submit({ email, displayName, canDisburse: data.get('canDisburse') === 'on', locale: data.get('locale') === 'fr' ? 'fr' : 'en' });
  }
  return <form onSubmit={onSubmit} noValidate>
    <Text id="staff-new-email" name="email" type="email" inputMode="email" label={c.staff.emailLabel} max={254} problem={problems.email} />
    <Text id="staff-new-name" name="displayName" label={c.staff.displayName} max={80} problem={problems.displayName} />
    <div className="identity-field"><label htmlFor="staff-new-locale">{c.staff.language}</label>
      <select id="staff-new-locale" name="locale" defaultValue={locale}><option value="en" lang="en">English</option><option value="fr" lang="fr">Français</option></select></div>
    <div className="identity-field sa-check"><input id="staff-new-disburse" name="canDisburse" type="checkbox" /><label htmlFor="staff-new-disburse">{c.staff.canDisburse}</label></div>
    <button type="submit" className="identity-primary">{c.cont}</button>
  </form>;
}
