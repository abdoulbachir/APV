// Managing the team of the About page (contract/team-members.md). Private screens: they render
// only for a fully signed-in session, the server checks team.manage on every request, nothing is
// stored in the browser, and a refused request is never resent by the page. Every name and text
// is placed as text with its direction isolated; the stored photo is shown only from the staff
// route. No attestation box is ever ticked for the person, and none is kept for a next request.
import { createContext, useCallback, useContext, useEffect, useRef, useState, type FormEvent, type ReactNode } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { readTeamToken, teamAdmin, TeamError, type Member, type MemberText } from '../api/team-client';
import { Guard } from '../identity/IdentityPages';
import { useIdentitySession } from '../identity/SessionProvider';
import { useI18n } from '../i18n/I18nContext';
import { formatDate } from '../utils/format';
import { teamCopy, type TeamCopy } from './copy';
import { RequiredMark, RequiredNote } from '../forms/Required';
import '../donations/donations.css';
import './team.css';

const PERMISSION = 'team.manage';
const fill = (text: string, values: Record<string, string>) => text.replace(/\{(\w+)\}/g, (_, key) => values[key] ?? '');
const asError = (caught: unknown) => caught instanceof TeamError ? caught : new TeamError('network_error', '', 0);
function errorMessage(c: TeamCopy, error: TeamError): string {
  if (error.code === 'validation_error') {
    // Fields are named by their label on the screen, not by their name in the request.
    const labels: Record<string, string> = { name: c.form.name, 'title.en': c.form.titleEn, 'title.fr': c.form.titleFr, 'bio.en': c.form.bioEn, 'bio.fr': c.form.bioFr, 'photoAlt.en': c.form.altEn, 'photoAlt.fr': c.form.altFr };
    return fill(c.errors.validation_error, { fields: error.fields.map(f => `${labels[f.name] ?? f.name} (${c.fieldCodes[f.code] ?? f.code})`).join(', ') || '?' });
  }
  return c.errors[error.code] ?? c.errors.generic;
}

// The token of the session the screen was opened with: read once, before anything is typed, and
// sent with every POST from that screen (I&S 9.1).
const TokenContext = createContext<{ current: Promise<string> | null }>({ current: null });
function Lease({ children }: { children: ReactNode }) {
  const { locale } = useI18n(); const lease = useRef<{ current: Promise<string> | null }>({ current: null });
  if (!lease.current.current) { const reading = readTeamToken(locale); reading.catch(() => { lease.current.current = null; }); lease.current.current = reading; }
  return <TokenContext.Provider value={lease.current}>{children}</TokenContext.Provider>;
}
/** Runs one request at a time; an error that says the session changed makes the session re-read itself. Never resends. */
function useAction() {
  const { refresh } = useIdentitySession(); const lease = useContext(TokenContext);
  const [busy, setBusy] = useState(false); const working = useRef(false);
  const [error, setError] = useState<TeamError | null>(null);
  async function run<T>(work: (token: string) => Promise<T>): Promise<{ value: T } | undefined> {
    if (busy || working.current) return undefined;
    working.current = true; setBusy(true); setError(null);
    try { if (!lease.current) throw new TeamError('csrf_invalid', '', 403); return { value: await work(await lease.current) }; }
    catch (caught) {
      const problem = asError(caught); setError(problem);
      if (problem.status === 401 || problem.code === 'csrf_invalid') void refresh();
      return undefined;
    } finally { working.current = false; setBusy(false); }
  }
  return { busy, error, run, clear: () => setError(null) };
}
function Staff({ children }: { children: () => ReactNode }) {
  const { locale } = useI18n(); const c = teamCopy(locale);
  return <Guard allowed={['authenticated']}>{account => account && (account.permissions.includes(PERMISSION)
    ? <Lease><div className="donation-admin">{children()}</div></Lease>
    : <div className="donation-wrap"><section className="identity-panel"><p role="alert">{c.noPermission}</p><Link to="/account">{c.account}</Link></section></div>)}</Guard>;
}
function Problem({ c, error }: { c: TeamCopy; error: TeamError | null }) {
  return error ? <p className="identity-error" role="alert">{errorMessage(c, error)}</p> : null;
}

/** The roster as the server has it now. Read again after every change that another change could depend on. */
function useRoster() {
  const { locale } = useI18n();
  const [members, setMembers] = useState<Member[] | null>(null);
  const [error, setError] = useState<TeamError | null>(null);
  const load = useCallback(() => {
    setError(null);
    return teamAdmin.roster(locale).then(value => setMembers(value.members), caught => setError(asError(caught)));
  }, [locale]);
  useEffect(() => { void load(); }, [load]);
  return { members, setMembers, error, load };
}

// ---------------------------------------------------------------- list

export function TeamListPage() { return <Staff>{() => <TeamList />}</Staff>; }

function TeamList() {
  const { locale } = useI18n(); const c = teamCopy(locale);
  const { members, setMembers, error: loadError, load } = useRoster();
  const { busy, error, run } = useAction();
  const [moved, setMoved] = useState(false);
  useEffect(() => { document.title = c.list.title; }, [c]);

  async function move(index: number, by: -1 | 1) {
    if (!members) return;
    const ids = members.map(m => m.id); const target = index + by;
    if (target < 0 || target >= ids.length) return;
    [ids[index], ids[target]] = [ids[target]!, ids[index]!];
    setMoved(false);
    const done = await run(token => teamAdmin.order(ids, token, locale));
    if (done) { setMembers(done.value.members); setMoved(true); } else void load();
  }

  return <section className="donation-admin-panel">
    <p className="identity-eyebrow"><Link to="/admin">{c.dashboard}</Link></p>
    <h1>{c.list.title}</h1><p>{c.list.intro}</p>
    <Problem c={c} error={loadError ?? error} />
    {loadError && <button type="button" className="donation-secondary" onClick={() => void load()}>{c.retry}</button>}
    {!members && !loadError && <p>{c.loading}</p>}
    {members && members.length === 0 && <p>{c.list.empty}</p>}
    {members && members.length > 0 && <ol className="team-roster">{members.map((m, i) => <li key={m.id}>
      <div className="team-roster-main">
        <strong><bdi>{m.name}</bdi></strong>
        <span lang={locale}>{m.title[locale]}</span>
        <small>{m.published ? c.list.published : c.list.notPublished} · {m.photo ? (m.photo.public ? c.list.withPhoto : c.list.photoPrivate) : c.list.noPhoto}</small>
      </div>
      <div className="team-roster-actions">
        <button type="button" className="donation-secondary" disabled={busy || i === 0} aria-label={fill(c.list.up, { name: m.name })} onClick={() => void move(i, -1)}><span aria-hidden="true">↑</span></button>
        <button type="button" className="donation-secondary" disabled={busy || i === members.length - 1} aria-label={fill(c.list.down, { name: m.name })} onClick={() => void move(i, 1)}><span aria-hidden="true">↓</span></button>
        <Link className="donation-secondary team-link-button" to={`/admin/team/${encodeURIComponent(m.id)}`}>{c.list.edit}<span className="team-visually-hidden"> <bdi>{m.name}</bdi></span></Link>
      </div>
    </li>)}</ol>}
    <p role="status" className="donation-ok">{moved ? c.list.moved : ''}</p>
    {members && (members.length >= 24 ? <p className="donation-note">{c.list.limit}</p> : <p><Link className="identity-primary team-link-button" to="/admin/team/new">{c.list.add}</Link></p>)}
  </section>;
}

// ---------------------------------------------------------------- texts

const FIELDS = ['name', 'title.en', 'title.fr', 'bio.en', 'bio.fr', 'photoAlt.en', 'photoAlt.fr'] as const;
type FieldName = typeof FIELDS[number];
const inputId = (name: FieldName) => 'team-' + name.replace('.', '-');

function TextForm({ member, onSaved }: { member: Member | null; onSaved: (member: Member) => void }) {
  const { locale } = useI18n(); const c = teamCopy(locale);
  const { busy, error, run } = useAction();
  const [local, setLocal] = useState<FieldName[]>([]);
  const [saved, setSaved] = useState(false);
  const problems = new Map<string, string>();
  for (const f of error?.fields ?? []) problems.set(f.name, c.fieldCodes[f.code] ?? f.code);
  for (const name of local) problems.set(name, c.form.bothOrNone);

  async function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const data = new FormData(event.currentTarget); const value = (name: FieldName) => String(data.get(name) ?? '').trim().normalize('NFC');
    const pair = (en: FieldName, fr: FieldName) => value(en) || value(fr) ? { en: value(en), fr: value(fr) } : null;
    // Both languages or neither: said here before anything is sent; the server decides everything else.
    const half = ([['bio.en', 'bio.fr'], ['photoAlt.en', 'photoAlt.fr']] as const).flatMap(([en, fr]) => !!value(en) !== !!value(fr) ? [value(en) ? fr : en] : []);
    setLocal(half); setSaved(false);
    if (half.length) { document.getElementById(inputId(half[0]!))?.focus(); return; }
    const body: MemberText = { name: value('name'), title: { en: value('title.en'), fr: value('title.fr') }, bio: pair('bio.en', 'bio.fr'), photoAlt: pair('photoAlt.en', 'photoAlt.fr') };
    const done = await run(token => member ? teamAdmin.update(member.id, body, token, locale) : teamAdmin.create(body, token, locale));
    if (done) { setSaved(true); onSaved(done.value); }
  }
  const field = (name: FieldName, label: string, hint: string | null, initial: string, options: { required?: boolean; max: number; lang?: 'en' | 'fr'; long?: boolean }) => {
    const id = inputId(name); const problem = problems.get(name);
    const described = [hint ? id + '-hint' : null, problem ? id + '-error' : null].filter(Boolean).join(' ') || undefined;
    const shared = { id, name, required: options.required, maxLength: options.max, defaultValue: initial, lang: options.lang, dir: 'auto' as const, autoComplete: 'off', 'aria-invalid': problem ? true : undefined, 'aria-describedby': described };
    return <div className="identity-field"><label htmlFor={id}>{label}{options.required && <RequiredMark />}</label>
      {options.long ? <textarea rows={4} {...shared} /> : <input {...shared} />}
      {hint && <small id={id + '-hint'}>{hint}</small>}
      {problem && <p className="identity-field-error" id={id + '-error'}>{problem}</p>}</div>;
  };
  return <form className="donation-action" onSubmit={onSubmit}><fieldset disabled={busy}>
    <legend>{c.form.texts}</legend>
    <RequiredNote />
    {member?.published && <p className="donation-note">{c.form.publicNow}</p>}
    {field('name', c.form.name, c.form.nameHint, member?.name ?? '', { required: true, max: 80 })}
    {field('title.en', c.form.titleEn, c.form.titleHint, member?.title.en ?? '', { required: true, max: 60, lang: 'en' })}
    {field('title.fr', c.form.titleFr, null, member?.title.fr ?? '', { required: true, max: 60, lang: 'fr' })}
    {field('bio.en', c.form.bioEn, c.form.bioHint, member?.bio?.en ?? '', { max: 400, lang: 'en', long: true })}
    {field('bio.fr', c.form.bioFr, null, member?.bio?.fr ?? '', { max: 400, lang: 'fr', long: true })}
    {field('photoAlt.en', c.form.altEn, c.form.altHint, member?.photoAlt?.en ?? '', { max: 160, lang: 'en' })}
    {field('photoAlt.fr', c.form.altFr, null, member?.photoAlt?.fr ?? '', { max: 160, lang: 'fr' })}
    <Problem c={c} error={error} />
    <button className="identity-primary" type="submit">{busy ? c.form.saving : member ? c.form.save : c.form.create}</button>
    <p role="status" className="donation-ok">{saved ? c.form.saved : ''}</p>
  </fieldset></form>;
}

export function TeamNewPage() { return <Staff>{() => <NewMember />}</Staff>; }
function NewMember() {
  const { locale } = useI18n(); const c = teamCopy(locale); const navigate = useNavigate();
  useEffect(() => { document.title = c.form.newTitle; }, [c]);
  return <section className="donation-admin-panel">
    <p className="identity-eyebrow"><Link to="/admin/team">{c.back}</Link></p>
    <h1>{c.form.newTitle}</h1>
    <TextForm member={null} onSaved={member => navigate(`/admin/team/${encodeURIComponent(member.id)}`, { replace: true })} />
  </section>;
}

// ---------------------------------------------------------------- one member

export function TeamMemberPage() { return <Staff>{() => <OneMember />}</Staff>; }

function OneMember() {
  const { memberId = '' } = useParams(); const { locale } = useI18n(); const c = teamCopy(locale);
  const { members, setMembers, error, load } = useRoster();
  const member = members?.find(m => m.id === memberId) ?? null;
  const accept = (next: Member) => setMembers(list => list ? list.map(m => m.id === next.id ? next : m) : list);
  useEffect(() => { if (member) document.title = fill(c.form.editTitle, { name: member.name }); }, [member, c]);
  return <section className="donation-admin-panel">
    <p className="identity-eyebrow"><Link to="/admin/team">{c.back}</Link></p>
    <Problem c={c} error={error} />
    {error && <button type="button" className="donation-secondary" onClick={() => void load()}>{c.retry}</button>}
    {!members && !error && <p>{c.loading}</p>}
    {members && !member && <p role="alert">{c.errors.team_member_not_found}</p>}
    {member && <>
      <h1>{c.form.editHeading} <bdi>{member.name}</bdi></h1>
      <TextForm key={member.id} member={member} onSaved={accept} />
      <PhotoSection member={member} onChanged={accept} reload={load} />
      <PublishSection member={member} onChanged={accept} reload={load} />
      <DeleteSection member={member} />
    </>}
  </section>;
}

type SectionProps = { member: Member; onChanged: (member: Member) => void; reload: () => Promise<void> };
const conflict = (error: TeamError | null) => error?.code === 'team_state_conflict' || error?.code === 'team_member_not_found';

/**
 * The stored photo, fetched from the staff route with the session each time it is shown and drawn
 * on a canvas: never a stored copy, and never the picture the browser kept for the same address
 * after a replacement. (The content policy allows pictures from this site only, so the fetched
 * bytes cannot be shown through a blob address.)
 */
function StaffPhoto({ member }: { member: Member }) {
  const { locale } = useI18n(); const c = teamCopy(locale);
  const canvas = useRef<HTMLCanvasElement>(null);
  const [state, setState] = useState<'loading' | 'shown' | 'failed'>('loading');
  useEffect(() => {
    let alive = true;
    (async () => {
      try {
        const bitmap = await createImageBitmap(await teamAdmin.photo(member.id, locale));
        const target = canvas.current; if (!alive || !target) { bitmap.close(); return; }
        const side = 320; target.width = side; target.height = side;
        const scale = Math.max(side / bitmap.width, side / bitmap.height); const w = bitmap.width * scale, h = bitmap.height * scale;
        target.getContext('2d')?.drawImage(bitmap, (side - w) / 2, (side - h) / 2, w, h); bitmap.close(); setState('shown');
      } catch { if (alive) setState('failed'); }
    })();
    return () => { alive = false; };
  }, [member.id, locale]);
  return <>
    <canvas ref={canvas} className="team-photo-preview" role="img" aria-label={fill(c.photo.current, { name: member.name })} data-state={state} hidden={state === 'failed'} />
    {state === 'failed' && <p role="alert">{c.photo.failed}</p>}
  </>;
}

function PhotoSection({ member, onChanged, reload }: SectionProps) {
  const { locale } = useI18n(); const c = teamCopy(locale);
  const { busy, error, run, clear } = useAction();
  const [file, setFile] = useState<File | null>(null);
  const [attested, setAttested] = useState(false);
  const [note, setNote] = useState(''); const [local, setLocal] = useState('');
  const input = useRef<HTMLInputElement>(null);
  // Counts the photos stored from this screen: the picture is read again after each one. The upload
  // time in the answer cannot serve for this, two uploads in the same second carry the same one.
  const [version, setVersion] = useState(0);
  useEffect(() => { if (conflict(error)) void reload(); }, [error]); // eslint-disable-line react-hooks/exhaustive-deps
  // The statement is for one picture: choosing another, or sending one, unticks it.
  const choose = (next: File | null) => { setFile(next); setAttested(false); setLocal(''); setNote(''); clear(); };

  async function upload() {
    if (!file) return;
    if (member.published && !member.photoAlt) { setLocal(c.photo.altNeeded); return; }
    if (member.published && !attested) { setLocal(c.photo.attestNeeded); return; }
    setLocal(''); setNote('');
    const done = await run(token => teamAdmin.uploadPhoto(member.id, file, member.published && attested, token, locale));
    // Whatever the answer, the statement given for this upload is not kept for another.
    setAttested(false);
    if (done) { setFile(null); if (input.current) input.current.value = ''; setNote(c.photo.uploaded); setVersion(v => v + 1); onChanged(done.value); }
  }
  async function remove() {
    setLocal(''); setNote('');
    const done = await run(token => teamAdmin.deletePhoto(member.id, token, locale));
    if (done) { setNote(c.photo.removed); onChanged(done.value); }
  }
  return <div className="donation-action"><fieldset disabled={busy}>
    <legend>{c.photo.title}</legend>
    {member.photo ? <>
      <StaffPhoto key={version} member={member} />
      <p className="donation-note">{member.photo.public ? c.photo.isPublic : c.photo.isPrivate}</p>
    </> : <p>{c.photo.none}</p>}
    <div className="identity-field"><label htmlFor="team-photo-file">{c.photo.choose}</label>
      <input ref={input} id="team-photo-file" type="file" accept="image/jpeg,image/png" aria-describedby="team-photo-hint" onChange={e => choose(e.target.files?.[0] ?? null)} />
      <small id="team-photo-hint">{c.photo.chooseHint}</small></div>
    {file && member.published && <div className="team-attest">
      <p><strong>{c.photo.attestTitle}</strong></p>
      <label className="team-check"><input type="checkbox" checked={attested} onChange={e => { setAttested(e.target.checked); setLocal(''); }} /><span>{c.photo.attest}</span></label>
    </div>}
    {local && <p className="identity-error" role="alert">{local}</p>}
    <Problem c={c} error={error} />
    <div className="team-buttons">
      <button type="button" className="identity-primary" disabled={!file} onClick={() => void upload()}>{busy ? c.photo.uploading : member.photo ? c.photo.replace : c.photo.upload}</button>
      {member.photo && <button type="button" className="donation-secondary" onClick={() => void remove()}>{c.photo.remove}</button>}
    </div>
    <p role="status" className="donation-ok">{note}</p>
  </fieldset></div>;
}

function PublishSection({ member, onChanged, reload }: SectionProps) {
  const { locale } = useI18n(); const c = teamCopy(locale);
  const { busy, error, run } = useAction();
  const [consent, setConsent] = useState(false); const [photoConsent, setPhotoConsent] = useState(false);
  const [note, setNote] = useState(''); const [local, setLocal] = useState('');
  useEffect(() => { if (conflict(error) || error?.code === 'team_member_incomplete') void reload(); }, [error]); // eslint-disable-line react-hooks/exhaustive-deps
  const photoReady = !!member.photo && !!member.photoAlt;

  async function publish(event: FormEvent) {
    event.preventDefault(); setNote('');
    if (!consent) { setLocal(c.publish.consentNeeded); return; }
    setLocal('');
    const withPhoto = photoReady && photoConsent;
    const done = await run(token => teamAdmin.publish(member.id, withPhoto, token, locale));
    // The boxes are for one publication: they start unticked the next time, whatever the answer.
    setConsent(false); setPhotoConsent(false);
    if (done) { setNote(c.publish.done); onChanged(done.value); }
  }
  async function unpublish() {
    setNote(''); setLocal('');
    const done = await run(token => teamAdmin.unpublish(member.id, token, locale));
    if (done) { setNote(c.publish.undone); onChanged(done.value); }
  }
  return <form className="donation-action" onSubmit={publish}><fieldset disabled={busy}>
    <legend>{c.publish.title}</legend>
    {member.published ? <>
      <p>{member.publishedAt ? fill(c.publish.publishedSince, { date: formatDate(member.publishedAt, locale, true) }) : c.list.published}</p>
      {member.consent && <p className="donation-note">{fill(c.publish.attestedBy, { date: formatDate(member.consent.attestedAt, locale, true) })} <bdi>{member.consent.attestedBy.displayName}</bdi>. {member.consent.photo ? c.publish.coversPhoto : c.publish.noPhotoCover}</p>}
      <p className="donation-note">{c.publish.warning}</p>
      <Problem c={c} error={error} />
      <div className="team-buttons"><button type="button" className="donation-secondary" onClick={() => void unpublish()}>{c.publish.unpublish}</button></div>
    </> : <>
      <p>{c.publish.notPublished}</p>
      <p className="donation-note">{c.publish.warning}</p>
      <label className="team-check"><input type="checkbox" checked={consent} onChange={e => { setConsent(e.target.checked); setLocal(''); }} /><span>{c.publish.consent}</span></label>
      {photoReady
        ? <label className="team-check"><input type="checkbox" checked={photoConsent} onChange={e => setPhotoConsent(e.target.checked)} /><span>{c.publish.photoConsent}</span></label>
        : <p className="donation-note">{c.publish.photoConsentUnavailable}</p>}
      {local && <p className="identity-error" role="alert">{local}</p>}
      <Problem c={c} error={error} />
      <div className="team-buttons"><button type="submit" className="identity-primary">{busy ? c.publish.publishing : c.publish.publish}</button></div>
    </>}
    <p role="status" className="donation-ok">{note}</p>
  </fieldset></form>;
}

function DeleteSection({ member }: { member: Member }) {
  const { locale } = useI18n(); const c = teamCopy(locale); const navigate = useNavigate();
  const { busy, error, run } = useAction();
  const [asking, setAsking] = useState(false);
  async function remove() {
    const done = await run(token => teamAdmin.remove(member.id, token, locale));
    if (done) navigate('/admin/team', { replace: true });
  }
  return <div className="donation-action"><fieldset disabled={busy}>
    <legend>{c.remove.title}</legend>
    <p>{c.remove.intro}</p>
    <Problem c={c} error={error} />
    {asking
      ? <div className="team-buttons">
          <button type="button" className="identity-primary team-danger" onClick={() => void remove()}>{c.remove.confirm} <bdi>{member.name}</bdi></button>
          <button type="button" className="donation-secondary" onClick={() => setAsking(false)}>{c.remove.cancel}</button>
        </div>
      : <div className="team-buttons"><button type="button" className="donation-secondary" onClick={() => setAsking(true)}>{c.remove.start}</button></div>}
  </fieldset></div>;
}
