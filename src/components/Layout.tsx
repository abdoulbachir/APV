import { useEffect, useLayoutEffect, useRef } from 'react';
import { Link, Outlet, useLocation, useNavigationType } from 'react-router-dom';
import { HeaderAccountLink } from './HeaderAccountLink';
import { SITE_NAME } from '../config';
import { useI18n } from '../i18n/I18nContext';
import { LanguageSwitch } from './LanguageSwitch';
import { CurrencySwitch, useCurrency } from '../money/CurrencyContext';
import { ThemeSwitch } from './ThemeSwitch';
import { siteCopy } from '../pages/site-copy';

/**
 * A link inside the application opens the next page at its top, as a new page would. Back and
 * forward (POP) keep the browser's own restoration, a link to a part of a page (#how) is left to
 * that page, and a change of the query alone (filters, search) does not move the page.
 */
function ScrollOnNavigate() {
  const { pathname, hash } = useLocation();
  const type = useNavigationType();
  const first = useRef(true);
  useLayoutEffect(() => {
    if (first.current) { first.current = false; return; }
    if (type === 'POP' || hash) return;
    window.scrollTo({ top: 0, left: 0, behavior: 'instant' });
  }, [pathname]); // eslint-disable-line react-hooks/exhaustive-deps
  return null;
}

export function Layout() {
  const { t, locale } = useI18n();
  const { pathname, search } = useLocation();
  const site = siteCopy(locale);
  // Rates that could not be read are read again on the next page opened (currencies.md 3.3).
  const { retry } = useCurrency();
  useEffect(() => { retry(); }, [pathname]); // eslint-disable-line react-hooks/exhaustive-deps
  // On a phone the header is two rows: it leaves while the page is scrolled down and returns as soon
  // as it is scrolled up. The style sheet applies this at phone width only, and shows the header
  // whenever something in it has the focus. Near the top of the page it is always shown.
  const header = useRef<HTMLElement>(null);
  useEffect(() => {
    let last = window.scrollY;
    const onScroll = () => {
      const now = window.scrollY; const element = header.current;
      if (!element || Math.abs(now - last) < 8) return;
      if (now > last && now > element.offsetHeight) element.dataset.away = 'true'; else delete element.dataset.away;
      last = now;
    };
    window.addEventListener('scroll', onScroll, { passive: true });
    return () => window.removeEventListener('scroll', onScroll);
  }, []);
  return (
    <div className="site-shell">
      <ScrollOnNavigate />
      <a className="skip-link" href="#main" onClick={event => {
        const main = document.getElementById('main');
        if (!main) return;
        event.preventDefault();
        main.focus({ preventScroll: true });
        main.scrollIntoView({ block: 'start' });
      }}>{t.navigationA11y.skip}</a>
      <header className="site-header" ref={header}>
        <Link className="brand" to="/" aria-label={`${SITE_NAME} — ${t.nav.home}`}>
          <img className="brand-logo brand-logo-light" src="/brand/apv-mark.svg" alt="" width="61" height="60" /><img className="brand-logo brand-logo-dark" src="/brand/apv-mark-dark.svg" alt="" width="61" height="60" />
          <span>{SITE_NAME}</span>
        </Link>
        <nav className="desktop-nav" aria-label={t.navigationA11y.primary}>
          <Link to="/cases">{t.nav.explore}</Link>
          <Link to="/#how">{t.nav.how}</Link>
          <Link to="/about">{site.nav.about}</Link>
          <Link to="/contact">{site.nav.contact}</Link>
        </nav>
        <div className="header-actions"><ThemeSwitch /><LanguageSwitch /><CurrencySwitch /><HeaderAccountLink /><Link className="header-give" to="/cases">{t.nav.give}<span aria-hidden="true">↗</span></Link></div>
      </header>
      <main id="main" tabIndex={-1}><Outlet /></main>
      <footer className="site-footer">
        <div className="footer-line" aria-hidden="true"><i /><i /><i /></div>
        <div>
          <img className="footer-logo" src="/brand/apv-header-dark.svg" alt="" width="186" height="62" />
          <strong>{SITE_NAME}</strong>
          <p>{t.footer.note}</p>
          <p className="footer-links"><Link className="footer-record-link" to="/#record">{t.redesign.publicRecord}</Link><Link className="footer-record-link" to="/about">{site.nav.about}</Link><Link className="footer-record-link" to="/contact">{site.nav.contact}</Link><Link className="footer-record-link" to="/track">{site.nav.track}</Link></p>
          <p><Link to="/sign-in" state={{ from: pathname + search }}>{locale==='fr'?'Mon compte / Se connecter':'My account / Sign in'}</Link></p>
        </div>
        <p className="tax-line">{t.footer.line}</p>
        <LanguageSwitch />
        <CurrencySwitch />
      </footer>
    </div>
  );
}
