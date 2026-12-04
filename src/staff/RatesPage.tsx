// The exchange rates (contract/currencies.md 3.2): the super administrator sets how many FCFA a
// dollar and a euro count for. A rate takes effect at once for what visitors see and for gifts
// confirmed afterwards; gifts already confirmed keep theirs. Nothing is sent on the first press: a
// summary in words, a warning for a change of more than 10 %, then "Yes". Needs exchange_rates.manage.
import { useEffect, useRef, useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { CaseAdminError } from '../api/case-admin-client';
import { currencies } from '../api/currency-client';
import { readToken } from '../api/donation-admin-client';
import type { Locale } from '../api/public-types';
import { Guard } from '../identity/IdentityPages';
import { useIdentitySession } from '../identity/SessionProvider';
import { useI18n } from '../i18n/I18nContext';
import { typeset } from '../i18n/typography';
import { rateIn, useCurrency } from '../money/CurrencyContext';
import { formatRate, oneUnit, rateChange, rateInBounds, rateMovesBeyond, sameRate, shortestRate } from '../money/currency';
import { formatDate } from '../utils/format';
import '../donations/donations.css';
import './staff.css';

const PERMISSION = 'exchange_rates.manage';
type Foreign = 'USD' | 'EUR';

const copy = {
  en: {
    title: 'Exchange rates', intro: 'How many FCFA one dollar and one euro count for. Visitors see case amounts converted at these rates, and a gift in dollars or euros is counted at the rate of the moment it is confirmed. Gifts already confirmed keep their rate.',
    names: { USD: 'US dollar', EUR: 'Euro' },
    current: 'Now: {one} = {rate}\u00a0FCFA, since {date}.', none: 'No rate yet: payment methods in this currency are not offered.',
    newRate: 'New rate, in FCFA for {one}', hint: 'From 100 to 10000, with at most four decimals: 600 or 655.957.',
    invalid: 'Write a rate from 100 to 10000\u00a0FCFA, with at most four decimals: 600 or 655.957.', same: 'This is already the rate.',
    review: 'Review before saving', summary: 'From now on, {one} counts as {rate}\u00a0FCFA. Gifts already confirmed keep their rate.',
    more: 'This is {n} % more than the current rate. Check it.', less: 'This is {n} % less than the current rate. Check it.',
    yes: 'Yes, set this rate', change: 'Change', saved: 'Saved: {one} = {rate}\u00a0FCFA.', busy: 'Working…',
    unread: 'The rates could not be read. Reload the page.', noPermission: 'Only the super administrator sets the exchange rates.',
    errors: { generic: 'Something went wrong and the result is unknown. Reload the page to see the current rate.', network_error: 'Could not connect. Reload the page to see whether the rate was saved.', currency_not_found: 'This currency has no rate to set.', validation_error: 'The server refused this rate. Check it.', forbidden: 'Only the super administrator sets the exchange rates.' } as Record<string, string>,
    back: 'Dashboard',
  },
  fr: typeset({
    title: 'Taux de change', intro: 'Combien de FCFA valent un dollar et un euro. Les visiteurs voient les montants des cas convertis à ces taux, et un don en dollars ou en euros est compté au taux du moment de sa confirmation. Les dons déjà confirmés gardent leur taux.',
    names: { USD: 'Dollar américain', EUR: 'Euro' },
    current: 'Actuellement : {one} = {rate}\u00a0FCFA, depuis le {date}.', none: 'Pas encore de taux : les moyens de paiement dans cette devise ne sont pas proposés.',
    newRate: 'Nouveau taux, en FCFA pour {one}', hint: 'De 100 à 10000, avec au plus quatre décimales : 600 ou 655,957.',
    invalid: 'Écrivez un taux de 100 à 10000\u00a0FCFA, avec au plus quatre décimales : 600 ou 655,957.', same: 'C’est déjà le taux actuel.',
    review: 'Vérifier avant d’enregistrer', summary: 'Désormais, {one} compte pour {rate}\u00a0FCFA. Les dons déjà confirmés gardent leur taux.',
    more: 'C’est {n} % de plus que le taux actuel. Vérifiez-le.', less: 'C’est {n} % de moins que le taux actuel. Vérifiez-le.',
    yes: 'Oui, fixer ce taux', change: 'Modifier', saved: 'Enregistré : {one} = {rate}\u00a0FCFA.', busy: 'En cours…',
    unread: 'Les taux n’ont pas pu être lus. Actualisez la page.', noPermission: 'Seul le super administrateur fixe les taux de change.',
    errors: { generic: 'Une erreur est survenue et le résultat n’a pas pu être confirmé. Actualisez la page pour voir le taux actuel.', network_error: 'Connexion impossible. Actualisez la page pour voir si le taux a été enregistré.', currency_not_found: 'Cette devise n’a pas de taux à fixer.', validation_error: 'Le serveur a refusé ce taux. Vérifiez-le.', forbidden: 'Seul le super administrateur fixe les taux de change.' },
    back: 'Tableau de bord',
  }),
};
type Copy = typeof copy.en;
const fill = (text: string, values: Record<string, string>) => text.replace(/\{(\w+)\}/g, (_, key) => values[key] ?? '');

/** As typed: a comma is read as the decimal point, spaces are ignored; sent in its shortest form (CU 3.1). Null when it is not a rate in bounds. */
function typedRate(text: string): string | null {
  const value = shortestRate(text.replace(/[\s\u00a0\u202f]/g, '').replace(',', '.'));
  return value !== null && rateInBounds(value) ? value : null;
}

function RateForm({ code, c, locale }: { code: Foreign; c: Copy; locale: Locale }) {
  const { rates, reload } = useCurrency(); const { refresh } = useIdentitySession();
  const current = rateIn(rates, code);
  const setAt = rates?.currencies.find(x => x.code === code)?.setAt ?? null;
  const one = oneUnit(code, locale);
  const [problem, setProblem] = useState<string | null>(null);
  const [pending, setPending] = useState<string | null>(null);
  const [busy, setBusy] = useState(false); const working = useRef(false);
  const [saved, setSaved] = useState<string | null>(null);
  const summary = useRef<HTMLParagraphElement>(null);
  useEffect(() => { if (pending) summary.current?.focus(); }, [pending]);
  const id = 'rate-' + code;
  function onReview(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); setSaved(null);
    const value = typedRate(String(new FormData(event.currentTarget).get('rate') ?? ''));
    if (!value) { setProblem(c.invalid); return; }
    if (current && sameRate(current, value)) { setProblem(c.same); return; }
    setProblem(null); setPending(value);
  }
  async function onYes() {
    if (!pending || working.current) return;
    working.current = true; setBusy(true); setProblem(null);
    try {
      const token = await readToken(locale);
      const answer = await currencies.setRate(code, pending, token, locale);
      setPending(null); setSaved(fill(c.saved, { one, rate: formatRate(answer.xofPerUnit ?? pending, locale) }));
      await reload();
    } catch (caught) {
      const problemCode = caught instanceof CaseAdminError ? caught.code : 'network_error';
      setProblem(c.errors[problemCode] ?? c.errors.generic);
      if (caught instanceof CaseAdminError && (caught.status === 401 || caught.code === 'csrf_invalid')) void refresh();
    } finally { working.current = false; setBusy(false); }
  }
  // Whether to warn is decided exactly (10.3 % warns); the rounded percentage is only for the words.
  const change = pending && current ? rateChange(current, pending) : null;
  const beyond = !!pending && !!current && rateMovesBeyond(current, pending, 10);
  return <section className="staff-card">
    <h2>{c.names[code]}</h2>
    <p>{current ? fill(c.current, { one, rate: formatRate(current, locale), date: setAt ? formatDate(setAt, locale, true) : '' }) : c.none}</p>
    <form onSubmit={onReview} noValidate><fieldset disabled={busy || !!pending}>
      <div className="identity-field"><label htmlFor={id}>{fill(c.newRate, { one })}</label>
        <input id={id} name="rate" inputMode="decimal" autoComplete="off" aria-describedby={id + '-hint'} aria-invalid={problem ? true : undefined} />
        <small id={id + '-hint'}>{c.hint}</small></div>
      {!pending && <button className="identity-primary" type="submit">{c.review}</button>}
    </fieldset></form>
    {problem && <p className="identity-error" role="alert">{problem}</p>}
    {pending && <div className="donation-summary">
      {beyond && change !== null && <p className="identity-error" role="alert">{fill(change > 0 ? c.more : c.less, { n: String(Math.abs(change)) })}</p>}
      <p ref={summary} tabIndex={-1}><strong>{fill(c.summary, { one, rate: formatRate(pending, locale) })}</strong></p>
      <p className="donation-search-actions"><button type="button" className="identity-primary" disabled={busy} onClick={() => void onYes()}>{busy ? c.busy : c.yes}</button>
        <button type="button" className="donation-secondary" disabled={busy} onClick={() => setPending(null)}>{c.change}</button></p>
    </div>}
    {saved && <p className="donation-ok" role="status">{saved}</p>}
  </section>;
}

export function RatesPage() {
  const { locale } = useI18n(); const c = copy[locale];
  const { rates, failed, reload } = useCurrency();
  useEffect(() => { document.title = c.title; }, [c]);
  // Always the rates as they are now, not as they were when the visit began.
  useEffect(() => { void reload(); }, []); // eslint-disable-line react-hooks/exhaustive-deps
  return <Guard allowed={['authenticated']}>{account => account && (account.permissions.includes(PERMISSION)
    ? <section className="donation-admin-panel staff-dashboard">
      <p><Link to="/admin">{c.back}</Link></p>
      <h1>{c.title}</h1>
      <p>{c.intro}</p>
      {!rates && failed && <p className="identity-error" role="alert">{c.unread}</p>}
      {rates && <div className="staff-grid">{(['USD', 'EUR'] as const).map(code => <RateForm key={code} code={code} c={c} locale={locale} />)}</div>}
    </section>
    : <div className="donation-wrap"><section className="identity-panel"><p role="alert">{c.noPermission}</p><Link to="/account">{c.back}</Link></section></div>)}</Guard>;
}
