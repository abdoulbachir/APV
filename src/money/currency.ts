// Currencies of contract 0.11.0 (contract/currencies.md, "CU"): rates, conversion, rounding, typed
// amounts, formatting and the visitor's default currency. Pure functions without imports, so the
// unit tests load this file as it is (tests/currency.test.mjs).
//
// Case money is whole FCFA (XOF). A gift keeps its own amount in the minor unit of its currency.
// Rates are decimal strings and never floating-point numbers: arithmetic here is on integers.

export type CurrencyCode = 'XOF' | 'USD' | 'EUR';
export type Lang = 'en' | 'fr';

export const CURRENCIES: readonly CurrencyCode[] = ['XOF', 'USD', 'EUR'];
export const isCurrency = (value: unknown): value is CurrencyCode => value === 'XOF' || value === 'USD' || value === 'EUR';
export const minorUnit = (code: CurrencyCode) => (code === 'XOF' ? 0 : 2);
const tag = (lang: Lang) => (lang === 'fr' ? 'fr-FR' : 'en-US');

/** A rate (CU 3.1) in ten-thousandths of a franc: "655.957" is 6559570. Null when it is not a rate. */
export function rateUnits(rate: string | null | undefined): bigint | null {
  const m = /^(\d{1,7})(?:\.(\d{1,4}))?$/.exec(rate ?? '');
  if (!m) return null;
  const value = BigInt(m[1]) * 10000n + BigInt((m[2] ?? '').padEnd(4, '0'));
  return value > 0n ? value : null;
}

/** A rate in its shortest form, as the server writes it (CU 3.1): "0810.50" is "810.5"; null if not a rate. */
export function shortestRate(rate: string): string | null {
  const units = rateUnits(rate);
  if (units === null) return null;
  const whole = (units / 10000n).toString(); const decimals = (units % 10000n).toString().padStart(4, '0').replace(/0+$/, '');
  return decimals ? whole + '.' + decimals : whole;
}

/** Two rates compared as numbers (CU 3.1): "600" is "600.0000". */
export function sameRate(a: string | null | undefined, b: string | null | undefined): boolean {
  const x = rateUnits(a), y = rateUnits(b);
  return x !== null && x === y;
}

/** Within the bounds of CU 3.1: from 100 to 10,000 FCFA per unit, at most four decimals. */
export function rateInBounds(rate: string): boolean {
  const r = rateUnits(rate);
  return r !== null && r >= 1000000n && r <= 100000000n;
}

/** n ÷ d (d > 0) to the nearest integer, halves away from zero: 82.5 is 83 (CU 4.3, 6.2). */
function round(n: bigint, d: bigint): bigint {
  const negative = n < 0n, a = negative ? -n : n;
  const q = (2n * a + d) / (2n * d);
  return negative ? -q : q;
}

/** Case money in FCFA converted into whole units of another currency (CU 6.2). Null without a rate. */
export function fromXof(xof: number, rate: string | null | undefined): number | null {
  const r = rateUnits(rate);
  if (r === null || !Number.isSafeInteger(xof)) return null;
  return Number(round(BigInt(xof) * 10000n, r));
}

/** What an amount of a gift, in its currency's minor unit, counts for in FCFA at a rate (CU 4.3). */
export function toXof(minor: number, code: CurrencyCode, rate: string | null | undefined): number | null {
  if (code === 'XOF') return minor;
  const r = rateUnits(rate);
  if (r === null || !Number.isSafeInteger(minor)) return null;
  return Number(round(BigInt(minor) * r, 10n ** BigInt(minorUnit(code)) * 10000n));
}

/**
 * The FCFA a correction removes, rounded on the running total (CU 4.4): what the gift's corrections
 * have removed with this one, less what the earlier ones removed. `before` is the sum of the earlier
 * corrections in the gift's currency.
 */
export function correctionXof(before: number, amount: number, code: CurrencyCode, rate: string): number | null {
  const after = toXof(before + amount, code, rate), earlier = toXof(before, code, rate);
  return after === null || earlier === null ? null : after - earlier;
}

/** Signed percentage of b against a, both rates, to the nearest whole percent: "810" against "600" is 35. */
/** Whether a new rate is more than `percent` % away from the current one, exactly, before any rounding (CU 3.2, D5). */
export function rateMovesBeyond(current: string, next: string, percent: number): boolean {
  const a = rateUnits(current), b = rateUnits(next);
  if (a === null || b === null) return false;
  return (b > a ? b - a : a - b) * 100n > a * BigInt(percent);
}

export function rateChange(current: string, next: string): number | null {
  const a = rateUnits(current), b = rateUnits(next);
  if (a === null || b === null) return null;
  return Number(round((b - a) * 100n, a));
}

/**
 * An amount as typed, in the minor unit of its currency (CU 4.2), or null. FCFA: whole francs.
 * Dollars and euros: a dot or a comma before at most two decimals. Spaces are ignored; any other
 * separator is refused, never guessed ("1,200" is not an amount in dollars, and "60.000" is not one
 * in FCFA). Bounds: 1 to 10,000,000,000.
 */
export function parseAmount(text: string | null | undefined, code: CurrencyCode): number | null {
  const s = (text ?? '').replace(/[\s  ]/g, '');
  let value: number;
  if (code === 'XOF') {
    if (!/^\d{1,11}$/.test(s)) return null;
    value = Number(s);
  } else {
    const m = /^(\d{1,9})(?:[.,](\d{1,2}))?$/.exec(s);
    if (!m) return null;
    value = Number(m[1]) * 100 + Number((m[2] ?? '').padEnd(2, '0'));
  }
  return value >= 1 && value <= 10000000000 ? value : null;
}

/** An amount as a form would hold it, with the language's decimal separator: "120", "3,50", "60000". */
export function typedAmount(minor: number, code: CurrencyCode, lang: Lang): string {
  if (code === 'XOF') return String(minor);
  const s = (minor / 100).toFixed(2).replace(/\.00$/, '');
  return lang === 'fr' ? s.replace('.', ',') : s;
}

/**
 * FCFA is written in one word after the number, in every language (CU 1, owner, 0.11.1): the
 * language's grouping, a no-break space, FCFA. "49,476 FCFA", "49 476 FCFA".
 */
function formatFcfa(amount: number, lang: Lang): string {
  return new Intl.NumberFormat(tag(lang), { maximumFractionDigits: 0 }).format(amount) + '\u00a0FCFA';
}

/** An exact amount in its currency (CU 6.3): decimals only when there are some. */
export function formatExact(minor: number, code: CurrencyCode, lang: Lang): string {
  if (code === 'XOF') return formatFcfa(minor, lang);
  const unit = minorUnit(code), whole = unit === 0 || minor % 100 === 0;
  return new Intl.NumberFormat(tag(lang), {
    style: 'currency', currency: code, minimumFractionDigits: whole ? 0 : unit, maximumFractionDigits: whole ? 0 : unit,
  }).format(unit === 0 ? minor : minor / 100);
}

/** Whole units of a currency, as converted amounts are shown (CU 6.2). */
export function formatWhole(units: number, code: CurrencyCode, lang: Lang): string {
  if (code === 'XOF') return formatFcfa(units, lang);
  return new Intl.NumberFormat(tag(lang), { style: 'currency', currency: code, maximumFractionDigits: 0, minimumFractionDigits: 0 }).format(units);
}

/** A rate as people read it: "600", "655.957" (en), "655,957" (fr). */
export function formatRate(rate: string, lang: Lang): string {
  const [whole, decimals] = rate.split('.');
  const grouped = new Intl.NumberFormat(tag(lang), { maximumFractionDigits: 0 }).format(Number(whole));
  return decimals ? grouped + (lang === 'fr' ? ',' : '.') + decimals : grouped;
}

/** One unit of a currency, as a rate starts: "1 $", "1 $US", "1 €", with a no-break space. */
export function oneUnit(code: CurrencyCode, lang: Lang): string {
  return '1\u00a0' + symbolOf(code, lang);
}

/** The currency's symbol alone, as the language writes it: "$" or "$US", "€", "FCFA". */
export function symbolOf(code: CurrencyCode, lang: Lang): string {
  if (code === 'XOF') return 'FCFA';
  const part = new Intl.NumberFormat(tag(lang), { style: 'currency', currency: code }).formatToParts(1).find(p => p.type === 'currency');
  return part?.value ?? code;
}

// The visitor's default (CU 6.1): from the browser's own settings, never from its address.
const WAEMU_REGIONS = new Set(['BJ', 'BF', 'CI', 'GW', 'ML', 'NE', 'SN', 'TG']);
const WAEMU_ZONES = new Set(['Africa/Porto-Novo', 'Africa/Ouagadougou', 'Africa/Abidjan', 'Africa/Bissau', 'Africa/Bamako', 'Africa/Niamey', 'Africa/Dakar', 'Africa/Lome']);
const EURO_REGIONS = new Set(['AT', 'BE', 'BG', 'HR', 'CY', 'EE', 'FI', 'FR', 'DE', 'GR', 'IE', 'IT', 'LV', 'LT', 'LU', 'MT', 'NL', 'PT', 'SK', 'SI', 'ES',
  'AD', 'MC', 'SM', 'VA', 'ME', 'XK', 'AX', 'RE', 'GP', 'MQ', 'GF', 'YT', 'PM', 'BL', 'MF']);
const EURO_ZONES = new Set(['Europe/Vienna', 'Europe/Brussels', 'Europe/Sofia', 'Europe/Zagreb', 'Asia/Nicosia', 'Asia/Famagusta', 'Europe/Nicosia',
  'Europe/Tallinn', 'Europe/Helsinki', 'Europe/Mariehamn', 'Europe/Paris', 'Europe/Berlin', 'Europe/Busingen', 'Europe/Athens', 'Europe/Dublin',
  'Europe/Rome', 'Europe/Riga', 'Europe/Vilnius', 'Europe/Luxembourg', 'Europe/Malta', 'Europe/Amsterdam', 'Europe/Lisbon', 'Atlantic/Madeira',
  'Atlantic/Azores', 'Europe/Bratislava', 'Europe/Ljubljana', 'Europe/Madrid', 'Africa/Ceuta', 'Atlantic/Canary', 'Europe/Andorra', 'Europe/Monaco',
  'Europe/San_Marino', 'Europe/Vatican', 'Europe/Podgorica', 'Indian/Reunion', 'Indian/Mayotte', 'America/Guadeloupe', 'America/Martinique',
  'America/Cayenne', 'America/Miquelon', 'America/St_Barthelemy', 'America/Marigot']);

function regionOf(languageTag: string): string | null {
  try { return new Intl.Locale(languageTag).region ?? null; } catch { return null; }
}

/**
 * The time zone first, then the region the first regional language names: FCFA in the West
 * African monetary union, euros in the euro area, dollars anywhere else. A language without a
 * region ("fr") says nothing about where the visitor is.
 */
export function defaultCurrency(timeZone: string | null | undefined, languages: readonly string[]): CurrencyCode {
  if (timeZone && WAEMU_ZONES.has(timeZone)) return 'XOF';
  if (timeZone && EURO_ZONES.has(timeZone)) return 'EUR';
  for (const language of languages) {
    const region = regionOf(language);
    if (!region) continue;
    return WAEMU_REGIONS.has(region) ? 'XOF' : EURO_REGIONS.has(region) ? 'EUR' : 'USD';
  }
  return 'USD';
}
