// The visitor's currency and the current rates (contract/currencies.md 3.3, 6). The rates are read
// once per visit; when that fails, pages show F CFA and the next page opened reads them again. The
// choice is kept in this browser only and never sent to the server.
import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { currencies, type CurrencyList } from '../api/currency-client';
import { fill, useI18n } from '../i18n/I18nContext';
import { formatDate } from '../utils/format';
import { CURRENCIES, defaultCurrency, formatExact, formatRate, formatWhole, fromXof, isCurrency, symbolOf, type CurrencyCode } from './currency';
import { moneyCopy } from './money-copy';

const STORAGE_KEY = 'apv-currency';

interface CurrencyValue {
  /** What the visitor chose, or the default from the browser's settings. */
  chosen: CurrencyCode;
  choose(code: CurrencyCode): void;
  /** The current rates, null until read or when the read failed. */
  rates: CurrencyList | null;
  failed: boolean;
  /** Read the rates again if the last read failed. */
  retry(): void;
  /** Read the rates again now, whatever happened before (a staff screen about to send one). */
  reload(): Promise<CurrencyList | null>;
}

const CurrencyContext = createContext<CurrencyValue | null>(null);

function initialCurrency(): CurrencyCode {
  try {
    const stored = window.localStorage.getItem(STORAGE_KEY);
    if (isCurrency(stored)) return stored;
  } catch { /* storage refused: the default */ }
  let zone: string | undefined;
  try { zone = Intl.DateTimeFormat().resolvedOptions().timeZone; } catch { zone = undefined; }
  return defaultCurrency(zone, window.navigator.languages ?? [window.navigator.language]);
}

export function CurrencyProvider({ children }: { children: ReactNode }) {
  const { locale } = useI18n();
  const [chosen, setChosen] = useState<CurrencyCode>(initialCurrency);
  const [rates, setRates] = useState<CurrencyList | null>(null);
  const [failed, setFailed] = useState(false);
  const reading = useRef<Promise<CurrencyList | null> | null>(null);
  const read = useCallback((): Promise<CurrencyList | null> => {
    if (reading.current) return reading.current;
    const next = currencies.list(locale)
      .then(list => { setRates(list); setFailed(false); return list; })
      .catch(() => { setFailed(true); return null; })
      .finally(() => { reading.current = null; });
    reading.current = next;
    return next;
  }, [locale]);
  useEffect(() => { void read(); }, []); // eslint-disable-line react-hooks/exhaustive-deps
  const value = useMemo<CurrencyValue>(() => ({
    chosen,
    choose(code) { try { window.localStorage.setItem(STORAGE_KEY, code); } catch { /* kept for this visit only */ } setChosen(code); },
    rates, failed,
    retry() { if (failed) void read(); },
    reload: read,
  }), [chosen, rates, failed, read]);
  return <CurrencyContext.Provider value={value}>{children}</CurrencyContext.Provider>;
}

export function useCurrency() {
  const context = useContext(CurrencyContext);
  if (!context) throw new Error('useCurrency must be used inside CurrencyProvider');
  return context;
}

/** The current rate of a currency, as `GET /currencies` gives it; null for F CFA or without one. */
export function rateIn(list: CurrencyList | null, code: CurrencyCode): string | null {
  return list?.currencies.find(c => c.code === code)?.xofPerUnit ?? null;
}

/**
 * Amounts as the pages show them (CU 6). `of` converts case money from F CFA into the visitor's
 * currency, rounded to whole units; `xof` is case money exactly, for staff; `paid` is a gift's own
 * amount, exactly, in its currency.
 */
export function useMoney() {
  const { locale } = useI18n();
  const { chosen, rates, failed } = useCurrency();
  const copy = moneyCopy(locale);
  const rate = chosen === 'XOF' ? null : rateIn(rates, chosen);
  const shown: CurrencyCode = rate ? chosen : 'XOF';
  return useMemo(() => {
    const xof = (amount: number) => formatExact(amount, 'XOF', locale);
    const of = (amount: number) => {
      if (shown === 'XOF' || !rate) return xof(amount);
      const units = fromXof(amount, rate);
      if (units === null) return xof(amount);
      if (units === 0 && amount !== 0) return fill(copy.lessThan, { amount: formatWhole(1, shown, locale) });
      return formatWhole(units, shown, locale);
    };
    const oneOf = (code: CurrencyCode) => `1 ${symbolOf(code, locale)}`;
    const paid = (minor: number, code?: CurrencyCode | null) => formatExact(minor, code ?? 'XOF', locale);
    /** "counted as 49,476 F CFA (1 $ = 600 F CFA)" for a gift in another currency, once confirmed. */
    const counted = (code: CurrencyCode | null | undefined, amount: number | null | undefined, at: string | null | undefined) =>
      code && code !== 'XOF' && amount != null
        ? (at ? fill(copy.countedAt, { amount: xof(amount), one: oneOf(code), rate: formatRate(at, locale) }) : fill(copy.counted, { amount: xof(amount) }))
        : null;
    /** The rate note of a currency, null for F CFA or without a rate. */
    const noteFor = (code: CurrencyCode) => {
      const at = code === 'XOF' ? null : rateIn(rates, code);
      if (!at) return null;
      const setAt = rates?.currencies.find(c => c.code === code)?.setAt ?? null;
      return fill(copy.note, { name: copy.names[code], one: oneOf(code), rate: formatRate(at, locale), date: setAt ? formatDate(setAt, locale, true) : '' });
    };
    const note = (shown !== 'XOF' ? noteFor(shown) : null) ?? (chosen !== 'XOF' && failed ? copy.unavailable : null);
    return { of, xof, paid, counted, oneOf, shown, note, noteFor };
  }, [locale, shown, rate, rates, chosen, failed, copy]);
}

/**
 * The rate note, once per page that shows converted amounts (CU 6.2): in the visitor's currency, or
 * in `code` where the amounts are in a set currency (the giving form's hint is in the method's).
 */
export function RateNote({ code }: { code?: CurrencyCode }) {
  const { note, noteFor } = useMoney();
  const text = code ? noteFor(code) : note;
  return text ? <p className="rate-note">{text}</p> : null;
}

/** Next to the language switch (CU 6.1). */
export function CurrencySwitch() {
  const { locale } = useI18n();
  const { chosen, choose } = useCurrency();
  const copy = moneyCopy(locale);
  return (
    <label className="currency-switch">
      <span className="screen-reader-only">{copy.switchLabel}</span>
      <select value={chosen} onChange={event => { if (isCurrency(event.target.value)) choose(event.target.value); }}>
        {CURRENCIES.map(code => <option key={code} value={code}>{copy.options[code]}</option>)}
      </select>
    </label>
  );
}
