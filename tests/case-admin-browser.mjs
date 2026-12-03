// Browser-only frontend evidence for the case administration screens (contract 0.9.0) against the
// real-mode dist and the actual HTTP content policy. The API is deliberately intercepted by a small
// in-memory stand-in: this is NOT a backend acceptance test. It checks what the screens send, that a
// draft can be written in one language, reviewed and published, that consent boxes start unticked,
// the new-case switch, and layout in both languages, both themes and two widths.
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { once } from 'node:events';
import { pathToFileURL } from 'node:url';
import { contentSecurityPolicy } from '../security/content-policy.mjs';
const { chromium } = await import(process.env.PLAYWRIGHT_MODULE ? pathToFileURL(process.env.PLAYWRIGHT_MODULE).href : 'playwright');
const origin = 'http://127.0.0.1:4181';
const server = spawn(process.execPath, ['node_modules/vite/bin/vite.js', 'preview', '--host', '127.0.0.1', '--port', '4181', '--strictPort'], { stdio: 'ignore', env: { ...process.env, VITE_API_MODE: 'real' } });
const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));
const token = 'fictional-case-browser-token-0001';
const owner = { id: 'acc_abcdefghijklmnopqrstuv', email: 'owner@example.invalid', emailVerified: true, displayName: 'Browser Owner', role: 'super_admin',
  permissions: ['account.read_own', 'account.change_password', 'account.change_email', 'account.picture', 'donations.read_own', 'donations.confirm', 'team.manage', 'cases.manage', 'case_updates.post', 'cases.review', 'fund.manage'],
  mfa: { required: true, enrolled: true, recoveryCodesRemaining: 10 }, locale: 'en', createdAt: '2026-11-25T00:00:00Z', session: { idleExpiresAt: '2099-11-25T02:00:00Z', absoluteExpiresAt: '2099-11-26T00:00:00Z' } };
const actor = { id: owner.id, displayName: owner.displayName };
const site = { name: 'APV-GAKASINAY', currency: 'USD', timezone: 'America/Chicago', categories: [{ id: 'education', labels: { en: 'Education', fr: 'Éducation' }, position: 1, active: true }, { id: 'housing', labels: { en: 'Housing', fr: 'Logement' }, position: 2, active: true }] };
const errors = []; let loads = 0;

function backend() {
  const now = '2026-12-02T09:00:00Z';
  const blank = code => ({ code, state: 'draft', author: actor, category: 'education', title: { en: null, fr: null }, summary: { en: null, fr: null }, story: { en: null, fr: null },
    publicName: '', goal: null, deadline: null, deadlineTimezone: null, paused: false, acceptingDonations: false, collectionEndedAt: null, collectionGoalReached: null,
    withdrawnAt: null, reviewFlag: false, featuredRank: null, publishedAt: null, cover: null, gallery: [], consent: null, reviewComments: [], received: 0, delivered: 0, createdAt: now, updatedAt: now });
  const cases = new Map(); const updates = new Map(); let featured = []; let prefs = { giftEmails: true, newCaseEmails: false };
  let fund = { title: { en: 'General fund', fr: 'Fonds général' }, summary: { en: 'Gifts that are not for one case, allocated as needed.', fr: 'Des dons qui ne sont pas pour un cas, attribués selon les besoins.' },
    story: { en: 'The general fund receives gifts that are not for one case, and the team allocates them.', fr: 'Le fonds général reçoit des dons qui ne sont pas pour un cas, et l’équipe les attribue.' } };
  let next = 16;
  return { cases, updates, get prefs() { return prefs; }, async handle(path, method, body) {
    const m = /^\/api\/admin\/cases\/([^/]+)(\/.*)?$/.exec(path); const c = m ? cases.get(decodeURIComponent(m[1])) : null; const rest = m?.[2] ?? '';
    // Every change moves updatedAt on, as the server does, so screens keyed on it are caught.
    let tick = 0; const save = item => { item.updatedAt = `2026-12-02T09:${String(++tick % 60).padStart(2, '0')}:00Z`; cases.set(item.code, item); return [200, item]; };
    if (path === '/api/me') return [200, owner];
    if (path === '/api/auth/csrf') return [200, { headerName: 'X-CSRF-TOKEN', token }];
    if (path === '/api/site') return [200, site];
    if (path === '/api/me/email-preferences') { if (method === 'POST') prefs = { ...prefs, ...body }; return [200, prefs]; }
    if (path.startsWith('/api/admin/cases') && !m) {
      if (method === 'POST') { const item = { ...blank('HELP-' + String(next++).padStart(3, '0')), ...body }; cases.set(item.code, item); return [201, item]; }
      const query = new URL('http://x' + path).searchParams; const state = query.get('state');
      if (Number(query.get('pageSize') ?? 20) > 48) return [400, { error: { code: 'validation_error', message: 'pageSize', fields: [{ name: 'pageSize', code: 'out_of_range' }] } }];
      const items = [...cases.values()].filter(x => !state || x.state === state).map(x => ({ code: x.code, state: x.state, author: x.author, title: x.title, category: x.category,
        acceptingDonations: x.acceptingDonations, paused: x.paused, received: x.received, goal: x.goal, reviewFlag: x.reviewFlag, featuredRank: x.featuredRank, withdrawn: !!x.withdrawnAt, updatedAt: x.updatedAt }));
      return [200, { items, page: 1, pageSize: 50, totalItems: items.length }];
    }
    if (m && !c) return [404, { error: { code: 'case_not_found', message: 'x' } }];
    if (c && rest === '' && method === 'GET') return [200, c];
    if (c && rest === '' && method === 'POST') return save({ ...c, ...body });
    if (c && rest === '/submit') return save({ ...c, state: 'in_review' });
    if (c && rest === '/consent' && method === 'POST') return save({ ...c, consent: { ...body, attestedAt: now, attestedBy: actor } });
    if (c && rest === '/consent') return [200, { attestations: c.consent ? [c.consent] : [] }];
    if (c && rest === '/approve') {
      const missing = ['title', 'summary', 'story'].flatMap(f => ['en', 'fr'].filter(l => !c[f][l]).map(l => ({ name: `${f}.${l}`, code: 'required' })));
      if (missing.length) return [409, { error: { code: 'case_incomplete', message: 'x', fields: missing } }];
      if (!c.consent?.story) return [409, { error: { code: 'case_consent_missing', message: 'x' } }];
      return save({ ...c, state: 'active', publishedAt: now, acceptingDonations: true });
    }
    if (c && rest === '/pause') return save({ ...c, paused: true, acceptingDonations: false });
    if (c && rest === '/resume') return save({ ...c, paused: false, acceptingDonations: true });
    if (c && rest === '/private') return [200, method === 'POST' ? body : { fullName: '', contact: '', notes: '' }];
    if (c && rest === '/updates' && method === 'POST') { const u = { id: 'upd_' + 'a'.repeat(22), caseCode: c.code, text: body.text, writtenIn: body.text.en ? 'en' : 'fr', postedAt: now, editedAt: null, removedAt: null, author: actor, photo: null, photoAlt: null };
      updates.set(c.code, [u, ...(updates.get(c.code) ?? [])]); return [201, u]; }
    if (c && rest === '/updates') return [200, { updates: updates.get(c.code) ?? [] }];
    if (path === '/api/admin/featured') { if (method === 'POST') featured = body.codes; return [200, { codes: featured }]; }
    if (path === '/api/admin/fund') { if (method === 'POST') fund = body; return [200, fund]; }
    return [404, { error: { code: 'not_found', message: 'x' } }];
  } };
}

async function run(browser, locale, theme, width) {
  const context = await browser.newContext({ viewport: { width, height: 900 }, locale: locale === 'fr' ? 'fr-FR' : 'en-US' });
  const page = await context.newPage(); const api = backend(); const calls = []; const violations = [];
  await page.exposeFunction('apvTestCspViolation', directive => { violations.push(directive); });
  await page.addInitScript(({ locale, theme }) => { localStorage.setItem('apv-locale', locale); localStorage.setItem('apv-theme', theme);
    document.addEventListener('securitypolicyviolation', event => window.apvTestCspViolation(event.violatedDirective)); }, { locale, theme });
  page.on('pageerror', e => errors.push('pageerror ' + e.message));
  page.on('request', request => { if (!request.url().startsWith(origin + '/')) errors.push('unexpected origin ' + request.url()); });
  await page.route('**/api/**', async route => {
    const req = route.request(); const url = new URL(req.url()); const body = req.postData() ? JSON.parse(req.postData()) : null;
    calls.push({ path: url.pathname, method: req.method(), body });
    if (req.method() === 'POST' && req.headers()['x-csrf-token'] !== token) return route.fulfill({ status: 403, contentType: 'application/json', body: JSON.stringify({ error: { code: 'csrf_invalid', message: 'x' } }) });
    const [status, value] = await api.handle(url.pathname + url.search, req.method(), body);
    return route.fulfill({ status, headers: { 'Cache-Control': 'no-store', 'Content-Type': 'application/json' }, body: JSON.stringify(value) });
  });
  async function go(path, selector) {
    const response = await page.goto(origin + path, { waitUntil: 'domcontentloaded' });
    assert.equal(response.headers()['content-security-policy'], contentSecurityPolicy);
    await page.locator(selector).first().waitFor({ state: 'visible' });
    await page.waitForFunction(l => document.documentElement.lang === l, locale);
    await checkLayout(); loads++;
  }
  async function checkLayout() {
    assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth + 1), `horizontal overflow at ${page.url()}`);
    // Headings never skip a level (axe heading-order): each is at most one deeper than the one before.
    const skip = await page.evaluate(() => { let last = 0; for (const h of document.querySelectorAll('main h1, main h2, main h3, main h4')) { const n = Number(h.tagName[1]); if (last && n > last + 1) return h.tagName + ' ' + h.textContent; last = n; } return null; });
    assert.equal(skip, null, `heading level skipped at ${page.url()}`);
  }
  const posts = path => calls.filter(c => c.method === 'POST' && c.path === path);
  try {
    // The dashboard offers cases to cases.manage.
    await go('/admin', 'a[href="/admin/cases"]');
    // A draft in one language.
    await go('/admin/cases/new', '[name="title.en"]');
    await page.locator('[name="title.en"]').fill('School fees for three children');
    await page.locator('[name="story.en"]').fill('Fictional sample. A mother of three raises her children alone and needs help with school fees.');
    // The goal is whole F CFA: "1,200.50" is refused before anything is sent; "120 050" is 120050.
    await page.locator('[name="goal"]').fill('1,200.50');
    await page.locator('form button[type=submit]').first().click(); await page.locator('#case-goal-error').waitFor();
    assert.equal(posts('/api/admin/cases').length, 0, 'a goal with decimals was sent');
    await page.locator('[name="goal"]').fill('120 050');
    await page.locator('form button[type=submit]').first().click();
    await page.waitForURL(origin + '/admin/cases/HELP-016'); await page.locator('h1').waitFor();
    const created = posts('/api/admin/cases').at(-1).body;
    assert.deepEqual(created.title, { en: 'School fees for three children', fr: null }); assert.equal(created.goal, 120050); assert.equal(created.deadline, null);
    await checkLayout();
    // Submit, then as reviewer add French and the summaries.
    await page.locator('button', { hasText: locale === 'fr' ? 'Soumettre à la relecture' : 'Submit for review' }).click();
    await page.locator('.case-state', { hasText: locale === 'fr' ? 'En relecture' : 'In review' }).waitFor();
    await page.locator('[name="title.fr"]').fill('Frais de scolarité pour trois enfants');
    await page.locator('[name="summary.en"]').fill('A mother of three needs help with school fees this term.');
    await page.locator('[name="summary.fr"]').fill('Une mère de trois enfants a besoin d’aide pour la scolarité.');
    await page.locator('[name="story.fr"]').fill('Exemple fictif. Une mère de trois enfants les élève seule et a besoin d’aide pour la scolarité.');
    const texts = page.locator('form').filter({ has: page.locator('[name="title.fr"]') });
    await texts.locator('button[type=submit]').click(); await texts.locator('.donation-ok', { hasText: locale === 'fr' ? 'Enregistré.' : 'Saved.' }).waitFor();
    // Approving without consent is refused and said.
    await page.locator('button', { hasText: locale === 'fr' ? 'Approuver et publier' : 'Approve and publish' }).click();
    await page.locator('button', { hasText: locale === 'fr' ? 'Oui, publier ce cas' : 'Yes, publish this case' }).click();
    await page.locator('[role=alert]').first().waitFor();
    // Consent: every box starts unticked, and is unticked again after recording.
    const boxes = page.locator('.donation-action').filter({ has: page.locator('[name=consentGivenOn]') }).locator('input[type=checkbox]');
    assert.equal(await boxes.count(), 5);
    for (let i = 0; i < 5; i++) assert.equal(await boxes.nth(i).isChecked(), false);
    await boxes.nth(0).check(); await page.locator('[name=consentGivenOn]').fill('2026-12-01');
    await page.locator('button', { hasText: locale === 'fr' ? 'Enregistrer ce consentement' : 'Record this consent' }).click();
    await page.locator('.donation-ok', { hasText: locale === 'fr' ? 'Consentement enregistré.' : 'Consent recorded.' }).waitFor();
    assert.deepEqual(posts('/api/admin/cases/HELP-016/consent').at(-1).body, { story: true, name: false, pictures: false, picturesInEmails: false, guardian: false, consentGivenOn: '2026-12-01' });
    for (let i = 0; i < 5; i++) assert.equal(await boxes.nth(i).isChecked(), false, 'a consent box stayed ticked');
    // Approve.
    await page.locator('button', { hasText: locale === 'fr' ? 'Approuver et publier' : 'Approve and publish' }).click();
    await page.locator('button', { hasText: locale === 'fr' ? 'Oui, publier ce cas' : 'Yes, publish this case' }).click();
    await page.locator('.case-state', { hasText: locale === 'fr' ? 'Collecte en cours' : 'Collecting' }).waitFor();
    assert.equal(posts('/api/admin/cases/HELP-016/approve').length, 2, 'one refused and one accepted approval, never resent');
    await checkLayout();
    // An update in French only, and a pause.
    await page.locator('[name="update.fr"]').fill('Les fournitures ont été achetées aujourd’hui.');
    await page.locator('button', { hasText: locale === 'fr' ? 'Publier une nouvelle' : 'Post an update' }).last().click();
    await page.locator('.case-updates li').first().waitFor();
    assert.deepEqual(posts('/api/admin/cases/HELP-016/updates').at(-1).body, { text: { en: null, fr: 'Les fournitures ont été achetées aujourd’hui.' }, photoAlt: null });
    await page.locator('button', { hasText: locale === 'fr' ? 'Suspendre les dons' : 'Pause gifts' }).click();
    await page.locator('button', { hasText: locale === 'fr' ? 'Reprendre les dons' : 'Resume gifts' }).waitFor();
    await checkLayout();
    // The list shows it; featured and the fund text.
    await go('/admin/cases', '.team-roster li');
    await go('/admin/featured', '[name=code0]'); await page.locator('[name=code0]').fill('help-016'); await page.locator('form button[type=submit]').click();
    await page.locator('.donation-ok', { hasText: locale === 'fr' ? 'Enregistré.' : 'Saved.' }).waitFor();
    assert.deepEqual(posts('/api/admin/featured').at(-1).body, { codes: ['HELP-016'] });
    await go('/admin/fund', '[name="story.fr"]'); await page.locator('form button[type=submit]').click();
    await page.locator('.donation-ok', { hasText: locale === 'fr' ? 'Enregistré.' : 'Saved.' }).waitFor();
    // The new-case switch: off, and turning it on sends both switches.
    await go('/account/email', '#new-case-emails-title');
    const box = page.locator('input[aria-describedby=new-case-emails-hint]');
    // A controlled switch: it changes once the server has answered.
    assert.equal(await box.isChecked(), false); await box.click();
    await page.waitForFunction(() => document.querySelector('input[aria-describedby=new-case-emails-hint]')?.checked === true);
    await page.waitForFunction(() => !!document.querySelector('#new-case-emails-title')?.parentElement?.querySelector('[role=status]'));
    assert.deepEqual(posts('/api/me/email-preferences').at(-1).body, { giftEmails: true, newCaseEmails: true });
    const storage = await page.evaluate(() => ({ local: Object.keys(localStorage).sort(), session: Object.keys(sessionStorage) }));
    assert.deepEqual(storage, { local: ['apv-locale', 'apv-theme'], session: [] });
    assert.deepEqual(violations, [], 'CSP violations');
  } finally { await context.close(); }
}

let browser;
try {
  for (let i = 0; i < 100; i++) { try { const response = await fetch(origin); if (response.ok) break; } catch {} if (i === 99) throw new Error('preview did not start'); await sleep(100); }
  browser = await chromium.launch({ headless: true });
  for (const locale of ['en', 'fr']) for (const theme of ['light', 'dark']) for (const width of [360, 1440]) {
    await run(browser, locale, theme, width); console.log('PASS intercepted case screens: ' + locale + ' ' + theme + ' ' + width);
  }
  assert.deepEqual(errors, []); console.log('PASS case administration screens (' + loads + ' page loads); intercepted responses only');
} finally { await browser?.close(); if (server.exitCode === null) { server.kill(); await once(server, 'exit'); } }
