// Client for currencies (contract 0.11.0, contract/currencies.md): the public list of the three
// currencies and their rates, read once per visit (CU 3.3), and the super administrator's rate
// setting (CU 3.2). Never cached by the browser: a stale rate would show wrong amounts.
import { CaseAdminError, type FieldProblem } from './case-admin-client';
import { currencyPaths, type CurrencyOperations } from './generated/identity-api';
import type { Locale } from './public-types';

export type CurrencyList = CurrencyOperations['listCurrencies']['response'];
export type CurrencyInfo = CurrencyOperations['setExchangeRate']['response'];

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

export interface CurrencyClient {
  list(locale: Locale): Promise<CurrencyList>;
  setRate(currency: 'USD' | 'EUR', xofPerUnit: string, token: string, locale: Locale): Promise<CurrencyInfo>;
}

const realClient: CurrencyClient = {
  async list(locale) {
    const response = await send('/api' + currencyPaths.listCurrencies, { cache: 'no-store', headers: common(locale) });
    if (!response.ok) throw await failure(response);
    return response.json() as Promise<CurrencyList>;
  },
  async setRate(currency, xofPerUnit, token, locale) {
    const response = await send('/api' + currencyPaths.setExchangeRate.replace('{currency}', currency), {
      method: 'POST', cache: 'no-store',
      headers: { ...common(locale), 'Content-Type': 'application/json', 'X-CSRF-TOKEN': token },
      body: JSON.stringify({ xofPerUnit }),
    });
    if (!response.ok) throw await failure(response);
    return response.json() as Promise<CurrencyInfo>;
  },
};

// The design preview (mock mode) shows converted amounts with sample rates. Never in a real build.
const sample: CurrencyList = { kept: 'XOF', currencies: [
  { code: 'XOF', minorUnit: 0, xofPerUnit: null, setAt: null },
  { code: 'USD', minorUnit: 2, xofPerUnit: '600', setAt: '2026-12-03T15:00:00Z' },
  { code: 'EUR', minorUnit: 2, xofPerUnit: '655.957', setAt: '2026-12-03T15:00:00Z' },
] };
const mockClient: CurrencyClient = {
  list: async () => structuredClone(sample),
  setRate: async () => { throw new CaseAdminError('forbidden', 'Not in the design preview', 403); },
};

// Compile-time mode check, so a real build drops the sample (as api does in client.ts).
export const currencies: CurrencyClient = import.meta.env.VITE_API_MODE === 'mock' ? mockClient : realClient;
