// Client for the signed-in person's own gifts, claims, picture and account deletion (contract
// 0.7.0, contract/donor-accounts.md). Every operation needs a fully signed-in session; the server
// decides who may do what. A POST is sent once with the token the screen was opened with and is
// never resent by this code (I&S 9.1). There is no mock: these screens need the real backend.
import { ApiError } from './client';
import { accountPaths, emailPaths, type AccountOperations, type EmailOperations } from './generated/identity-api';
import type { Locale } from './public-types';

type Op = AccountOperations;
export type MyDonationPage = Op['listMyDonations']['response'];
export type MyDonation = MyDonationPage['items'][number];
export type ProfilePicture = Op['getMyPicture']['response'];
export type PictureSettings = Op['setMyPictureSettings']['request'];
export type EmailPreferences = EmailOperations['getEmailPreferences']['response'];
export type FieldProblem = { name: string; code: string };

export class AccountError extends ApiError {
  constructor(code: string, message: string, status: number, public fields: FieldProblem[] = []) { super(code, message, status); }
}

const base = '/api';
const common = (locale: Locale) => ({ Accept: 'application/json', 'Accept-Language': locale });

async function failure(response: Response): Promise<AccountError> {
  const body = await response.json().catch(() => null);
  const fields = Array.isArray(body?.error?.fields) ? body.error.fields.filter((f: unknown): f is FieldProblem => !!f && typeof (f as FieldProblem).name === 'string') : [];
  return new AccountError(body?.error?.code ?? 'unknown', body?.error?.message ?? response.statusText, response.status, fields);
}
async function send(input: string, init: RequestInit): Promise<Response> {
  try { return await fetch(input, { credentials: 'same-origin', cache: 'no-store', redirect: 'error', referrerPolicy: 'no-referrer', ...init }); }
  catch { throw new AccountError('network_error', 'Could not connect', 0); }
}
async function get<T>(path: string, locale: Locale): Promise<T> {
  const response = await send(base + path, { headers: common(locale) });
  if (!response.ok) throw await failure(response);
  return response.json() as Promise<T>;
}
async function post<T>(path: string, body: unknown, token: string, locale: Locale, type = 'application/json'): Promise<T> {
  const response = await send(base + path, {
    method: 'POST',
    headers: { ...common(locale), 'X-CSRF-TOKEN': token, ...(body === null ? {} : { 'Content-Type': type }) },
    ...(body === null ? {} : { body: body instanceof Blob ? body : JSON.stringify(body) }),
  });
  if (!response.ok) throw await failure(response);
  return (response.status === 204 ? null : await response.json()) as T;
}

/** The session's token, read when a screen opens and sent with every POST made from it (I&S 9.1). */
export async function readAccountToken(locale: Locale): Promise<string> {
  const value = await get<{ token?: unknown }>('/auth/csrf', locale);
  if (typeof value.token !== 'string') throw new AccountError('invalid_response', 'Unexpected response', 200);
  return value.token;
}

export const account = {
  gifts: (page: number, locale: Locale) => get<MyDonationPage>(accountPaths.listMyDonations + (page > 1 ? '?page=' + page : ''), locale),
  claim: (trackingCode: string, token: string, locale: Locale) => post<MyDonation>(accountPaths.claimDonation, { trackingCode }, token, locale),
  remove: (currentPassword: string, hideNameOnGifts: boolean, token: string, locale: Locale) => post<null>(accountPaths.deleteMyAccount, { currentPassword, hideNameOnGifts }, token, locale),
  /** The settings of the person's picture, or null when there is none. */
  async picture(locale: Locale): Promise<ProfilePicture | null> {
    try { return await get<ProfilePicture>(accountPaths.getMyPicture, locale); }
    catch (caught) { if (caught instanceof AccountError && caught.code === 'picture_not_found') return null; throw caught; }
  },
  /** The stored picture, fetched with the session for the person's own screen; never a stored copy. */
  async pictureFile(locale: Locale): Promise<Blob> {
    const response = await send(base + accountPaths.getMyPictureFile, { headers: { 'Accept-Language': locale } });
    if (!response.ok) throw await failure(response);
    return response.blob();
  },
  upload: (file: Blob, token: string, locale: Locale) => post<ProfilePicture>(accountPaths.uploadMyPicture, file, token, locale, file.type),
  settings: (body: PictureSettings, token: string, locale: Locale) => post<ProfilePicture>(accountPaths.setMyPictureSettings, body, token, locale),
  deletePicture: (token: string, locale: Locale) => post<null>(accountPaths.deleteMyPicture, null, token, locale),
};

/** The signed-in person's email settings (contract/email.md 6.3, 7.1, 7.3). */
export const accountEmail = {
  preferences: (locale: Locale) => get<EmailPreferences>(emailPaths.getEmailPreferences, locale),
  setPreferences: (body: EmailPreferences, token: string, locale: Locale) => post<EmailPreferences>(emailPaths.setEmailPreferences, body, token, locale),
  change: (currentPassword: string, newEmail: string, token: string, locale: Locale) => post<{ status: 'accepted' }>(emailPaths.requestEmailChange, { currentPassword, newEmail }, token, locale),
  proveCurrent: (token: string, locale: Locale) => post<{ status: 'accepted' }>(emailPaths.requestEmailProof, null, token, locale),
};
