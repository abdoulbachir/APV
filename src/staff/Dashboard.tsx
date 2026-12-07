// The staff dashboard: where staff land after signing in, with what they can do today. Each section
// appears only with the permission it needs; the server checks every request again. Payment methods
// and staff are the super administrator's (contract/super-administration.md 8), and so are the categories,
// the audit log and the contact messages (contract/site-administration.md 10).
import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { donationAdmin } from '../api/donation-admin-client';
import type { Locale } from '../api/public-types';
import { Guard } from '../identity/IdentityPages';
import { useI18n } from '../i18n/I18nContext';
import '../donations/donations.css';
import './staff.css';
import { typeset } from '../i18n/typography';
import { superAdminCopy } from './super-admin-copy';
import { siteAdmin } from '../api/site-admin-client';
import { siteAdminCopy, type SiteAdminCopy } from './site-admin-copy';

const copy = {
  en: {
    title: 'Dashboard', eyebrow: 'Staff', hello: 'Signed in as {name}.',
    gifts: 'Gifts', waiting: '{count} waiting to be verified', waitingUnknown: 'The number waiting could not be read.', review: 'Review gifts', enter: 'Record a gift by hand',
    team: 'Team', teamBody: 'The people shown on the About page.', manageTeam: 'Manage the team',
    cases: 'Cases', casesBody: 'Write cases and follow them from review to delivery.', manageCases: 'Manage cases', fundMoney: 'The general fund’s money',
    rates: 'Exchange rates', ratesBody: 'How many FCFA a dollar and a euro count for.', setRates: 'Set the rates',
    account: 'Your account', myAccount: 'My account', password: 'Change password',
  },
  fr: typeset({
    title: 'Tableau de bord', eyebrow: 'Espace équipe', hello: 'Connecté en tant que {name}.',
    gifts: 'Dons', waiting: '{count} en attente de vérification', waitingUnknown: 'Impossible d’afficher le nombre de dons en attente.', review: 'Vérifier les dons', enter: 'Saisir un don manuellement',
    team: 'Équipe', teamBody: 'Les personnes présentées sur la page À propos.', manageTeam: 'Gérer l’équipe',
    cases: 'Cas', casesBody: 'Rédiger les cas et les suivre de la relecture à la remise de l’aide.', manageCases: 'Gérer les cas', fundMoney: 'L’argent du fonds général',
    rates: 'Taux de change', ratesBody: 'Combien de FCFA valent un dollar et un euro.', setRates: 'Fixer les taux',
    account: 'Votre compte', myAccount: 'Mon compte', password: 'Modifier le mot de passe',
  }),
} satisfies Record<Locale, Record<string, string>>;

function Waiting({ locale, c }: { locale: Locale; c: typeof copy.en }) {
  const [count, setCount] = useState<number | null | 'error'>(null);
  useEffect(() => {
    let alive = true;
    donationAdmin.list({ status: 'reported' }, locale).then(page => { if (alive) setCount(page.pendingCount); }, () => { if (alive) setCount('error'); });
    return () => { alive = false; };
  }, [locale]);
  if (count === null) return <p role="status">…</p>;
  if (count === 'error') return <p>{c.waitingUnknown}</p>;
  return <p className="staff-count"><strong>{count}</strong> {c.waiting.replace('{count} ', '')}</p>;
}

/** How many contact messages are open (SI 10). */
function OpenMessages({ locale, s }: { locale: Locale; s: SiteAdminCopy }) {
  const [count, setCount] = useState<number | null | 'error'>(null);
  useEffect(() => {
    let alive = true;
    siteAdmin.messages('open', null, locale).then(page => { if (alive) setCount(page.counts.open); }, () => { if (alive) setCount('error'); });
    return () => { alive = false; };
  }, [locale]);
  if (count === null) return <p role="status">…</p>;
  if (count === 'error') return <p>{s.dashboard.openUnknown}</p>;
  return <p className="staff-count"><strong>{count}</strong> {count === 1 ? s.dashboard.openOne : s.dashboard.openMany}</p>;
}

export function DashboardPage() {
  const { locale } = useI18n(); const c = copy[locale]; const sa = superAdminCopy(locale); const sd = siteAdminCopy(locale).dashboard;
  useEffect(() => { document.title = c.title; }, [c]);
  return <Guard allowed={['authenticated']}>{account => account && <section className="donation-admin-panel staff-dashboard">
    <p className="identity-eyebrow">{c.eyebrow}</p>
    <h1>{c.title}</h1>
    <p>{c.hello.replace('{name}', account.displayName)}</p>
    <div className="staff-grid">
      {account.permissions.includes('donations.confirm') && <section className="staff-card"><h2>{c.gifts}</h2>
        <Waiting locale={locale} c={c} />
        <p className="staff-actions"><Link className="identity-primary" to="/admin/donations">{c.review}</Link><Link to="/admin/donations/new">{c.enter}</Link></p></section>}
      {account.permissions.includes('cases.manage') && <section className="staff-card"><h2>{c.cases}</h2><p>{c.casesBody}</p>
        <p className="staff-actions"><Link className="identity-primary" to="/admin/cases">{c.manageCases}</Link>{account.permissions.includes('funds.transfer') && <Link to="/admin/cases/FUND/money">{c.fundMoney}</Link>}</p></section>}
      {account.permissions.includes('exchange_rates.manage') && <section className="staff-card"><h2>{c.rates}</h2><p>{c.ratesBody}</p>
        <p className="staff-actions"><Link className="identity-primary" to="/admin/exchange-rates">{c.setRates}</Link></p></section>}
      {account.permissions.includes('payment_methods.manage') && <section className="staff-card"><h2>{sa.methods.title}</h2><p>{sa.methods.card}</p>
        <p className="staff-actions"><Link className="identity-primary" to="/admin/payment-methods">{sa.methods.manage}</Link></p></section>}
      {account.permissions.includes('staff.manage') && <section className="staff-card"><h2>{sa.staff.title}</h2><p>{sa.staff.card}</p>
        <p className="staff-actions"><Link className="identity-primary" to="/admin/staff">{sa.staff.manage}</Link></p></section>}
      {account.permissions.includes('contact_messages.read') && <section className="staff-card"><h2>{sd.messages}</h2>
        <OpenMessages locale={locale} s={siteAdminCopy(locale)} />
        <p className="staff-actions"><Link className="identity-primary" to="/admin/messages">{sd.readMessages}</Link></p></section>}
      {account.permissions.includes('categories.manage') && <section className="staff-card"><h2>{sd.categories}</h2><p>{sd.categoriesBody}</p>
        <p className="staff-actions"><Link className="identity-primary" to="/admin/categories">{sd.manageCategories}</Link></p></section>}
      {account.permissions.includes('audit.read') && <section className="staff-card"><h2>{sd.audit}</h2><p>{sd.auditBody}</p>
        <p className="staff-actions"><Link className="identity-primary" to="/admin/audit">{sd.readAudit}</Link></p></section>}
      {account.permissions.includes('team.manage') && <section className="staff-card"><h2>{c.team}</h2><p>{c.teamBody}</p>
        <p className="staff-actions"><Link className="identity-primary" to="/admin/team">{c.manageTeam}</Link></p></section>}
      <section className="staff-card"><h2>{c.account}</h2>
        <p className="staff-actions"><Link to="/account">{c.myAccount}</Link><Link to="/account/password">{c.password}</Link></p></section>
    </div>
  </section>}</Guard>;
}
