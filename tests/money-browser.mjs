// Browser-only frontend evidence for the money screen (contract 0.11.0: case money in whole F CFA) against the real-mode dist
// and the actual HTTP content policy. The API is intercepted by a small in-memory stand-in: NOT a
// backend acceptance test. It checks the owner's condition (money-out.md 7): nothing is sent on the
// first press, the summary is in words with the formatted amount, a possible duplicate is said, a
// change returns to the form, and "Yes, record it" sends exactly one request with an Idempotency-Key.
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { once } from 'node:events';
import { pathToFileURL } from 'node:url';
import { contentSecurityPolicy } from '../security/content-policy.mjs';
const { chromium } = await import(process.env.PLAYWRIGHT_MODULE ? pathToFileURL(process.env.PLAYWRIGHT_MODULE).href : 'playwright');
const origin = 'http://127.0.0.1:4183';
const server = spawn(process.execPath, ['node_modules/vite/bin/vite.js', 'preview', '--host', '127.0.0.1', '--port', '4183', '--strictPort'], { stdio: 'ignore', env: { ...process.env, VITE_API_MODE: 'real' } });
const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));
const token = 'fictional-money-browser-token-0001';
const owner = { id: 'acc_abcdefghijklmnopqrstuv', email: 'owner@example.invalid', emailVerified: true, displayName: 'Browser Owner', role: 'super_admin',
  permissions: ['account.read_own', 'account.change_password', 'cases.manage', 'cases.review', 'donations.confirm', 'disbursements.record', 'funds.transfer', 'disbursements.correct'],
  mfa: { required: true, enrolled: true, recoveryCodesRemaining: 10 }, locale: 'en', createdAt: '2026-11-25T00:00:00Z', session: { idleExpiresAt: '2099-11-25T02:00:00Z', absoluteExpiresAt: '2099-11-26T00:00:00Z' } };
const actor = { id: owner.id, displayName: owner.displayName };
const rates = { kept: 'XOF', currencies: [{ code: 'XOF', minorUnit: 0, xofPerUnit: null, setAt: null }, { code: 'USD', minorUnit: 2, xofPerUnit: '600', setAt: '2026-12-03T15:00:00Z' }, { code: 'EUR', minorUnit: 2, xofPerUnit: '655.957', setAt: '2026-12-03T15:00:00Z' }] };
const xof = digits => new RegExp(digits.replace(/(\d)(?=(\d{3})+$)/g, '$1[\\s\\u00a0\\u202f,]?'));
const errors = []; let loads = 0;

function backend() {
  let serial = 0; const now = () => new Date().toISOString().replace(/\.\d+Z$/, 'Z');
  const m = { code: 'HELP-031', goal: 120000, received: 132000, delivered: 0, available: 132000, hasShortfall: false, surplus: 12000, disbursements: [], transfers: [] };
  const staffCase = { code: 'HELP-031', state: 'funded', author: actor, category: 'education', title: { en: 'School fees', fr: 'Frais de scolarité' }, summary: { en: null, fr: null }, story: { en: null, fr: null },
    publicName: 'Amina', goal: 120000, deadline: null, deadlineTimezone: null, paused: false, acceptingDonations: true, collectionEndedAt: null, collectionGoalReached: null, withdrawnAt: null,
    reviewFlag: false, featuredRank: null, publishedAt: '2026-11-30T00:00:00Z', cover: null, gallery: [], consent: null, reviewComments: [], received: 132000, delivered: 0, createdAt: '2026-11-30T00:00:00Z', updatedAt: '2026-11-30T00:00:00Z' };
  const seen = new Map();
  const recompute = () => { m.delivered = m.disbursements.reduce((a, d) => a + d.standing, 0); const out = m.transfers.reduce((a, t) => a + t.standing, 0); m.available = m.received - out - m.delivered; m.surplus = Math.max(0, m.received - out - m.goal); };
  return { m, async handle(path, method, body, key) {
    if (path === '/api/me') return [200, owner];
    if (path === '/api/currencies') return [200, rates];
    if (path === '/api/auth/csrf') return [200, { headerName: 'X-CSRF-TOKEN', token }];
    if (path === '/api/admin/cases/HELP-031') return [200, staffCase];
    if (path === '/api/admin/cases/HELP-031/money') return [200, m];
    if (path === '/api/admin/cases/HELP-077') return [200, { ...staffCase, code: 'HELP-077', state: 'closed', withdrawnAt: '2026-12-01T00:00:00Z' }];
    if (path === '/api/admin/cases/HELP-060/money') return [200, { code: 'HELP-060', goal: null, received: 5000, delivered: 0, available: 5700, hasShortfall: false, surplus: 0, disbursements: [],
      transfers: [{ id: 'L8001', fromCode: 'HELP-050', toCode: 'HELP-060', amount: 700, transferredOn: '2026-12-02', reason: { en: 'Fictional sample reason.', fr: null }, recordedAt: now(), recordedBy: actor, reversals: [], standing: 700 }] }];
    if (method === 'POST' && !key) return [400, { error: { code: 'validation_error', message: 'Idempotency-Key', fields: [{ name: 'Idempotency-Key', code: 'required' }] } }];
    if (method === 'POST' && seen.has(key)) return seen.get(key);
    let answer = [404, { error: { code: 'not_found', message: 'x' } }];
    if (path === '/api/admin/cases/HELP-031/disbursements') {
      if (body.amount > m.available) answer = [409, { error: { code: 'money_exceeds_available', message: 'x' } }];
      else { const d = { id: 'L' + (9000 + ++serial), caseCode: 'HELP-031', amount: body.amount, deliveredOn: body.deliveredOn, method: body.method, note: body.note, recordedAt: now(), recordedBy: actor, proof: null, corrections: [], standing: body.amount };
        m.disbursements.unshift(d); recompute(); answer = [201, d]; }
    } else if (path === '/api/admin/transfers') {
      const t = { id: 'L' + (9000 + ++serial), fromCode: body.fromCode, toCode: body.toCode, amount: body.amount, transferredOn: body.transferredOn, reason: body.reason, recordedAt: now(), recordedBy: actor, reversals: [], standing: body.amount };
      m.transfers.unshift(t); recompute(); answer = [201, t];
    } else if (/^\/api\/admin\/disbursements\/[^/]+\/reversals$/.test(path)) {
      const d = m.disbursements.find(x => path.includes(x.id)); d.corrections.push({ id: 'L' + (9000 + ++serial), amount: body.amount, reason: body.reason, note: body.note, at: now(), by: actor }); d.standing -= body.amount; recompute(); answer = [200, d];
    }
    seen.set(key, answer); return answer;
  } };
}

async function run(browser, locale, theme, width) {
  const context = await browser.newContext({ viewport: { width, height: 900 }, locale: locale === 'fr' ? 'fr-FR' : 'en-US' });
  const page = await context.newPage(); const api = backend(); const calls = []; const violations = []; let dropNext = false;
  await page.exposeFunction('apvTestCspViolation', d => { violations.push(d); });
  await page.addInitScript(({ locale, theme }) => { localStorage.setItem('apv-locale', locale); localStorage.setItem('apv-theme', theme); document.addEventListener('securitypolicyviolation', e => window.apvTestCspViolation(e.violatedDirective)); }, { locale, theme });
  page.on('pageerror', e => errors.push('pageerror ' + e.message));
  page.on('request', r => { if (!r.url().startsWith(origin + '/')) errors.push('unexpected origin ' + r.url()); });
  await page.route('**/api/**', async route => {
    const req = route.request(); const url = new URL(req.url()); const body = req.postData() ? JSON.parse(req.postData()) : null;
    calls.push({ path: url.pathname, method: req.method(), body, key: req.headers()['idempotency-key'] ?? null });
    if (req.method() === 'POST' && req.headers()['x-csrf-token'] !== token) return route.fulfill({ status: 403, contentType: 'application/json', body: JSON.stringify({ error: { code: 'csrf_invalid', message: 'x' } }) });
    const [status, value] = await api.handle(url.pathname, req.method(), body, req.headers()['idempotency-key']);
    if (dropNext && req.method() === 'POST') { dropNext = false; return route.abort('failed'); } // recorded, but the answer is lost
    return route.fulfill({ status, headers: { 'Cache-Control': 'no-store', 'Content-Type': 'application/json' }, body: JSON.stringify(value) });
  });
  const posts = p => calls.filter(c => c.method === 'POST' && c.path === p);
  const t = (en, fr) => locale === 'fr' ? fr : en;
  async function layout() {
    assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth + 1), 'horizontal overflow');
    const skip = await page.evaluate(() => { let last = 0; for (const h of document.querySelectorAll('main h1, main h2, main h3, main h4')) { const n = Number(h.tagName[1]); if (last && n > last + 1) return h.tagName + ' ' + h.textContent; last = n; } return null; });
    assert.equal(skip, null, 'heading level skipped');
  }
  try {
    const response = await page.goto(origin + '/admin/cases/HELP-031/money', { waitUntil: 'domcontentloaded' });
    assert.equal(response.headers()['content-security-policy'], contentSecurityPolicy);
    await page.locator('.money-totals').waitFor(); await page.waitForFunction(l => document.documentElement.lang === l, locale); loads++; await layout();
    // 1. Nothing on the first press; a summary in words with the formatted amount and the case.
    const disburse = page.locator('form').filter({ has: page.locator('select[name=method]') });
    await disburse.locator('[name=amount]').fill('300'); await disburse.locator('[name=deliveredOn]').fill('2026-12-05');
    await disburse.locator('button[type=submit]').click();
    const summary = await page.locator('.money-summary').innerText();
    assert.equal(posts('/api/admin/cases/HELP-031/disbursements').length, 0, 'sent on the first press');
    assert.match(summary, /300/); assert.match(summary, /HELP-031 \(Amina\)/); assert.match(summary, t(/in cash/, /en espèces/));
    // 2. A change returns to the form. Whole F CFA only: "1,200" and "250,50" are refused, not guessed; "25 050" is 25050.
    await disburse.locator('[name=amount]').fill('1,200'); await page.locator('.money-summary').waitFor({ state: 'detached' });
    await disburse.locator('button[type=submit]').click(); await disburse.locator('.identity-field-error').waitFor(); assert.equal(await page.locator('.money-summary').count(), 0);
    await disburse.locator('[name=amount]').fill('250,50'); await disburse.locator('button[type=submit]').click(); await disburse.locator('.identity-field-error').waitFor(); assert.equal(await page.locator('.money-summary').count(), 0);
    await disburse.locator('[name=amount]').fill('25 050'); await disburse.locator('button[type=submit]').click();
    const said = await page.locator('.money-summary').innerText(); assert.match(said, xof('25050')); assert.match(said, /F\s?CFA/);
    // 3. "Yes, record it" sends exactly one request with a key.
    await page.locator('.money-confirm .identity-primary').click(); await disburse.locator('.donation-ok', { hasText: t('Recorded.', 'Enregistré.') }).waitFor();
    const sent = posts('/api/admin/cases/HELP-031/disbursements'); assert.equal(sent.length, 1); assert.match(sent[0].key, /^[A-Za-z0-9_-]{22,64}$/);
    assert.deepEqual(sent[0].body, { amount: 25050, deliveredOn: '2026-12-05', method: 'cash', note: null });
    // 4. The same amount again: the duplicate is said before the confirmation.
    await disburse.locator('[name=amount]').fill('25050'); await disburse.locator('[name=deliveredOn]').fill('2026-12-06'); await disburse.locator('button[type=submit]').click();
    assert.match(await page.locator('.money-confirm [role=alert]').innerText(), xof('25050'));
    await page.locator('.money-confirm .donation-secondary').click(); assert.equal(posts('/api/admin/cases/HELP-031/disbursements').length, 1);
    // 5. Transfer the surplus: prefilled, the summary says the reason is public, one request.
    const transfer = page.locator('form').filter({ has: page.locator('[name=toCode]') });
    await transfer.locator('button', { hasText: t('Transfer the surplus', 'Transférer l’excédent') }).click();
    assert.equal(await transfer.locator('[name=toCode]').inputValue(), 'FUND'); assert.equal(await transfer.locator('[name=amount]').inputValue(), '12000');
    await transfer.locator('[name=transferredOn]').fill('2026-12-06'); await transfer.locator('[name="reason.en"]').fill('Goal reached: the surplus goes to the general fund.');
    await transfer.locator('button[type=submit]').click(); assert.equal(posts('/api/admin/transfers').length, 0);
    assert.match(await transfer.locator('.money-confirm').innerText(), t(/public/, /public/));
    await transfer.locator('.money-confirm .identity-primary').click(); await transfer.locator('.donation-ok', { hasText: t('Recorded.', 'Enregistré.') }).waitFor();
    assert.equal(posts('/api/admin/transfers').length, 1); assert.equal(posts('/api/admin/transfers')[0].body.toCode, 'FUND');
    // 6. Correct: the question first, then the same two steps.
    await page.locator('.case-updates li').first().locator('summary', { hasText: t('Correct', 'Corriger') }).click();
    const correct = page.locator('form').filter({ has: page.locator('input[name=returned]') }).first();
    await correct.locator('input[name=returned]').first().check(); await correct.locator('[name=amount]').fill('100'); await correct.locator('[name=note]').fill('Fictional sample: money came back.');
    await correct.locator('button[type=submit]').click(); assert.equal(calls.filter(c => c.method === 'POST' && /reversals$/.test(c.path)).length, 0);
    await correct.locator('.money-confirm .identity-primary').click(); await correct.locator('.donation-ok').waitFor();
    const fix = calls.filter(c => c.method === 'POST' && /reversals$/.test(c.path)); assert.equal(fix.length, 1); assert.equal(fix[0].body.reason, 'money_returned');
    // 7. A transfer typed from another case that was withdrawn says before "Yes" that the reason is replaced.
    await transfer.locator('[name=fromCode]').fill('HELP-077'); await transfer.locator('[name=toCode]').fill('FUND'); await transfer.locator('[name=amount]').fill('10');
    await transfer.locator('[name=transferredOn]').fill('2026-12-06'); await transfer.locator('[name="reason.en"]').fill('Fictional sample: moving what is left.');
    await transfer.locator('button[type=submit]').click(); await transfer.locator('.money-confirm').waitFor();
    assert.match(await transfer.locator('.money-confirm').innerText(), t(/HELP-077: withdrawn/, /HELP-077\s*: retiré/));
    await transfer.locator('.money-confirm .donation-secondary').click();
    // 8. Between two other cases, in the other direction: the duplicate warning reads the source's own list.
    await transfer.locator('[name=fromCode]').fill('HELP-060'); await transfer.locator('[name=toCode]').fill('HELP-050'); await transfer.locator('[name=amount]').fill('700');
    await transfer.locator('button[type=submit]').click(); await transfer.locator('.money-confirm [role=alert]').waitFor();
    await transfer.locator('.money-confirm .donation-secondary').click(); assert.equal(posts('/api/admin/transfers').length, 1);
    // 9. A lost answer: the screen says it may have been recorded and reads the list again; "Change" and the
    // same values reviewed again keep the key and warn of the duplicate; "Yes" then records nothing new.
    const listed = () => page.locator('section[aria-labelledby=money-disbursements] > ol > li').count(); const before = await listed();
    await disburse.locator('[name=amount]').fill('4000'); await disburse.locator('[name=deliveredOn]').fill('2026-12-07'); await disburse.locator('button[type=submit]').click();
    dropNext = true; await disburse.locator('.money-confirm .identity-primary').click();
    await disburse.locator('.identity-error', { hasText: t('may have been recorded', 'peut-être été enregistré') }).waitFor();
    for (let i = 0; i < 100 && await listed() === before; i++) await sleep(50); assert.equal(await listed(), before + 1, 'the list is read again after a lost answer');
    // The keyboard is back on "Yes, record it" (re-check R2).
    await page.waitForFunction(() => document.activeElement?.matches('.money-confirm .identity-primary'), null, { timeout: 5000 });
    // Other values, refused, do not make the screen forget the kept key (re-check R1).
    await disburse.locator('.money-confirm .donation-secondary').click(); await disburse.locator('[name=amount]').fill('999999'); await disburse.locator('button[type=submit]').click();
    await disburse.locator('.money-confirm .identity-primary').click();
    await disburse.locator('.identity-error', { hasText: t('more than what is available', 'plus que le disponible') }).waitFor(); assert.equal(await disburse.locator('.money-confirm').count(), 0);
    await disburse.locator('[name=amount]').fill('4000'); await disburse.locator('button[type=submit]').click();
    await disburse.locator('.money-confirm [role=alert]').waitFor(); await disburse.locator('.money-confirm .identity-primary').click();
    await disburse.locator('.donation-ok', { hasText: t('Recorded.', 'Enregistré.') }).waitFor();
    const three = posts('/api/admin/cases/HELP-031/disbursements').slice(-3);
    assert.notEqual(three[1].key, three[0].key); assert.equal(three[2].key, three[0].key, 'a new key for the first values after a refusal of other values');
    assert.equal(api.m.disbursements.filter(d => d.amount === 4000).length, 1, 'recorded twice');
    // 10. Every id is unique and every field has its label, with every form open (review F3).
    await page.evaluate(() => document.querySelectorAll('details').forEach(d => { d.open = true; }));
    const labels = await page.evaluate(() => { const ids = [...document.querySelectorAll('[id]')].map(e => e.id);
      return { repeated: ids.filter((id, i) => ids.indexOf(id) !== i), unlabelled: [...document.querySelectorAll('main input, main select, main textarea')].filter(e => e.labels.length === 0).map(e => e.name) }; });
    assert.deepEqual(labels, { repeated: [], unlabelled: [] });
    await layout();
    assert.deepEqual(await page.evaluate(() => ({ local: Object.keys(localStorage).sort(), session: Object.keys(sessionStorage) })), { local: ['apv-locale', 'apv-theme'], session: [] });
    assert.deepEqual(violations, [], 'CSP violations');
  } finally { await context.close(); }
}

let browser;
try {
  for (let i = 0; i < 100; i++) { try { if ((await fetch(origin)).ok) break; } catch {} if (i === 99) throw new Error('preview did not start'); await sleep(100); }
  browser = await chromium.launch({ headless: true });
  for (const locale of ['en', 'fr']) for (const theme of ['light', 'dark']) for (const width of [360, 1440]) {
    await run(browser, locale, theme, width); console.log('PASS intercepted money screen: ' + locale + ' ' + theme + ' ' + width);
  }
  assert.deepEqual(errors, []); console.log('PASS money screen (' + loads + ' page loads); intercepted responses only');
} finally { await browser?.close(); if (server.exitCode === null) { server.kill(); await once(server, 'exit'); } }
