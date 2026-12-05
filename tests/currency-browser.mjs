// Browser-only frontend evidence for currencies (contract 0.11.0, contract/currencies.md) against the
// real-mode dist and the actual HTTP content policy. The API is intercepted: the public reads come
// from the generated fictional dataset through the mock model, and the staff endpoints from a small
// in-memory stand-in. NOT a backend acceptance test. It checks the visitor's currency (CU 6), the
// fallback to FCFA (3.3), the staff confirmation and manual entry in another currency with the
// rate named and sent (4.3), a rate that changed in between (409), a re-entry at the replaced gift's
// rate (4.6), and the rate screen (3.2).
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { once } from 'node:events';
import { readFileSync } from 'node:fs';
import { pathToFileURL } from 'node:url';
import { contentSecurityPolicy } from '../security/content-policy.mjs';
import { createMockModel } from '../src/api/mock-model.ts';
const { chromium } = await import(process.env.PLAYWRIGHT_MODULE ? pathToFileURL(process.env.PLAYWRIGHT_MODULE).href : 'playwright');
const origin = 'http://127.0.0.1:4185';
const server = spawn(process.execPath, ['node_modules/vite/bin/vite.js', 'preview', '--host', '127.0.0.1', '--port', '4185', '--strictPort'], { stdio: 'ignore', env: { ...process.env, VITE_API_MODE: 'real' } });
const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));
const model = createMockModel(JSON.parse(readFileSync(new URL('../src/api/dataset.public.json', import.meta.url))));
const token = 'fictional-currency-browser-token-0001';
const staff = { id: 'acc_abcdefghijklmnopqrstuv', email: 'owner@example.invalid', emailVerified: true, displayName: 'Browser Owner', role: 'super_admin',
  permissions: ['account.read_own', 'account.change_password', 'donations.confirm', 'exchange_rates.manage', 'payment_methods.manage'],
  mfa: { required: true, enrolled: true, recoveryCodesRemaining: 10 }, locale: 'en', createdAt: '2026-11-25T00:00:00Z', session: { idleExpiresAt: '2099-11-25T02:00:00Z', absoluteExpiresAt: '2099-11-26T00:00:00Z' } };
const actor = { id: staff.id, displayName: staff.displayName };
const methods = { methods: [
  { id: 'zelle', currency: 'USD', position: 1, detailsId: 'pmd_MockZelleDetails000001', labels: { en: 'Zelle', fr: 'Zelle' }, instructions: { en: 'Fictional.', fr: 'Fictif.' }, recipient: [{ labels: { en: 'Number', fr: 'Numéro' }, value: '+1 555 0100', format: 'text' }] },
  { id: 'orange_money', position: 2, detailsId: 'pmd_MockOrangeDetails00001', labels: { en: 'Orange Money', fr: 'Orange Money' }, instructions: { en: 'Fictional.', fr: 'Fictif.' }, recipient: [{ labels: { en: 'Number', fr: 'Numéro' }, value: '+227 00 00 00 00', format: 'text' }] },
] };
const errors = []; let loads = 0;
// Digits as any locale groups them: "49476" matches "49,476", "49 476" and "49476".
const digits = text => new RegExp(text.replace(/(\d)(?=(\d{3})+(\D|$))/g, '$1[\\s\\u00a0\\u202f,]?').replace(/\./g, '[.,]'));

function backend() {
  const now = () => new Date().toISOString().replace(/\.\d+Z$/, 'Z');
  const rates = { USD: '600', EUR: '655.957' };
  let failCurrencies = 0; let serial = 0;
  const currencies = () => ({ kept: 'XOF', currencies: [{ code: 'XOF', minorUnit: 0, xofPerUnit: null, setAt: null },
    { code: 'USD', minorUnit: 2, xofPerUnit: rates.USD, setAt: '2026-12-03T15:00:00Z' }, { code: 'EUR', minorUnit: 2, xofPerUnit: rates.EUR, setAt: '2026-12-03T15:00:00Z' }] });
  const gift = (id, over) => ({ id, reference: 'K7Q2-' + id.slice(-4).toUpperCase(), origin: 'reported', state: 'reported', method: { id: 'zelle', description: null }, shownDetails: null,
    payerName: 'Fictional Payer', paymentReference: null, contact: null, display: { mode: 'anonymous', publicName: null }, linkedAccount: false, evidence: 'none', flags: [], decision: null,
    ledgerEntryId: null, netAmount: null, corrections: [], reentryOf: null, reenteredAs: null, possibleDuplicates: [], history: [], privateDetailsErasedAt: null,
    reported: { caseCode: 'HELP-106', amount: 8246, paidOn: '2026-12-01', at: '2026-12-01T10:00:00Z' }, ...over });
  const gifts = new Map([
    ['don_usd0000000000000001', gift('don_usd0000000000000001', { currency: 'USD', counted: null, rate: null, netCounted: null })],
    ['don_xof0000000000000001', gift('don_xof0000000000000001', { method: { id: 'orange_money', description: null }, reported: { caseCode: 'HELP-106', amount: 50000, paidOn: '2026-12-01', at: '2026-12-01T10:00:00Z' } })],
    ['don_old0000000000000001', gift('don_old0000000000000001', { origin: 'staff_entry', state: 'confirmed', reported: null, currency: 'USD', rate: '590', counted: 29500, netCounted: 29500, netAmount: 5000,
      decision: { state: 'confirmed', amount: 5000, caseCode: 'HELP-106', receivedOn: '2026-11-20', providerReference: null, note: 'Fictional.', rejectionReason: null, by: actor, at: '2026-11-20T10:00:00Z' } })],
  ]);
  const toXof = (minor, rate) => { const [w, f = ''] = rate.split('.'); const units = BigInt(w + f.padEnd(4, '0')); const n = BigInt(minor) * units; const d = 1000000n; return Number((n + d / 2n) / d); };
  const seen = new Map();
  return { rates, gifts, fail(n) { failCurrencies = n; }, async handle(path, method, query, body, key, locale) {
    if (path === '/api/currencies') { if (failCurrencies > 0) { failCurrencies--; return [503, { error: { code: 'unavailable', message: 'x' } }]; } return [200, currencies()]; }
    if (path === '/api/site') return [200, { ...model.site(), currency: 'XOF' }];
    if (path === '/api/stats') return [200, model.stats()];
    if (path === '/api/cases') { const q = Object.fromEntries(query); for (const k of ['page', 'pageSize']) if (q[k]) q[k] = Number(q[k]); return [200, model.list(q, locale)]; }
    if (path === '/api/donors/recent') return [200, model.recent(Number(query.get('limit') ?? 6), locale)];
    const pub = /^\/api\/cases\/([^/]+)(\/updates|\/donors|\/ledger)?$/.exec(path);
    if (pub) { try { const code = decodeURIComponent(pub[1]); const q = {};
      return [200, pub[2] === '/updates' ? model.updates(code, locale, q) : pub[2] === '/donors' ? model.donors(code, q) : pub[2] === '/ledger' ? model.ledger(code, locale, q) : model.detail(code, locale)]; }
      catch { return [404, { error: { code: 'case_not_found', message: 'x' } }]; } }
    if (path === '/api/me') return this.signedIn ? [200, staff] : [401, { error: { code: 'unauthenticated', message: 'x' } }];
    if (path === '/api/auth/csrf') return [200, { headerName: 'X-CSRF-TOKEN', token }];
    if (path === '/api/auth/options') return [200, { registrationOpen: false, emailAvailable: true }];
    if (path === '/api/giving/methods') return [200, methods];
    // The super administrator list names every method, one no longer offered included (review N2): renamed here, so the page shows which list it read.
    if (path === '/api/admin/payment-methods') return [200, { methods: methods.methods.map(m => ({ id: m.id, labels: m.id === 'zelle' ? { en: 'Zelle Retired', fr: 'Zelle retiré' } : m.labels, position: m.position, currency: m.currency ?? 'XOF', currencyChangeable: false, active: m.id !== 'zelle', attestation: null, current: null, createdAt: '2026-11-25T00:00:00Z' })) }];
    const one = /^\/api\/admin\/donations\/([^/]+)$/.exec(path);
    if (one && method === 'GET') { const g = gifts.get(one[1]); return g ? [200, g] : [404, { error: { code: 'donation_not_found', message: 'x' } }]; }
    if (path === '/api/donations' && method === 'POST') {
      const way = methods.methods.find(m => m.detailsId === body.paymentDetailsId);
      return [201, { ...(way?.currency ? { currency: way.currency } : {}), reference: 'K7Q2-M4XP', trackingCode: 'K7Q2-M4XP-AAAA-BBBB-CCCC', state: 'reported', caseCode: body.caseCode, amount: body.amount,
        reportedAt: now(), evidenceUpload: { token: 'fictional-upload-token', expiresAt: '2099-01-01T00:00:00Z', maxBytes: 5242880, formats: ['image/jpeg', 'image/png'] } }];
    }
    if (method === 'POST' && seen.has(key)) return seen.get(key);
    let answer = [404, { error: { code: 'not_found', message: 'x' } }];
    const confirm = /^\/api\/admin\/donations\/([^/]+)\/confirm$/.exec(path);
    if (confirm) {
      const g = gifts.get(confirm[1]);
      if (g.currency && !body.expectedRate) answer = [400, { error: { code: 'validation_error', message: 'x', fields: [{ name: 'expectedRate', code: 'required' }] } }];
      else if (!g.currency && body.expectedRate) answer = [400, { error: { code: 'validation_error', message: 'x', fields: [{ name: 'expectedRate', code: 'invalid_value' }] } }];
      // Compared as numbers, as the server does (CU 3.1).
      else if (g.currency && Number(body.expectedRate) !== Number(rates[g.currency])) return [409, { error: { code: 'exchange_rate_changed', message: 'x' } }];
      else { const rate = g.currency ? rates[g.currency] : null; const counted = g.currency ? toXof(body.confirmedAmount, rate) : body.confirmedAmount;
        Object.assign(g, { state: 'confirmed', netAmount: body.confirmedAmount, ...(g.currency ? { rate, counted, netCounted: counted } : {}),
          decision: { state: 'confirmed', amount: body.confirmedAmount, caseCode: body.caseCode, receivedOn: body.receivedOn, providerReference: null, note: null, rejectionReason: null, by: actor, at: now() } });
        answer = [200, g]; }
    } else if (path === '/api/admin/donations' && method === 'POST') {
      const currency = body.method.id ? methods.methods.find(m => m.id === body.method.id)?.currency : body.currency;
      const rate = body.reentryOf ? gifts.get(body.reentryOf)?.rate : currency ? rates[currency] : null;
      if (currency && Number(body.expectedRate) !== Number(rate)) return [409, { error: { code: 'exchange_rate_changed', message: 'x' } }];
      const id = 'don_new' + String(++serial).padStart(16, '0'); const counted = currency ? toXof(body.amount, rate) : body.amount;
      const g = gift(id, { origin: 'staff_entry', state: 'confirmed', reported: null, method: body.method, ...(currency ? { currency, rate, counted, netCounted: counted } : {}), netAmount: body.amount, reentryOf: body.reentryOf ?? null,
        decision: { state: 'confirmed', amount: body.amount, caseCode: body.caseCode, receivedOn: body.receivedOn, providerReference: null, note: body.note, rejectionReason: null, by: actor, at: now() } });
      gifts.set(id, g); answer = [201, g];
    } else if (/^\/api\/admin\/exchange-rates\/(USD|EUR)$/.test(path)) {
      const code = path.slice(-3); rates[code] = body.xofPerUnit; answer = [200, currencies().currencies.find(c => c.code === code)];
    }
    if (method === 'POST') seen.set(key ?? Math.random(), answer);
    return answer;
  } };
}

async function open(browser, { locale, theme, width, zone, api, signedIn = false }) {
  const context = await browser.newContext({ viewport: { width, height: 900 }, locale: locale === 'fr' ? 'fr-FR' : 'en-US', timezoneId: zone });
  const page = await context.newPage(); const calls = []; const violations = [];
  api.signedIn = signedIn;
  await page.exposeFunction('apvTestCspViolation', d => { violations.push(d); });
  await page.addInitScript(({ locale, theme }) => { localStorage.setItem('apv-locale', locale); localStorage.setItem('apv-theme', theme); document.addEventListener('securitypolicyviolation', e => window.apvTestCspViolation(e.violatedDirective)); }, { locale, theme });
  page.on('pageerror', e => errors.push('pageerror ' + e.message));
  page.on('request', r => { if (!r.url().startsWith(origin + '/')) errors.push('unexpected origin ' + r.url()); });
  await page.route('**/api/**', async route => {
    const req = route.request(); const url = new URL(req.url()); const body = req.postData() ? JSON.parse(req.postData()) : null;
    calls.push({ path: url.pathname, method: req.method(), body, key: req.headers()['idempotency-key'] ?? null, csrf: req.headers()['x-csrf-token'] ?? null });
    if (req.method() === 'POST' && req.headers()['x-csrf-token'] !== token) return route.fulfill({ status: 403, contentType: 'application/json', body: JSON.stringify({ error: { code: 'csrf_invalid', message: 'x' } }) });
    const [status, value] = await api.handle(url.pathname, req.method(), url.searchParams, body, req.headers()['idempotency-key'], req.headers()['accept-language'] === 'fr' ? 'fr' : 'en');
    return route.fulfill({ status, headers: { 'Cache-Control': 'no-store', 'Content-Type': 'application/json' }, body: JSON.stringify(value) });
  });
  async function go(path, ready) {
    const response = await page.goto(origin + path, { waitUntil: 'domcontentloaded' }); loads++;
    assert.equal(response.headers()['content-security-policy'], contentSecurityPolicy);
    await page.waitForFunction(l => document.documentElement.lang === l, locale);
    if (ready) await page.locator(ready).first().waitFor();
  }
  async function checks() {
    assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth + 1), `horizontal overflow at ${page.url()}`);
    const found = await page.evaluate(() => { const ids = [...document.querySelectorAll('[id]')].map(e => e.id);
      return { repeated: ids.filter((id, i) => ids.indexOf(id) !== i), unlabelled: [...document.querySelectorAll('input, select, textarea')].filter(e => e.type !== 'hidden' && e.labels.length === 0 && !e.getAttribute('aria-label')).map(e => e.name || e.id) }; });
    assert.deepEqual(found, { repeated: [], unlabelled: [] }, page.url());
  }
  return { context, page, calls, violations, go, checks, posts: p => calls.filter(c => c.method === 'POST' && c.path === p), close: () => context.close() };
}

const switchOf = page => page.locator('header .currency-switch select').first();
const main = page => page.locator('main').innerText();

/** The visitor: the default from the browser's settings, converted amounts, the note, the choice kept. */
async function visitor(browser, locale, theme, width) {
  const t = (en, fr) => locale === 'fr' ? fr : en;
  const api = backend();
  // An American browser sees dollars; a browser in Paris sees euros (tests 5.1 to 5.3).
  const s = await open(browser, { locale, theme, width, zone: t('America/Chicago', 'Europe/Paris'), api });
  try {
    await s.go('/cases/HELP-106', 'h1');
    await s.page.locator('.rate-note').waitFor();
    assert.equal(await switchOf(s.page).inputValue(), t('USD', 'EUR'));
    // HELP-106: goal 200,000 FCFA, received 100,000. At 600: $333 and $167 (166.67, halves up).
    // At 655.957: 304.9 and 152.45, so 305 € and 152 €.
    const text = await main(s.page);
    if (locale === 'en') { assert.match(text, /\$333\b/); assert.match(text, /\$167\b/); }
    else { assert.match(text, /305\s€/); assert.match(text, /152\s€/); }
    assert.equal(await s.page.locator('.rate-note').count(), 1, 'the rate note once per page');
    assert.match(await s.page.locator('.rate-note').innerText(), t(/1\s\$ = 600\sFCFA/, /1\s€ = 655,957\sFCFA/));
    // A rate never breaks between the number and FCFA, nor after "1" (re-check R1).
    assert.match(await s.page.locator('.rate-note').textContent(), t(/1\u00a0\$ = 600\u00a0FCFA/, /1\u00a0€ = 655,957\u00a0FCFA/));
    await s.checks();
    // FCFA: the amounts as kept, no note, the choice kept in this browser only.
    await switchOf(s.page).selectOption('XOF');
    await s.page.locator('.rate-note').waitFor({ state: 'detached' });
    assert.match(await main(s.page), digits('200000'));
    // FCFA in one word, after the number, in both languages (CU 1, 0.11.1, test 5.12).
    assert.match(await main(s.page), /200[\s,]000\sFCFA/); assert.doesNotMatch(await main(s.page), /F[ \u00a0\u202f]+CFA|FCFA[ \u00a0\u202f]*[\d+-]/);
    assert.equal(await s.page.evaluate(() => localStorage.getItem('apv-currency')), 'XOF');
    await s.go('/cases/HELP-106', 'h1');
    assert.equal(await switchOf(s.page).inputValue(), 'XOF');
    assert.equal(await s.page.locator('.rate-note').count(), 0);
    // The other way: euros chosen by hand in English, dollars in French.
    await switchOf(s.page).selectOption(t('EUR', 'USD'));
    await s.page.locator('.rate-note').waitFor();
    if (locale === 'en') assert.match(await main(s.page), /€305\b/); else assert.match(await main(s.page), /333\s\$/);
    // The giving form: a gift is in its method's currency, whatever the visitor shows (CU 4.1, 6.4).
    await s.go('/give?case=HELP-106', '#amount');
    const give = s.page.locator('form').filter({ has: s.page.locator('#amount') });
    await give.locator('input[name=method][value=zelle]').check();
    // HELP-106 still needs 100,000 FCFA: about $167 at 600, with the dollar's rate note (CU 6.2), whatever the visitor shows.
    assert.match(await give.locator('#amount-hint').innerText(), t(/about \$167\b/, /environ 167\s\$/));
    assert.equal(await s.page.locator('.rate-note').count(), 1); assert.match(await s.page.locator('.rate-note').innerText(), t(/1\s\$ = 600\sFCFA/, /1\s\$US\s=\s600\sFCFA/));
    assert.match(await s.page.locator('.rate-note').textContent(), t(/1\u00a0\$ = 600\u00a0FCFA/, /1\u00a0\$US = 600\u00a0FCFA/));
    await give.locator('#amount').fill(t('25.50', '25,50'));
    await give.locator('#paidOn').fill('2026-12-01'); await give.locator('#payerName').fill('Fictional Donor');
    // The same text with an FCFA method is refused: whole francs only.
    await give.locator('input[name=method][value=orange_money]').check();
    // In FCFA the amount is exact: no "about", and nothing converted, so no rate note.
    assert.match(await give.locator('#amount-hint').innerText(), digits('100000')); assert.doesNotMatch(await give.locator('#amount-hint').innerText(), /about|environ/);
    assert.equal(await s.page.locator('.rate-note').count(), 0);
    await give.locator('button[type=submit]').click(); await give.locator('#amount-error').waitFor();
    assert.equal(s.posts('/api/donations').length, 0);
    await s.checks();
    await give.locator('input[name=method][value=zelle]').check();
    await give.locator('button[type=submit]').click(); await s.page.getByText('K7Q2-M4XP').first().waitFor();
    const reported = s.posts('/api/donations');
    assert.equal(reported.length, 1); assert.equal(reported[0].body.amount, 2550); assert.equal(reported[0].body.paymentDetailsId, 'pmd_MockZelleDetails000001');
    // Never sent to the server: no request carries it.
    assert.ok(s.calls.every(c => !JSON.stringify(c.body ?? '').includes('apv-currency') && !JSON.stringify(c.body ?? '').includes('"currency"')));
    assert.deepEqual(s.violations, [], 'CSP violations');
  } finally { await s.close(); }

  // Rates that cannot be read: FCFA and a sentence; the next page reads them again (CU 3.3, test 5.9).
  const down = backend(); down.fail(1);
  const f = await open(browser, { locale, theme, width, zone: 'America/Chicago', api: down });
  try {
    await f.go('/cases/HELP-106', 'h1');
    await f.page.locator('.rate-note', { hasText: t('could not be read', 'n’ont pas pu être lus') }).waitFor();
    assert.match(await main(f.page), digits('200000'));
    await f.page.locator('header a[href="/cases"]:visible').first().click();
    // A French browser outside the franc and euro zones still has a region, FR: euros (CU 6.1).
    await f.page.locator('.rate-note', { hasText: t('600', '655,957') }).waitFor();
    assert.equal(f.calls.filter(c => c.path === '/api/currencies').length, 2);
    assert.deepEqual(f.violations, [], 'CSP violations');
  } finally { await f.close(); }

  // In Niamey, FCFA by default and no note (test 5.1).
  const n = await open(browser, { locale, theme, width, zone: 'Africa/Niamey', api: backend() });
  try {
    await n.go('/cases/HELP-106', 'h1');
    await n.page.waitForFunction(() => document.querySelector('header .currency-switch select')?.value === 'XOF');
    for (let i = 0; i < 20 && n.calls.filter(c => c.path === '/api/currencies').length === 0; i++) await sleep(50);
    await sleep(100); assert.equal(await n.page.locator('.rate-note').count(), 0);
  } finally { await n.close(); }
}

/** Staff: a gift in dollars confirmed with the rate named, a changed rate, manual entry, re-entry, rates. */
async function staffScreens(browser, locale, theme, width) {
  const t = (en, fr) => locale === 'fr' ? fr : en;
  const api = backend();
  const s = await open(browser, { locale, theme, width, zone: 'America/Chicago', api, signedIn: true });
  const { page } = s;
  try {
    // 1. A gift in dollars shows its own amount exactly.
    await s.go('/admin/donations/don_usd0000000000000001', 'h1');
    assert.match(await main(page), t(/\$82\.46/, /82,46\s\$US/));
    await page.locator('dd', { hasText: t('Zelle Retired', 'Zelle retiré') }).waitFor({ timeout: 5000 }); // review N2: the method's names from the super administrator list
    const form = page.locator('form').filter({ has: page.locator('[name=confirmedAmount]') });
    assert.match(await form.locator('label[for=confirmedAmount]').innerText(), t(/US dollars/, /dollars américains/));
    await form.locator('[name=caseCode]').fill('help-106'); await form.locator('[name=confirmedAmount]').fill(t('82.46', '82,46'));
    await form.locator('[name=receivedOn]').fill('2026-12-01');
    // 2. Nothing on the first press: a summary naming the amount, the rate and what it counts for.
    await form.locator('button[type=submit]').click();
    const summary = page.locator('.donation-summary');
    await summary.waitFor(); const said = await summary.innerText();
    assert.match(said, digits('49476')); assert.match(said, /600/); assert.match(said, t(/\$82\.46/, /82,46\s\$US/)); assert.match(said, /HELP-106/);
    assert.equal(s.posts('/api/admin/donations/don_usd0000000000000001/confirm').length, 0, 'sent on the first press');
    await page.waitForFunction(() => document.activeElement?.closest('.donation-summary'));
    await s.checks();
    // 3. The rate changes before "Yes": 409, nothing recorded, the rate read again, a new summary.
    api.rates.USD = '610';
    await summary.locator('.identity-primary').click();
    await page.locator('.identity-error', { hasText: t('exchange rate changed', 'taux de change a changé') }).waitFor();
    await summary.filter({ hasText: '610' }).waitFor();
    assert.match(await summary.innerText(), digits('50301'));
    // 4. "Yes" again sends the new rate, with a new key: one gift, counted at 610.
    await summary.locator('.identity-primary').click();
    await page.locator('.donation-ok').waitFor();
    const sent = s.posts('/api/admin/donations/don_usd0000000000000001/confirm');
    assert.equal(sent.length, 2); assert.equal(sent[0].body.expectedRate, '600'); assert.equal(sent[1].body.expectedRate, '610');
    assert.equal(sent[1].body.confirmedAmount, 8246); assert.equal(sent[1].body.caseCode, 'HELP-106'); assert.notEqual(sent[0].key, sent[1].key);
    assert.match(await main(page), digits('50301'));

    // 5. A gift in FCFA: confirmed at once, without a rate.
    await s.go('/admin/donations/don_xof0000000000000001', 'h1');
    const xofForm = page.locator('form').filter({ has: page.locator('[name=confirmedAmount]') });
    await xofForm.locator('[name=caseCode]').fill('HELP-106'); await xofForm.locator('[name=receivedOn]').fill('2026-12-01');
    await xofForm.locator('[name=confirmedAmount]').fill('50000,5'); await xofForm.locator('button[type=submit]').click();
    await xofForm.locator('#confirmedAmount-error').waitFor();
    await xofForm.locator('[name=confirmedAmount]').fill('50 000'); await xofForm.locator('button[type=submit]').click();
    await page.locator('.donation-ok').waitFor(); assert.equal(await page.locator('.donation-summary').count(), 0);
    const xof = s.posts('/api/admin/donations/don_xof0000000000000001/confirm');
    assert.equal(xof.length, 1); assert.equal(xof[0].body.confirmedAmount, 50000); assert.equal('expectedRate' in xof[0].body, false);

    // 6. Manual entry, money that came another way, in euros: the currency is named and the rate sent.
    await s.go('/admin/donations/new', '#methodId');
    const entry = page.locator('form').filter({ has: page.locator('#methodId') });
    await entry.locator('#methodId').selectOption('__other');
    await entry.locator('#entryCurrency').selectOption('EUR');
    assert.match(await entry.locator('label[for=amount]').innerText(), /euros/);
    await entry.locator('[name=caseCode]').fill('HELP-106'); await entry.locator('[name=amount]').fill('100');
    await entry.locator('[name=receivedOn]').fill('2026-12-01'); await entry.locator('[name=methodDescription]').fill('Cash, in person (fictional)');
    await entry.locator('[name=payerName]').fill('Fictional Payer'); await entry.locator('[name=note]').fill('Fictional sample entry.');
    await entry.locator('button[type=submit]').click();
    await page.locator('.donation-summary').waitFor();
    assert.match(await page.locator('.donation-summary').innerText(), digits('65596')); assert.match(await page.locator('.donation-summary').innerText(), t(/655\.957/, /655,957/));
    assert.equal(s.posts('/api/admin/donations').length, 0);
    await s.checks();
    await page.locator('.donation-summary .identity-primary').click();
    await page.waitForURL(/\/admin\/donations\/don_new/); await page.locator('h1').waitFor();
    const entered = s.posts('/api/admin/donations')[0].body;
    assert.deepEqual({ amount: entered.amount, currency: entered.currency, expectedRate: entered.expectedRate, method: entered.method },
      { amount: 10000, currency: 'EUR', expectedRate: '655.957', method: { description: 'Cash, in person (fictional)' } });

    // 7. A re-entry counts at the rate of the gift it replaces, read from its detail (CU 4.6).
    await s.go('/admin/donations/new', '#methodId');
    await entry.locator('#methodId').selectOption('zelle');
    assert.equal(await entry.locator('#entryCurrency').count(), 0, 'a method has its own currency');
    await entry.locator('[name=caseCode]').fill('HELP-106'); await entry.locator('[name=amount]').fill('50');
    await entry.locator('[name=receivedOn]').fill('2026-12-01');
    await entry.locator('[name=payerName]').fill('Fictional Payer'); await entry.locator('[name=note]').fill('Fictional re-entry.');
    await entry.locator('details.donation-reentry summary').click(); await entry.locator('[name=reentryOf]').fill('don_old0000000000000001');
    await entry.locator('button[type=submit]').click();
    await page.locator('.donation-summary').waitFor();
    const again = await page.locator('.donation-summary').innerText();
    assert.match(again, /590/); assert.match(again, digits('29500'));
    await page.locator('.donation-summary .identity-primary').click(); await page.waitForURL(/\/admin\/donations\/don_new/);
    const reentry = s.posts('/api/admin/donations')[1].body;
    assert.deepEqual({ expectedRate: reentry.expectedRate, reentryOf: reentry.reentryOf, amount: reentry.amount, currency: reentry.currency },
      { expectedRate: '590', reentryOf: 'don_old0000000000000001', amount: 5000, currency: undefined });

    // 8. The rate screen: refused before sending, then a summary, a warning above 10 %, one request.
    await s.go('/admin', 'h1');
    await page.locator('a[href="/admin/exchange-rates"]').click();
    const usd = page.locator('.staff-card').filter({ has: page.locator('#rate-USD') });
    await usd.waitFor(); assert.match(await usd.innerText(), /610/);
    await usd.locator('#rate-USD').fill('99'); await usd.locator('button[type=submit]').click();
    await usd.locator('.identity-error').waitFor(); assert.equal(s.calls.filter(c => c.path.startsWith('/api/admin/exchange-rates')).length, 0);
    // From 610: 673 is 10.33 % more and warns, though the words round it to 10 %; 671 is exactly 10 % and does not.
    await usd.locator('#rate-USD').fill('673'); await usd.locator('button[type=submit]').click(); await usd.locator('.donation-summary').waitFor();
    assert.match(await usd.locator('.donation-summary [role=alert]').innerText(), /10\s%/); await usd.locator('.donation-summary .donation-secondary').click();
    await usd.locator('#rate-USD').fill('671'); await usd.locator('button[type=submit]').click(); await usd.locator('.donation-summary').waitFor();
    assert.equal(await usd.locator('.donation-summary [role=alert]').count(), 0); await usd.locator('.donation-summary .donation-secondary').click();
    await usd.locator('#rate-USD').fill(t('810', '810,0')); await usd.locator('button[type=submit]').click();
    await usd.locator('.donation-summary').waitFor();
    assert.match(await usd.locator('.donation-summary').innerText(), /810/);
    assert.match(await usd.locator('.donation-summary [role=alert]').innerText(), /33\s%/);
    assert.equal(s.calls.filter(c => c.path.startsWith('/api/admin/exchange-rates')).length, 0, 'sent on the first press');
    await s.checks();
    await usd.locator('.donation-summary .identity-primary').click(); await usd.locator('.donation-ok').waitFor();
    const set = s.posts('/api/admin/exchange-rates/USD');
    assert.equal(set.length, 1); assert.equal(set[0].csrf, token); assert.deepEqual(set[0].body, { xofPerUnit: '810' }, 'the shortest form, as typed in either language');
    await usd.filter({ hasText: /=\s810\sF/ }).first().waitFor();
    assert.deepEqual(s.violations, [], 'CSP violations');
  } finally { await s.close(); }
}

let browser;
try {
  for (let i = 0; i < 100; i++) { try { if ((await fetch(origin)).ok) break; } catch {} if (i === 99) throw new Error('preview did not start'); await sleep(100); }
  browser = await chromium.launch({ headless: true });
  for (const locale of ['en', 'fr']) for (const [theme, width] of [['light', 360], ['dark', 1440]]) {
    await visitor(browser, locale, theme, width); console.log(`PASS intercepted visitor currency: ${locale} ${theme} ${width}`);
    await staffScreens(browser, locale, theme, width); console.log(`PASS intercepted staff currency screens: ${locale} ${theme} ${width}`);
  }
  assert.deepEqual(errors, []); console.log(`PASS currency screens (${loads} page loads); intercepted responses only`);
} finally { await browser?.close(); if (server.exitCode === null) { server.kill(); await once(server, 'exit'); } }
