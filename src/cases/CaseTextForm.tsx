// The text form of a case: one language is enough on a draft (contract/case-administration.md 2.1).
import { useEffect, useState, type FormEvent } from 'react';
import { caseAdmin, type CaseText, type StaffCase } from '../api/case-admin-client';
import { api } from '../api/client';
import type { Category } from '../api/generated/public-api';
import { siteAdmin } from '../api/site-admin-client';
import type { Locale } from '../api/public-types';
import { useI18n } from '../i18n/I18nContext';
import { RequiredNote } from '../forms/Required';
import { caseCopy } from './copy';
import { Field, fill, Problem, problemsOf, textOf, useAction } from './shared';

export const titleOf = (t: { en: string | null; fr: string | null }, locale: Locale) => t[locale] ?? t[locale === 'en' ? 'fr' : 'en'] ?? '';

function useCategories() {
  const { locale } = useI18n(); const [categories, setCategories] = useState<Category[]>([]);
  useEffect(() => { let alive = true; api.getSite(locale).then(site => { if (alive) setCategories(site.categories); }, () => undefined); return () => { alive = false; }; }, [locale]);
  return categories;
}

/**
 * The name of a case's own category when `GET /site` leaves it out: an inactive category that no
 * public case uses (SI 2.5), as for a draft or a case in review. Only the administrators' list
 * (`categories.manage`) has its names; otherwise the identifier, the only thing the staff case carries.
 */
function useOwnCategoryName(id: string | null, canList: boolean) {
  const { locale } = useI18n(); const [name, setName] = useState<string | null>(null);
  useEffect(() => {
    setName(null);
    if (!id || !canList) return;
    let alive = true;
    siteAdmin.categories(locale).then(list => { if (alive) setName(list.categories.find(k => k.id === id)?.labels[locale] ?? null); }, () => undefined);
    return () => { alive = false; };
  }, [id, canList, locale]);
  return name ?? id ?? '';
}

// ---------------------------------------------------------------- texts

const TEXT_FIELDS = ['title.en', 'title.fr', 'summary.en', 'summary.fr', 'story.en', 'story.fr'] as const;

/**
 * `canListCategories`: the session may read the administrators' list of categories (`categories.manage`),
 * where the name of a category no longer offered can be found.
 */
export function CaseTextForm({ item, onSaved, canListCategories = false }: { item: StaffCase | null; onSaved: (next: StaffCase) => void; canListCategories?: boolean }) {
  const { locale } = useI18n(); const c = caseCopy(locale); const categories = useCategories();
  // The case keeps its category, offered or not (SI 2.5): when the list leaves it out it is added, chosen
  // and marked as no longer offered, so saving without touching the list sends it unchanged. Any other
  // choice is among the active categories only (CA 2); the server checks again. New cases are unchanged.
  const own = item?.category ?? null;
  const missing = own !== null && categories.length > 0 && !categories.some(k => k.id === own);
  const ownName = useOwnCategoryName(missing ? own : null, canListCategories);
  const retired = (name: string) => fill(c.form.categoryRetired, { name });
  const { busy, error, run } = useAction();
  const [local, setLocal] = useState<[string, string][]>([]); const [saved, setSaved] = useState(false);
  const problems = problemsOf(c, error, local);

  async function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); setSaved(false);
    const data = new FormData(event.currentTarget); const t = (name: string) => textOf(data, name);
    const pair = (field: 'title' | 'summary' | 'story') => ({ en: t(`${field}.en`), fr: t(`${field}.fr`) });
    // Whole FCFA, 1 to 100,000,000 (currencies.md 2, case-administration.md 2).
    const goalText = (t('goal') ?? '').replace(/[\s\u00a0\u202f]/g, '');
    const problemsHere: [string, string][] = [];
    if (goalText && !(/^\d{1,9}$/.test(goalText) && Number(goalText) >= 1 && Number(goalText) <= 100000000)) problemsHere.push(['goal', c.form.goalInvalid]);
    const body: CaseText = { category: String(data.get('category') ?? ''), title: pair('title'), summary: pair('summary'), story: pair('story'),
      publicName: t('publicName') ?? '', goal: goalText ? Number(goalText) : null, deadline: t('deadline') };
    if (!(body.title.en && body.story.en) && !(body.title.fr && body.story.fr)) problemsHere.push(['title.en', c.form.needOneTitle]);
    setLocal(problemsHere);
    if (problemsHere.length) { document.getElementById('case-' + problemsHere[0]![0].replace('.', '-'))?.focus(); return; }
    const done = await run(token => item ? caseAdmin.update(item.code, body, token, locale) : caseAdmin.create(body, token, locale));
    if (done) { setSaved(true); onSaved(done.value); }
  }
  const v = (field: 'title' | 'summary' | 'story', l: 'en' | 'fr') => item?.[field][l] ?? '';
  return <form className="donation-action" onSubmit={onSubmit}><fieldset disabled={busy}>
    <legend>{c.form.texts}</legend>
    <RequiredNote />
    <p className="donation-note">{item && item.state !== 'draft' ? c.form.publicNow : c.form.oneLanguage}</p>
    <div className="identity-field"><label htmlFor="case-category">{c.form.category}</label>
      <select id="case-category" name="category" defaultValue={own ?? categories.find(k => k.active)?.id ?? 'education'} key={categories.length}>
        {categories.length === 0 && <option value={own ?? 'education'}>{own ?? 'education'}</option>}
        {missing && <option value={own}>{retired(ownName)}</option>}
        {categories.filter(k => k.active || k.id === own).map(k => <option key={k.id} value={k.id}>{k.active ? k.labels[locale] : retired(k.labels[locale])}</option>)}</select></div>
    {TEXT_FIELDS.map(name => {
      const [field, l] = name.split('.') as ['title' | 'summary' | 'story', 'en' | 'fr'];
      const label = c.form[`${field}${l === 'en' ? 'En' : 'Fr'}` as 'titleEn'];
      const hint = l === 'en' ? c.form[`${field}Hint` as 'titleHint'] : null;
      const max = field === 'title' ? 90 : field === 'summary' ? 200 : 6000;
      return <Field key={name} name={name} label={label} hint={hint} initial={v(field, l)} problems={problems} options={{ max, lang: l, rows: field === 'story' ? 10 : field === 'summary' ? 3 : undefined }} />;
    })}
    <Field name="publicName" label={c.form.publicName} hint={c.form.publicNameHint} initial={item?.publicName ?? ''} problems={problems} options={{ max: 60 }} />
    <Field name="goal" label={c.form.goal} hint={c.form.goalHint} initial={item?.goal != null ? String(item.goal) : ''} problems={problems} options={{ inputMode: 'numeric' }} />
    <Field name="deadline" label={c.form.deadline} hint={c.form.deadlineHint} initial={item?.deadline ?? ''} problems={problems} options={{ type: 'date' }} />
    <Problem error={error} />
    <button className="identity-primary" type="submit">{busy ? c.saving : item ? c.form.save : c.form.create}</button>
    <p role="status" className="donation-ok">{saved ? c.saved : ''}</p>
  </fieldset></form>;
}

