// The About and Contact pages. About reads the published team (GET /team). Contact has the contact form
// (contract/site-administration.md 4) above the address and advice.
import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { SITE_NAME } from '../config';
import { useI18n } from '../i18n/I18nContext';
import { imageSource } from '../api/media';
import { listTeam, type PublicMember } from '../api/team-client';
import { useAsync } from '../hooks/useAsync';
import { CONTACT_EMAIL, siteCopy } from './site-copy';
import { ContactForm } from './ContactForm';
import './site-pages.css';

const initials = (name: string) => name.split(/\s+/).filter(Boolean).slice(0, 2).map(part => [...part][0]!.toUpperCase()).join('');

// Every name and text is placed as text, with its direction isolated; the title and the short text
// are those of the page's language (contract/team-members.md, section 11).
function MemberCard({ member }: { member: PublicMember }) {
  const { locale } = useI18n();
  const source = member.photo ? imageSource(member.photo.url) : undefined;
  return <li className="member-card">
    {member.photo && source
      ? <img className="member-photo" src={source} alt={member.photo.alt[locale]} width={member.photo.width} height={member.photo.height} loading="lazy" />
      : <span className="member-photo member-initials" aria-hidden="true">{initials(member.name)}</span>}
    <h3><bdi>{member.name}</bdi></h3>
    <p className="member-role" lang={locale} dir="auto">{member.title[locale]}</p>
    {member.bio && <p className="member-bio" lang={locale} dir="auto">{member.bio[locale]}</p>}
  </li>;
}

export function AboutPage() {
  const { locale } = useI18n(); const c = siteCopy(locale);
  const team = useAsync(() => listTeam(locale), []);
  useEffect(() => { document.title = `${c.about.title} — ${SITE_NAME}`; }, [c]);
  const members = team.data?.members ?? [];
  return <article className="site-page section-wrap">
    <header>
      <p className="eyebrow"><span />{c.about.eyebrow}</p>
      <h1>{c.about.title}</h1>
      <p className="site-page-lead">{c.about.lead}</p>
    </header>
    <section className="site-page-text">{c.about.body.map((paragraph, i) => <p key={i}>{paragraph}</p>)}</section>
    {/* No team section when there is no published member, and no names written in the code. */}
    {members.length > 0 && <section aria-labelledby="team-title">
      <h2 id="team-title">{c.about.team}</h2>
      <ul className="member-list">{members.map((member, i) => <MemberCard key={i} member={member} />)}</ul>
    </section>}
    {team.error && <p role="alert">{c.about.teamUnavailable} <button type="button" className="action action-outline" onClick={team.retry}>{c.about.retry}</button></p>}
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
    <ContactForm />
    <section className="contact-card" aria-labelledby="contact-address-title">
      <h2 id="contact-address-title">{c.contact.emailLabel}</h2>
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
