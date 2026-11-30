// Calendar days for date fields. The server judges a typed date against today in the
// organization's time zone (from /api/site), so the form's own limits use that zone too: the browser's
// UTC day can be a day ahead of it in the evening, and the form would then let a day through that the
// server refuses. Until the zone is read, the browser's own zone stands in; the server checks anyway.
import { useEffect, useState } from 'react';
import { api } from '../api/client';
import type { Locale } from '../api/public-types';

/** A day, YYYY-MM-DD, `offset` days from today in `zone` (the browser's own zone when not given). */
export function dayIn(zone: string | undefined, offset = 0): string {
  let parts: Intl.DateTimeFormatPart[];
  try { parts = new Intl.DateTimeFormat('en-US', { timeZone: zone, year: 'numeric', month: '2-digit', day: '2-digit' }).formatToParts(new Date()); }
  catch { parts = new Intl.DateTimeFormat('en-US', { year: 'numeric', month: '2-digit', day: '2-digit' }).formatToParts(new Date()); }
  const part = (type: string) => Number(parts.find(p => p.type === type)?.value);
  const day = new Date(Date.UTC(part('year'), part('month') - 1, part('day') + offset));
  return day.toISOString().slice(0, 10);
}

let zoneRead: Promise<string | undefined> | null = null;

/** The organization's time zone, read once per page load; undefined until it arrives or if it cannot be read. */
export function useOrganizationZone(locale: Locale): string | undefined {
  const [zone, setZone] = useState<string>();
  useEffect(() => {
    let alive = true;
    zoneRead ??= api.getSite(locale).then(site => site.timezone, () => { zoneRead = null; return undefined; });
    void zoneRead.then(value => { if (alive) setZone(value); });
    return () => { alive = false; };
  }, [locale]);
  return zone;
}
