// Client for super administration (contract 0.12.0, contract/super-administration.md): payment
// methods and administrators, for the super administrator. Every change carries the re-check (the
// password and a fresh authenticator code, SA 2) and the token of the screen (I&S 9.1); it is sent
// once and never resent by this code. The answers are never cached; the re-check and the one-time
// links are never stored. No fallback to mock data in real-API mode.
import { CaseAdminError, type FieldProblem } from './case-admin-client';
import { superAdminPaths, type SuperAdminOperations } from './generated/identity-api';
import type { Locale } from './public-types';

type Op = SuperAdminOperations;
export type AdminMethod = Op['getAdminPaymentMethod']['response'];
export type AdminMethodList = Op['listAdminPaymentMethods']['response'];
export type DetailsVersion = NonNullable<AdminMethod['current']>;
export type MethodCurrency = AdminMethod['currency'];
export type StaffAccount = Op['setStaffCanDisburse']['response'];
export type StaffList = Op['listStaff']['response'];
export type StaffLink = Op['createStaffAccount']['response'];
export type Reauth = Op['deactivatePaymentMethod']['request']['reauth'];
export type MethodCreate = Omit<Op['createPaymentMethod']['request'], 'reauth'>;
export type MethodNames = Op['renamePaymentMethod']['request']['labels'];
export type DetailsBody = Omit<Op['publishPaymentDetails']['request'], 'reauth'>;
export type RecipientBody = DetailsBody['recipient'][number];
export type Attestation = NonNullable<Op['activatePaymentMethod']['request']['attestation']>;
export type StaffCreate = Omit<Op['createStaffAccount']['request'], 'reauth'>;

/** An error of these screens; `retryAfter` is the seconds of a 429's `Retry-After`, when given. */
export class SuperAdminError extends CaseAdminError {
  constructor(code: string, message: string, status: number, fields: FieldProblem[] = [], public retryAfter: number | null = null) { super(code, message, status, fields); }
}

const base = '/api';
const path = (template: string, values: { methodId?: string; accountId?: string } = {}) =>
  template.replace(/\{(methodId|accountId)\}/g, (_, key: 'methodId' | 'accountId') => encodeURIComponent(values[key] ?? ''));
const common = (locale: Locale) => ({ Accept: 'application/json', 'Accept-Language': locale });

async function failure(response: Response): Promise<SuperAdminError> {
  const body = await response.json().catch(() => null);
  const fields = Array.isArray(body?.error?.fields) ? body.error.fields.filter((f: unknown): f is FieldProblem => !!f && typeof (f as FieldProblem).name === 'string') : [];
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
async function post<T>(target: string, body: unknown, token: string, locale: Locale): Promise<T> {
  const response = await send(base + target, {
    method: 'POST',
    headers: { ...common(locale), 'Content-Type': 'application/json', 'X-CSRF-TOKEN': token },
    body: JSON.stringify(body),
  });
  if (!response.ok) throw await failure(response);
  return response.json() as Promise<T>;
}

export interface SuperAdminClient {
  methods(locale: Locale): Promise<AdminMethodList>;
  method(methodId: string, locale: Locale): Promise<AdminMethod>;
  createMethod(body: MethodCreate, reauth: Reauth, token: string, locale: Locale): Promise<AdminMethod>;
  renameMethod(methodId: string, labels: MethodNames, reauth: Reauth, token: string, locale: Locale): Promise<AdminMethod>;
  setOrder(methodIds: string[], reauth: Reauth, token: string, locale: Locale): Promise<AdminMethodList>;
  setCurrency(methodId: string, currency: MethodCurrency, reauth: Reauth, token: string, locale: Locale): Promise<AdminMethod>;
  publish(methodId: string, body: DetailsBody, reauth: Reauth, token: string, locale: Locale): Promise<AdminMethod>;
  activate(methodId: string, attestation: Attestation | null, reauth: Reauth, token: string, locale: Locale): Promise<AdminMethod>;
  deactivate(methodId: string, reauth: Reauth, token: string, locale: Locale): Promise<AdminMethod>;
  staff(locale: Locale): Promise<StaffList>;
  createStaff(body: StaffCreate, reauth: Reauth, token: string, locale: Locale): Promise<StaffLink>;
  activationLink(accountId: string, reauth: Reauth, token: string, locale: Locale): Promise<StaffLink>;
  passwordReset(accountId: string, identityCheck: string, reauth: Reauth, token: string, locale: Locale): Promise<StaffLink>;
  recovery(accountId: string, identityCheck: string, reauth: Reauth, token: string, locale: Locale): Promise<StaffLink>;
  setCanDisburse(accountId: string, canDisburse: boolean, reauth: Reauth, token: string, locale: Locale): Promise<StaffAccount>;
  disable(accountId: string, reauth: Reauth, token: string, locale: Locale): Promise<StaffAccount>;
  enable(accountId: string, reauth: Reauth, token: string, locale: Locale): Promise<StaffAccount>;
}

const p = superAdminPaths;
const realClient: SuperAdminClient = {
  methods: locale => get(p.listAdminPaymentMethods, locale),
  method: (methodId, locale) => get(path(p.getAdminPaymentMethod, { methodId }), locale),
  createMethod: (body, reauth, token, locale) => post(p.createPaymentMethod, { ...body, reauth }, token, locale),
  renameMethod: (methodId, labels, reauth, token, locale) => post(path(p.renamePaymentMethod, { methodId }), { labels, reauth }, token, locale),
  setOrder: (methodIds, reauth, token, locale) => post(p.setPaymentMethodOrder, { methodIds, reauth }, token, locale),
  setCurrency: (methodId, currency, reauth, token, locale) => post(path(p.setPaymentMethodCurrency, { methodId }), { currency, reauth }, token, locale),
  publish: (methodId, body, reauth, token, locale) => post(path(p.publishPaymentDetails, { methodId }), { ...body, reauth }, token, locale),
  activate: (methodId, attestation, reauth, token, locale) => post(path(p.activatePaymentMethod, { methodId }), attestation ? { attestation, reauth } : { reauth }, token, locale),
  deactivate: (methodId, reauth, token, locale) => post(path(p.deactivatePaymentMethod, { methodId }), { reauth }, token, locale),
  staff: locale => get(p.listStaff, locale),
  createStaff: (body, reauth, token, locale) => post(p.createStaffAccount, { ...body, reauth }, token, locale),
  activationLink: (accountId, reauth, token, locale) => post(path(p.issueStaffActivationLink, { accountId }), { reauth }, token, locale),
  passwordReset: (accountId, identityCheck, reauth, token, locale) => post(path(p.issueStaffPasswordReset, { accountId }), { identityCheck, reauth }, token, locale),
  recovery: (accountId, identityCheck, reauth, token, locale) => post(path(p.recoverStaffAccess, { accountId }), { identityCheck, reauth }, token, locale),
  setCanDisburse: (accountId, canDisburse, reauth, token, locale) => post(path(p.setStaffCanDisburse, { accountId }), { canDisburse, reauth }, token, locale),
  disable: (accountId, reauth, token, locale) => post(path(p.disableStaffAccount, { accountId }), { reauth }, token, locale),
  enable: (accountId, reauth, token, locale) => post(path(p.enableStaffAccount, { accountId }), { reauth }, token, locale),
};

// The design preview (mock mode) shows the screens with fictional methods and accounts; every change
// is refused there. Never in a real build.
const sampleDetails = (id: string, revision: number, value: string, at: string, supersededAt: string | null): DetailsVersion => ({
  detailsId: id, revision, publishedAt: at, publishedBy: revision === 1 ? null : 'Sample Owner', supersededAt,
  instructions: { en: 'Send the gift to this fictional number, then report it.', fr: 'Envoyez le don à ce numéro fictif, puis déclarez-le.' },
  recipient: [{ labels: { en: 'Number', fr: 'Numéro' }, value, format: 'text' }],
});
const sampleMethods = (): AdminMethodList => ({ methods: [
  { id: 'orange_money', labels: { en: 'Orange Money', fr: 'Orange Money' }, position: 1, currency: 'XOF', currencyChangeable: false, active: true,
    attestation: { checkedBy: 'Sample Owner', checkedOn: '2026-12-01', notes: 'Fictional check of the provider terms.' },
    current: sampleDetails('pmd_MockOrangeDetails00002', 2, '+227 00 00 00 01', '2026-12-02T10:00:00Z', null), createdAt: '2026-11-20T10:00:00Z' },
  { id: 'zelle', labels: { en: 'Zelle', fr: 'Zelle' }, position: 2, currency: 'USD', currencyChangeable: false, active: true, attestation: null,
    current: sampleDetails('pmd_MockZelleDetails000001', 1, '+1 555 0100', '2026-11-20T10:00:00Z', null), createdAt: '2026-11-20T10:00:00Z' },
  { id: 'wave_money', labels: { en: 'Wave', fr: 'Wave' }, position: 3, currency: 'XOF', currencyChangeable: true, active: false, attestation: null, current: null, createdAt: '2026-12-04T09:00:00Z' },
] });
const sampleStaff = (): StaffList => ({ accounts: [
  { id: 'acc_MockOwner0000000000001', email: 'owner@example.invalid', displayName: 'Sample Owner', role: 'super_admin', canDisburse: false, state: 'active', mfaEnrolled: true, pendingLink: null, createdAt: '2026-11-20T10:00:00Z' },
  { id: 'acc_MockHelper000000000001', email: 'helper@example.invalid', displayName: 'Sample Helper', role: 'admin', canDisburse: true, state: 'active', mfaEnrolled: true, pendingLink: null, createdAt: '2026-11-21T10:00:00Z' },
  { id: 'acc_MockNewcomer0000000001', email: 'newcomer@example.invalid', displayName: 'Sample Newcomer', role: 'admin', canDisburse: false, state: 'not_activated', mfaEnrolled: false,
    pendingLink: { purpose: 'activation', expiresAt: '2099-12-04T11:00:00Z' }, createdAt: '2026-12-04T10:00:00Z' },
  { id: 'acc_MockFormer000000000001', email: 'former@example.invalid', displayName: 'Sample Former', role: 'admin', canDisburse: false, state: 'disabled', mfaEnrolled: true, pendingLink: null, createdAt: '2026-11-22T10:00:00Z' },
] });
const refused = async (): Promise<never> => { throw new SuperAdminError('forbidden', 'Not in the design preview', 403); };
const mockClient: SuperAdminClient = {
  methods: async () => sampleMethods(),
  method: async methodId => {
    const found = sampleMethods().methods.find(m => m.id === methodId);
    if (!found) throw new SuperAdminError('payment_method_not_found', 'Not found', 404);
    const history = found.id === 'orange_money'
      ? [found.current!, sampleDetails('pmd_MockOrangeDetails00001', 1, '+227 00 00 00 00', '2026-11-20T10:00:00Z', '2026-12-02T10:00:00Z')]
      : found.current ? [found.current] : [];
    return { ...found, history };
  },
  createMethod: refused, renameMethod: refused, setOrder: refused, setCurrency: refused, publish: refused, activate: refused, deactivate: refused,
  staff: async () => sampleStaff(),
  createStaff: refused, activationLink: refused, passwordReset: refused, recovery: refused, setCanDisburse: refused, disable: refused, enable: refused,
};

// Compile-time mode check, so a real build drops the samples (as api does in client.ts).
export const superAdmin: SuperAdminClient = import.meta.env.VITE_API_MODE === 'mock' ? mockClient : realClient;
