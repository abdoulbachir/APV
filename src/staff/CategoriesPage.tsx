// Categories (contract/site-administration.md 2 and 10): every category, active or not, in the order
// of the public filter, with its names, identifier, state and number of cases. Add one (the identifier
// typed once, never changed), change its names, move it up or down (the whole list is sent, SI 2.4),
// deactivate or activate it. No re-check (SI 1). After a 409, a 404 or a lost answer the list is read
// again. Needs categories.manage.
import { useCallback, useEffect, useRef, useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import type { Locale } from '../api/public-types';
import { siteAdmin, type AdminCategory, type CategoryNames, type SiteAdminError } from '../api/site-admin-client';
import { looksLikeCardNumber } from '../forms/FieldErrors';
import { breaksNameRule, length } from '../forms/text-rules';
import { useI18n } from '../i18n/I18nContext';
import { superAdminCopy } from './super-admin-copy';
import { Text, typed, useChange, useFocusFirst } from './super-admin-shared';
import { siteAdminCopy, type SiteAdminCopy } from './site-admin-copy';
import { errorWords, fill, readAgain, serverFields, SiteAdmin, useSaid } from './site-admin-shared';
import '../donations/donations.css';
import './staff.css';

const ID_PATTERN = /^[a-z][a-z0-9-]{1,31}$/; // CategoryId, SI 2.2
const folded = (text: string) => text.normalize('NFC').toLowerCase(); // SI 2.2, D1: NFC, Unicode lower case, no locale rules

export function CategoriesPage() {
  const { locale } = useI18n(); const s = siteAdminCopy(locale);
  useEffect(() => { document.title = s.categories.title; }, [s]);
  return <SiteAdmin permission="categories.manage" s={s} locale={locale}><CategoryView s={s} locale={locale} /></SiteAdmin>;
}

type Problems = Record<string, string>;

/** A name's own problem on the screen, before sending (SI 2.2, 6.1); null when it may be sent. */
function nameProblem(s: SiteAdminCopy, name: string, lang: 'en' | 'fr', others: AdminCategory[]): string | null {
  const k = s.categories;
  if (length(name) < 1 || length(name) > 40) return k.nameInvalid;
  if (breaksNameRule(name)) return k.nameChars;
  if (looksLikeCardNumber(name)) return k.nameCard;
  if (others.some(other => folded(other.labels[lang]) === folded(name))) return k.nameTaken;
  return null;
}

/** The server's 400 on a category's fields, in words. */
function fieldWords(s: SiteAdminCopy, error: SiteAdminError): Problems {
  const k = s.categories;
  const found = serverFields(error, (name, code) => name === 'id' ? k.idInvalid
    : name === 'labels.en' || name === 'labels.fr' ? (code === 'card_number' ? k.nameCard : code === 'invalid_format' ? k.nameChars : k.nameInvalid) : null);
  return { ...(found.id ? { id: found.id } : {}), ...(found['labels.en'] ? { en: found['labels.en'] } : {}), ...(found['labels.fr'] ? { fr: found['labels.fr'] } : {}) };
}

function CategoryView({ s, locale }: { s: SiteAdminCopy; locale: Locale }) {
  const k = s.categories; const sa = superAdminCopy(locale);
  const [list, setList] = useState<AdminCategory[] | null>(null); const [failed, setFailed] = useState(false);
  const [adding, setAdding] = useState(false); const [renaming, setRenaming] = useState<string | null>(null);
  const [problems, setProblems] = useState<Problems>({}); const focusFirst = useFocusFirst(problems);
  const [moved, setMoved] = useState(''); const refocus = useRef<{ id: string; way: 'up' | 'down' } | null>(null);
  const { busy, run } = useChange(); const said = useSaid();
  // Opening a form or closing it removes the button that had focus: focus goes to the form's first
  // field, or back to the button that opened it.
  const focusNext = useRef<string | null>(null);
  useEffect(() => { const id = focusNext.current; focusNext.current = null; if (id) document.getElementById(id)?.focus(); }, [adding, renaming]);
  const load = useCallback(() => siteAdmin.categories(locale).then(value => { setList(value.categories); setFailed(false); }, () => setFailed(true)), [locale]);
  useEffect(() => { void load(); }, [load]);
  // A move keeps focus on the moved category's button (its other one at the top or the bottom), so it
  // can be moved again; the live region says where it is now.
  useEffect(() => {
    const wanted = refocus.current; if (!wanted || !list) return; refocus.current = null;
    const button = document.getElementById(`category-${wanted.id}-${wanted.way}`) as HTMLButtonElement | null;
    const other = document.getElementById(`category-${wanted.id}-${wanted.way === 'up' ? 'down' : 'up'}`) as HTMLButtonElement | null;
    (button && !button.disabled ? button : other)?.focus();
  }, [list]);

  const categories = list ?? [];
  const name = (category: AdminCategory) => category.labels[locale];
  /** A refused change: its words where it happened; the list read again when it may have changed. */
  function refused(error: SiteAdminError, where: string, values: Record<string, string> = {}) {
    said.say(errorWords(s, locale, error, values), 'error', where);
    if (readAgain(error)) void load();
  }
  const replace = (category: AdminCategory) => setList(current => current?.map(c => c.id === category.id ? category : c) ?? current);

  async function create(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); const data = new FormData(event.currentTarget);
    const id = typed(data, 'id'); const en = typed(data, 'en'); const fr = typed(data, 'fr');
    const found: Problems = {};
    if (!ID_PATTERN.test(id)) found.id = k.idInvalid; else if (categories.some(c => c.id === id)) found.id = k.idTaken;
    const enProblem = nameProblem(s, en, 'en', categories); if (enProblem) found.en = enProblem;
    const frProblem = nameProblem(s, fr, 'fr', categories); if (frProblem) found.fr = frProblem;
    setProblems(found); said.clear();
    if (Object.keys(found).length) { focusFirst(Object.keys(found).map(key => 'category-new-' + key)); return; }
    const outcome = await run(token => siteAdmin.createCategory({ id, labels: { en, fr } }, token, locale));
    if (outcome.ok) { setAdding(false); said.say(fill(k.created, { name: outcome.value.labels[locale] }), 'ok', 'add'); void load(); return; }
    if (outcome.error.status === 400) { const fields = fieldWords(s, outcome.error); setProblems(fields); if (Object.keys(fields).length) return; }
    if (outcome.error.code === 'category_exists') setProblems({ id: k.idTaken });
    refused(outcome.error, 'add');
  }

  async function rename(category: AdminCategory, event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); const data = new FormData(event.currentTarget);
    const labels: CategoryNames = { en: typed(data, 'en'), fr: typed(data, 'fr') };
    const others = categories.filter(c => c.id !== category.id);
    const found: Problems = {};
    const enProblem = nameProblem(s, labels.en, 'en', others); if (enProblem) found.en = enProblem;
    const frProblem = nameProblem(s, labels.fr, 'fr', others); if (frProblem) found.fr = frProblem;
    if (!found.en && !found.fr && labels.en === category.labels.en && labels.fr === category.labels.fr) found.en = k.same;
    setProblems(found); said.clear();
    if (Object.keys(found).length) { focusFirst(Object.keys(found).map(key => `category-${category.id}-name-${key}`)); return; }
    const outcome = await run(token => siteAdmin.renameCategory(category.id, labels, token, locale));
    if (outcome.ok) { setRenaming(null); replace(outcome.value); said.say(fill(k.renamed, { en: outcome.value.labels.en, fr: outcome.value.labels.fr }), 'ok', category.id); return; }
    if (outcome.error.status === 400) { const fields = fieldWords(s, outcome.error); setProblems(fields); if (Object.keys(fields).length) return; }
    refused(outcome.error, category.id);
  }

  async function move(index: number, way: 'up' | 'down') {
    const ids = categories.map(c => c.id); const to = way === 'up' ? index - 1 : index + 1;
    [ids[index], ids[to]] = [ids[to]!, ids[index]!];
    const category = categories[index]!; said.clear(); setMoved('');
    const outcome = await run(token => siteAdmin.setCategoryOrder(ids, token, locale));
    if (outcome.ok) {
      refocus.current = { id: category.id, way }; setList(outcome.value.categories);
      const n = outcome.value.categories.findIndex(c => c.id === category.id) + 1;
      setMoved(fill(k.moved, { name: name(category), n: String(n), total: String(outcome.value.categories.length) }));
      return;
    }
    refused(outcome.error, category.id);
  }

  async function setActive(category: AdminCategory, active: boolean) {
    said.clear();
    const outcome = await run(token => active ? siteAdmin.activateCategory(category.id, token, locale) : siteAdmin.deactivateCategory(category.id, token, locale));
    if (outcome.ok) {
      replace(outcome.value);
      const cases = outcome.value.cases;
      const text = active ? k.activated : cases === 0 ? k.deactivatedNone : cases === 1 ? k.deactivatedOne : k.deactivatedMany;
      said.say(fill(text, { name: name(outcome.value), cases: String(cases) }), 'ok', category.id);
      return;
    }
    refused(outcome.error, category.id, { name: name(category) });
  }

  return <>
    <p><Link to="/admin">{sa.back}</Link></p>
    <h1>{k.title}</h1>
    <p>{k.intro}</p>
    <p className="screen-reader-only" role="status" aria-live="polite">{moved}</p>
    {!list && failed && <p className="identity-error" role="alert">{sa.unread}</p>}
    {list && <section className="staff-card" aria-labelledby="category-add-title"><h2 id="category-add-title">{k.add}</h2>
      {!adding && <p><button type="button" className="identity-primary" id="category-add" onClick={() => { focusNext.current = 'category-new-id'; setAdding(true); setRenaming(null); setProblems({}); said.clear(); }}>{k.add}</button></p>}
      {adding && <form className="si-form" onSubmit={create} noValidate>
        <fieldset disabled={busy}>
          <legend className="screen-reader-only">{k.add}</legend>
          <Text id="category-new-id" name="id" label={k.idLabel} hint={k.idHint} max={32} problem={problems.id} />
          <Text id="category-new-en" name="en" label={k.nameEn} hint={k.nameHint} max={40} lang="en" problem={problems.en} />
          <Text id="category-new-fr" name="fr" label={k.nameFr} hint={k.nameHint} max={40} lang="fr" problem={problems.fr} />
          <p className="donation-search-actions"><button type="submit" className="identity-primary">{busy ? k.busy : k.addButton}</button>
            <button type="button" className="donation-secondary" onClick={() => { focusNext.current = 'category-add'; setAdding(false); setProblems({}); }}>{k.cancel}</button></p>
        </fieldset>
      </form>}
      {said.show('add')}
    </section>}
    {list && <section aria-labelledby="category-list-title"><h2 id="category-list-title" className="screen-reader-only">{k.list}</h2>
      <ol className="staff-grid sa-categories">{categories.map((category, i) => <li key={category.id} className="staff-card">
        <h3 id={`category-${category.id}`} tabIndex={-1}>{name(category)}</h3>
        <dl className="sa-facts">
          <div><dt>{k.nameEn}</dt><dd lang="en" dir="auto">{category.labels.en}</dd></div>
          <div><dt>{k.nameFr}</dt><dd lang="fr" dir="auto">{category.labels.fr}</dd></div>
          <div><dt>{k.identifier}</dt><dd><code>{category.id}</code></dd></div>
          <div><dt>{k.state}</dt><dd>{category.active ? k.offered : k.notOffered}</dd></div>
          <div><dt>{k.cases}</dt><dd>{category.cases}</dd></div>
        </dl>
        <p className="sa-hint">{fill(k.position, { n: String(i + 1), total: String(categories.length) })}</p>
        <p className="staff-actions">
          <button type="button" id={`category-${category.id}-up`} className="donation-secondary" disabled={busy || i === 0} aria-label={fill(k.upLabel, { name: name(category) })} onClick={() => void move(i, 'up')}>{k.up}</button>
          <button type="button" id={`category-${category.id}-down`} className="donation-secondary" disabled={busy || i === categories.length - 1} aria-label={fill(k.downLabel, { name: name(category) })} onClick={() => void move(i, 'down')}>{k.down}</button>
          {renaming !== category.id && <button type="button" id={`category-${category.id}-rename`} className="donation-secondary" disabled={busy} aria-label={fill(k.renameLabel, { name: name(category) })} onClick={() => { focusNext.current = `category-${category.id}-name-en`; setRenaming(category.id); setAdding(false); setProblems({}); said.clear(); }}>{k.rename}</button>}
          <button type="button" className="donation-secondary" disabled={busy} aria-label={fill(category.active ? k.deactivateLabel : k.activateLabel, { name: name(category) })}
            onClick={() => void setActive(category, !category.active)}>{category.active ? k.deactivate : k.activate}</button>
        </p>
        {renaming === category.id && <form className="si-form" onSubmit={event => void rename(category, event)} noValidate>
          <fieldset disabled={busy}>
            <legend>{fill(k.renameLabel, { name: name(category) })}</legend>
            <Text id={`category-${category.id}-name-en`} name="en" label={k.nameEn} hint={k.nameHint} initial={category.labels.en} max={40} lang="en" problem={problems.en} />
            <Text id={`category-${category.id}-name-fr`} name="fr" label={k.nameFr} hint={k.nameHint} initial={category.labels.fr} max={40} lang="fr" problem={problems.fr} />
            <p className="donation-search-actions"><button type="submit" className="identity-primary">{busy ? k.busy : k.save}</button>
              <button type="button" className="donation-secondary" onClick={() => { focusNext.current = `category-${category.id}-rename`; setRenaming(null); setProblems({}); }}>{k.cancel}</button></p>
          </fieldset>
        </form>}
        {said.show(category.id)}
      </li>)}</ol>
    </section>}
  </>;
}
