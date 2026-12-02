// Sample case administration for the mock build only (VITE_API_MODE=mock): fictional cases kept in
// memory. It follows contract/case-administration.md closely enough to exercise the screens (states,
// completeness, consent, pictures private until described); who may act is the real server's rule
// and is not imitated here. Never loaded by a real-API build.
import { CaseAdminError, type CaseAdmin, type CasePicture, type StaffCase, type StaffUpdate } from './case-admin-client';

const now = () => new Date().toISOString().replace(/\.\d+Z$/, 'Z');
const author = { id: 'acc_MockAdministrator00001', displayName: 'Sample Admin' };
const reviewer = { id: 'acc_MockSuperAdmin000000001', displayName: 'Sample Reviewer' };
let serial = 0;
const id = (prefix: string) => prefix + '_Mock' + String(++serial).padStart(18, '0');
let nextNumber = 16;
const files = new Map<string, Blob>();
const fail = (code: string, status = 409, fields: { name: string; code: string }[] = []) => { throw new CaseAdminError(code, code, status, fields); };

function blank(code: string, over: Partial<StaffCase> = {}): StaffCase {
  return { code, state: 'draft', author, category: 'education', title: { en: null, fr: null }, summary: { en: null, fr: null }, story: { en: null, fr: null },
    publicName: '', goal: null, deadline: null, deadlineTimezone: null, paused: false, acceptingDonations: false, collectionEndedAt: null,
    collectionGoalReached: null, withdrawnAt: null, reviewFlag: false, featuredRank: null, publishedAt: null, cover: null, gallery: [], consent: null,
    reviewComments: [], received: 0, delivered: 0, createdAt: now(), updatedAt: now(), ...over };
}
let cases: StaffCase[] = [
  blank('HELP-015', { state: 'in_review', title: { en: 'School fees for three children', fr: null }, summary: { en: 'A mother of three needs help with school fees and supplies this term.', fr: null },
    story: { en: 'Fictional sample. A mother of three raises her children alone, and the income from the market no longer covers the school fees.', fr: null }, goal: 120000 }),
  blank('HELP-014', { state: 'active', title: { en: 'Fictional sample: rent for a family', fr: 'Exemple fictif : le loyer d’une famille' },
    summary: { en: 'A fictional family needs help with three months of rent.', fr: 'Une famille fictive a besoin d’aide pour trois mois de loyer.' },
    story: { en: 'Fictional sample. A family fell behind on rent after an illness kept the father from working for two months.', fr: 'Exemple fictif. Une famille a pris du retard sur son loyer après une maladie qui a empêché le père de travailler deux mois.' },
    category: 'housing', goal: 90000, acceptingDonations: true, publishedAt: now(), received: 35000,
    consent: { story: true, name: false, pictures: true, picturesInEmails: false, guardian: false, consentGivenOn: now().slice(0, 10), attestedAt: now(), attestedBy: author } }),
];
const updates = new Map<string, StaffUpdate[]>();
const privateRecords = new Map<string, { fullName: string; contact: string; notes: string }>();
const histories = new Map<string, NonNullable<StaffCase['consent']>[]>();
let featured: string[] = ['HELP-014'];
let fundText = { title: { en: 'General fund', fr: 'Fonds général' }, summary: { en: 'Gifts that are not for one case, allocated to cases as they need it.', fr: 'Des dons qui ne sont pas pour un cas, attribués aux cas selon leurs besoins.' },
  story: { en: 'The general fund receives gifts that are not for one case. The team allocates them to the cases that need it most.', fr: 'Le fonds général reçoit les dons qui ne sont pas destinés à un cas. L’équipe les attribue aux cas qui en ont le plus besoin.' } };

const published = (c: StaffCase) => ['active', 'funded', 'delivered', 'closed'].includes(c.state);
const find = (code: string) => cases.find(c => c.code === code.toUpperCase()) ?? fail('case_not_found', 404);
const save = (next: StaffCase) => { const done = refreshPictures({ ...next, updatedAt: now() }); cases = cases.map(c => c.code === done.code ? done : c); return done; };
const described = (p: CasePicture) => !!p.alt.en && !!p.alt.fr;
function refreshPictures(c: StaffCase): StaffCase {
  const show = (p: CasePicture): CasePicture => { const on = published(c) && !c.withdrawnAt && !!c.consent?.pictures && described(p);
    return { ...p, public: on, url: on ? `/media/public/Mock${p.id.slice(-18)}0000/display.jpg` : null, thumbnailUrl: on ? `/media/public/Mock${p.id.slice(-18)}0000/thumb.jpg` : null }; };
  return { ...c, cover: c.cover && show(c.cover), gallery: c.gallery.map(show) };
}
function incomplete(c: StaffCase) {
  const fields: { name: string; code: string }[] = [];
  for (const f of ['title', 'summary', 'story'] as const) for (const l of ['en', 'fr'] as const) if (!c[f][l]) fields.push({ name: `${f}.${l}`, code: 'required' });
  for (const p of [c.cover, ...c.gallery]) if (p && !described(p)) fields.push({ name: `pictures.${p.id}.alt`, code: 'required' });
  return fields;
}
function picture(kind: CasePicture['kind'], file: Blob, position: number | null): CasePicture {
  const pid = id('cpic'); files.set(pid, file);
  return { id: pid, kind, position, alt: { en: null, fr: null }, format: file.type === 'image/png' ? 'png' : 'jpeg', width: 1600, height: 1067, bytes: file.size, uploadedAt: now(), public: false, url: null, thumbnailUrl: null };
}
const checkFile = (file: Blob) => { if (file.type !== 'image/jpeg' && file.type !== 'image/png') fail('unsupported_media_type', 415); };
const accepting = (c: StaffCase) => !c.paused && !c.collectionEndedAt && (c.state === 'active' || c.state === 'funded');

export const mockCaseAdmin: CaseAdmin = {
  async list(state) {
    const items = cases.filter(c => !state || c.state === state).sort((a, b) => b.updatedAt.localeCompare(a.updatedAt)).map(c => ({
      code: c.code, state: c.state, author: c.author, title: c.title, category: c.category, acceptingDonations: c.acceptingDonations, paused: c.paused,
      received: c.received, goal: c.goal, reviewFlag: c.reviewFlag, featuredRank: c.featuredRank, withdrawn: !!c.withdrawnAt, updatedAt: c.updatedAt }));
    return { items, page: 1, pageSize: 50, totalItems: items.length };
  },
  async get(code) { return find(code); },
  async create(body) {
    if (!body.title.en && !body.title.fr) fail('validation_error', 400, [{ name: 'title', code: 'required' }]);
    const c = blank('HELP-' + String(nextNumber++).padStart(3, '0'), { ...body }); cases = [c, ...cases]; return c;
  },
  async update(code, body) {
    const c = find(code); if (c.withdrawnAt) fail('case_state_conflict');
    const next = { ...c, ...body };
    if (published(c) && incomplete(next).length) fail('case_incomplete', 409, incomplete(next));
    return save(next);
  },
  async act(code, action) {
    const c = find(code);
    switch (action) {
      case 'submit': if (c.state !== 'draft') fail('case_state_conflict'); return save({ ...c, state: 'in_review' });
      case 'withdraw-submission': if (c.state !== 'in_review') fail('case_state_conflict'); return save({ ...c, state: 'draft' });
      case 'approve': {
        if (c.state !== 'in_review') fail('case_state_conflict');
        if (incomplete(c).length) fail('case_incomplete', 409, incomplete(c));
        if (!c.consent?.story || (c.publicName && !c.consent.name)) fail('case_consent_missing');
        return save({ ...c, state: 'active', publishedAt: now(), acceptingDonations: true });
      }
      case 'pause': if (!accepting(c)) fail('case_state_conflict'); featured = featured.filter(x => x !== c.code); return save({ ...c, paused: true, acceptingDonations: false, featuredRank: null });
      case 'resume': if (!c.paused || c.collectionEndedAt) fail('case_state_conflict'); return save({ ...c, paused: false, acceptingDonations: true });
      case 'end-collection': if (c.collectionEndedAt || !published(c)) fail('case_state_conflict'); featured = featured.filter(x => x !== c.code);
        return save({ ...c, collectionEndedAt: now(), collectionGoalReached: c.goal !== null && c.received >= c.goal, acceptingDonations: false, featuredRank: null });
      case 'close': if (c.state !== 'delivered' && !(c.state === 'active' && c.collectionEndedAt && c.received === 0)) fail('case_state_conflict'); return save({ ...c, state: 'closed' });
      case 'review-flag/clear': return save({ ...c, reviewFlag: false });
      case 'delete': if (c.state !== 'draft') fail('case_state_conflict'); cases = cases.filter(x => x.code !== c.code); return null;
      case 'cover/delete': if (!c.cover) fail('case_photo_not_found', 404); return save({ ...c, cover: null });
      case 'handover-photo/delete': return c;
    }
  },
  async sendBack(code, comment) {
    const c = find(code); if (c.state !== 'in_review') fail('case_state_conflict');
    return save({ ...c, state: 'draft', reviewComments: [{ comment, by: reviewer, at: now() }, ...c.reviewComments] });
  },
  async deliver(code, body) {
    const c = find(code); if (c.state !== 'active' && c.state !== 'funded') fail('case_state_conflict');
    if (body.useHandoverPhoto && (!body.handoverPhotoAlt || !body.handoverText)) fail('validation_error', 400, [{ name: body.handoverText ? 'handoverPhotoAlt' : 'handoverText', code: 'required' }]);
    if (body.handoverText) updates.set(c.code, [{ id: id('upd'), caseCode: c.code, text: body.handoverText, writtenIn: body.handoverText.fr && !body.handoverText.en ? 'fr' : 'en', postedAt: now(), editedAt: null, removedAt: null, author, photo: null, photoAlt: null }, ...(updates.get(c.code) ?? [])]);
    featured = featured.filter(x => x !== c.code);
    return save({ ...c, state: 'delivered', collectionEndedAt: c.collectionEndedAt ?? now(), collectionGoalReached: c.collectionGoalReached ?? (c.goal !== null && c.received >= c.goal), acceptingDonations: false, featuredRank: null });
  },
  async reopen(code, reopenCollection) {
    const c = find(code); if (c.state !== 'delivered' && c.state !== 'closed') fail('case_state_conflict');
    const funded = c.goal !== null && c.received >= c.goal;
    return save({ ...c, state: funded ? 'funded' : 'active', ...(reopenCollection ? { collectionEndedAt: null, collectionGoalReached: null, acceptingDonations: !c.paused } : {}) });
  },
  async withdraw(code) {
    const c = find(code); if (!published(c) || c.withdrawnAt) fail('case_state_conflict');
    const notice = { en: 'This case was withdrawn at the request of the person concerned.', fr: 'Ce cas a été retiré à la demande de la personne concernée.' };
    privateRecords.delete(c.code); featured = featured.filter(x => x !== c.code);
    updates.set(c.code, (updates.get(c.code) ?? []).map(u => ({ ...u, text: notice, photo: null })));
    return save({ ...c, title: { en: 'Withdrawn', fr: 'Retiré' }, summary: notice, story: { en: notice.en + ' Its numbers stay public.', fr: notice.fr + ' Ses chiffres restent publics.' },
      publicName: '', cover: null, gallery: [], withdrawnAt: now(), collectionEndedAt: c.collectionEndedAt ?? now(), acceptingDonations: false, featuredRank: null });
  },
  async privateRecord(code) { find(code); return privateRecords.get(code) ?? { fullName: '', contact: '', notes: '' }; },
  async setPrivateRecord(code, body) { find(code); privateRecords.set(code, body); return body; },
  async consentHistory(code) { find(code); return { attestations: histories.get(code) ?? [] }; },
  async attest(code, body) {
    const c = find(code); if (c.withdrawnAt) fail('case_state_conflict');
    if (body.picturesInEmails && !body.pictures) fail('validation_error', 400, [{ name: 'picturesInEmails', code: 'invalid_value' }]);
    if (published(c) && !body.story) fail('case_state_conflict');
    const consent = { ...body, attestedAt: now(), attestedBy: author };
    histories.set(code, [consent, ...(histories.get(code) ?? [])]);
    return save({ ...c, consent, publicName: body.name ? c.publicName : '' });
  },
  async picture(_, pictureId) { const blob = files.get(pictureId); if (!blob) fail('case_photo_not_found', 404); return blob!; },
  async uploadCover(code, file) { checkFile(file); const c = find(code); const next = picture('cover', file, null); if (c.cover) next.alt = c.cover.alt; return save({ ...c, cover: next }); },
  async addGallery(code, file) { checkFile(file); const c = find(code); if (c.gallery.length >= 8) fail('case_photo_limit'); return save({ ...c, gallery: [...c.gallery, picture('gallery', file, c.gallery.length + 1)] }); },
  async replaceGallery(code, pictureId, file) {
    checkFile(file); const c = find(code); const old = c.gallery.find(p => p.id === pictureId) ?? fail('case_photo_not_found', 404);
    const next = { ...picture('gallery', file, old!.position), alt: old!.alt }; return save({ ...c, gallery: c.gallery.map(p => p.id === pictureId ? next : p) });
  },
  async deleteGallery(code, pictureId) { const c = find(code); if (!c.gallery.some(p => p.id === pictureId)) fail('case_photo_not_found', 404);
    return save({ ...c, gallery: c.gallery.filter(p => p.id !== pictureId).map((p, i) => ({ ...p, position: i + 1 })) }); },
  async orderGallery(code, pictureIds) {
    const c = find(code);
    if (pictureIds.length !== c.gallery.length || new Set(pictureIds).size !== pictureIds.length || pictureIds.some(x => !c.gallery.some(p => p.id === x))) fail('case_state_conflict');
    return save({ ...c, gallery: pictureIds.map((x, i) => ({ ...c.gallery.find(p => p.id === x)!, position: i + 1 })) });
  },
  async describe(code, pictures) {
    const c = find(code); const alt = new Map(pictures.map(p => [p.id, p.alt]));
    return save({ ...c, cover: c.cover && { ...c.cover, alt: alt.get(c.cover.id) ?? c.cover.alt }, gallery: c.gallery.map(p => ({ ...p, alt: alt.get(p.id) ?? p.alt })) });
  },
  async uploadHandover(code, file) { checkFile(file); return find(code); },
  async updates(code) { find(code); return updates.get(code) ?? []; },
  async postUpdate(code, body) {
    const c = find(code); if (!published(c) || c.withdrawnAt) fail('case_state_conflict');
    const u: StaffUpdate = { id: id('upd'), caseCode: c.code, text: body.text, writtenIn: body.text.en ? 'en' : 'fr', postedAt: now(), editedAt: null, removedAt: null, author, photo: null, photoAlt: body.photoAlt };
    updates.set(c.code, [u, ...(updates.get(c.code) ?? [])]); return u;
  },
  async editUpdate(code, updateId, body) { return changeUpdate(code, updateId, u => ({ ...u, text: body.text, photoAlt: body.photoAlt, editedAt: now() })); },
  async translateUpdate(code, updateId, target, text) { return changeUpdate(code, updateId, u => ({ ...u, text: { ...u.text, [target]: text } })); },
  async removeUpdate(code, updateId) { return changeUpdate(code, updateId, u => ({ ...u, removedAt: now(), photo: null })); },
  async uploadUpdatePicture(code, updateId, file) { checkFile(file); return changeUpdate(code, updateId, u => ({ ...u, photo: picture('update', file, null) })); },
  async deleteUpdatePicture(code, updateId) { return changeUpdate(code, updateId, u => ({ ...u, photo: null })); },
  async featured() { return featured; },
  async setFeatured(codes) {
    if (codes.length > 4) fail('validation_error', 400, [{ name: 'codes', code: 'too_long' }]);
    for (const code of codes) { const c = find(code); if (!accepting(c) || c.withdrawnAt) fail('case_state_conflict'); }
    featured = codes.map(x => x.toUpperCase()); cases = cases.map(c => ({ ...c, featuredRank: featured.includes(c.code) ? featured.indexOf(c.code) + 1 : null })); return featured;
  },
  async fund() { return fundText; },
  async setFund(body) { fundText = body; return fundText; },
};

function changeUpdate(code: string, updateId: string, change: (u: StaffUpdate) => StaffUpdate) {
  find(code); const list = updates.get(code) ?? [];
  const u = list.find(x => x.id === updateId) ?? fail('case_update_not_found', 404);
  const next = change(u!); updates.set(code, list.map(x => x.id === updateId ? next : x)); return next;
}
