// Client for site administration (contract 0.13.0, contract/site-administration.md): categories, the
// audit log, contact messages, and the public contact form. No change here asks for the re-check (SI 1,
// C1): the session, the permission and the screen's token (I&S 9.1) are enough. Each change is sent
// once and never resent by this code; activating, deactivating and deleting send no body (test 1.5).
// The answers are never cached. The audit filters travel in a POST body, never in an address (SI 3.1).
// No fallback to mock data in real-API mode.
import { siteAdminPaths, type SiteAdminOperations } from './generated/identity-api';
import type { Locale } from './public-types';
import { SuperAdminError } from './super-admin-client';

type Op = SiteAdminOperations;
export type AdminCategory = Op['createCategory']['response'];
export type AdminCategoryList = Op['listAdminCategories']['response'];
export type CategoryCreate = Op['createCategory']['request'];
export type CategoryNames = Op['renameCategory']['request']['labels'];
export type AuditFilters = Omit<Op['searchAuditEvents']['request'], 'before'>;
export type AuditPage = Op['searchAuditEvents']['response'];
export type AuditEvent = AuditPage['events'][number];
export type AuditEventDetail = Op['getAuditEvent']['response'];
export type AuditKind = AuditEvent['kind'];
export type AuditOutcome = AuditEvent['outcome'];
export type AuditActor = AuditEvent['actor'];
export type AuditTarget = AuditEvent['target'];
export type ContactRequest = Op['sendContactMessage']['request'];
export type ContactTopic = ContactRequest['topic'];
export type ContactMessage = Op['setContactMessageAnswered']['response'];
export type ContactPage = Op['listContactMessages']['response'];
export type MessageState = NonNullable<Op['listContactMessages']['query']['state']>;

export { SuperAdminError as SiteAdminError };

const base = '/api';
type PathKey = 'categoryId' | 'eventId' | 'messageId';
const path = (template: string, values: Partial<Record<PathKey, string>> = {}) =>
  template.replace(/\{(categoryId|eventId|messageId)\}/g, (_, key: PathKey) => encodeURIComponent(values[key] ?? ''));
const common = (locale: Locale) => ({ Accept: 'application/json', 'Accept-Language': locale });

async function failure(response: Response): Promise<SuperAdminError> {
  const body = await response.json().catch(() => null);
  const fields = Array.isArray(body?.error?.fields) ? body.error.fields.filter((f: unknown): f is { name: string; code: string } => !!f && typeof (f as { name: unknown }).name === 'string') : [];
  const after = Number(response.headers.get('Retry-After'));
  return new SuperAdminError(body?.error?.code ?? 'unknown', body?.error?.message ?? response.statusText, response.status, fields, Number.isFinite(after) && after > 0 ? after : null);
}
async function send(input: string, init: RequestInit): Promise<Response> {
  try { return await fetch(input, { credentials: 'same-origin', redirect: 'error', referrerPolicy: 'no-referrer', cache: 'no-store', ...init }); }
  catch { throw new SuperAdminError('network_error', 'Could not connect', 0); }
}
async function get<T>(target: string, locale: Locale): Promise<T> {
  const response = await send(base + target, { headers: common(locale) });
  if (!response.ok) throw await failure(response);
  return response.json() as Promise<T>;
}
/** A POST; `body` undefined sends none (the operations that define no body, I&S 9.3). */
async function post(target: string, body: unknown, token: string, locale: Locale): Promise<Response> {
  const response = await send(base + target, {
    method: 'POST',
    headers: { ...common(locale), 'X-CSRF-TOKEN': token, ...(body === undefined ? {} : { 'Content-Type': 'application/json' }) },
    ...(body === undefined ? {} : { body: JSON.stringify(body) }),
  });
  if (!response.ok) throw await failure(response);
  return response;
}
const json = <T>(response: Response) => response.json() as Promise<T>;

export interface SiteAdminClient {
  categories(locale: Locale): Promise<AdminCategoryList>;
  createCategory(body: CategoryCreate, token: string, locale: Locale): Promise<AdminCategory>;
  renameCategory(categoryId: string, labels: CategoryNames, token: string, locale: Locale): Promise<AdminCategory>;
  setCategoryOrder(categoryIds: string[], token: string, locale: Locale): Promise<AdminCategoryList>;
  activateCategory(categoryId: string, token: string, locale: Locale): Promise<AdminCategory>;
  deactivateCategory(categoryId: string, token: string, locale: Locale): Promise<AdminCategory>;
  searchAudit(filters: AuditFilters, before: string | null, token: string, locale: Locale): Promise<AuditPage>;
  auditEvent(eventId: number, locale: Locale): Promise<AuditEventDetail>;
  messages(state: MessageState, before: string | null, locale: Locale): Promise<ContactPage>;
  setAnswered(messageId: string, answered: boolean, token: string, locale: Locale): Promise<ContactMessage>;
  deleteMessage(messageId: string, token: string, locale: Locale): Promise<void>;
  sendContact(body: ContactRequest, token: string, locale: Locale): Promise<void>;
}

const p = siteAdminPaths;
const realClient: SiteAdminClient = {
  categories: locale => get(p.listAdminCategories, locale),
  createCategory: async (body, token, locale) => json(await post(p.createCategory, body, token, locale)),
  renameCategory: async (categoryId, labels, token, locale) => json(await post(path(p.renameCategory, { categoryId }), { labels }, token, locale)),
  setCategoryOrder: async (categoryIds, token, locale) => json(await post(p.setCategoryOrder, { categoryIds }, token, locale)),
  activateCategory: async (categoryId, token, locale) => json(await post(path(p.activateCategory, { categoryId }), undefined, token, locale)),
  deactivateCategory: async (categoryId, token, locale) => json(await post(path(p.deactivateCategory, { categoryId }), undefined, token, locale)),
  searchAudit: async (filters, before, token, locale) => json(await post(p.searchAuditEvents, before ? { ...filters, before } : filters, token, locale)),
  auditEvent: (eventId, locale) => get(path(p.getAuditEvent, { eventId: String(eventId) }), locale),
  messages: (state, before, locale) => {
    const query = new URLSearchParams({ state }); if (before) query.set('before', before);
    return get(p.listContactMessages + '?' + query.toString(), locale);
  },
  setAnswered: async (messageId, answered, token, locale) => json(await post(path(p.setContactMessageAnswered, { messageId }), { answered }, token, locale)),
  deleteMessage: async (messageId, token, locale) => { await post(path(p.deleteContactMessage, { messageId }), undefined, token, locale); },
  sendContact: async (body, token, locale) => { await post(p.sendContactMessage, body, token, locale); },
};

// The design preview (mock mode) shows the screens with fictional categories, events and messages;
// every staff change is refused there, and the contact form only says it was sent. Never in a real build.
const sampleCategories = (): AdminCategoryList => ({ categories: [
  ['education', 'Education', 'Éducation', 4], ['medical', 'Medical', 'Santé', 3], ['housing', 'Housing', 'Logement', 2],
  ['family', 'Family', 'Famille', 2], ['emergency', 'Emergency', 'Urgence', 1], ['other', 'Other', 'Autre', 0],
].map(([id, en, fr, cases], i) => ({ id: id as string, labels: { en: en as string, fr: fr as string }, position: i + 1, active: true, cases: cases as number })) });
const owner = { kind: 'account' as const, accountId: 'acc_MockOwner0000000000001', displayName: 'Sample Owner', email: 'owner@example.invalid' };
const helper = { kind: 'account' as const, accountId: 'acc_MockHelper000000000001', displayName: 'Sample Helper', email: 'helper@example.invalid' };
const sampleEvents = (): AuditEventDetail[] => [
  { id: 412, occurredAt: '2026-12-05T09:40:00Z', type: 'category.created', kind: 'categories', outcome: 'success', actor: owner, target: null, details: [{ name: 'category', value: 'food' }], clientAddress: '192.0.2.10', requestId: 'req-mock-412' },
  { id: 411, occurredAt: '2026-12-05T09:10:00Z', type: 'session.sign_in', kind: 'access', outcome: 'failure', actor: { kind: 'system' }, target: helper, details: [{ name: 'reason', value: 'password' }], clientAddress: '198.51.100.7', requestId: 'req-mock-411' },
  { id: 410, occurredAt: '2026-12-05T08:00:00Z', type: 'email.abandoned', kind: 'email', outcome: 'failure', actor: { kind: 'system' }, target: null, details: [{ name: 'task', value: 'email-outbox' }], clientAddress: null, requestId: null },
  { id: 409, occurredAt: '2026-12-04T17:30:00Z', type: 'credential.issued', kind: 'staff', outcome: 'success', actor: { kind: 'operator', operator: 'apv' }, target: helper, details: [{ name: 'purpose', value: 'activation' }], clientAddress: null, requestId: null },
  { id: 408, occurredAt: '2026-12-04T16:00:00Z', type: 'sample.future_event', kind: 'other', outcome: 'success', actor: { kind: 'deleted' }, target: null, details: [], clientAddress: '203.0.113.4', requestId: 'req-mock-408' },
];
const sampleMessages = (): ContactMessage[] => [
  { id: 'cmsg_Mock000000000000000001', receivedAt: '2026-12-05T08:20:00Z', name: 'Sample Donor', email: 'donor@example.invalid', topic: 'gift', giftReference: 'ABCD-2345',
    message: 'Hello,\nI sent a fictional gift yesterday.\nCould you check it arrived?', locale: 'fr', account: null, answeredAt: null, answeredBy: null, expiresAt: '2027-12-05T08:20:00Z' },
  { id: 'cmsg_Mock000000000000000002', receivedAt: '2026-12-03T14:00:00Z', name: 'Sample Visitor', email: 'visitor@example.invalid', topic: 'other', giftReference: null,
    message: 'A fictional question about the site.', locale: 'en', account: { kind: 'account', accountId: 'acc_MockDonor00000000000001', displayName: 'Sample Visitor', email: 'visitor@example.invalid' },
    answeredAt: '2026-12-04T09:00:00Z', answeredBy: 'Sample Owner', expiresAt: '2027-12-03T14:00:00Z' },
];
const refused = async (): Promise<never> => { throw new SuperAdminError('forbidden', 'Not in the design preview', 403); };
const mockClient: SiteAdminClient = {
  categories: async () => sampleCategories(),
  createCategory: refused, renameCategory: refused, setCategoryOrder: refused, activateCategory: refused, deactivateCategory: refused,
  searchAudit: async filters => ({ events: sampleEvents().filter(e => !filters.kind || e.kind === filters.kind).map(({ clientAddress: _a, requestId: _r, ...event }) => event), next: null }),
  auditEvent: async eventId => {
    const found = sampleEvents().find(e => e.id === eventId);
    if (!found) throw new SuperAdminError('audit_event_not_found', 'Not found', 404);
    return found;
  },
  messages: async state => {
    const all = sampleMessages();
    const counts = { open: all.filter(m => !m.answeredAt).length, answered: all.filter(m => m.answeredAt).length };
    return { messages: all.filter(m => state === 'all' || (state === 'open') === !m.answeredAt), next: null, counts };
  },
  setAnswered: refused, deleteMessage: refused,
  sendContact: async () => undefined,
};

// Compile-time mode check, so a real build drops the samples (as api does in client.ts).
export const siteAdmin: SiteAdminClient = import.meta.env.VITE_API_MODE === 'mock' ? mockClient : realClient;
