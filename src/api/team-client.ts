// Client for the team of the About page (contract 0.5.0, contract/team-members.md).
// The public read needs no session. Every other operation needs a fully signed-in session holding
// team.manage; the server decides. A POST is sent once with the token the screen was opened with
// and is never resent by this code (I&S 9.1). No fallback to mock data in real-API mode.
import { ApiError } from './client';
import { publicReadPaths, type PublicReadOperations } from './generated/public-api';
import { teamPaths, type TeamOperations } from './generated/identity-api';
import type { Locale } from './public-types';

type Op = TeamOperations;
export type TeamList = PublicReadOperations['listTeamMembers']['response'];
export type PublicMember = TeamList['members'][number];
export type Roster = Op['listTeamRoster']['response'];
export type Member = Roster['members'][number];
export type MemberText = Op['createTeamMember']['request'];
export type FieldProblem = { name: string; code: string };

export class TeamError extends ApiError {
  constructor(code: string, message: string, status: number, public fields: FieldProblem[] = []) { super(code, message, status); }
}

const base = '/api';
const withId = (template: string, id: string) => template.replace('{memberId}', encodeURIComponent(id));
const common = (locale: Locale) => ({ Accept: 'application/json', 'Accept-Language': locale });

async function failure(response: Response): Promise<TeamError> {
  const body = await response.json().catch(() => null);
  const fields = Array.isArray(body?.error?.fields) ? body.error.fields.filter((f: unknown): f is FieldProblem => !!f && typeof (f as FieldProblem).name === 'string') : [];
  return new TeamError(body?.error?.code ?? 'unknown', body?.error?.message ?? response.statusText, response.status, fields);
}
async function send(input: string, init: RequestInit): Promise<Response> {
  try { return await fetch(input, { credentials: 'same-origin', redirect: 'error', referrerPolicy: 'no-referrer', ...init }); }
  catch { throw new TeamError('network_error', 'Could not connect', 0); }
}
async function get<T>(path: string, locale: Locale): Promise<T> {
  const response = await send(base + path, { cache: 'no-store', headers: common(locale) });
  if (!response.ok) throw await failure(response);
  return response.json() as Promise<T>;
}
async function post<T>(path: string, body: unknown, token: string, locale: Locale): Promise<T> {
  const response = await send(base + path, {
    method: 'POST', cache: 'no-store',
    headers: { ...common(locale), 'X-CSRF-TOKEN': token, ...(body === null ? {} : { 'Content-Type': 'application/json' }) },
    ...(body === null ? {} : { body: JSON.stringify(body) }),
  });
  if (!response.ok) throw await failure(response);
  return (response.status === 204 ? null : await response.json()) as T;
}

/** The session's token, read when a screen opens and sent with every POST made from it (I&S 9.1). */
export async function readTeamToken(locale: Locale): Promise<string> {
  const value = await get<{ token?: unknown }>('/auth/csrf', locale);
  if (typeof value.token !== 'string') throw new TeamError('invalid_response', 'Unexpected response', 200);
  return value.token;
}

export interface TeamAdmin {
  roster(locale: Locale): Promise<Roster>;
  create(body: MemberText, token: string, locale: Locale): Promise<Member>;
  update(id: string, body: MemberText, token: string, locale: Locale): Promise<Member>;
  order(memberIds: string[], token: string, locale: Locale): Promise<Roster>;
  publish(id: string, photoConsentAttested: boolean, token: string, locale: Locale): Promise<Member>;
  unpublish(id: string, token: string, locale: Locale): Promise<Member>;
  remove(id: string, token: string, locale: Locale): Promise<null>;
  /** The stored photo as a picture fetched with the session; never a stored copy (section 11). */
  photo(id: string, locale: Locale): Promise<Blob>;
  /** `attested` sets the consent header for this one upload only (section 5.4). */
  uploadPhoto(id: string, file: Blob, attested: boolean, token: string, locale: Locale): Promise<Member>;
  deletePhoto(id: string, token: string, locale: Locale): Promise<Member>;
}

const realAdmin: TeamAdmin = {
  roster: locale => get<Roster>(teamPaths.listTeamRoster, locale),
  create: (body, token, locale) => post<Member>(teamPaths.createTeamMember, body, token, locale),
  update: (id, body, token, locale) => post<Member>(withId(teamPaths.updateTeamMember, id), body, token, locale),
  order: (memberIds, token, locale) => post<Roster>(teamPaths.setTeamOrder, { memberIds }, token, locale),
  publish: (id, photoConsentAttested, token, locale) => post<Member>(withId(teamPaths.publishTeamMember, id), { consentAttested: true, photoConsentAttested }, token, locale),
  unpublish: (id, token, locale) => post<Member>(withId(teamPaths.unpublishTeamMember, id), null, token, locale),
  remove: (id, token, locale) => post<null>(withId(teamPaths.deleteTeamMember, id), null, token, locale),
  async photo(id, locale) {
    const response = await send(base + withId(teamPaths.getTeamMemberPhoto, id), { cache: 'no-store', headers: { 'Accept-Language': locale } });
    if (!response.ok) throw await failure(response);
    return response.blob();
  },
  async uploadPhoto(id, file, attested, token, locale) {
    const response = await send(base + withId(teamPaths.uploadTeamMemberPhoto, id), {
      method: 'POST', cache: 'no-store',
      headers: { ...common(locale), 'Content-Type': file.type, 'X-CSRF-TOKEN': token, ...(attested ? { 'X-Photo-Consent-Attested': 'true' } : {}) },
      body: file,
    });
    if (!response.ok) throw await failure(response);
    return response.json() as Promise<Member>;
  },
  deletePhoto: (id, token, locale) => post<Member>(withId(teamPaths.deleteTeamMemberPhoto, id), null, token, locale),
};

async function listReal(locale: Locale): Promise<TeamList> {
  // A public read: cacheable with revalidation, like the other seven.
  const response = await send(base + publicReadPaths.listTeamMembers, { headers: common(locale) });
  if (!response.ok) throw await failure(response);
  return response.json() as Promise<TeamList>;
}

async function loadMock() { return import('./team-mock'); }
// Direct compile-time mode check allows real builds to eliminate the entire mock import.
const mock = import.meta.env.VITE_API_MODE === 'mock';
export const listTeam: (locale: Locale) => Promise<TeamList> = mock ? async () => (await loadMock()).mockList() : listReal;
export const teamAdmin: TeamAdmin = mock ? {
  roster: async () => (await loadMock()).mockAdmin.roster('en'),
  create: async (b, t, l) => (await loadMock()).mockAdmin.create(b, t, l),
  update: async (i, b, t, l) => (await loadMock()).mockAdmin.update(i, b, t, l),
  order: async (m, t, l) => (await loadMock()).mockAdmin.order(m, t, l),
  publish: async (i, p, t, l) => (await loadMock()).mockAdmin.publish(i, p, t, l),
  unpublish: async (i, t, l) => (await loadMock()).mockAdmin.unpublish(i, t, l),
  remove: async (i, t, l) => (await loadMock()).mockAdmin.remove(i, t, l),
  photo: async (i, l) => (await loadMock()).mockAdmin.photo(i, l),
  uploadPhoto: async (i, f, a, t, l) => (await loadMock()).mockAdmin.uploadPhoto(i, f, a, t, l),
  deletePhoto: async (i, t, l) => (await loadMock()).mockAdmin.deletePhoto(i, t, l),
} : realAdmin;
