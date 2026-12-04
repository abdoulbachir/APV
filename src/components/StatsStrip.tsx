import type { Stats } from '../types';
import { useMoney } from '../money/CurrencyContext';
import { useI18n } from '../i18n/I18nContext';

export function StatsStrip({ stats }: { stats: Stats }) {
  const { t, locale } = useI18n();
  const money = useMoney();
  return (
    <section className="stats-strip" aria-label={t.stats.aria}>
      <div className="stat stat-received"><span className="stat-index" aria-hidden="true" /><strong>{money.of(stats.received)}</strong><span>{t.stats.received}</span><small>{t.stats.receivedNote}</small></div>
      <div className="stat stat-delivered"><span className="stat-index" aria-hidden="true" /><strong>{money.of(stats.delivered)}</strong><span>{t.stats.delivered}</span><small>{t.stats.deliveredNote}</small></div>
      <div className="stat stat-helped"><span className="stat-index" aria-hidden="true" /><strong>{stats.peopleHelped}</strong><span>{t.stats.helped}</span><small>{t.stats.helpedNote}</small></div>
    </section>
  );
}
