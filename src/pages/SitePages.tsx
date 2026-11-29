// The About and Contact pages: fixed content, no request to the server, no form.
import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { SITE_NAME } from '../config';
import { useI18n } from '../i18n/I18nContext';
import { CONTACT_EMAIL, MEMBERS, siteCopy, type Member } from './site-copy';
import './site-pages.css';

const initials = (name: string) => name.split(/\s+/).filter(Boolean).slice(0, 2).map(part => part[0]!.toUpperCase()).join('');

function MemberCard({ member }: { member: Member }) {
  const { locale } = useI18n(); const c = siteCopy(locale);
  return <li className="member-card">
    {member.photo
      ? <img className="member-photo" src={member.photo} alt={c.about.photoOf.replace('{name}', member.name)} width={160} height={160} loading="lazy" />
      : <span className="member-photo member-initials" aria-hidden="true">{initials(member.name)}</span>}
    <h3>{member.name}</h3>
    <p className="member-role">{member.role[locale]}</p>
    {member.bio && <p className="member-bio">{member.bio[locale]}</p>}
  </li>;
}

export function AboutPage() {
  const { locale } = useI18n(); const c = siteCopy(locale);
  useEffect(() => { document.title = `${c.about.title} — ${SITE_NAME}`; }, [c]);
  return <article className="site-page section-wrap">
    <header>
      <p className="eyebrow"><span />{c.about.eyebrow}</p>
      <h1>{c.about.title}</h1>
      <p className="site-page-lead">{c.about.lead}</p>
    </header>
    <section className="site-page-text">{c.about.body.map((paragraph, i) => <p key={i}>{paragraph}</p>)}</section>
    <section aria-labelledby="team-title">
      <h2 id="team-title">{c.about.team}</h2>
      <ul className="member-list">{MEMBERS.map(member => <MemberCard key={member.name} member={member} />)}</ul>
    </section>
    <p className="site-page-next">{c.about.contactLead} <Link to="/contact">{c.about.contactLink}</Link></p>
  </article>;
}

export function ContactPage() {
  const { locale } = useI18n(); const c = siteCopy(locale);
  const [copied, setCopied] = useState(false);
  useEffect(() => { document.title = `${c.contact.title} — ${SITE_NAME}`; }, [c]);
  return <article className="site-page section-wrap">
    <header>
      <p className="eyebrow"><span />{c.contact.eyebrow}</p>
      <h1>{c.contact.title}</h1>
      <p className="site-page-lead">{c.contact.lead}</p>
    </header>
    <section className="contact-card" aria-labelledby="contact-email">
      <h2 id="contact-email">{c.contact.emailLabel}</h2>
      <p><a className="contact-address" href={`mailto:${CONTACT_EMAIL}`}>{CONTACT_EMAIL}</a></p>
      <button type="button" className="action action-outline" onClick={async () => {
        try { await navigator.clipboard.writeText(CONTACT_EMAIL); setCopied(true); setTimeout(() => setCopied(false), 1500); } catch { /* the address is on the page */ }
      }}>{copied ? c.contact.copied : c.contact.copy}</button>
    </section>
    <section className="site-page-text">
      <h2>{c.contact.giftTitle}</h2><p>{c.contact.gift}</p>
      <h2>{c.contact.safetyTitle}</h2><p>{c.contact.safety}</p>
    </section>
    <p className="site-page-next"><Link to="/about">{c.contact.aboutLink}</Link></p>
  </article>;
}
