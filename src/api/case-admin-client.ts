// Client for case administration (contract 0.9.0, contract/case-administration.md). Every operation
// needs a fully signed-in session; the server checks cases.manage, case_updates.post, cases.review or
// fund.manage, and who may act on a case in its state (CA 13). A POST is sent once with the token
// the screen was opened with and is never resent by this code (I&S 9.1). No fallback to mock data
// in real-API mode.
import { ApiError } from './client';
import { caseAdminPaths, type CaseAdminOperations } from './generated/identity-api';
import type { Locale } from './public-types';

type Op = CaseAdminOperations;
export type StaffCaseList = Op['listStaffCases']['response'];
export type StaffCaseSummary = StaffCaseList['items'][number];
export type StaffCase = Op['getStaffCase']['response'];
export type StaffCaseState = StaffCase['state'];
export type CaseText = Op['createCase']['request'];
export type CasePicture = NonNullable<StaffCase['cover']>;
export type CaseConsent = Op['attestCaseConsent']['request'];
export type ConsentHistory = Op['getCaseConsentHistory']['response'];
export type PrivateRecord = Op['getCasePrivateRecord']['response'];
export type StaffUpdate = Op['postCaseUpdate']['response'];
export type UpdateText = Op['postCaseUpdate']['request'];
export type DeliverRequest = Op['markCaseDelivered']['request'];
export type PictureAlt = Op['setCasePictureDescriptions']['request']['pictures'][number];
export type FundText = Op['getFundText']['response'];
export type FieldProblem = { name: string; code: string };

export class CaseAdminError extends ApiError {
  constructor(code: string, message: string, status: number, public fields: FieldProblem[] = []) { super(code, message, status); }
}

const base = '/api';
const path = (template: string, values: { code?: string; pictureId?: string; updateId?: string } = {}) =>
  template.replace(/\{(code|pictureId|updateId)\}/g, (_, key: 'code' | 'pictureId' | 'updateId') => encodeURIComponent(values[key] ?? ''));
const common = (locale: Locale) => ({ Accept: 'application/json', 'Accept-Language': locale });

async function failure(response: Response): Promise<CaseAdminError> {
  const body = await response.json().catch(() => null);
  const fields = Array.isArray(body?.error?.fields) ? body.error.fields.filter((f: unknown): f is FieldProblem => !!f && typeof (f as FieldProblem).name === 'string') : [];
  return new CaseAdminError(body?.error?.code ?? 'unknown', body?.error?.message ?? response.statusText, response.status, fields);
}
async function send(input: string, init: RequestInit): Promise<Response> {
  try { return await fetch(input, { credentials: 'same-origin', redirect: 'error', referrerPolicy: 'no-referrer', ...init }); }
  catch { throw new CaseAdminError('network_error', 'Could not connect', 0); }
}
async function get<T>(target: string, locale: Locale): Promise<T> {
  const response = await send(base + target, { cache: 'no-store', headers: common(locale) });
  if (!response.ok) throw await failure(response);
  return response.json() as Promise<T>;
}
async function post<T>(target: string, body: unknown, token: string, locale: Locale): Promise<T> {
  const response = await send(base + target, {
    method: 'POST', cache: 'no-store',
    headers: { ...common(locale), 'X-CSRF-TOKEN': token, ...(body === null ? {} : { 'Content-Type': 'application/json' }) },
    ...(body === null ? {} : { body: JSON.stringify(body) }),
  });
  if (!response.ok) throw await failure(response);
  return (response.status === 204 ? null : await response.json()) as T;
}
async function upload<T>(target: string, file: Blob, token: string, locale: Locale): Promise<T> {
  const response = await send(base + target, { method: 'POST', cache: 'no-store', headers: { ...common(locale), 'Content-Type': file.type, 'X-CSRF-TOKEN': token }, body: file });
  if (!response.ok) throw await failure(response);
  return response.json() as Promise<T>;
}

/** The session's token, read when a screen opens and sent with every POST made from it (I&S 9.1). */
export async function readCaseToken(locale: Locale): Promise<string> {
  const value = await get<{ token?: unknown }>('/auth/csrf', locale);
  if (typeof value.token !== 'string') throw new CaseAdminError('invalid_response', 'Unexpected response', 200);
  return value.token;
}

type Action = 'submit' | 'withdraw-submission' | 'approve' | 'pause' | 'resume' | 'end-collection' | 'close' | 'review-flag/clear' | 'delete' | 'cover/delete' | 'handover-photo/delete';

export interface CaseAdmin {
  list(state: StaffCaseState | null, page: number, locale: Locale): Promise<StaffCaseList>;
  get(code: string, locale: Locale): Promise<StaffCase>;
  create(body: CaseText, token: string, locale: Locale): Promise<StaffCase>;
  update(code: string, body: CaseText, token: string, locale: Locale): Promise<StaffCase>;
  /** Operations with no body: each answers the case as it is now, except delete (null). */
  act(code: string, action: Action, token: string, locale: Locale): Promise<StaffCase | null>;
  sendBack(code: string, comment: string, token: string, locale: Locale): Promise<StaffCase>;
  deliver(code: string, body: DeliverRequest, token: string, locale: Locale): Promise<StaffCase>;
  reopen(code: string, reopenCollection: boolean, token: string, locale: Locale): Promise<StaffCase>;
  withdraw(code: string, token: string, locale: Locale): Promise<StaffCase>;
  privateRecord(code: string, locale: Locale): Promise<PrivateRecord>;
  setPrivateRecord(code: string, body: PrivateRecord, token: string, locale: Locale): Promise<PrivateRecord>;
  consentHistory(code: string, locale: Locale): Promise<ConsentHistory>;
  attest(code: string, body: CaseConsent, token: string, locale: Locale): Promise<StaffCase>;
  /** The stored picture, fetched with the session; never a stored copy. */
  picture(code: string, pictureId: string, locale: Locale): Promise<Blob>;
  uploadCover(code: string, file: Blob, token: string, locale: Locale): Promise<StaffCase>;
  addGallery(code: string, file: Blob, token: string, locale: Locale): Promise<StaffCase>;
  replaceGallery(code: string, pictureId: string, file: Blob, token: string, locale: Locale): Promise<StaffCase>;
  deleteGallery(code: string, pictureId: string, token: string, locale: Locale): Promise<StaffCase>;
  orderGallery(code: string, pictureIds: string[], token: string, locale: Locale): Promise<StaffCase>;
  describe(code: string, pictures: PictureAlt[], token: string, locale: Locale): Promise<StaffCase>;
  uploadHandover(code: string, file: Blob, token: string, locale: Locale): Promise<StaffCase>;
  updates(code: string, locale: Locale): Promise<StaffUpdate[]>;
  postUpdate(code: string, body: UpdateText, token: string, locale: Locale): Promise<StaffUpdate>;
  editUpdate(code: string, updateId: string, body: UpdateText, token: string, locale: Locale): Promise<StaffUpdate>;
  translateUpdate(code: string, updateId: string, target: Locale, text: string, token: string, locale: Locale): Promise<StaffUpdate>;
  removeUpdate(code: string, updateId: string, token: string, locale: Locale): Promise<StaffUpdate>;
  uploadUpdatePicture(code: string, updateId: string, file: Blob, token: string, locale: Locale): Promise<StaffUpdate>;
  deleteUpdatePicture(code: string, updateId: string, token: string, locale: Locale): Promise<StaffUpdate>;
  featured(locale: Locale): Promise<string[]>;
  setFeatured(codes: string[], token: string, locale: Locale): Promise<string[]>;
  fund(locale: Locale): Promise<FundText>;
  setFund(body: FundText, token: string, locale: Locale): Promise<FundText>;
}

const P = caseAdminPaths;
const actionPaths: Record<Action, string> = {
  submit: P.submitCase, 'withdraw-submission': P.withdrawCaseSubmission, approve: P.approveCase, pause: P.pauseCaseGifts,
  resume: P.resumeCaseGifts, 'end-collection': P.endCaseCollection, close: P.closeCase, 'review-flag/clear': P.clearCaseReviewFlag,
  delete: P.deleteCaseDraft, 'cover/delete': P.deleteCaseCover, 'handover-photo/delete': P.deleteCaseHandoverPicture,
};

const realAdmin: CaseAdmin = {
  list: (state, page, locale) => get(P.listStaffCases + '?' + new URLSearchParams({ ...(state ? { state } : {}), page: String(page), pageSize: '48' }), locale),
  get: (code, locale) => get(path(P.getStaffCase, { code }), locale),
  create: (body, token, locale) => post(P.createCase, body, token, locale),
  update: (code, body, token, locale) => post(path(P.updateCase, { code }), body, token, locale),
  act: (code, action, token, locale) => post(path(actionPaths[action], { code }), null, token, locale),
  sendBack: (code, comment, token, locale) => post(path(P.sendCaseBack, { code }), { comment }, token, locale),
  deliver: (code, body, token, locale) => post(path(P.markCaseDelivered, { code }), body, token, locale),
  reopen: (code, reopenCollection, token, locale) => post(path(P.reopenCase, { code }), { reopenCollection }, token, locale),
  withdraw: (code, token, locale) => post(path(P.withdrawCase, { code }), { confirm: true }, token, locale),
  privateRecord: (code, locale) => get(path(P.getCasePrivateRecord, { code }), locale),
  setPrivateRecord: (code, body, token, locale) => post(path(P.setCasePrivateRecord, { code }), body, token, locale),
  consentHistory: (code, locale) => get(path(P.getCaseConsentHistory, { code }), locale),
  attest: (code, body, token, locale) => post(path(P.attestCaseConsent, { code }), body, token, locale),
  async picture(code, pictureId, locale) {
    const response = await send(base + path(P.getCasePicture, { code, pictureId }), { cache: 'no-store', headers: { 'Accept-Language': locale } });
    if (!response.ok) throw await failure(response);
    return response.blob();
  },
  uploadCover: (code, file, token, locale) => upload(path(P.uploadCaseCover, { code }), file, token, locale),
  addGallery: (code, file, token, locale) => upload(path(P.addCaseGalleryPicture, { code }), file, token, locale),
  replaceGallery: (code, pictureId, file, token, locale) => upload(path(P.replaceCaseGalleryPicture, { code, pictureId }), file, token, locale),
  deleteGallery: (code, pictureId, token, locale) => post(path(P.deleteCaseGalleryPicture, { code, pictureId }), null, token, locale),
  orderGallery: (code, pictureIds, token, locale) => post(path(P.setCaseGalleryOrder, { code }), { pictureIds }, token, locale),
  describe: (code, pictures, token, locale) => post(path(P.setCasePictureDescriptions, { code }), { pictures }, token, locale),
  uploadHandover: (code, file, token, locale) => upload(path(P.uploadCaseHandoverPicture, { code }), file, token, locale),
  updates: async (code, locale) => (await get<Op['listStaffCaseUpdates']['response']>(path(P.listStaffCaseUpdates, { code }), locale)).updates,
  postUpdate: (code, body, token, locale) => post(path(P.postCaseUpdate, { code }), body, token, locale),
  editUpdate: (code, updateId, body, token, locale) => post(path(P.editCaseUpdate, { code, updateId }), body, token, locale),
  translateUpdate: (code, updateId, target, text, token, locale) => post(path(P.translateCaseUpdate, { code, updateId }), { locale: target, text }, token, locale),
  removeUpdate: (code, updateId, token, locale) => post(path(P.removeCaseUpdate, { code, updateId }), null, token, locale),
  uploadUpdatePicture: (code, updateId, file, token, locale) => upload(path(P.uploadCaseUpdatePicture, { code, updateId }), file, token, locale),
  deleteUpdatePicture: (code, updateId, token, locale) => post(path(P.deleteCaseUpdatePicture, { code, updateId }), null, token, locale),
  featured: async locale => (await get<Op['getFeaturedCases']['response']>(P.getFeaturedCases, locale)).codes,
  setFeatured: async (codes, token, locale) => (await post<Op['setFeaturedCases']['response']>(P.setFeaturedCases, { codes }, token, locale)).codes,
  fund: locale => get(P.getFundText, locale),
  setFund: (body, token, locale) => post(P.setFundText, body, token, locale),
};

async function loadMock() { return (await import('./case-admin-mock')).mockCaseAdmin; }
// Direct compile-time mode check allows real builds to eliminate the entire mock import.
const mock = import.meta.env.VITE_API_MODE === 'mock';
export const caseAdmin: CaseAdmin = mock
  ? new Proxy({} as CaseAdmin, { get: (_, key: keyof CaseAdmin) => async (...args: unknown[]) => ((await loadMock())[key] as (...a: unknown[]) => unknown)(...args) })
  : realAdmin;
