// Client for money out (contract 0.10.0, contract/money-out.md): a case's money for staff,
// disbursements and their private proof, corrections, transfers and their undoing. Every write
// carries the Idempotency-Key made when its summary was shown (MO 7.2) and the token of the screen
// (I&S 9.1); nothing is ever resent by this code. No fallback to mock data in real-API mode.
import { CaseAdminError, type FieldProblem } from './case-admin-client';
import { moneyPaths, type MoneyOperations } from './generated/identity-api';
import type { Locale } from './public-types';

type Op = MoneyOperations;
export type CaseMoney = Op['getCaseMoney']['response'];
export type StaffDisbursement = CaseMoney['disbursements'][number];
export type StaffTransfer = CaseMoney['transfers'][number];
export type DisbursementBody = Op['recordDisbursement']['request'];
export type CorrectionBody = Op['correctDisbursement']['request'];
export type TransferBody = Op['recordTransfer']['request'];
export type UndoBody = Op['undoTransfer']['request'];
export type DisbursementMethod = DisbursementBody['method'];
export type CorrectionReason = CorrectionBody['reason'];

const base = '/api';
const path = (template: string, values: { code?: string; entryId?: string; transferId?: string }) =>
  template.replace(/\{(code|entryId|transferId)\}/g, (_, key: 'code' | 'entryId' | 'transferId') => encodeURIComponent(values[key] ?? ''));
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
async function post<T>(target: string, body: unknown, token: string, locale: Locale, key?: string): Promise<T> {
  const response = await send(base + target, {
    method: 'POST', cache: 'no-store',
    headers: { ...common(locale), 'X-CSRF-TOKEN': token, ...(body === null ? {} : { 'Content-Type': 'application/json' }), ...(key ? { 'Idempotency-Key': key } : {}) },
    ...(body === null ? {} : { body: JSON.stringify(body) }),
  });
  if (!response.ok) throw await failure(response);
  return response.json() as Promise<T>;
}

export const money = {
  get: (code: string, locale: Locale) => get<CaseMoney>(path(moneyPaths.getCaseMoney, { code }), locale),
  disburse: (code: string, body: DisbursementBody, key: string, token: string, locale: Locale) => post<StaffDisbursement>(path(moneyPaths.recordDisbursement, { code }), body, token, locale, key),
  correct: (entryId: string, body: CorrectionBody, key: string, token: string, locale: Locale) => post<StaffDisbursement>(path(moneyPaths.correctDisbursement, { entryId }), body, token, locale, key),
  transfer: (body: TransferBody, key: string, token: string, locale: Locale) => post<StaffTransfer>(moneyPaths.recordTransfer, body, token, locale, key),
  undo: (transferId: string, body: UndoBody, key: string, token: string, locale: Locale) => post<StaffTransfer>(path(moneyPaths.undoTransfer, { transferId }), body, token, locale, key),
  /** The stored proof, fetched with the session; never a stored copy (MO 3.2). */
  async proof(entryId: string, locale: Locale): Promise<Blob> {
    const response = await send(base + path(moneyPaths.getDisbursementProof, { entryId }), { cache: 'no-store', headers: { 'Accept-Language': locale } });
    if (!response.ok) throw await failure(response);
    return response.blob();
  },
  async uploadProof(entryId: string, file: Blob, token: string, locale: Locale): Promise<StaffDisbursement> {
    const response = await send(base + path(moneyPaths.uploadDisbursementProof, { entryId }), { method: 'POST', cache: 'no-store', headers: { ...common(locale), 'Content-Type': file.type, 'X-CSRF-TOKEN': token }, body: file });
    if (!response.ok) throw await failure(response);
    return response.json() as Promise<StaffDisbursement>;
  },
  deleteProof: (entryId: string, token: string, locale: Locale) => post<StaffDisbursement>(path(moneyPaths.deleteDisbursementProof, { entryId }), null, token, locale),
};
