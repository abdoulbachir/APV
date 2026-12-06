// The sections of one case (contract/case-administration.md 5 to 9): each shown only when the table
// of CA 13 lets the account act, and each sends one request per action, never resent.
import { useEffect, useRef, useState, type FormEvent } from 'react';
import { useNavigate } from 'react-router-dom';
import { caseAdmin, type CaseConsent, type CasePicture, type ConsentHistory, type PrivateRecord, type StaffCase, type StaffUpdate } from '../api/case-admin-client';
import type { Account } from '../api/generated/identity-api';
import { useI18n } from '../i18n/I18nContext';
import { formatDate } from '../utils/format';
import { caseCopy } from './copy';
import { CaseTextForm } from './CaseTextForm';
import { Field, fill, Problem, problemsOf, rights, StaffPicture, textOf, useAction } from './shared';

type Props = { account: Account; item: StaffCase; onChanged: (next: StaffCase) => void; reload: () => Promise<void> };

export function CaseSections(props: Props) {
  const r = rights(props.account, props.item);
  return <>
    {props.item.reviewComments.length > 0 && <Comments item={props.item} />}
    <ReviewSection {...props} />
    {r.editable && <CaseTextForm key={props.item.code + props.item.state} item={props.item} onSaved={props.onChanged}
      canListCategories={props.account.permissions.includes('categories.manage')} />}
    {r.consent && <ConsentSection {...props} />}
    {r.editable && <PrivateSection {...props} />}
    {(r.editable || r.removePictures) && <PicturesSection {...props} canUpload={r.editable} />}
    {r.lifecycle && <LifecycleSection {...props} />}
    {r.published && <UpdatesSection {...props} canPost={r.updates} />}
    <WithdrawSection {...props} show={r.withdraw} />
    {r.remove && <DeleteSection item={props.item} />}
  </>;
}

function Comments({ item }: { item: StaffCase }) {
  const { locale } = useI18n(); const c = caseCopy(locale);
  return <section className="donation-action case-comments"><h2>{c.review.comments}</h2><ol>{item.reviewComments.map((k, i) =>
    <li key={i}><p dir="auto" className="case-text">{k.comment}</p><small>{fill(c.review.commentBy, { date: formatDate(k.at, locale, true) })} <bdi>{k.by.displayName}</bdi></small></li>)}</ol></section>;
}

// ---------------------------------------------------------------- review

function ReviewSection({ account, item, onChanged }: Props) {
  const { locale } = useI18n(); const c = caseCopy(locale); const r = rights(account, item);
  const { busy, error, run } = useAction();
  const [note, setNote] = useState(''); const [asking, setAsking] = useState(false); const [local, setLocal] = useState<[string, string][]>([]);
  // A section whose action moved the case on stays to say what happened, even when it has nothing left to offer.
  if (!r.submit && !r.takeBack && !r.review && !note && !error) return null;
  async function act(action: 'submit' | 'withdraw-submission' | 'approve', done: string) {
    setNote(''); const result = await run(token => caseAdmin.act(item.code, action, token, locale));
    setAsking(false); if (result?.value) { setNote(done); onChanged(result.value); }
  }
  async function sendBack(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); setNote('');
    const comment = textOf(new FormData(event.currentTarget), 'comment') ?? '';
    if (comment.length < 10) { setLocal([['comment', c.fieldCodes.too_short!]]); return; }
    setLocal([]);
    const result = await run(token => caseAdmin.sendBack(item.code, comment, token, locale));
    if (result) { setNote(c.review.sentBack); onChanged(result.value); }
  }
  return <section className="donation-action"><fieldset disabled={busy}>
    <legend>{c.review.title}</legend>
    {r.submit && <><p>{c.review.draft}</p><button type="button" className="identity-primary" onClick={() => void act('submit', c.review.submitted)}>{c.review.submit}</button></>}
    {item.state === 'in_review' && <p>{c.review.inReview}</p>}
    {r.takeBack && <button type="button" className="donation-secondary" onClick={() => void act('withdraw-submission', c.review.withdrawn)}>{c.review.withdrawSubmission}</button>}
    {r.review && <>
      <p className="donation-note">{c.review.approveWarning}</p>
      {asking
        ? <div className="team-buttons"><button type="button" className="identity-primary" onClick={() => void act('approve', c.review.approved)}>{c.review.approveConfirm}</button>
            <button type="button" className="donation-secondary" onClick={() => setAsking(false)}>{c.cancel}</button></div>
        : <button type="button" className="identity-primary" onClick={() => setAsking(true)}>{c.review.approve}</button>}
      <form onSubmit={sendBack} className="case-subform">
        <Field name="comment" label={c.review.comment} hint={c.review.commentHint} initial="" problems={problemsOf(c, error, local)} options={{ max: 2000, rows: 4 }} />
        <button type="submit" className="donation-secondary">{c.review.sendBack}</button>
      </form>
    </>}
    <Problem error={error} />
    <p role="status" className="donation-ok">{note}</p>
  </fieldset></section>;
}

// ---------------------------------------------------------------- consent

const SCOPES = ['story', 'name', 'pictures', 'picturesInEmails', 'guardian'] as const;

function ConsentSection({ item, onChanged }: Props) {
  const { locale } = useI18n(); const c = caseCopy(locale);
  const { busy, error, run } = useAction();
  // Every box starts unticked each time the form opens: nothing is ticked for the person.
  const [ticks, setTicks] = useState<Record<string, boolean>>({}); const [local, setLocal] = useState(''); const [note, setNote] = useState('');
  const [history, setHistory] = useState<ConsentHistory | null>(null);
  useEffect(() => { caseAdmin.consentHistory(item.code, locale).then(setHistory, () => undefined); }, [item.code, item.consent?.attestedAt, locale]);
  // The guardian statement says who consented; changing it takes nothing down, so it is not narrowing (owner, 2026-12-02).
  const removed = item.consent ? SCOPES.filter(s => s !== 'guardian' && item.consent![s] && !ticks[s]) : [];
  const narrowing = removed.length > 0;
  async function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); setNote('');
    const given = textOf(new FormData(event.currentTarget), 'consentGivenOn');
    if (!given) { setLocal(c.consent.dateNeeded); return; }
    if (ticks.picturesInEmails && !ticks.pictures) { setLocal(c.consent.emailsNeedPictures); return; }
    setLocal('');
    const body: CaseConsent = { story: !!ticks.story, name: !!ticks.name, pictures: !!ticks.pictures, picturesInEmails: !!ticks.picturesInEmails, guardian: !!ticks.guardian, consentGivenOn: given };
    const done = await run(token => caseAdmin.attest(item.code, body, token, locale));
    setTicks({});
    if (done) { setNote(c.consent.recorded); onChanged(done.value); }
  }
  const k = item.consent;
  return <form className="donation-action" onSubmit={onSubmit}><fieldset disabled={busy}>
    <legend>{c.consent.title}</legend>
    {k ? <div className="donation-note">
      <p>{k.attestedBy ? <>{fill(c.consent.current, { date: formatDate(k.attestedAt, locale, true) })} <bdi>{k.attestedBy.displayName}</bdi></> : c.consent.importedBy}</p>
      <ul>{SCOPES.filter(s => k[s]).map(s => <li key={s}>{c.consent[s]}</li>)}</ul>
    </div> : <p>{c.consent.none}</p>}
    {SCOPES.map(s => <label key={s} className="team-check"><input type="checkbox" checked={!!ticks[s]} onChange={e => { setTicks(t => ({ ...t, [s]: e.target.checked })); setLocal(''); }} /><span>{c.consent[s]}</span></label>)}
    <Field name="consentGivenOn" label={c.consent.given} hint={c.consent.givenHint} initial="" problems={new Map()} options={{ type: 'date', required: true }} />
    {narrowing && <p className="donation-note" role="status">{c.consent.narrowing} {fill(c.consent.removing, { scopes: removed.map(s => c.consent.short[s]).join(', ') })}</p>}
    {local && <p className="identity-error" role="alert">{local}</p>}
    <Problem error={error} />
    <button type="submit" className="identity-primary">{busy ? c.saving : c.consent.record}</button>
    <p role="status" className="donation-ok">{note}</p>
    {history && history.attestations.length > 1 && <details><summary>{c.consent.history}</summary><ul>{history.attestations.slice(1).map((h, i) =>
      <li key={i}>{formatDate(h.attestedAt, locale, true)} · {SCOPES.filter(s => h[s]).map(s => c.consent.short[s]).join(', ') || '—'}</li>)}</ul></details>}
  </fieldset></form>;
}

// ---------------------------------------------------------------- private record

function PrivateSection({ item }: Props) {
  const { locale } = useI18n(); const c = caseCopy(locale);
  const { busy, error, run } = useAction();
  const [record, setRecord] = useState<PrivateRecord | null>(null); const [saved, setSaved] = useState(false);
  useEffect(() => { caseAdmin.privateRecord(item.code, locale).then(setRecord, () => setRecord({ fullName: '', contact: '', notes: '' })); }, [item.code, locale]);
  async function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); setSaved(false);
    const data = new FormData(event.currentTarget); const t = (n: string) => textOf(data, n) ?? '';
    const done = await run(token => caseAdmin.setPrivateRecord(item.code, { fullName: t('fullName'), contact: t('contact'), notes: t('notes') }, token, locale));
    if (done) { setRecord(done.value); setSaved(true); }
  }
  const problems = problemsOf(c, error);
  return <form className="donation-action" onSubmit={onSubmit}><fieldset disabled={busy || !record}>
    <legend>{c.private.title}</legend><p className="donation-note">{c.private.intro}</p>
    {record && <div key={JSON.stringify(record)}>
      <Field name="fullName" label={c.private.fullName} initial={record.fullName} problems={problems} options={{ max: 120 }} />
      <Field name="contact" label={c.private.contact} initial={record.contact} problems={problems} options={{ max: 200 }} />
      <Field name="notes" label={c.private.notes} initial={record.notes} problems={problems} options={{ max: 2000, rows: 5 }} />
    </div>}
    <Problem error={error} />
    <button type="submit" className="identity-primary">{busy ? c.saving : c.private.save}</button>
    <p role="status" className="donation-ok">{saved ? c.saved : ''}</p>
  </fieldset></form>;
}

// ---------------------------------------------------------------- pictures

function PicturesSection({ item, onChanged, canUpload }: Props & { canUpload: boolean }) {
  const { locale } = useI18n(); const c = caseCopy(locale);
  const { busy, error, run } = useAction();
  const [note, setNote] = useState(''); const cover = useRef<HTMLInputElement>(null); const gallery = useRef<HTMLInputElement>(null);
  const pictures = [item.cover, ...item.gallery].filter((p): p is CasePicture => !!p);
  async function apply(work: (token: string) => Promise<StaffCase | null>, done: string) {
    setNote(''); const result = await run(work);
    if (result?.value) { onChanged(result.value); setNote(done); }
    if (cover.current) cover.current.value = ''; if (gallery.current) gallery.current.value = '';
  }
  async function describe(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const data = new FormData(event.currentTarget);
    const list = pictures.map(p => ({ id: p.id, alt: { en: textOf(data, `${p.id}.en`), fr: textOf(data, `${p.id}.fr`) } }));
    await apply(token => caseAdmin.describe(item.code, list, token, locale), c.saved);
  }
  function move(index: number, by: -1 | 1) {
    const ids = item.gallery.map(p => p.id); const target = index + by;
    if (target < 0 || target >= ids.length) return;
    [ids[index], ids[target]] = [ids[target]!, ids[index]!];
    void apply(token => caseAdmin.orderGallery(item.code, ids, token, locale), c.pictures.moved);
  }
  const status = (p: CasePicture) => p.public ? c.pictures.isPublic : (!p.alt.en || !p.alt.fr) ? c.pictures.needsAlt : c.pictures.isPrivate;
  const file = (ref: React.RefObject<HTMLInputElement | null>) => ref.current?.files?.[0] ?? null;
  return <section className="donation-action"><fieldset disabled={busy}>
    <legend>{c.pictures.title}</legend>
    <p className="donation-note">{c.pictures.chooseHint}</p>
    <h2 className="case-subheading">{c.pictures.cover}</h2>
    {item.cover ? <div className="case-picture"><StaffPicture key={item.cover.id} code={item.code} pictureId={item.cover.id} label={c.pictures.cover} /><small>{status(item.cover)}</small>
      <button type="button" className="donation-secondary" onClick={() => void apply(token => caseAdmin.act(item.code, 'cover/delete', token, locale), c.pictures.removed)}>{c.pictures.removeCover}</button></div>
      : <p>{c.pictures.none}</p>}
    {canUpload && <div className="identity-field"><label htmlFor="case-cover-file">{c.pictures.choose}</label>
      <input ref={cover} id="case-cover-file" type="file" accept="image/jpeg,image/png" />
      <button type="button" className="donation-secondary" onClick={() => { const f = file(cover); if (f) void apply(token => caseAdmin.uploadCover(item.code, f, token, locale), c.pictures.uploaded); }}>{item.cover ? c.pictures.replaceCover : c.pictures.uploadCover}</button></div>}
    <h2 className="case-subheading">{c.pictures.gallery}</h2>
    {item.gallery.length === 0 && <p>{c.pictures.none}</p>}
    <ol className="case-gallery">{item.gallery.map((p, i) => <li key={p.id}>
      <StaffPicture code={item.code} pictureId={p.id} label={fill(c.pictures.picture, { n: String(i + 1) })} /><small>{status(p)}</small>
      <div className="team-buttons">
        {canUpload && <><button type="button" className="donation-secondary" disabled={i === 0} onClick={() => move(i, -1)}>{c.pictures.up}</button>
          <button type="button" className="donation-secondary" disabled={i === item.gallery.length - 1} onClick={() => move(i, 1)}>{c.pictures.down}</button></>}
        <button type="button" className="donation-secondary" onClick={() => void apply(token => caseAdmin.deleteGallery(item.code, p.id, token, locale), c.pictures.removed)}>{c.pictures.remove}</button>
      </div></li>)}</ol>
    {canUpload && (item.gallery.length >= 8 ? <p className="donation-note">{c.pictures.limit}</p> : <div className="identity-field"><label htmlFor="case-gallery-file">{c.pictures.choose}</label>
      <input ref={gallery} id="case-gallery-file" type="file" accept="image/jpeg,image/png" />
      <button type="button" className="donation-secondary" onClick={() => { const f = file(gallery); if (f) void apply(token => caseAdmin.addGallery(item.code, f, token, locale), c.pictures.uploaded); }}>{c.pictures.add}</button></div>)}
    {canUpload && pictures.length > 0 && <form onSubmit={describe} className="case-subform" key={pictures.map(p => p.id + p.alt.en + p.alt.fr).join()}>
      {pictures.map((p, i) => <fieldset key={p.id} className="case-alt"><legend>{p.kind === 'cover' ? c.pictures.cover : fill(c.pictures.picture, { n: String(i) })}</legend>
        <Field name={`${p.id}.en`} label={c.pictures.altEn} hint={c.pictures.altHint} initial={p.alt.en ?? ''} problems={new Map()} options={{ max: 160, lang: 'en' }} />
        <Field name={`${p.id}.fr`} label={c.pictures.altFr} initial={p.alt.fr ?? ''} problems={new Map()} options={{ max: 160, lang: 'fr' }} /></fieldset>)}
      <button type="submit" className="identity-primary">{c.pictures.saveAlt}</button>
    </form>}
    <Problem error={error} />
    <p role="status" className="donation-ok">{note}</p>
  </fieldset></section>;
}

// ---------------------------------------------------------------- gifts and delivery

function LifecycleSection({ item, onChanged }: Props) {
  const { locale } = useI18n(); const c = caseCopy(locale);
  const { busy, error, run } = useAction();
  const [note, setNote] = useState(''); const [endAsk, setEndAsk] = useState(false); const [local, setLocal] = useState('');
  const handover = useRef<HTMLInputElement>(null);
  async function apply(work: (token: string) => Promise<StaffCase | null>, done: string) {
    setNote(''); const result = await run(work); setEndAsk(false);
    if (result?.value) { onChanged(result.value); setNote(done); }
  }
  async function deliver(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const data = new FormData(event.currentTarget); const t = (n: string) => textOf(data, n);
    const text = t('handover.en') || t('handover.fr') ? { en: t('handover.en'), fr: t('handover.fr') } : null;
    const photo = handover.current?.files?.[0] ?? null;
    const alt = { en: t('handoverAlt.en'), fr: t('handoverAlt.fr') };
    if (photo && (!text || !alt.en || !alt.fr)) { setLocal(c.lifecycle.handoverNeedsText); return; }
    setLocal('');
    await apply(async token => {
      if (photo) await caseAdmin.uploadHandover(item.code, photo, token, locale);
      return caseAdmin.deliver(item.code, { handoverText: text, useHandoverPhoto: !!photo, handoverPhotoAlt: photo ? { en: alt.en!, fr: alt.fr! } : null }, token, locale);
    }, c.lifecycle.delivered);
  }
  const open = item.state === 'active' || item.state === 'funded';
  const [reopenCollection, setReopenCollection] = useState(false);
  return <section className="donation-action"><fieldset disabled={busy}>
    <legend>{c.lifecycle.title}</legend>
    <p>{item.acceptingDonations ? c.lifecycle.accepting : c.lifecycle.notAccepting}{item.collectionEndedAt ? ' ' + fill(c.lifecycle.ended, { date: formatDate(item.collectionEndedAt, locale, true) }) : ''}</p>
    {item.reviewFlag && <p className="donation-note">{c.lifecycle.flag} <button type="button" className="donation-secondary" onClick={() => void apply(token => caseAdmin.act(item.code, 'review-flag/clear', token, locale), c.lifecycle.cleared)}>{c.lifecycle.clearFlag}</button></p>}
    {open && !item.collectionEndedAt && <div className="team-buttons">
      {item.paused
        ? <button type="button" className="donation-secondary" onClick={() => void apply(token => caseAdmin.act(item.code, 'resume', token, locale), c.lifecycle.resumed)}>{c.lifecycle.resume}</button>
        : <button type="button" className="donation-secondary" onClick={() => void apply(token => caseAdmin.act(item.code, 'pause', token, locale), c.lifecycle.paused)}>{c.lifecycle.pause}</button>}
      {endAsk ? <><button type="button" className="identity-primary" onClick={() => void apply(token => caseAdmin.act(item.code, 'end-collection', token, locale), c.lifecycle.endedDone)}>{c.lifecycle.endConfirm}</button>
          <button type="button" className="donation-secondary" onClick={() => setEndAsk(false)}>{c.cancel}</button></>
        : <button type="button" className="donation-secondary" onClick={() => setEndAsk(true)}>{c.lifecycle.end}</button>}
    </div>}
    {open && !item.collectionEndedAt && <p className="donation-note">{c.lifecycle.endHint}</p>}
    {open && <form className="case-subform" onSubmit={deliver}>
      <h2 className="case-subheading">{c.lifecycle.deliver}</h2><p className="donation-note">{c.lifecycle.deliverHint}</p>
      <Field name="handover.en" label={c.updates.textEn} hint={c.lifecycle.handoverHint} initial="" problems={new Map()} options={{ max: 2000, rows: 3, lang: 'en' }} />
      <Field name="handover.fr" label={c.updates.textFr} initial="" problems={new Map()} options={{ max: 2000, rows: 3, lang: 'fr' }} />
      <div className="identity-field"><label htmlFor="case-handover-file">{c.lifecycle.handoverPhoto}</label>
        <input ref={handover} id="case-handover-file" type="file" accept="image/jpeg,image/png" aria-describedby="case-handover-hint" />
        <small id="case-handover-hint">{c.lifecycle.handoverPhotoHint}</small></div>
      <Field name="handoverAlt.en" label={c.lifecycle.handoverAltEn} initial="" problems={new Map()} options={{ max: 160, lang: 'en' }} />
      <Field name="handoverAlt.fr" label={c.lifecycle.handoverAltFr} initial="" problems={new Map()} options={{ max: 160, lang: 'fr' }} />
      {local && <p className="identity-error" role="alert">{local}</p>}
      <button type="submit" className="identity-primary">{c.lifecycle.deliver}</button>
    </form>}
    {(item.state === 'delivered' || (item.state === 'active' && item.collectionEndedAt && item.received === 0)) &&
      <button type="button" className="donation-secondary" onClick={() => void apply(token => caseAdmin.act(item.code, 'close', token, locale), c.lifecycle.closed)}>{c.lifecycle.close}</button>}
    {(item.state === 'delivered' || item.state === 'closed') && <div className="case-subform">
      <label className="team-check"><input type="checkbox" checked={reopenCollection} onChange={e => setReopenCollection(e.target.checked)} /><span>{c.lifecycle.reopenCollection}</span></label>
      <button type="button" className="donation-secondary" onClick={() => void apply(token => caseAdmin.reopen(item.code, reopenCollection, token, locale), c.lifecycle.reopened)}>{c.lifecycle.reopen}</button></div>}
    <Problem error={error} />
    <p role="status" className="donation-ok">{note}</p>
  </fieldset></section>;
}

// ---------------------------------------------------------------- updates

function UpdatesSection({ account, item, canPost }: Props & { canPost: boolean }) {
  const { locale } = useI18n(); const c = caseCopy(locale);
  const { busy, error, run } = useAction();
  const [list, setList] = useState<StaffUpdate[] | null>(null); const [note, setNote] = useState('');
  useEffect(() => { caseAdmin.updates(item.code, locale).then(setList, () => setList([])); }, [item.code, locale]);
  const replace = (u: StaffUpdate) => setList(l => l ? (l.some(x => x.id === u.id) ? l.map(x => x.id === u.id ? u : x) : [u, ...l]) : [u]);
  async function post(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); const form = event.currentTarget; const data = new FormData(form);
    const text = { en: textOf(data, 'update.en'), fr: textOf(data, 'update.fr') };
    const done = await run(token => caseAdmin.postUpdate(item.code, { text, photoAlt: null }, token, locale));
    if (done) { replace(done.value); setNote(c.updates.posted); form.reset(); }
  }
  async function translate(u: StaffUpdate, event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); const target = u.writtenIn === 'en' ? 'fr' : 'en';
    const text = textOf(new FormData(event.currentTarget), 'translation') ?? '';
    const done = await run(token => caseAdmin.translateUpdate(item.code, u.id, target, text, token, locale));
    if (done) { replace(done.value); setNote(c.saved); }
  }
  async function edit(u: StaffUpdate, event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); const data = new FormData(event.currentTarget);
    const done = await run(token => caseAdmin.editUpdate(item.code, u.id, { text: { en: textOf(data, 'edit.en'), fr: textOf(data, 'edit.fr') }, photoAlt: u.photoAlt }, token, locale));
    if (done) { replace(done.value); setNote(c.saved); }
  }
  async function picture(u: StaffUpdate, file: File | null) {
    if (!file) return;
    const done = await run(token => caseAdmin.uploadUpdatePicture(item.code, u.id, file, token, locale));
    if (done) { replace(done.value); setNote(c.pictures.uploaded); }
  }
  async function dropPicture(u: StaffUpdate) {
    const done = await run(token => caseAdmin.deleteUpdatePicture(item.code, u.id, token, locale));
    if (done) { replace(done.value); setNote(c.pictures.removed); }
  }
  async function describePicture(u: StaffUpdate, event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); if (!u.photo) return; const data = new FormData(event.currentTarget);
    const done = await run(token => caseAdmin.describe(item.code, [{ id: u.photo!.id, alt: { en: textOf(data, 'alt.en'), fr: textOf(data, 'alt.fr') } }], token, locale));
    if (done) { setList(await caseAdmin.updates(item.code, locale).catch(() => list)); setNote(c.saved); }
  }
  const editable = (u: StaffUpdate) => u.author?.id === account.id && Date.now() - Date.parse(u.postedAt) < 24 * 3600 * 1000;
  async function remove(u: StaffUpdate) {
    const done = await run(token => caseAdmin.removeUpdate(item.code, u.id, token, locale));
    if (done) { replace(done.value); setNote(c.updates.removed); }
  }
  return <section className="donation-action"><fieldset disabled={busy}>
    <legend>{c.updates.title}</legend>
    {canPost && !item.withdrawnAt && <form className="case-subform" onSubmit={post}>
      <h2 className="case-subheading">{c.updates.post}</h2>
      <Field name="update.en" label={c.updates.textEn} hint={c.updates.textHint} initial="" problems={problemsOf(c, error)} options={{ max: 2000, rows: 4, lang: 'en' }} />
      <Field name="update.fr" label={c.updates.textFr} initial="" problems={problemsOf(c, error)} options={{ max: 2000, rows: 4, lang: 'fr' }} />
      <button type="submit" className="identity-primary">{c.updates.post}</button>
    </form>}
    {list && list.length === 0 && <p>{c.updates.none}</p>}
    {list && <ol className="case-updates">{list.map(u => {
      const other = u.writtenIn === 'en' ? 'fr' : 'en';
      return <li key={u.id}>
        {(['en', 'fr'] as const).filter(l => u.text[l]).map(l => <p key={l} lang={l} dir="auto" className="case-text">{u.text[l]}</p>)}
        <small>{formatDate(u.postedAt, locale, true)} · {u.author ? fill(c.updates.by, { name: u.author.displayName }) : c.imported} · {fill(c.updates.writtenIn, { language: c.languages[u.writtenIn]! })}
          {u.removedAt ? ` · ${fill(c.updates.removedOn, { date: formatDate(u.removedAt, locale, true) })}` : ''}</small>
        {!u.removedAt && !item.withdrawnAt && <>
          <details><summary>{c.updates.translate}</summary><form className="case-subform" onSubmit={e => void translate(u, e)}>
            <Field name="translation" label={other === 'en' ? c.updates.textEn : c.updates.textFr} initial={u.text[other] ?? ''} problems={new Map()} options={{ max: 2000, rows: 3, lang: other }} />
            <button type="submit" className="donation-secondary">{c.updates.save}</button></form></details>
          {editable(u) && <details><summary>{c.updates.edit}</summary><form className="case-subform" onSubmit={e => void edit(u, e)}>
            <small className="case-hint">{c.updates.editHint}</small>
            <Field name="edit.en" label={c.updates.textEn} initial={u.text.en ?? ''} problems={new Map()} options={{ max: 2000, rows: 3, lang: 'en' }} />
            <Field name="edit.fr" label={c.updates.textFr} initial={u.text.fr ?? ''} problems={new Map()} options={{ max: 2000, rows: 3, lang: 'fr' }} />
            <button type="submit" className="donation-secondary">{c.updates.save}</button></form></details>}
          <details><summary>{c.pictures.title}</summary><div className="case-subform">
            {u.photo ? <><StaffPicture code={item.code} pictureId={u.photo.id} label={c.pictures.title} /><small>{u.photo.public ? c.pictures.isPublic : (!u.photo.alt.en || !u.photo.alt.fr) ? c.pictures.needsAlt : c.pictures.isPrivate}</small>
              <form className="case-subform" onSubmit={e => void describePicture(u, e)}>
                <Field name="alt.en" label={c.pictures.altEn} hint={c.pictures.altHint} initial={u.photo.alt.en ?? ''} problems={new Map()} options={{ max: 160, lang: 'en' }} />
                <Field name="alt.fr" label={c.pictures.altFr} initial={u.photo.alt.fr ?? ''} problems={new Map()} options={{ max: 160, lang: 'fr' }} />
                <button type="submit" className="donation-secondary">{c.pictures.saveAlt}</button></form>
              {canPost && <button type="button" className="donation-secondary" onClick={() => void dropPicture(u)}>{c.pictures.remove}</button>}</>
              : <p>{c.pictures.none}</p>}
            {canPost && <div className="identity-field"><label htmlFor={'case-update-file-' + u.id}>{c.pictures.choose}</label>
              <input id={'case-update-file-' + u.id} type="file" accept="image/jpeg,image/png" onChange={e => void picture(u, e.currentTarget.files?.[0] ?? null)} /></div>}
          </div></details>
          <button type="button" className="donation-secondary" onClick={() => void remove(u)}>{c.updates.remove}</button>
        </>}
      </li>;
    })}</ol>}
    <Problem error={error} />
    <p role="status" className="donation-ok">{note}</p>
  </fieldset></section>;
}

// ---------------------------------------------------------------- withdraw and delete

function WithdrawSection({ item, onChanged, show }: Props & { show: boolean }) {
  const { locale } = useI18n(); const c = caseCopy(locale);
  const { busy, error, run } = useAction(); const [asking, setAsking] = useState(false); const [note, setNote] = useState('');
  async function withdraw() { const done = await run(token => caseAdmin.withdraw(item.code, token, locale)); setAsking(false); if (done) { onChanged(done.value); setNote(c.withdraw.done); } }
  if (!show && !note) return null;
  if (!show) return <p role="status" className="donation-ok">{note}</p>;
  return <section className="donation-action"><fieldset disabled={busy}>
    <legend>{c.withdraw.title}</legend><p>{c.withdraw.intro}</p>
    {asking ? <div className="team-buttons"><button type="button" className="identity-primary team-danger" onClick={() => void withdraw()}>{c.withdraw.confirm}</button>
        <button type="button" className="donation-secondary" onClick={() => setAsking(false)}>{c.cancel}</button></div>
      : <button type="button" className="donation-secondary" onClick={() => setAsking(true)}>{c.withdraw.start}</button>}
    <Problem error={error} /><p role="status" className="donation-ok">{note}</p>
  </fieldset></section>;
}

function DeleteSection({ item }: { item: StaffCase }) {
  const { locale } = useI18n(); const c = caseCopy(locale); const navigate = useNavigate();
  const { busy, error, run } = useAction(); const [asking, setAsking] = useState(false);
  async function remove() { const done = await run(token => caseAdmin.act(item.code, 'delete', token, locale)); if (done) navigate('/admin/cases', { replace: true }); }
  return <section className="donation-action"><fieldset disabled={busy}>
    <legend>{c.remove.title}</legend><p>{c.remove.intro}</p>
    {asking ? <div className="team-buttons"><button type="button" className="identity-primary team-danger" onClick={() => void remove()}>{c.remove.confirm}</button>
        <button type="button" className="donation-secondary" onClick={() => setAsking(false)}>{c.cancel}</button></div>
      : <button type="button" className="donation-secondary" onClick={() => setAsking(true)}>{c.remove.start}</button>}
    <Problem error={error} />
  </fieldset></section>;
}
