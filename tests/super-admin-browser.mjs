// Browser-only frontend evidence for super administration (contract 0.12.0,
// contract/super-administration.md) against the real-mode dist and the actual HTTP content policy.
// The API is intercepted by a small in-memory stand-in. NOT a backend acceptance test. It checks the
// dashboard cards (SA 8), the re-check on every change with its answers (SA 2: a wrong password, a
// used code, the form emptied after each answer), the publishing steps (D5) and a stale publication
// (D4), activation with its attestation (D6), the order (D3), the staff actions by state (4.2), the
// link shown once and never stored (4.3, D15), super administrators without actions (D8), email off
// (D16) and a lost answer read again, never resent (D13).
// Chromium by default; APV_TEST_BROWSER=webkit or firefox runs it in that engine (Safari does not focus a clicked
// button, which the focus checks after a change depend on). APV_TEST_BROWSER_WS connects to a Playwright
// browser server instead of launching (Linux WebKit in Playwright's image; it must reach 127.0.0.1:4187).
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { once } from 'node:events';
import { readFileSync } from 'node:fs';
import { pathToFileURL } from 'node:url';
import { contentSecurityPolicy } from '../security/content-policy.mjs';
import { createMockModel } from '../src/api/mock-model.ts';
const engines = await import(process.env.PLAYWRIGHT_MODULE ? pathToFileURL(process.env.PLAYWRIGHT_MODULE).href : 'playwright');
const engine = process.env.APV_TEST_BROWSER || 'chromium';
if (!['chromium', 'webkit', 'firefox'].includes(engine)) throw new Error(`APV_TEST_BROWSER must be chromium, webkit or firefox, not ${engine}`);
const origin = 'http://127.0.0.1:4187';
const server = spawn(process.execPath, ['node_modules/vite/bin/vite.js', 'preview', '--host', '127.0.0.1', '--port', '4187', '--strictPort'], { stdio: 'ignore', env: { ...process.env, VITE_API_MODE: 'real' } });
const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));
const model = createMockModel(JSON.parse(readFileSync(new URL('../src/api/dataset.public.json', import.meta.url))));
const token = 'fictional-super-admin-browser-token-0001';
const PASSWORD = 'fictional-owner-password-0001';
const LINK = 'http://127.0.0.1:4187/auth/set-password#' + 'Fict1onalCredentialValue0000000000000000001';
// A value's card refusal (SI 6.2), also said on a label and the instructions.
const VALUE_CARD = { en: 'A value cannot be a card number. Bank details are not shown in this version.', fr: 'Une valeur ne peut pas être un numéro de carte. Les coordonnées bancaires ne sont pas affichées dans cette version.' };
const errors = []; let loads = 0;
// Optional evidence: SA_SCREENSHOTS=<directory> saves a picture of the main steps.
const shot = async (page, name) => { if (process.env.SA_SCREENSHOTS) await page.screenshot({ path: `${process.env.SA_SCREENSHOTS}/${name}.png`, fullPage: true }); };
const owner = { id: 'acc_FictOwner00000000000001', email: 'owner@example.invalid', emailVerified: true, displayName: 'Browser Owner', role: 'super_admin',
  permissions: ['account.read_own', 'account.change_password', 'donations.confirm', 'exchange_rates.manage', 'payment_methods.manage', 'staff.manage'],
  mfa: { required: true, enrolled: true, recoveryCodesRemaining: 10 }, locale: 'en', createdAt: '2026-11-25T00:00:00Z', session: { idleExpiresAt: '2099-11-25T02:00:00Z', absoluteExpiresAt: '2099-11-26T00:00:00Z' } };
const helperSession = { ...owner, id: 'acc_FictHelper0000000000001', displayName: 'Browser Helper', role: 'admin', permissions: ['account.read_own', 'account.change_password', 'donations.confirm'] };

function backend({ emailOn = true } = {}) {
  const now = () => new Date().toISOString().replace(/\.\d+Z$/, 'Z');
  const used = new Set(); let serial = 0; let staleOnce = false; let cardOnce = null; let account = owner;
  const version = (n, value, by = null) => ({ detailsId: 'pmd_FictDetails' + String(++serial).padStart(11, '0'), revision: n, publishedAt: now(), publishedBy: by, supersededAt: null,
    instructions: { en: 'Fictional instructions.', fr: 'Instructions fictives.' }, recipient: [{ labels: { en: 'Number', fr: 'Numéro' }, value, format: 'text' }] });
  const methods = [
    { id: 'zelle', labels: { en: 'Zelle', fr: 'Zelle' }, position: 1, currency: 'USD', currencyChangeable: false, active: true, attestation: null, current: version(1, '+1 555 0100'), history: [], createdAt: '2026-11-20T10:00:00Z' },
    { id: 'orange_money', labels: { en: 'Orange Money', fr: 'Orange Money' }, position: 2, currency: 'XOF', currencyChangeable: false, active: true, attestation: null, current: version(1, '+227 00 00 00 00'), history: [], createdAt: '2026-11-20T10:00:00Z' },
    { id: 'wave_money', labels: { en: 'Wave', fr: 'Wave' }, position: 3, currency: 'XOF', currencyChangeable: true, active: false, attestation: null, current: null, history: [], createdAt: '2026-12-04T09:00:00Z' },
  ];
  for (const m of methods) if (m.current) m.history = [m.current];
  const staff = [
    { id: owner.id, email: owner.email, displayName: owner.displayName, role: 'super_admin', canDisburse: false, state: 'active', mfaEnrolled: true, pendingLink: null, createdAt: '2026-11-20T10:00:00Z' },
    { id: 'acc_FictHelper0000000000001', email: 'helper@example.invalid', displayName: 'Browser Helper', role: 'admin', canDisburse: false, state: 'active', mfaEnrolled: true, pendingLink: null, createdAt: '2026-11-21T10:00:00Z' },
    { id: 'acc_FictNewcomer000000001', email: 'newcomer@example.invalid', displayName: 'Browser Newcomer', role: 'admin', canDisburse: false, state: 'not_activated', mfaEnrolled: false, pendingLink: null, createdAt: '2026-12-04T10:00:00Z' },
    { id: 'acc_FictFormer000000000001', email: 'former@example.invalid', displayName: 'Browser Former', role: 'admin', canDisburse: false, state: 'disabled', mfaEnrolled: true, pendingLink: null, createdAt: '2026-11-22T10:00:00Z' },
  ];
  const listOf = () => ({ methods: methods.slice().sort((a, b) => a.position - b.position).map(({ history, ...m }) => structuredClone(m)) });
  const fail = (status, code, fields) => [status, { error: { code, message: 'x', ...(fields ? { fields } : {}) } }];
  const link = purpose => ({ purpose, link: LINK, expiresAt: '2099-12-04T11:00:00Z' });
  /** The re-check, last (SA 2.3): a wrong password, then a used or wrong code. */
  function recheck(body) {
    if (!body?.reauth || !/^[0-9]{6}$/.test(body.reauth.code ?? '')) return fail(400, 'validation_error', [{ name: 'reauth.code', code: 'invalid_format' }]);
    if (body.reauth.currentPassword !== PASSWORD) return fail(401, 'invalid_credentials');
    if (used.has(body.reauth.code) || body.reauth.code === '000000') return fail(401, 'mfa_code_invalid');
    used.add(body.reauth.code); return null;
  }
  return { methods, staff, used, set session(a) { account = a; }, staleNext() { staleOnce = true; }, cardNext(name) { cardOnce = name; }, async handle(path, method, query, body, locale) {
    if (path === '/api/site') return [200, { ...model.site(), currency: 'XOF' }];
    if (path === '/api/stats') return [200, model.stats()];
    if (path === '/api/currencies') return [200, { kept: 'XOF', currencies: [{ code: 'XOF', minorUnit: 0, xofPerUnit: null, setAt: null }, { code: 'USD', minorUnit: 2, xofPerUnit: '600', setAt: '2026-12-03T15:00:00Z' }, { code: 'EUR', minorUnit: 2, xofPerUnit: '655.957', setAt: '2026-12-03T15:00:00Z' }] }];
    if (path === '/api/me') return [200, account];
    if (path === '/api/auth/csrf') return [200, { headerName: 'X-CSRF-TOKEN', token }];
    if (path === '/api/auth/options') return [200, { registrationOpen: false, emailAvailable: emailOn }];
    if (path === '/api/admin/donations') return [200, { items: [], pendingCount: 0, page: 1, pageSize: 20, total: 0 }];
    const isSuper = account.permissions.includes('staff.manage');
    if (path.startsWith('/api/admin/payment-method') || path.startsWith('/api/admin/staff')) {
      if (!isSuper) return fail(403, 'forbidden');
      if (method === 'POST' && !emailOn) return fail(403, 'email_unavailable');
    }
    if (path === '/api/admin/payment-methods' && method === 'GET') return [200, listOf()];
    if (path === '/api/admin/staff' && method === 'GET') return [200, { accounts: structuredClone(staff) }];
    const one = /^\/api\/admin\/payment-methods\/([a-z0-9_]+)(\/[a-z]+)?$/.exec(path);
    const m = one ? methods.find(x => x.id === one[1]) : null;
    if (one && method === 'GET') return m ? [200, structuredClone(m)] : fail(404, 'payment_method_not_found');
    if (method !== 'POST') return fail(404, 'not_found');
    if (path === '/api/admin/payment-methods') {
      if (methods.some(x => x.id === body.id)) return fail(409, 'payment_method_exists');
      const refused = recheck(body); if (refused) return refused;
      const created = { id: body.id, labels: body.labels, position: methods.length + 1, currency: body.currency, currencyChangeable: true, active: false, attestation: null, current: null, history: [], createdAt: now() };
      methods.push(created); return [201, structuredClone(created)];
    }
    if (path === '/api/admin/payment-method-order') {
      const refused = recheck(body); if (refused) return refused;
      body.methodIds.forEach((id, i) => { methods.find(x => x.id === id).position = i + 1; }); return [200, listOf()];
    }
    if (one) {
      if (!m) return fail(404, 'payment_method_not_found');
      if (one[2] === '/details') {
        // A card number the screen let through (SI 6.2): refused at step 7, before the re-check.
        if (cardOnce) { const name = cardOnce; cardOnce = null; return fail(400, 'validation_error', [{ name, code: 'card_number' }]); }
        if (staleOnce) { staleOnce = false; m.current = version((m.current?.revision ?? 0) + 1, '+227 99 99 99 99', 'Second Owner'); m.history.unshift(m.current); return fail(409, 'payment_details_stale'); }
        if (body.replaces !== (m.current?.detailsId ?? null)) return fail(409, 'payment_details_stale');
        const refused = recheck(body); if (refused) return refused;
        if (m.current) m.current.supersededAt = now();
        m.current = { ...version((m.current?.revision ?? 0) + 1, '', owner.displayName), instructions: body.instructions, recipient: body.recipient };
        m.history.unshift(m.current); return [201, structuredClone(m)];
      }
      if (one[2] === '/activate') {
        if (m.active) return fail(409, 'payment_method_state_conflict');
        if (!m.current) return fail(409, 'payment_details_missing');
        const refused = recheck(body); if (refused) return refused;
        m.active = true; m.attestation = body.attestation ?? null; return [200, structuredClone(m)];
      }
      if (one[2] === '/deactivate') { if (!m.active) return fail(409, 'payment_method_state_conflict'); const refused = recheck(body); if (refused) return refused; m.active = false; return [200, structuredClone(m)]; }
      if (one[2] === '/currency') { const refused = recheck(body); if (refused) return refused; m.currency = body.currency; return [200, structuredClone(m)]; }
      if (!one[2]) {
        if (body.labels.en === m.labels.en && body.labels.fr === m.labels.fr) return fail(409, 'payment_method_state_conflict');
        const refused = recheck(body); if (refused) return refused; m.labels = body.labels; return [200, structuredClone(m)];
      }
    }
    if (path === '/api/admin/staff') {
      if (staff.some(a => a.email.toLowerCase() === body.email.toLowerCase())) return fail(409, 'account_exists');
      const refused = recheck(body); if (refused) return refused;
      staff.push({ id: 'acc_FictAdded' + String(staff.length).padStart(13, '0'), email: body.email, displayName: body.displayName, role: 'admin', canDisburse: body.canDisburse, state: 'not_activated', mfaEnrolled: false,
        pendingLink: { purpose: 'activation', expiresAt: '2099-12-04T11:00:00Z' }, createdAt: now() });
      return [201, link('activation')];
    }
    const act = /^\/api\/admin\/staff\/([A-Za-z0-9_]+)\/([a-z-]+)$/.exec(path);
    if (act) {
      const a = staff.find(x => x.id === act[1]); if (!a) return fail(404, 'staff_not_found');
      if (a.role === 'super_admin') return fail(409, 'staff_operator_only');
      const need = { activation: ['not_activated'], 'password-reset': ['active'], recovery: ['active', 'not_activated'], disable: ['active', 'not_activated'], enable: ['disabled'], 'can-disburse': ['active', 'not_activated', 'disabled'] }[act[2]];
      if (!need?.includes(a.state) || (act[2] === 'can-disburse' && a.canDisburse === body.canDisburse)) return fail(409, 'staff_state_conflict');
      const refused = recheck(body); if (refused) return refused;
      if (act[2] === 'activation') { a.pendingLink = { purpose: 'activation', expiresAt: '2099-12-04T11:00:00Z' }; return [200, link('activation')]; }
      if (act[2] === 'password-reset') { a.pendingLink = { purpose: 'password_reset', expiresAt: '2099-12-04T11:00:00Z' }; return [200, link('password_reset')]; }
      if (act[2] === 'recovery') { Object.assign(a, { state: 'not_activated', mfaEnrolled: false, pendingLink: { purpose: 'staff_recovery', expiresAt: '2099-12-04T11:00:00Z' } }); return [200, link('staff_recovery')]; }
      if (act[2] === 'disable') { a.state = 'disabled'; a.pendingLink = null; return [200, structuredClone(a)]; }
      if (act[2] === 'enable') { a.state = a.mfaEnrolled ? 'active' : 'not_activated'; return [200, structuredClone(a)]; }
      if (act[2] === 'can-disburse') { a.canDisburse = body.canDisburse; return [200, structuredClone(a)]; }
    }
    return fail(404, 'not_found');
  } };
}

async function open(browser, { locale, theme, width, api }) {
  const context = await browser.newContext({ viewport: { width, height: 900 }, locale: locale === 'fr' ? 'fr-FR' : 'en-US', timezoneId: 'Africa/Niamey' });
  if (engine === 'chromium') await context.grantPermissions(['clipboard-read', 'clipboard-write'], { origin }); // WebKit: no clipboard use (below)
  const page = await context.newPage(); const calls = []; const violations = []; const drop = new Set();
  await page.exposeFunction('apvTestCspViolation', d => { violations.push(d); });
  await page.addInitScript(({ locale, theme }) => { localStorage.setItem('apv-locale', locale); localStorage.setItem('apv-theme', theme); document.addEventListener('securitypolicyviolation', e => window.apvTestCspViolation(e.violatedDirective)); }, { locale, theme });
  page.on('pageerror', e => errors.push('pageerror ' + e.message));
  page.on('request', r => { if (!r.url().startsWith(origin + '/')) errors.push('unexpected origin ' + r.url()); });
  await page.route('**/api/**', async route => {
    const req = route.request(); const url = new URL(req.url()); const body = req.postData() ? JSON.parse(req.postData()) : null;
    calls.push({ path: url.pathname, method: req.method(), body, csrf: req.headers()['x-csrf-token'] ?? null });
    if (req.method() === 'POST' && req.headers()['x-csrf-token'] !== token) return route.fulfill({ status: 403, contentType: 'application/json', body: JSON.stringify({ error: { code: 'csrf_invalid', message: 'x' } }) });
    const [status, value] = await api.handle(url.pathname, req.method(), url.searchParams, body, req.headers()['accept-language'] === 'fr' ? 'fr' : 'en');
    // A lost answer: the change is made, the answer never arrives (D13).
    if (req.method() === 'POST' && drop.has(url.pathname)) { drop.delete(url.pathname); return route.abort('connectionreset'); }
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
  /** Nothing secret is kept by the browser: no password, code or link in storage (SA 2.4, 4.3). */
  async function nothingKept() {
    const kept = await page.evaluate(() => JSON.stringify({ ...localStorage }) + JSON.stringify({ ...sessionStorage }) + document.cookie);
    assert.ok(!kept.includes(PASSWORD) && !kept.includes('set-password#') && !/\b\d{6}\b/.test(kept), 'a secret was kept in the browser');
  }
  return { context, page, calls, violations, drop, go, checks, nothingKept, posts: p => calls.filter(c => c.method === 'POST' && c.path === p), gets: p => calls.filter(c => c.method === 'GET' && c.path === p).length, close: () => context.close() };
}

const t = (locale, en, fr) => locale === 'fr' ? fr : en;
/** Fills the re-check form of `scope` and confirms. */
async function recheck(scope, password, code) {
  const form = scope.locator('.sa-recheck'); await form.waitFor();
  await form.locator('input[name=currentPassword]').fill(password); await form.locator('input[name=code]').fill(code);
  await form.locator('button[type=submit]').click();
}

async function methodScreens(browser, locale, theme, width) {
  const api = backend(); const s = await open(browser, { locale, theme, width, api }); const { page } = s;
  try {
    // The dashboard shows both cards to the super administrator.
    await s.go('/admin', 'h1');
    assert.equal(await page.locator('a[href="/admin/payment-methods"]').count(), 1);
    assert.equal(await page.locator('a[href="/admin/staff"]').count(), 1);
    await page.locator('a[href="/admin/payment-methods"]').click();
    await page.locator('table.sa-table tbody tr').nth(2).waitFor();
    assert.match(await page.locator('table.sa-table').innerText(), /wave_money/);
    await s.checks();

    // Creating: refused before sending, then the re-check; a wrong password keeps the form, emptied.
    const add = page.locator('.staff-card').filter({ has: page.locator('h2', { hasText: t(locale, 'Add a payment method', 'Ajouter un moyen de paiement') }) });
    await add.locator('button.identity-primary').click();
    await add.locator('#method-new-id').fill('Wave'); await add.locator('#method-new-en').fill('Moov'); await add.locator('#method-new-fr').fill('Moov');
    await add.locator('form button[type=submit]').click(); await add.locator('#method-new-id-error').waitFor();
    assert.equal(s.posts('/api/admin/payment-methods').length, 0, 'an invalid identifier is not sent');
    await add.locator('#method-new-id').fill('moov_money'); await add.locator('#method-new-currency').selectOption('EUR');
    // Re-check R4: a C1 control (U+0085) is refused on the field, like the other control characters; nothing sent.
    await add.locator('#method-new-en').fill('Mo\u0085ov'); await add.locator('form button[type=submit]').click(); await add.locator('#method-new-en-error').waitFor();
    assert.equal(await add.locator('#method-new-en').getAttribute('aria-invalid'), 'true'); assert.equal(await add.locator('.sa-recheck').count(), 0, 'U+0085 accepted by the browser');
    assert.equal(s.posts('/api/admin/payment-methods').length, 0, 'U+0085 sent');
    // Test 6.1 (SI 6.1): a right-to-left override in a method's name, and a card number, each refused on the field.
    await add.locator('#method-new-en').fill('Mo\u202eov'); await add.locator('#method-new-fr').fill('4111 1111 1111 1111'); await add.locator('form button[type=submit]').click();
    await add.locator('#method-new-fr-error').waitFor(); assert.equal(await add.locator('#method-new-en').getAttribute('aria-invalid'), 'true');
    await page.waitForFunction(() => document.activeElement?.id === 'method-new-en', null, { timeout: 5000 });
    assert.equal(s.posts('/api/admin/payment-methods').length, 0, 'U+202E or a card number sent'); await add.locator('#method-new-fr').fill('Moov');
    await add.locator('#method-new-en').fill('Moov');
    await add.locator('form button[type=submit]').click();
    assert.match(await add.locator('.sa-recheck').innerText(), /moov_money/);
    await shot(page, `recheck-${locale}-${theme}-${width}`);
    await s.checks();
    await recheck(add, 'wrong-password', '111111');
    await add.locator('.sa-recheck [role=alert]').waitFor();
    assert.equal(await add.locator('input[name=currentPassword]').inputValue(), '', 'the password is kept only until the answer');
    assert.equal(api.used.size, 0, 'a wrong password uses no code');
    await recheck(add, PASSWORD, '111111');
    await add.locator('.donation-ok').waitFor();
    const created = s.posts('/api/admin/payment-methods');
    assert.equal(created.length, 2); assert.equal(created[1].csrf, token);
    assert.deepEqual(created[1].body, { id: 'moov_money', labels: { en: 'Moov', fr: 'Moov' }, currency: 'EUR', reauth: { currentPassword: PASSWORD, code: '111111' } });
    await page.locator('table.sa-table', { hasText: 'moov_money' }).waitFor();

    // The order: the same code again is refused (a code works once), the next one is accepted.
    const order = page.locator('.staff-card').filter({ has: page.locator('h2', { hasText: t(locale, 'Change the order', 'Modifier l’ordre') }) });
    await order.locator('.sa-flow > button').click();
    await order.locator('.sa-order li').first().waitFor();
    await order.locator('.sa-flow > .sa-form > div > button.identity-primary').click();
    await order.locator('[role=alert]').waitFor(); // the current order is not sent
    await order.locator('.sa-order li').nth(3).locator('button').first().click(); // moov_money up
    await order.locator('.sa-flow > .sa-form > div > button.identity-primary').click();
    await recheck(order, PASSWORD, '111111');
    await order.locator('.sa-recheck [role=alert]').waitFor();
    assert.match(await order.locator('#' + (await order.locator('input[name=code]').getAttribute('aria-describedby'))).innerText(), t(locale, /new code/, /nouveau code/));
    await recheck(order, PASSWORD, '222222'); await order.locator('.donation-ok').waitFor();
    assert.deepEqual(s.posts('/api/admin/payment-method-order').at(-1).body.methodIds, ['zelle', 'orange_money', 'moov_money', 'wave_money']);

    // Publishing: three looks, then the re-check; the body names the version it replaces.
    await s.go('/admin/payment-methods/wave_money', 'h1');
    const details = page.locator('.staff-card').filter({ has: page.locator('h2', { hasText: t(locale, 'Recipient details now', 'Coordonnées actuelles') }) });
    await details.locator('.sa-flow > button').click();
    await details.locator('#details-en').fill('Send the gift to this fictional Wave number.'); await details.locator('#details-fr').fill('Envoyez le don à ce numéro Wave fictif.');
    await details.locator('#details-0-en').fill('Number'); await details.locator('#details-0-fr').fill('Numéro'); await details.locator('#details-0-value').fill('+227 11 22 33 44');
    await details.locator('button', { hasText: t(locale, 'Add a field', 'Ajouter un champ') }).click();
    await details.locator('#details-1-en').fill('Page'); await details.locator('#details-1-fr').fill('Page'); await details.locator('#details-1-value').fill('http://example.invalid/pay');
    await details.locator('#details-1-format').selectOption('link');
    // Test 6.6 (SI 6.3): a C1 control in the instructions, a label and a value, a right-to-left override in
    // another label (SI 6.1), and an http link: each field shows its own error and aria-invalid; nothing goes on.
    await details.locator('#details-en').fill('Send the gift\u0085 to this fictional Wave number.');
    await details.locator('#details-0-fr').fill('Num\u0085éro'); await details.locator('#details-0-value').fill('+227 11\u0085 22 33 44'); await details.locator('#details-1-en').fill('Pa\u202ege');
    await details.locator('.sa-steps button[type=submit]').click();
    for (const id of ['details-en', 'details-0-fr', 'details-0-value', 'details-1-en', 'details-1-value']) {
      await details.locator(`#${id}-error`).waitFor();
      assert.equal(await details.locator('#' + id).getAttribute('aria-invalid'), 'true', id);
      assert.match(await details.locator('#' + id).getAttribute('aria-describedby'), new RegExp(`\\b${id}-error\\b`), id);
    }
    for (const id of ['details-fr', 'details-0-en', 'details-1-fr']) assert.equal(await details.locator('#' + id).getAttribute('aria-invalid'), null, id);
    assert.equal(await details.locator('.sa-steps [role=alert]').count(), 0, 'a general message instead of the fields\' own');
    await page.waitForFunction(() => document.activeElement?.id === 'details-en', null, { timeout: 5000 });
    assert.equal(await details.locator('.sa-compare').count(), 0, 'went on with refused fields');
    // Test 6.5 (SI 6.2, SA 3.5): the instructions and a label that are a card number (16 digits, valid check
    // digit, with spaces, dashes or neither) are refused on the screen, on their own fields, in a value's words.
    await details.locator('#details-fr').fill(' 4111 1111 1111 1111 '); await details.locator('#details-0-en').fill('4111-1111-1111-1111'); await details.locator('#details-1-fr').fill('4111111111111111');
    await details.locator('.sa-steps button[type=submit]').click();
    for (const id of ['details-fr', 'details-0-en', 'details-1-fr']) {
      await details.locator(`#${id}-error`).waitFor();
      assert.equal(await details.locator(`#${id}-error`).innerText(), VALUE_CARD[locale], id);
      assert.equal(await details.locator('#' + id).getAttribute('aria-invalid'), 'true', id);
      assert.match(await details.locator('#' + id).getAttribute('aria-describedby'), new RegExp(`\\b${id}-error\\b`), id);
    }
    assert.equal(await details.locator('.sa-compare').count(), 0, 'went on with a card number');
    assert.equal(s.posts('/api/admin/payment-methods/wave_money/details').length, 0, 'a card number sent');
    await details.locator('#details-fr').fill('Envoyez le don à ce numéro Wave fictif.'); await details.locator('#details-0-en').fill('Number'); await details.locator('#details-1-fr').fill('Page');
    await details.locator('#details-en').fill('Send the gift to this fictional Wave number.'); await details.locator('#details-0-fr').fill('Numéro');
    await details.locator('#details-0-value').fill('+227 11 22 33 44'); await details.locator('#details-1-en').fill('Page');
    await details.locator('.sa-steps button[type=submit]').click(); await details.locator('#details-1-value-error').waitFor(); // http is refused, on its field
    await page.waitForFunction(() => document.activeElement?.id === 'details-1-value', null, { timeout: 5000 });
    assert.equal(await details.locator('#details-0-value').getAttribute('aria-invalid'), null);
    await details.locator('#details-1-value').fill('https://example.invalid/pay');
    await details.locator('.sa-steps button[type=submit]').click();
    await details.locator('.sa-compare').waitFor();
    assert.match(await details.locator('.sa-compare').innerText(), /\+227 11 22 33 44/);
    await shot(page, `compare-${locale}-${theme}-${width}`);
    await s.checks();
    await details.locator('.sa-steps .identity-primary').click();
    await details.locator('.donation-recipient').nth(1).waitFor();
    assert.match(await details.locator('.sa-steps').innerText(), /Envoyez le don/);
    await details.locator('.sa-steps .identity-primary').click();
    await details.locator('#details-confirm-id').fill('wave'); await details.locator('.sa-steps button[type=submit]').click();
    await details.locator('#details-confirm-id-error').waitFor();
    // Address check report F4, in Flow: focus goes to the refused field, its words tied to it.
    await page.waitForFunction(() => document.activeElement?.id === 'details-confirm-id', null, { timeout: 3000 });
    assert.equal(s.posts('/api/admin/payment-methods/wave_money/details').length, 0, 'nothing sent before the three looks');
    await details.locator('#details-confirm-id').fill('wave_money'); await details.locator('.sa-steps button[type=submit]').click();
    await recheck(details, PASSWORD, '333333'); await details.locator('.donation-ok').waitFor();
    const published = s.posts('/api/admin/payment-methods/wave_money/details');
    assert.equal(published.length, 1);
    assert.deepEqual({ replaces: published[0].body.replaces, n: published[0].body.recipient.length, format: published[0].body.recipient[1].format }, { replaces: null, n: 2, format: 'link' });
    await details.locator('.sa-details', { hasText: '+227 11 22 33 44' }).first().waitFor();

    // Another publication meanwhile: 409, the flow closes and the page shows the current details (D4).
    const gets = s.gets('/api/admin/payment-methods/wave_money');
    api.staleNext();
    await details.locator('.sa-flow > button').click();
    await details.locator('.sa-steps button[type=submit]').click(); await details.locator('.sa-steps .identity-primary').click();
    await details.locator('.sa-steps .identity-primary').click();
    await details.locator('#details-confirm-id').fill('wave_money'); await details.locator('.sa-steps button[type=submit]').click();
    await recheck(details, PASSWORD, '444444');
    await details.locator('.sa-flow > [role=alert]').waitFor();
    await page.waitForFunction(() => document.activeElement?.matches('.sa-flow > [role=alert]'), null, { timeout: 5000 }); // review F2: not the top of the page
    await details.locator('.sa-details', { hasText: '+227 99 99 99 99' }).first().waitFor();
    assert.ok(s.gets('/api/admin/payment-methods/wave_money') > gets, 'the method is read again');
    assert.equal(api.used.has('444444'), false, 'a refused publication uses no code');

    // Test 6.5 (SI 6.2, 6.3): a server card_number on a label, the instructions or a value shows on that
    // field, in a value's words, with the details as sent (a label changed before sending); no general line.
    for (const [name, id] of [['recipient[0].labels.en', 'details-0-en'], ['instructions.fr', 'details-fr'], ['recipient[0].value', 'details-0-value']]) {
      const sent = s.posts('/api/admin/payment-methods/wave_money/details').length;
      api.cardNext(name);
      if (!(await details.locator('#details-0-en').count())) await details.locator('.sa-flow > button').click();
      await details.locator('#details-0-en').fill('Phone');
      await details.locator('.sa-steps button[type=submit]').click(); await details.locator('.sa-steps .identity-primary').click();
      await details.locator('.sa-steps .identity-primary').click();
      await details.locator('#details-confirm-id').fill('wave_money'); await details.locator('.sa-steps button[type=submit]').click();
      await recheck(details, PASSWORD, '777777');
      await details.locator(`#${id}-error`).waitFor();
      assert.equal(s.posts('/api/admin/payment-methods/wave_money/details').length, sent + 1, name);
      assert.equal(await details.locator(`#${id}-error`).innerText(), VALUE_CARD[locale], name);
      assert.equal(await details.locator('#' + id).getAttribute('aria-invalid'), 'true', name);
      assert.match(await details.locator('#' + id).getAttribute('aria-describedby'), new RegExp(`\\b${id}-error\\b`), name);
      await page.waitForFunction(id => document.activeElement?.id === id, id, { timeout: 5000 });
      assert.equal(await details.locator('#details-0-en').inputValue(), 'Phone', 'the details as sent');
      assert.equal(await details.locator('[role=alert]').count(), 0, 'a general line instead of the field\'s own');
      if (id === 'details-0-en') await s.checks();
    }
    assert.equal(api.used.has('777777'), false, 'a refused publication uses no code');
    await details.locator('.sa-flow > .sa-form > button.donation-secondary').click(); // Cancel

    // Activating asks for the attestation; a date after today is refused before sending (D6).
    const status = page.locator('.staff-card').filter({ has: page.locator('h2', { hasText: t(locale, 'Offered to donors', 'Proposé aux donateurs') }) });
    await status.locator('.sa-flow > button').click();
    // Test 6.6 (SI 6.3): "Who checked" with a C1 control and a date after today each show their own error.
    await status.locator('#attest-by').fill('Fictional\u0085 Checker'); await status.locator('#attest-on').fill('2099-01-01'); await status.locator('#attest-notes').fill('Fictional terms read.');
    await status.locator('form button[type=submit]').click(); await status.locator('#attest-on-error').waitFor(); await status.locator('#attest-by-error').waitFor();
    for (const id of ['attest-by', 'attest-on']) assert.equal(await status.locator('#' + id).getAttribute('aria-invalid'), 'true', id);
    assert.equal(await status.locator('#attest-notes').getAttribute('aria-invalid'), null);
    await page.waitForFunction(() => document.activeElement?.id === 'attest-by', null, { timeout: 5000 });
    assert.equal(await status.locator('.sa-recheck').count(), 0, 'went on with refused fields');
    await status.locator('#attest-by').fill('Fictional Checker'); await status.locator('#attest-on').fill('2026-12-01'); await status.locator('form button[type=submit]').click();
    await recheck(status, PASSWORD, '555555'); await status.locator('.donation-ok').waitFor();
    await page.waitForFunction(() => document.activeElement?.matches('.sa-flow > .donation-ok'), null, { timeout: 5000 }); // review F2
    assert.deepEqual(s.posts('/api/admin/payment-methods/wave_money/activate').at(-1).body.attestation, { checkedBy: 'Fictional Checker', checkedOn: '2026-12-01', notes: 'Fictional terms read.' });

    // A lost answer: the page is read again and shows the change; nothing is resent (D13).
    const before = s.gets('/api/admin/payment-methods/wave_money');
    s.drop.add('/api/admin/payment-methods/wave_money/deactivate');
    await status.locator('.sa-flow > button').click(); await recheck(status, PASSWORD, '666666');
    await status.locator('.sa-flow > [role=alert]').waitFor();
    await page.waitForFunction(() => document.activeElement?.matches('.sa-flow > [role=alert]'), null, { timeout: 5000 }); // review F2
    await status.locator('.sa-flow > button', { hasText: t(locale, 'Activate', 'Activer') }).waitFor();
    assert.equal(s.posts('/api/admin/payment-methods/wave_money/deactivate').length, 1, 'never resent');
    assert.ok(s.gets('/api/admin/payment-methods/wave_money') > before);
    await s.checks(); await s.nothingKept();
    assert.deepEqual(s.violations, [], 'CSP violations');
  } finally { await s.close(); }
}

async function staffScreens(browser, locale, theme, width) {
  const api = backend(); const s = await open(browser, { locale, theme, width, api }); const { page } = s;
  try {
    await s.go('/admin/staff', 'ul.sa-people > li');
    const card = name => page.locator('ul.sa-people > li').filter({ has: page.locator('h2', { hasText: name }) });
    // Super administrators: no actions, the operator line (D8).
    await card('Browser Owner').waitFor();
    assert.equal(await card('Browser Owner').locator('button').count(), 0);
    assert.match(await card('Browser Owner').innerText(), t(locale, /operator commands/, /commandes d’administration/));
    // Actions by state (4.2): reset only for active, a new activation link only for not activated, enable only for disabled.
    assert.equal(await card('Browser Helper').locator('button', { hasText: t(locale, 'Password reset link', 'Lien de réinitialisation du mot de passe') }).count(), 1);
    assert.equal(await card('Browser Helper').locator('button', { hasText: t(locale, 'New activation link', 'Nouveau lien d’activation') }).count(), 0);
    assert.equal(await card('Browser Newcomer').locator('button', { hasText: t(locale, 'New activation link', 'Nouveau lien d’activation') }).count(), 1);
    assert.equal(await card('Browser Newcomer').locator('button', { hasText: t(locale, 'Password reset link', 'Lien de réinitialisation du mot de passe') }).count(), 0);
    assert.deepEqual(await card('Browser Former').locator('button').allInnerTexts(), [t(locale, 'Enable', 'Réactiver')]);
    await s.checks();

    // Adding an administrator: the link is shown once, focused, never stored; the list is read again.
    const lists = s.gets('/api/admin/staff');
    const add = page.locator('section.staff-card').filter({ has: page.locator('h2', { hasText: t(locale, 'Add an administrator', 'Ajouter un administrateur') }) });
    await add.locator('.sa-flow > button').click();
    await add.locator('#staff-new-email').fill('not-an-address'); await add.locator('#staff-new-name').fill('Browser Added');
    await add.locator('form button[type=submit]').click(); await add.locator('#staff-new-email-error').waitFor();
    // Re-check R4: U+0085 in the name is refused on the field; nothing sent.
    await add.locator('#staff-new-email').fill('added@example.invalid'); await add.locator('#staff-new-name').fill('Browser\u0085Added');
    await add.locator('form button[type=submit]').click(); await add.locator('#staff-new-name-error').waitFor();
    assert.equal(await add.locator('#staff-new-name').getAttribute('aria-invalid'), 'true'); assert.equal(await add.locator('.sa-recheck').count(), 0, 'U+0085 accepted by the browser');
    assert.equal(s.posts('/api/admin/staff').length, 0, 'U+0085 sent');
    // Test 6.1 (SI 6.1): a right-to-left override, a zero-width space or a soft hyphen in a display name, refused on the field.
    for (const bad of ['Browser\u202eAdded', 'Browser\u200bAdded', 'Browser\u00adAdded']) {
      await add.locator('#staff-new-name').fill(bad); await add.locator('form button[type=submit]').click(); await add.locator('#staff-new-name-error').waitFor();
      assert.equal(await add.locator('#staff-new-name').getAttribute('aria-invalid'), 'true');
    }
    assert.equal(s.posts('/api/admin/staff').length, 0, 'a name with a direction or invisible character sent'); await add.locator('#staff-new-name').fill('Browser Added');
    // Contract 0.13.1 (I&S 2.1): a dot last before the "@" is refused on the field; nothing sent.
    await add.locator('#staff-new-email').fill('sample.@example.org'); await add.locator('form button[type=submit]').click();
    await add.locator('#staff-new-name-error').waitFor({ state: 'detached' }); await add.locator('#staff-new-email-error').waitFor();
    assert.equal(await add.locator('#staff-new-email-error').innerText(), t(locale, 'Write an email address.', '\u00c9crivez une adresse e-mail.'));
    assert.equal(await add.locator('#staff-new-email').getAttribute('aria-invalid'), 'true'); assert.equal(await add.locator('.sa-recheck').count(), 0, 'went on with a refused address');
    assert.equal(s.posts('/api/admin/staff').length, 0, 'a refused address was sent');
    await add.locator('#staff-new-email').fill('added@example.invalid'); await add.locator('#staff-new-disburse').check(); await add.locator('#staff-new-locale').selectOption('fr');
    await add.locator('form button[type=submit]').click();
    await recheck(add, PASSWORD, '121212');
    const panel = page.locator('.sa-link'); await panel.waitFor();
    assert.match(await panel.innerText(), /set-password#/);
    await shot(page, `link-${locale}-${theme}-${width}`);
    assert.equal(await page.evaluate(() => document.activeElement?.id), 'sa-link-title');
    assert.deepEqual(s.posts('/api/admin/staff').at(-1).body, { email: 'added@example.invalid', displayName: 'Browser Added', canDisburse: true, locale: 'fr', reauth: { currentPassword: PASSWORD, code: '121212' } });
    await card('Browser Added').waitFor();
    assert.ok(s.gets('/api/admin/staff') > lists, 'the list is read again');
    // The copy button in Chromium only: WebKit on macOS copies to the person's own system clipboard, and asks
    // before a page reads it back when anything else was copied meanwhile (a headless run then waits forever).
    if (engine === 'chromium') { await panel.locator('button.donation-copy').click(); assert.equal(await page.evaluate(() => navigator.clipboard.readText()), LINK); }
    await s.nothingKept();
    await panel.locator('button.donation-secondary').click(); assert.equal(await page.locator('.sa-link').count(), 0);
    // Re-check R2: focus goes to the heading of the card the link was issued for, not the top of the page.
    await page.waitForFunction(() => document.activeElement?.matches('.sa-people h2') && document.activeElement.textContent === 'Browser Added', null, { timeout: 5000 });
    await s.go('/admin/staff', 'ul.sa-people > li'); assert.equal(await page.locator('.sa-link').count(), 0, 'gone after leaving the page');
    assert.match(await card('Browser Added').innerText(), t(locale, /Activation, until/, /Activation, jusqu’au/));

    // A reset needs the identity check, then the link.
    const helper = card('Browser Helper');
    await helper.locator('button', { hasText: t(locale, 'Password reset link', 'Lien de réinitialisation du mot de passe') }).click();
    await helper.locator('form button[type=submit]').click(); await helper.locator('form [role=alert], .identity-field-error').first().waitFor();
    // Contract 0.12.1: U+2028 is refused in the browser, nothing sent; then a valid identity check.
    await helper.locator('input[name=identityCheck]').fill('Called them\u2028on the number.'); await helper.locator('form button[type=submit]').click();
    await sleep(300); assert.equal(await helper.locator('.sa-recheck').count(), 0, 'U+2028 accepted by the browser'); await helper.locator('.identity-field-error').waitFor();
    await helper.locator('input[name=identityCheck]').fill('Called them\u0085on the number.'); await helper.locator('form button[type=submit]').click(); // re-check R4
    await sleep(300); assert.equal(await helper.locator('.sa-recheck').count(), 0, 'U+0085 accepted by the browser'); assert.equal(await helper.locator('input[name=identityCheck]').getAttribute('aria-invalid'), 'true');
    // Test 6.1 (SI 6.1): a zero-width space in the identity check, refused on the field.
    await helper.locator('input[name=identityCheck]').fill('Called them\u200bon the number.'); await helper.locator('form button[type=submit]').click();
    await sleep(300); assert.equal(await helper.locator('.sa-recheck').count(), 0, 'U+200B accepted by the browser'); assert.equal(await helper.locator('input[name=identityCheck]').getAttribute('aria-invalid'), 'true');
    assert.equal(s.posts('/api/admin/staff/acc_FictHelper0000000000001/password-reset').length, 0, 'a refused identity check sent');
    await helper.locator('input[name=identityCheck]').fill('Called them on the number we already had.');
    await helper.locator('form button[type=submit]').click();
    await recheck(helper, PASSWORD, '131313'); await page.locator('.sa-link').waitFor();
    // Re-check R2 by keyboard: Enter on "I have passed it on" puts focus on the helper's heading; Tab then stays in that card.
    await page.locator('.sa-link button.donation-secondary').focus(); await page.keyboard.press('Enter'); assert.equal(await page.locator('.sa-link').count(), 0);
    await page.waitForFunction(() => document.activeElement?.matches('.sa-people h2') && document.activeElement.textContent === 'Browser Helper', null, { timeout: 5000 });
    if (engine === 'chromium') { // macOS WebKit skips buttons on Tab unless the system setting says otherwise
      await page.keyboard.press('Tab'); assert.equal(await page.evaluate(() => document.activeElement?.closest('li.staff-card')?.querySelector('h2')?.textContent), 'Browser Helper', 'Tab leaves the card');
    }
    assert.deepEqual(s.posts('/api/admin/staff/acc_FictHelper0000000000001/password-reset').at(-1).body.identityCheck, 'Called them on the number we already had.');

    // Disbursing and disabling go straight to the re-check.
    await card('Browser Newcomer').locator('button', { hasText: t(locale, 'Allow recording help handed over', 'Autoriser à enregistrer l’aide remise') }).click();
    await recheck(card('Browser Newcomer'), PASSWORD, '141414');
    await card('Browser Newcomer').locator('button', { hasText: t(locale, 'Stop recording help handed over', 'Retirer l’autorisation d’enregistrer l’aide remise') }).waitFor();
    assert.deepEqual(s.posts('/api/admin/staff/acc_FictNewcomer000000001/can-disburse').at(-1).body.canDisburse, true);
    await card('Browser Former').locator('button').click(); await recheck(card('Browser Former'), PASSWORD, '151515');
    await card('Browser Former').locator('button', { hasText: t(locale, 'Disable', 'Désactiver') }).waitFor();
    await s.checks(); await s.nothingKept();
    assert.deepEqual(s.violations, [], 'CSP violations');
  } finally { await s.close(); }
}

/** Email off (D16): no changes offered, the reason said; an administrator sees neither screen. */
async function limits(browser, locale) {
  const api = backend({ emailOn: false }); const s = await open(browser, { locale, theme: 'light', width: 1024, api }); const { page } = s;
  try {
    await s.go('/admin/payment-methods', 'table.sa-table tbody tr');
    await page.locator('.identity-notice').waitFor(); assert.equal(await page.locator('.sa-flow').count(), 0);
    await s.go('/admin/staff', 'ul.sa-people > li');
    await page.locator('.identity-notice').waitFor(); assert.equal(await page.locator('.sa-flow').count(), 0);
    api.session = helperSession;
    await s.go('/admin', 'h1');
    assert.equal(await page.locator('a[href="/admin/payment-methods"], a[href="/admin/staff"]').count(), 0);
    await s.go('/admin/staff', 'main [role=alert]');
    assert.equal(s.gets('/api/admin/staff'), 1, 'only the read made while signed in as the owner');
  } finally { await s.close(); }
}

let browser;
try {
  for (let i = 0; i < 100; i++) { try { if ((await fetch(origin)).ok) break; } catch {} if (i === 99) throw new Error('preview did not start'); await sleep(100); }
  browser = process.env.APV_TEST_BROWSER_WS ? await engines[engine].connect(process.env.APV_TEST_BROWSER_WS) : await engines[engine].launch({ headless: true });
  for (const locale of ['en', 'fr']) {
    for (const [theme, width] of [['light', 360], ['dark', 1440]]) {
      await methodScreens(browser, locale, theme, width); console.log(`PASS intercepted payment-method screens: ${locale} ${theme} ${width}`);
      await staffScreens(browser, locale, theme, width); console.log(`PASS intercepted staff screens: ${locale} ${theme} ${width}`);
    }
    await limits(browser, locale); console.log(`PASS intercepted email off and permissions: ${locale}`);
  }
  assert.deepEqual(errors, []); console.log(`PASS super administration screens (${loads} page loads); intercepted responses only`);
} finally { await browser?.close(); if (server.exitCode === null) { server.kill(); await once(server, 'exit'); } }
