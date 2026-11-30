// Names of recent supporters moving slowly across the page. It shows only what the donor list
// already shows publicly (a name the donor agreed to show, or "Anonymous"); gifts that are not
// listed never reach it. It appears from five names, stops on hover and focus, has a pause
// button, and does not move at all for a visitor who asked for less motion. Screen readers skip
// it: the same names are in the donor list below.
import { useEffect, useState } from 'react';

export type TickerItem = { id: string; name: string | null; where?: string };

export function DonorTicker({ items, anonymous, label, pause, play }: { items: TickerItem[]; anonymous: string; label: string; pause: string; play: string }) {
  const [paused, setPaused] = useState(false);
  if (items.length < 5) return null;
  const row = (copy: number) => items.map(item => <li key={`${copy}-${item.id}`}>
    <span className="ticker-dot" aria-hidden="true" />{item.name ?? anonymous}{item.where && <small>{item.where}</small>}</li>);
  // The row is written twice so the movement can loop without a gap.
  const seconds = Math.max(20, items.length * 4);
  return <div className="donor-ticker" data-paused={paused ? 'true' : undefined}>
    <p className="ticker-label">{label}</p>
    <div className="ticker-window" aria-hidden="true">
      <ul className="ticker-row" style={{ animationDuration: `${seconds}s` }}>{row(0)}{row(1)}</ul>
    </div>
    <button type="button" className="ticker-toggle" aria-pressed={paused} onClick={() => setPaused(value => !value)}>{paused ? play : pause}</button>
  </div>;
}

/** The home page's row: recent supporters of every case and the fund, read on its own so the page never waits for it. */
export function RecentSupporters({ locale, anonymous, label, pause, play, load }: { locale: string; anonymous: string; label: string; pause: string; play: string; load: () => Promise<{ items: Array<{ id: string; name: string | null; caseTitle: string }> }> }) {
  const [items, setItems] = useState<TickerItem[]>([]);
  useEffect(() => {
    let alive = true;
    load().then(answer => { if (alive) setItems(answer.items.map(item => ({ id: item.id, name: item.name, where: item.caseTitle }))); }, () => { if (alive) setItems([]); });
    return () => { alive = false; };
  }, [locale]); // eslint-disable-line react-hooks/exhaustive-deps
  if (items.length < 5) return null;
  // The moving row is hidden from screen readers; here there is no donor list below it, so the same names are given once, still.
  return <section className="section-wrap home-supporters" aria-label={label}>
    <DonorTicker items={items} anonymous={anonymous} label={label} pause={pause} play={play} />
    <ul className="screen-reader-only">{items.map(item => <li key={item.id}>{item.name ?? anonymous}{item.where ? ` — ${item.where}` : ''}</li>)}</ul>
  </section>;
}
