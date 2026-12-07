// The contact form (contract/site-administration.md 4 and 10), above the address and advice of the
// contact page. Anyone can send it, signed in or not; a signed-in person finds their display name and
// address filled in and may change both. `?topic=giving` (the giving page's "Other") chooses the
// topic. Each field is checked here as the server does (the server stays the authority, SI 6.1): a
// card number or a whole tracking code is never sent. The hidden field `website` (SI 4.4) is not seen,
// not reachable by the keyboard and not offered to screen readers. Nothing is ever sent to the
// address typed here (SI 4.6): the confirmation on this page is the only acknowledgement.
import { useEffect, useRef, useState, useSyncExternalStore, type FormEvent } from 'react';
import { useSearchParams } from 'react-router-dom';
import { APP_CONFIG } from '../config';
import { createIdentityClient, readIdentitySession } from '../api/identity-client';
import { donations } from '../api/donation-client';
import { siteAdmin, type ContactRequest, type ContactTopic, type SiteAdminError } from '../api/site-admin-client';
import { ErrorSummary, FieldError, invalidProps, looksLikeCardNumber, noProblems, type FieldErrors, type Problems } from '../forms/FieldErrors';
import { breaksNameRule, containsCardNumber, containsTrackingCode, CONTROL_BUT_LINE_BREAK, GIFT_REFERENCE, addressAsTyped, isEmailAddress, length } from '../forms/text-rules';
import { readSignedIn, subscribeSignedIn } from '../identity/signed-in-signal';
import { useI18n } from '../i18n/I18nContext';
import { siteCopy } from './site-copy';

const TOPICS: ContactTopic[] = ['gift', 'case', 'giving', 'other'];
const isTopic = (value: string | null): value is ContactTopic => !!value && (TOPICS as string[]).includes(value);
type Fields = { name: string; email: string; topic: string; reference: string; message: string; website: string };
const FIELD_IDS: Record<string, string> = { name: 'contact-name', email: 'contact-email', topic: 'contact-topic', giftReference: 'contact-reference', message: 'contact-message' };

let identity: ReturnType<typeof createIdentityClient> | null = null;

export function ContactForm() {
  const { locale } = useI18n(); const f = siteCopy(locale).contact.form;
  const [params] = useSearchParams();
  const asked = params.get('topic');
  const initialTopic = isTopic(asked) ? asked : '';
  const [account, setAccount] = useState<{ name: string; email: string } | null>(null);
  const blank = (): Fields => ({ name: account?.name ?? '', email: account?.email ?? '', topic: initialTopic, reference: '', message: '', website: '' });
  const [fields, setFields] = useState<Fields>(blank);
  const [problems, setProblems] = useState<Problems>(noProblems);
  const [busy, setBusy] = useState(false); const sending = useRef(false);
  const [sent, setSent] = useState(0); const sentLine = useRef<HTMLParagraphElement>(null);
  useEffect(() => { if (sent) sentLine.current?.focus(); }, [sent]);

  // The topic follows the address (?topic=giving) when it changes while the page is open.
  useEffect(() => { if (initialTopic) setFields(current => ({ ...current, topic: initialTopic })); }, [initialTopic]);

  // Signed in (the header's fact): read the account once, and fill in what is still empty.
  const signedIn = useSyncExternalStore(subscribeSignedIn, readSignedIn, readSignedIn);
  useEffect(() => {
    if (!signedIn || account || APP_CONFIG.apiMode !== 'real') return;
    let alive = true;
    identity ??= createIdentityClient();
    readIdentitySession(identity, locale).then(session => {
      if (!alive || session.status !== 'authenticated') return;
      const known = { name: session.account.displayName, email: session.account.email };
      setAccount(known);
      setFields(current => ({ ...current, name: current.name || known.name, email: current.email || known.email }));
    }, () => undefined);
    return () => { alive = false; };
  }, [signedIn, account, locale]);

  // The form's token is read when the person first comes into the form, not on every visit of the
  // page (an ordinary visit needs no session); again after the server refused it.
  const token = useRef<Promise<string> | null>(null);
  const lease = () => {
    if (!token.current) { const reading = donations.token(locale); reading.catch(() => { token.current = null; }); token.current = reading; }
    return token.current;
  };

  const set = (key: keyof Fields) => (event: { target: { value: string } }) => setFields(current => ({ ...current, [key]: event.target.value }));
  const refuse = (found: FieldErrors, general: string | null = null) => setProblems(previous => ({ fields: found, general, shown: previous.shown + 1 }));

  /** The server's 400, field by field, in this form's words. */
  function wordsFor(name: string, code: string): string | null {
    switch (name) {
      case 'name': return code === 'card_number' ? f.nameCard : code === 'invalid_format' ? f.nameChars : f.nameInvalid;
      case 'email': return f.emailInvalid;
      case 'topic': return f.topicInvalid;
      case 'giftReference': return code === 'tracking_code' ? f.referenceWhole : f.referenceInvalid;
      case 'message': return code === 'too_short' ? f.messageShort : code === 'too_long' ? f.messageLong
        : code === 'card_number' ? `${f.messageCard} ${f.longNumber}` : code === 'tracking_code' ? `${f.messageCode} ${f.longNumber}` : f.messageChars;
      default: return null;
    }
  }

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (sending.current) return;
    const name = fields.name.normalize('NFC').trim();
    const email = addressAsTyped(fields.email);
    const reference = fields.reference.trim().toUpperCase();
    const message = fields.message.normalize('NFC').trim();
    const found: FieldErrors = {};
    if (length(name) < 1 || length(name) > 80) found['contact-name'] = f.nameInvalid;
    else if (breaksNameRule(name)) found['contact-name'] = f.nameChars;
    else if (looksLikeCardNumber(name)) found['contact-name'] = f.nameCard;
    if (!isEmailAddress(email)) found['contact-email'] = f.emailInvalid;
    if (!isTopic(fields.topic)) found['contact-topic'] = f.topicInvalid;
    if (reference && containsTrackingCode(reference)) found['contact-reference'] = f.referenceWhole;
    else if (reference && !GIFT_REFERENCE.test(reference)) found['contact-reference'] = f.referenceInvalid;
    if (CONTROL_BUT_LINE_BREAK.test(message)) found['contact-message'] = f.messageChars;
    else if (length(message) < 10) found['contact-message'] = f.messageShort;
    else if (length(message) > 2000) found['contact-message'] = f.messageLong;
    else if (containsCardNumber(message)) found['contact-message'] = `${f.messageCard} ${f.longNumber}`;
    else if (containsTrackingCode(message)) found['contact-message'] = `${f.messageCode} ${f.longNumber}`;
    setSent(0);
    if (Object.keys(found).length) { refuse(found); return; }

    const body: ContactRequest = {
      name, email, topic: fields.topic as ContactTopic, ...(reference ? { giftReference: reference } : {}), message,
      ...(fields.website ? { website: fields.website } : {}),
    };
    sending.current = true; setBusy(true);
    try {
      await siteAdmin.sendContact(body, await lease(), locale);
      setProblems(noProblems); setFields(blank()); setSent(n => n + 1);
    } catch (caught) {
      const error = caught as SiteAdminError;
      const status = typeof error?.status === 'number' ? error.status : 0;
      if (status === 400 && error.fields?.length) {
        const server: FieldErrors = {}; let general: string | null = null;
        for (const field of error.fields) {
          const words = wordsFor(field.name, field.code);
          if (words && FIELD_IDS[field.name]) server[FIELD_IDS[field.name]!] = words; else general = f.unknown;
        }
        refuse(server, Object.keys(server).length ? general : f.unknown);
      } else if (status === 429) refuse({}, f.tooMany);
      else if (status === 503) refuse({}, f.paused);
      else if (error?.code === 'csrf_invalid') { token.current = null; refuse({}, f.session); }
      else if (status === 0 || status >= 500) refuse({}, f.lost);
      else refuse({}, f.unknown);
    } finally { sending.current = false; setBusy(false); }
  }

  const labels = { 'contact-name': f.name, 'contact-email': f.email, 'contact-topic': f.topic, 'contact-reference': f.reference, 'contact-message': f.message };
  const p = problems.fields;
  return <section className="contact-form" aria-labelledby="contact-form-title">
    <h2 id="contact-form-title">{f.title}</h2>
    <p>{f.intro}</p>
    {sent > 0 && <p ref={sentLine} tabIndex={-1} className="donation-ok" role="status">{f.sent}</p>}
    <ErrorSummary problems={problems} title={f.problems} labels={labels} />
    <form onSubmit={submit} onFocus={() => { void lease().catch(() => undefined); }} noValidate>
      <div className="identity-field">
        <label htmlFor="contact-name">{f.name}</label>
        <input id="contact-name" name="name" autoComplete="name" value={fields.name} onChange={set('name')} {...invalidProps('contact-name', p)} />
        <FieldError id="contact-name" fields={p} />
      </div>
      <div className="identity-field">
        <label htmlFor="contact-email">{f.email}</label>
        <input id="contact-email" name="email" type="text" inputMode="email" autoComplete="email" spellCheck={false} autoCapitalize="none" dir="ltr" value={fields.email} onChange={set('email')}
          {...invalidProps('contact-email', p, 'contact-email-hint')} />
        <small id="contact-email-hint">{f.emailHint}</small>
        <FieldError id="contact-email" fields={p} />
      </div>
      <div className="identity-field">
        <label htmlFor="contact-topic">{f.topic}</label>
        <select id="contact-topic" name="topic" value={fields.topic} onChange={set('topic')} {...invalidProps('contact-topic', p)}>
          <option value="" disabled>{f.choose}</option>
          {TOPICS.map(topic => <option key={topic} value={topic}>{f.topics[topic]}</option>)}
        </select>
        <FieldError id="contact-topic" fields={p} />
      </div>
      <div className="identity-field">
        <label htmlFor="contact-reference">{f.reference}</label>
        <input id="contact-reference" name="giftReference" autoComplete="off" autoCapitalize="characters" spellCheck={false} dir="ltr" value={fields.reference} onChange={set('reference')}
          {...invalidProps('contact-reference', p, 'contact-reference-hint')} />
        <small id="contact-reference-hint">{f.referenceHint}</small>
        <FieldError id="contact-reference" fields={p} />
      </div>
      <div className="identity-field">
        <label htmlFor="contact-message">{f.message}</label>
        <textarea id="contact-message" name="message" rows={8} dir="auto" value={fields.message} onChange={set('message')} {...invalidProps('contact-message', p, 'contact-message-hint')} />
        <small id="contact-message-hint">{f.messageHint}</small>
        <FieldError id="contact-message" fields={p} />
      </div>
      {/* SI 4.4: for robots only. Out of sight, out of the keyboard's order and of the accessibility tree. */}
      <div className="contact-website" aria-hidden="true" {...{ inert: '' }}>
        <label htmlFor="contact-website">{f.website}</label>
        <input id="contact-website" name="website" type="text" tabIndex={-1} autoComplete="off" value={fields.website} onChange={set('website')} />
      </div>
      <p><button type="submit" className="identity-primary" disabled={busy}>{busy ? f.sending : f.send}</button></p>
    </form>
  </section>;
}
