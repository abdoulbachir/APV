// Contact messages (contract/site-administration.md 5 and 10): open messages by default, answered or all
// on request, newest first, 50 at a time, with the counts. Each message shows its topic, name, address
// (a mailto: link), gift reference, language, signed-in account and text with its line breaks; it can
// be marked answered or open, or deleted after a confirmation. No re-check (SI 1). Reading is not
// recorded. After a 404, a 409 or a lost answer the list is read again. Needs contact_messages.read.
import { useCallback, useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import type { Locale } from '../api/public-types';
import { siteAdmin, type ContactMessage, type ContactPage, type MessageState, type SiteAdminError } from '../api/site-admin-client';
import { useOrganizationZone } from '../forms/dates';
import { useI18n } from '../i18n/I18nContext';
import { superAdminCopy } from './super-admin-copy';
import { useChange } from './super-admin-shared';
import { siteAdminCopy, type SiteAdminCopy } from './site-admin-copy';
import { errorWords, fill, readAgain, SiteAdmin, useSaid, zonedTime } from './site-admin-shared';
import '../donations/donations.css';
import './staff.css';

const STATES: MessageState[] = ['open', 'answered', 'all'];

export function MessagesPage() {
  const { locale } = useI18n(); const s = siteAdminCopy(locale);
  useEffect(() => { document.title = s.messages.title; }, [s]);
  return <SiteAdmin permission="contact_messages.read" s={s} locale={locale}><MessageView s={s} locale={locale} /></SiteAdmin>;
}

/** A mailto: link for an address, each part percent-encoded (RFC 6068). */
const mailto = (email: string) => {
  const at = email.lastIndexOf('@');
  return 'mailto:' + encodeURIComponent(email.slice(0, at)) + '@' + encodeURIComponent(email.slice(at + 1));
};
const belongs = (message: ContactMessage, state: MessageState) => state === 'all' || (state === 'answered') === !!message.answeredAt;

function MessageView({ s, locale }: { s: SiteAdminCopy; locale: Locale }) {
  const m = s.messages; const sa = superAdminCopy(locale); const zone = useOrganizationZone(locale);
  const [state, setState] = useState<MessageState>('open');
  const [page, setPage] = useState<ContactPage | null>(null); const [failed, setFailed] = useState(false);
  const [deleting, setDeleting] = useState<string | null>(null);
  const { busy, run } = useChange(); const said = useSaid();
  const firstNew = useRef<string | null>(null);
  // "Keep it" goes back to the message's Delete button, once it is shown again.
  const backTo = useRef<string | null>(null);
  useEffect(() => { const id = backTo.current; backTo.current = null; if (id) document.getElementById(id)?.focus(); }, [deleting]);
  const load = useCallback((which: MessageState) => siteAdmin.messages(which, null, locale)
    .then(value => { setPage(value); setFailed(false); }, () => setFailed(true)), [locale]);
  useEffect(() => { void load(state); }, [load, state]);
  useEffect(() => {
    const id = firstNew.current; firstNew.current = null;
    if (id) document.getElementById(`message-${id}`)?.focus();
  }, [page]);

  function refused(error: SiteAdminError, where: string) {
    said.say(errorWords(s, locale, error), 'error', where);
    if (readAgain(error)) void load(state);
  }
  /** A change that applied: the message is replaced, or leaves this list, and the counts follow. */
  function applied(previous: ContactMessage, now: ContactMessage | null) {
    setPage(current => {
      if (!current) return current;
      const counts = { ...current.counts };
      if (previous.answeredAt) counts.answered--; else counts.open--;
      if (now) { if (now.answeredAt) counts.answered++; else counts.open++; }
      const messages = now && belongs(now, state) ? current.messages.map(x => x.id === now.id ? now : x) : current.messages.filter(x => x.id !== previous.id);
      return { ...current, messages, counts: { open: Math.max(0, counts.open), answered: Math.max(0, counts.answered) } };
    });
  }

  async function mark(message: ContactMessage, answered: boolean) {
    said.clear();
    const outcome = await run(token => siteAdmin.setAnswered(message.id, answered, token, locale));
    // When the page is read again the message may leave the view, and its card with it: the line then
    // goes at the top, where it stays and takes focus (as remove() does).
    if (!outcome.ok) { refused(outcome.error, readAgain(outcome.error) ? 'top' : message.id); return; }
    const stays = belongs(outcome.value, state);
    applied(message, outcome.value);
    said.say(fill(answered ? m.markedAnswered : m.markedOpen, { name: message.name }), 'ok', stays ? message.id : 'top');
  }
  async function remove(message: ContactMessage) {
    said.clear();
    const outcome = await run(token => siteAdmin.deleteMessage(message.id, token, locale));
    setDeleting(null);
    if (!outcome.ok) { refused(outcome.error, readAgain(outcome.error) ? 'top' : message.id); return; }
    applied(message, null);
    said.say(fill(m.deleted, { name: message.name }), 'ok', 'top');
  }
  async function older() {
    if (!page?.next) return;
    const before = page.next;
    const outcome = await run(() => siteAdmin.messages(state, before, locale));
    if (!outcome.ok) { said.say(errorWords(s, locale, outcome.error), 'error', 'top'); return; }
    firstNew.current = outcome.value.messages[0]?.id ?? null;
    setPage(current => current && { ...outcome.value, messages: [...current.messages, ...outcome.value.messages] });
  }

  return <>
    <p><Link to="/admin">{sa.back}</Link></p>
    <h1>{m.title}</h1>
    <p>{m.intro}</p>
    {!page && failed && <p className="identity-error" role="alert">{sa.unread}</p>}
    {page && <p className="staff-count">{fill(m.counts, { open: String(page.counts.open), answered: String(page.counts.answered) })}</p>}
    <div className="staff-actions" role="group" aria-label={m.show}>
      {STATES.map(which => <button key={which} type="button" className={which === state ? 'identity-primary' : 'donation-secondary'} aria-pressed={which === state}
        onClick={() => { said.clear(); setDeleting(null); setState(which); }}>
        {which === 'all' ? m.all : fill(which === 'open' ? m.open : m.answered, { n: page ? String(page.counts[which]) : '…' })}</button>)}
    </div>
    {said.show('top')}
    {page && page.messages.length === 0 && <p>{m.none[state]}</p>}
    {page && page.messages.length > 0 && <ol className="staff-grid sa-messages">{page.messages.map(message => {
      const topic = m.topics[message.topic] ?? message.topic;
      return <li key={message.id} className="staff-card">
        <h2 id={`message-${message.id}`} tabIndex={-1}>{fill(m.title2, { topic, name: '\u2068' + message.name + '\u2069' })}</h2>
        <dl className="sa-facts">
          <div><dt>{m.received}</dt><dd>{zonedTime(message.receivedAt, locale, zone)}</dd></div>
          <div><dt>{m.from}</dt><dd><bdi>{message.name}</bdi></dd></div>
          <div><dt>{m.address}</dt><dd><a href={mailto(message.email)} dir="ltr">{message.email}</a></dd></div>
          {message.giftReference && <div><dt>{m.reference}</dt><dd><code>{message.giftReference}</code></dd></div>}
          <div><dt>{m.language}</dt><dd>{m.languages[message.locale] ?? message.locale}</dd></div>
          <div><dt>{m.account}</dt><dd>{!message.account ? m.notSignedIn : message.account.kind === 'deleted' ? m.deletedAccount
            : <><bdi>{message.account.displayName}</bdi> (<bdi>{message.account.email}</bdi>)</>}</dd></div>
          <div><dt>{m.state}</dt><dd>{message.answeredAt ? fill(m.stateAnswered, { date: zonedTime(message.answeredAt, locale, zone), who: message.answeredBy ?? '?' }) : m.stateOpen}</dd></div>
          <div><dt>{m.expires}</dt><dd>{zonedTime(message.expiresAt, locale, zone)}</dd></div>
        </dl>
        <div><p><strong>{m.message}</strong></p><p className="sa-pre sa-message" dir="auto" lang={message.locale}>{message.message}</p></div>
        {deleting !== message.id && <p className="staff-actions">
          <button type="button" className="donation-secondary" disabled={busy} aria-label={fill(message.answeredAt ? m.markOpenLabel : m.markAnsweredLabel, { name: message.name })}
            onClick={() => void mark(message, !message.answeredAt)}>{message.answeredAt ? m.markOpen : m.markAnswered}</button>
          <button type="button" id={`message-${message.id}-delete`} className="donation-secondary" disabled={busy} aria-label={fill(m.deleteLabel, { name: message.name })}
            onClick={() => { said.clear(); setDeleting(message.id); }}>{m.delete}</button>
        </p>}
        {deleting === message.id && <Confirm text={fill(m.confirmDelete, { name: message.name })} confirm={m.confirm} keep={m.keep} busy={busy} busyText={m.busy}
          onConfirm={() => void remove(message)} onKeep={() => { backTo.current = `message-${message.id}-delete`; setDeleting(null); }} />}
        {said.show(message.id)}
      </li>;
    })}</ol>}
    {page?.next && <p><button type="button" className="donation-secondary" disabled={busy} onClick={() => void older()}>{busy ? m.busy : m.more}</button></p>}
  </>;
}

/** The confirmation before deleting (SI 10): it takes focus, and "Keep it" goes back. */
function Confirm({ text, confirm, keep, busy, busyText, onConfirm, onKeep }: { text: string; confirm: string; keep: string; busy: boolean; busyText: string; onConfirm: () => void; onKeep: () => void }) {
  const line = useRef<HTMLParagraphElement>(null);
  useEffect(() => { line.current?.focus(); }, []);
  return <div className="donation-summary" role="group">
    <p ref={line} tabIndex={-1}><strong>{text}</strong></p>
    <p className="donation-search-actions"><button type="button" className="identity-primary" disabled={busy} onClick={onConfirm}>{busy ? busyText : confirm}</button>
      <button type="button" className="donation-secondary" disabled={busy} onClick={onKeep}>{keep}</button></p>
  </div>;
}
