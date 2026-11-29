// Sample team for the mock build only (VITE_API_MODE=mock): fictional people, kept in memory.
// It follows the rules of contract/team-members.md closely enough to exercise the screens; the
// real rules are the server's. Never loaded by a real-API build.
import { TeamError, type Member, type MemberText, type Roster, type TeamAdmin, type TeamList } from './team-client';

const now = () => new Date().toISOString();
const actor = { id: 'acc_MockSuperAdmin000000001', displayName: 'Sample Reviewer' };
let serial = 0;
const newId = () => 'mem_Mock' + String(++serial).padStart(18, '0');
const photos = new Map<string, Blob>();
let members: Member[] = [
  { id: newId(), name: 'Amina Sample', title: { en: 'Founder', fr: 'Fondatrice' }, bio: { en: 'Started the initiative and checks every gift by hand.', fr: 'A lancé l’initiative et vérifie chaque don à la main.' }, photoAlt: null, photo: null, position: 1, published: true, publishedAt: now(), consent: { attestedAt: now(), attestedBy: actor, photo: false }, createdAt: now(), updatedAt: now() },
  { id: newId(), name: 'Idrissa Example', title: { en: 'Co-founder', fr: 'Cofondateur' }, bio: null, photoAlt: null, photo: null, position: 2, published: true, publishedAt: now(), consent: { attestedAt: now(), attestedBy: actor, photo: false }, createdAt: now(), updatedAt: now() },
];
const find = (id: string) => { const m = members.find(x => x.id === id); if (!m) throw new TeamError('team_member_not_found', '', 404); return m; };
const save = (next: Member) => { members = members.map(m => m.id === next.id ? { ...next, updatedAt: now() } : m); return find(next.id); };
const roster = (): Roster => ({ members: [...members].sort((a, b) => a.position - b.position) });

export async function mockList(): Promise<TeamList> {
  return { members: roster().members.filter(m => m.published).map(m => ({ name: m.name, title: m.title, bio: m.bio, photo: null })) };
}

export const mockAdmin: TeamAdmin = {
  roster: async () => roster(),
  async create(body: MemberText) {
    if (members.length >= 24) throw new TeamError('team_limit_reached', '', 409);
    const member: Member = { id: newId(), ...body, photo: null, position: members.length + 1, published: false, publishedAt: null, consent: null, createdAt: now(), updatedAt: now() };
    members = [...members, member]; return member;
  },
  async update(id, body) {
    const m = find(id);
    if (m.published && m.photo?.public && !body.photoAlt) throw new TeamError('team_member_incomplete', '', 409);
    return save({ ...m, ...body });
  },
  async order(memberIds) {
    if (memberIds.length !== members.length || memberIds.some(id => !members.some(m => m.id === id))) throw new TeamError('team_state_conflict', '', 409);
    members = members.map(m => ({ ...m, position: memberIds.indexOf(m.id) + 1 })); return roster();
  },
  async publish(id, photoConsentAttested) {
    const m = find(id);
    if (m.published) throw new TeamError('team_state_conflict', '', 409);
    if (photoConsentAttested && (!m.photo || !m.photoAlt)) throw new TeamError('team_member_incomplete', '', 409);
    return save({ ...m, published: true, publishedAt: now(), consent: { attestedAt: now(), attestedBy: actor, photo: photoConsentAttested }, photo: m.photo && { ...m.photo, public: photoConsentAttested } });
  },
  async unpublish(id) {
    const m = find(id);
    if (!m.published) throw new TeamError('team_state_conflict', '', 409);
    return save({ ...m, published: false, publishedAt: null, consent: null, photo: m.photo && { ...m.photo, public: false, url: null } });
  },
  async remove(id) {
    find(id); photos.delete(id);
    members = members.filter(m => m.id !== id).sort((a, b) => a.position - b.position).map((m, i) => ({ ...m, position: i + 1 })); return null;
  },
  async photo(id) { const blob = photos.get(id); if (!blob) throw new TeamError('team_photo_not_found', '', 404); return blob; },
  async uploadPhoto(id, file, attested) {
    const m = find(id);
    if (m.published && !attested) throw new TeamError('team_attestation_required', '', 409);
    if (!m.published && attested) throw new TeamError('team_state_conflict', '', 409);
    if (m.published && !m.photoAlt) throw new TeamError('team_member_incomplete', '', 409);
    if (file.type !== 'image/jpeg' && file.type !== 'image/png') throw new TeamError('unsupported_media_type', '', 415);
    photos.set(id, file);
    return save({ ...m, photo: { format: file.type === 'image/png' ? 'png' : 'jpeg', width: 800, height: 800, bytes: file.size, uploadedAt: now(), public: m.published, url: null },
      consent: m.published ? { attestedAt: now(), attestedBy: actor, photo: true } : m.consent });
  },
  async deletePhoto(id) { const m = find(id); photos.delete(id); return save({ ...m, photo: null, consent: m.consent && { ...m.consent, photo: false } }); },
};
