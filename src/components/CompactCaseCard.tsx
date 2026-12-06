import { Link } from 'react-router-dom';
import { useMoney } from '../money/CurrencyContext';
import type { Case } from '../types';
import { useI18n, fill } from '../i18n/I18nContext';
import { formatDate } from '../utils/format';
import { categoryStyle, goalRatio } from '../utils/case-directory';
import { APP_CONFIG } from '../config';
import { Portrait } from './Portrait';
import { getCaseArtwork } from '../assets/case-artwork';
import { colon } from '../i18n/typography';
import type { Translation } from '../i18n/translations';

/** A case whose support was delivered or that was closed: its deadline no longer matters. */
export const completed = (item: Case) => item.status === 'delivered' || item.status === 'closed';
export const statusLabel = (item: Case, t: Translation) => item.status === 'delivered' ? t.caseCard.statusDelivered : t.caseCard.statusClosed;

export function CompactCaseCard({ item, from, categoryLabel }: { item: Case; from?: string; categoryLabel?: string }) {
  const { t, locale } = useI18n();
  const money = useMoney();
  const category = item.category;
  const ratio = goalRatio(item);
  const percent = ratio === null ? null : new Intl.NumberFormat(locale === 'fr' ? 'fr-FR' : 'en-US', { style: 'percent', maximumFractionDigits: 1 }).format(ratio);
  const featuredArtwork = APP_CONFIG.apiMode === 'mock' && item.code === 'HELP-014';
  return (
    <article className="compact-case" data-motion="funding">
      <div className={'compact-art compact-art-' + categoryStyle(category)}>
        {item.photoUrl || featuredArtwork ? <Portrait name={item.publicName} photoUrl={item.photoThumbnailUrl} photoAlt={item.photoAlt} photoAltLanguage={item.photoAltLanguage} artwork={getCaseArtwork(item.code, item.category ?? undefined)} variant="small" /> :
          <div className="compact-symbol" aria-hidden="true"><svg viewBox="0 0 180 100" fill="none"><path d="M-5 83C35 83 34 25 79 25s38 53 106 35M-5 95C45 95 45 43 83 43s40 44 102 25" /><circle cx="79" cy="25" r="5"/><circle cx="83" cy="43" r="3"/></svg></div>}
        <span className="compact-code">{item.code}</span>
      </div>
      <div className="compact-copy">
        {categoryLabel && <p className="compact-category">{categoryLabel}</p>}
        <h3 lang={item.titleLanguage}>{item.title}</h3>
        <p className="compact-name">{item.publicName}</p>
        <div className="compact-money"><strong>{money.of(item.received)}</strong><span>{t.publicRead.allocated}</span></div>
        <p className="compact-goal">{t.casePage.goal}{colon(locale)}{item.goal === null ? '—' : money.of(item.goal)}</p>
        {ratio !== null && <><div className="funding-track" aria-hidden="true"><span className="funding-received" style={{width: Math.min(100, ratio * 100) + '%'}}/></div><p className="compact-percent">{percent} {t.caseCard.ofGoal}</p></>}
        <p className="compact-delivered">{t.stats.delivered}{colon(locale)}<strong>{money.of(item.delivered)}</strong></p>
        {completed(item) ? <p className="compact-deadline compact-status">{statusLabel(item, t)}</p>
          : <p className="compact-deadline">{item.deadline ? t.home.deadlineLabel + ' ' + formatDate(item.deadline, locale, true) : t.directory.noDeadline}</p>}
        <Link className="action action-outline compact-link" to={'/cases/' + encodeURIComponent(item.code)} state={from ? { directoryFrom: from } : undefined} aria-label={fill(t.caseCard.openCase, { name: item.publicName })}>{t.redesign.readStory}<span aria-hidden="true">↗</span></Link>
      </div>
    </article>
  );
}
