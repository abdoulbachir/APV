// Browser-only frontend evidence for the address rule on every screen that takes an address (contract
// 0.13.1, I&S 2.1), against the real-mode dist and the actual HTTP content policy. The API is
// intercepted by a small in-memory stand-in: NOT a backend acceptance test. The nine screens: sign-in,
// sign-up, a new sign-up link, a forgotten password, the address change, a gift's address for updates,
// the contact form, adding an administrator, and the audit log's person filter. The address check
// report (1e07c66): each screen reads the address exactly as typed, trims it as
// String.prototype.trim() does and checks it itself, in the page's language:
//   F1  the list's "screens" entries (a space first, a tab or a line break last) are trimmed and sent;
//   F2  what the browser's own check used to stop ("a@[127.0.0.1]" and others) is refused by the site
//       on the field, and an address with Unicode white space at an end is trimmed and sent;
//   F3  "donor@bücher.example" is refused (the browser never gives the screen an ASCII form);
//   F4  adding an administrator: focus on the first refused field, with its words tied to it (and the
//       other forms of Flow: a password reset link);
//   F5  a Kelvin sign or a Greek varia is refused, never normalized into ASCII;
//   F6  a pasted address of 256 characters is kept whole and refused, never cut;
// and (0.13.2) an empty optional address is never sent as "": left out of an audit search, refused at
// a gift whose box is ticked, absent when the box is not.
// Each check starts from a fresh page. A failed check is listed and the others still run, so a run on
// older code shows each item that fails. English with every case, French with a few (the words).
// Chromium by default; APV_TEST_BROWSER=webkit or firefox runs it in that engine. APV_TEST_BROWSER_WS
// connects to a Playwright browser server instead of launching (it must reach 127.0.0.1:4189).
// It reads src/api/dataset.public.json, made by `npm run build:mock`, for the giving page.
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
const origin = 'http://127.0.0.1:4189';
const server = spawn(process.execPath, ['node_modules/vite/bin/vite.js', 'preview', '--host', '127.0.0.1', '--port', '4189', '--strictPort'], { stdio: 'ignore', env: { ...process.env, VITE_API_MODE: 'real' } });
const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));
const model = createMockModel(JSON.parse(readFileSync(new URL('../src/api/dataset.public.json', import.meta.url))));
const list = JSON.parse(readFileSync(new URL('../contract/tests/email-addresses.json', import.meta.url), 'utf8'));
const token = 'fictional-address-browser-token-0001';
const PASSWORD = 'fictional-address-browser-password-0001';
const t = (locale, en, fr) => locale === 'fr' ? fr : en;
const ch = (...points) => String.fromCodePoint(...points);

// ---------------------------------------------------------------- the addresses
const GOOD = 'sample.donor@example.org';
const IDN = 'donor@b' + ch(0xfc) + 'cher.example';
const KELVIN = ch(0x212a) + 'elvin@example.org';
const VARIA = 'o' + ch(0x1fef) + 'brien@example.org';
const LONG = 'a'.repeat(64) + '@' + 'b'.repeat(63) + '.' + 'c'.repeat(63) + '.' + 'd'.repeat(59) + '.org';
assert.equal(LONG.length, 256);
// What the browser's own address check stopped at the four sign-in screens before (F2).
const STOPPED = ['a@[127.0.0.1]', 'donor@[192.168.0.1]', '"sample donor"@example.org', 'Sample Donor <sample.donor@example.org>', 'sample donor@example.org', 'sample.donor@-example.org', 'sample.donor@exam_ple.org'];
// The list's entries the screens trim (F1), and Unicode white space at an end (F2): sent trimmed.
const SCREENS_TRIM = list.refused.filter(entry => entry.trimmedBy?.includes('screens')).map(entry => entry.address);
assert.ok(SCREENS_TRIM.length >= 3);
const UNICODE_TRIM = [GOOD + ch(0xa0), ch(0x202f) + GOOD, GOOD + ch(0x3000), ch(0x2028) + GOOD, ch(0xfeff) + GOOD, GOOD + ch(0xfeff)];

// ---------------------------------------------------------------- the stand-in
const session = { idleExpiresAt: '2099-11-25T02:00:00Z', absoluteExpiresAt: '2099-11-26T00:00:00Z' };
const donor = { id: 'acc_FictDonor00000000000001', email: 'donor@example.invalid', emailVerified: true, displayName: 'Fictional Donor', role: 'donor',
  permissions: ['account.read_own', 'account.change_password', 'account.change_email'], mfa: { required: false, enrolled: false, recoveryCodesRemaining: null },
  locale: 'en', createdAt: '2026-11-25T00:00:00Z', session };
const owner = { ...donor, id: 'acc_FictOwner00000000000001', email: 'owner@example.invalid', displayName: 'Browser Owner', role: 'super_admin',
  permissions: ['account.read_own', 'account.change_password', 'staff.manage', 'audit.read'], mfa: { required: true, enrolled: true, recoveryCodesRemaining: 10 } };
const staff = [
  { id: owner.id, email: owner.email, displayName: owner.displayName, role: 'super_admin', canDisburse: false, state: 'active', mfaEnrolled: true, pendingLink: null, createdAt: '2026-11-20T10:00:00Z' },
  { id: 'acc_FictHelper0000000000001', email: 'helper@example.invalid', displayName: 'Browser Helper', role: 'admin', canDisburse: false, state: 'active', mfaEnrolled: true, pendingLink: null, createdAt: '2026-11-21T10:00:00Z' },
];
const methods = { methods: [{ id: 'orange_money', position: 1, detailsId: 'pmd_MockOrangeDetails00001', labels: { en: 'Orange Money', fr: 'Orange Money' },
  instructions: { en: 'Fictional.', fr: 'Fictif.' }, recipient: [{ labels: { en: 'Number', fr: 'Numéro' }, value: '+227 00 00 00 00', format: 'text' }] }] };
const fail = (status, code) => [status, { error: { code, message: 'x' } }];

function answer(account, path, method, query, body, locale) {
  if (path === '/api/me') return account ? [200, account] : fail(401, 'unauthenticated');
  if (path === '/api/auth/csrf') return [200, { headerName: 'X-CSRF-TOKEN', token }];
  if (path === '/api/auth/options') return [200, { registrationOpen: true, emailAvailable: true }];
  if (path === '/api/site') return [200, { ...model.site(), timezone: 'Africa/Niamey' }];
  if (path === '/api/stats') return [200, model.stats()];
  if (path === '/api/currencies') return [200, { kept: 'XOF', currencies: [{ code: 'XOF', minorUnit: 0, xofPerUnit: null, setAt: null }] }];
  if (path === '/api/giving/methods') return [200, methods];
  if (path === '/api/cases') { const q = Object.fromEntries(query); for (const k of ['page', 'pageSize']) if (q[k]) q[k] = Number(q[k]); return [200, model.list(q, locale)]; }
  const one = /^\/api\/cases\/([^/]+)$/.exec(path);
  if (one) { try { return [200, model.detail(decodeURIComponent(one[1]), locale)]; } catch { return fail(404, 'case_not_found'); } }
  if (path === '/api/admin/staff' && method === 'GET') return [200, { accounts: structuredClone(staff) }];
  if (method !== 'POST') return fail(404, 'not_found');
  // A sign-in is always refused here, so the page stays: what matters is what was sent.
  if (path === '/api/auth/login') return fail(401, 'invalid_credentials');
  if (path === '/api/auth/register' || path === '/api/auth/verify-email/resend' || path === '/api/auth/password-reset' || path === '/api/me/email/change') return [202, { status: 'accepted' }];
  if (path === '/api/contact') return [202, null];
  if (path === '/api/admin/audit/search') return [200, { events: [], next: null }];
  if (path === '/api/donations') return [201, { reference: 'K7Q2-M4XP', trackingCode: 'K7Q2-M4XP-AAAA-BBBB-CCCC', state: 'reported', caseCode: body.caseCode, amount: body.amount,
    reportedAt: '2026-12-07T10:00:00Z', evidenceUpload: { token: 'fictional-upload-token', expiresAt: '2099-01-01T00:00:00Z', maxBytes: 5242880, formats: ['image/jpeg', 'image/png'] } }];
  return fail(404, 'not_found');
}

// ---------------------------------------------------------------- the nine screens
const day = offset => new Date(Date.now() + offset * 86400000).toISOString().slice(0, 10);
const formOf = (page, field) => page.locator('form', { has: page.locator(field) });
const identityWords = { invalid: ['Enter the requested format.', 'Respectez le format demandé.'], required: ['This field is required.', 'Ce champ est obligatoire.'] };
const identity = (key, path, ready, sentPath, prepare) => ({ key, path, ready, field: '#email', sentPath, sentName: 'email', identity: true, focus: true, words: identityWords, prepare });
const SCREENS = [
  identity('sign-in', '/sign-in', '#password', '/api/auth/login', async page => { await page.locator('#password').fill(PASSWORD); }),
  identity('sign-up', '/sign-up', '#email', '/api/auth/register'),
  identity('new sign-up link', '/auth/verify-email', '#email', '/api/auth/verify-email/resend'),
  identity('forgotten password', '/auth/forgot-password', '#email', '/api/auth/password-reset'),
  { key: 'address change', account: donor, path: '/account/email', ready: '#newEmail', field: '#newEmail', sentPath: '/api/me/email/change', sentName: 'newEmail', focus: true,
    words: { invalid: ['Remove unusual characters and spaces at the start or end.', 'Retirez les caractères inhabituels et les espaces au début ou à la fin.'] },
    prepare: async page => { await page.locator('#currentPassword').fill(PASSWORD); } },
  { key: 'gift updates address', path: '/give?case=HELP-106', ready: '#amount', field: '#updatesEmail', sentPath: '/api/donations', sentName: 'updatesEmail',
    words: { invalid: ['Enter an email address, such as name@example.org.', 'Saisissez une adresse e-mail, par exemple nom@exemple.org.'] },
    prepare: async page => {
      await page.locator('input[name=method][value=orange_money]').check(); await page.locator('#amount').fill('5000');
      await page.locator('#paidOn').fill(day(-2)); await page.locator('#payerName').fill('Fictional Payer');
      // WebKit sometimes loses a click while the page settles: tick the box until it is ticked.
      const box = page.locator('input[aria-describedby="updates-hint"]');
      for (let i = 0; i < 5 && !(await box.isChecked()); i++) await box.check().catch(() => sleep(200));
      await page.locator('#updatesEmail').waitFor();
    } },
  { key: 'contact', path: '/contact', ready: '#contact-name', field: '#contact-email', sentPath: '/api/contact', sentName: 'email',
    words: { invalid: ['Write an email address, such as name@example.org.', 'Écrivez une adresse e-mail, comme nom@exemple.org.'] },
    prepare: async page => {
      await page.locator('#contact-name').fill('Fictional Visitor'); await page.locator('#contact-topic').selectOption('case');
      await page.locator('#contact-message').fill('A fictional question about a case.');
    } },
  { key: 'add an administrator', account: owner, path: '/admin/staff', ready: 'ul.sa-people > li', field: '#staff-new-email', recheck: true, focus: true,
    words: { invalid: ['Write an email address.', 'Écrivez une adresse e-mail.'] },
    prepare: async (page, locale) => {
      const add = page.locator('section.staff-card').filter({ has: page.locator('h2', { hasText: t(locale, 'Add an administrator', 'Ajouter un administrateur') }) });
      await add.locator('.sa-flow > button').click(); await page.locator('#staff-new-name').fill('Browser Added');
    } },
  { key: 'audit person filter', account: owner, path: '/admin/audit', ready: '#audit-person', field: '#audit-person', sentPath: '/api/admin/audit/search', sentName: 'person', focus: true,
    words: { invalid: ['Write an email address, such as name@example.org.', 'Écrivez une adresse e-mail, comme nom@exemple.org.'] },
    // The page searches once on opening; the filter is checked after that search.
    prepare: async (page, locale, calls) => {
      for (let i = 0; i < 50 && !calls.some(c => c.path === '/api/admin/audit/search'); i++) await sleep(100);
      await page.waitForFunction(() => document.querySelector('.audit-filters fieldset')?.disabled === false);
    } },
];

// ---------------------------------------------------------------- one check on a fresh page
const errors = []; const failures = []; let loads = 0; let checks = 0;

async function fresh(browser, screen, locale) {
  const context = await browser.newContext({ viewport: { width: 1024, height: 900 }, locale: t(locale, 'en-US', 'fr-FR') });
  const page = await context.newPage(); const calls = []; const violations = [];
  await page.exposeFunction('apvTestCspViolation', d => { violations.push(d); });
  await page.addInitScript(l => { localStorage.setItem('apv-locale', l); localStorage.setItem('apv-theme', 'light'); document.addEventListener('securitypolicyviolation', e => window.apvTestCspViolation(e.violatedDirective)); }, locale);
  page.on('pageerror', e => errors.push(`${screen.key}: pageerror ${e.message}`));
  page.on('request', r => { if (!r.url().startsWith(origin + '/')) errors.push(`${screen.key}: unexpected origin ${r.url()}`); });
  await page.route('**/api/**', async route => {
    const req = route.request(); const url = new URL(req.url()); const body = req.postData() ? JSON.parse(req.postData()) : null;
    calls.push({ path: url.pathname, method: req.method(), body });
    if (req.method() === 'POST' && req.headers()['x-csrf-token'] !== token) return route.fulfill({ status: 403, contentType: 'application/json', body: JSON.stringify({ error: { code: 'csrf_invalid', message: 'x' } }) });
    const [status, value] = answer(screen.account ?? null, url.pathname, req.method(), url.searchParams, body, req.headers()['accept-language'] === 'fr' ? 'fr' : 'en');
    return route.fulfill({ status, headers: { 'Cache-Control': 'no-store', 'Content-Type': 'application/json' }, ...(value === null ? {} : { body: JSON.stringify(value) }) });
  });
  const response = await page.goto(origin + screen.path, { waitUntil: 'domcontentloaded' }); loads++;
  assert.equal(response.headers()['content-security-policy'], contentSecurityPolicy);
  await page.waitForFunction(l => document.documentElement.lang === l, locale);
  await page.locator(screen.ready).first().waitFor();
  if (screen.prepare) await screen.prepare(page, locale, calls);
  return { context, page, calls, violations };
}

/** What the screen sent, or null: the address of the last request, or the re-check's summary. */
async function sentOf(s, screen, before) {
  if (screen.recheck) return await s.page.locator('.sa-recheck').count() ? (await s.page.locator('.sa-recheck p strong').first().textContent()) : null;
  const posts = s.calls.filter(c => c.method === 'POST' && c.path === screen.sentPath);
  return posts.length > before ? posts.at(-1).body?.[screen.sentName] ?? '(no address)' : null;
}
const posted = (s, screen) => s.calls.filter(c => c.method === 'POST' && c.path === screen.sentPath).length;

/** Words tied to a field by aria-describedby. */
const describedWords = (page, id) => page.evaluate(id => {
  const field = document.getElementById(id);
  return (field?.getAttribute('aria-describedby') ?? '').split(/\s+/).filter(Boolean).map(x => document.getElementById(x)?.textContent?.trim() ?? '');
}, id);

async function check(browser, item, screen, locale, typed, expect) {
  checks++;
  const label = `${item} ${screen.key} ${locale} ${JSON.stringify(typed).slice(0, 60)}`;
  let s;
  try {
    s = await fresh(browser, screen, locale); const { page } = s;
    const field = page.locator(screen.field); const id = screen.field.slice(1);
    const before = posted(s, screen);
    await field.fill(typed);
    if (item === 'F6') assert.equal((await field.inputValue()).length, typed.length, `the field cut the address to ${(await field.inputValue()).length} characters`);
    if (expect.emptyPassword) await page.locator('#password').fill('');
    await formOf(page, screen.field).locator('button[type=submit]').click({ timeout: 10000 });
    if (expect.sent !== undefined) {
      for (let i = 0; i < 50 && (await sentOf(s, screen, before)) === null; i++) await sleep(100);
      const sent = await sentOf(s, screen, before);
      assert.notEqual(sent, null, 'nothing was sent');
      if (screen.recheck) assert.ok(sent.includes(`(${expect.sent})`), `the re-check shows ${JSON.stringify(sent)}`);
      else assert.equal(sent, expect.sent, 'the address sent');
    } else {
      const target = expect.on ?? id;
      try { await page.waitForFunction(target => document.getElementById(target)?.getAttribute('aria-invalid') === 'true', target, { timeout: 4000 }); }
      catch { throw new Error(`not refused by the site on the field (${await page.evaluate(id => { const f = document.getElementById(id); return f ? 'aria-invalid ' + f.getAttribute('aria-invalid') : 'the form went on'; }, target)})`); }
      const words = (expect.words ?? screen.words.invalid)[locale === 'fr' ? 1 : 0];
      assert.ok((await describedWords(page, target)).includes(words), `the field's words: ${JSON.stringify(await describedWords(page, target))}`);
      await sleep(150);
      assert.equal(await sentOf(s, screen, before), null, 'a refused address was sent');
      if (screen.focus) await page.waitForFunction(target => document.activeElement?.id === target, target, { timeout: 3000 }).catch(async () => { throw new Error(`focus on ${await page.evaluate(() => document.activeElement?.id || document.activeElement?.tagName)}, not on #${target}`); });
      if (screen.identity) assert.equal((await formOf(page, screen.field).locator('[role=alert]').first().textContent())?.trim(), t(locale, 'Check the highlighted fields.', 'Vérifiez les champs signalés.'));
      if (expect.passwordKept) assert.equal(await page.locator('#password').inputValue(), PASSWORD, 'the password was cleared');
    }
    assert.deepEqual(s.violations, [], 'CSP violations');
  } catch (caught) {
    // On a timeout, what the page showed, to tell a slow test machine from the screen.
    const seen = /Timeout/.test(String(caught.message)) && s ? await s.page.evaluate(field => {
      const button = document.querySelector('form button[type=submit]');
      return ` [at ${location.pathname}; field ${document.querySelector(field) ? 'present' : 'absent'}; button ${button ? (button.closest('fieldset')?.disabled ? 'in a disabled fieldset' : 'enabled') : 'absent'}; ${document.querySelector('main')?.innerText.replace(/\s+/g, ' ').slice(0, 160)}]`;
    }, screen.field).catch(() => ' [page unreadable]') : '';
    failures.push(`${label}: ${String(caught.message ?? caught).split('\n')[0]}${seen}`);
  } finally { await s?.context.close(); }
}

/** F4: the first refused field of a Flow form takes focus (add an administrator, a password reset link). */
async function flowFocus(browser, locale) {
  const screen = SCREENS.find(x => x.key === 'add an administrator');
  const cases = [
    ['F4 address refused', { email: 'sample.@example.org', name: 'Browser Added' }, 'staff-new-email'],
    ['F4 name refused', { email: GOOD, name: '' }, 'staff-new-name'],
    ['F4 both refused', { email: KELVIN, name: '' }, 'staff-new-email'],
  ];
  for (const [label, typed, target] of cases) {
    checks++; let s;
    try {
      s = await fresh(browser, screen, locale); const { page } = s;
      await page.locator('#staff-new-email').fill(typed.email); await page.locator('#staff-new-name').fill(typed.name);
      await formOf(page, '#staff-new-email').locator('button[type=submit]').click();
      await page.waitForFunction(target => document.getElementById(target)?.getAttribute('aria-invalid') === 'true', target, { timeout: 4000 });
      await page.waitForFunction(target => document.activeElement?.id === target, target, { timeout: 3000 })
        .catch(async () => { throw new Error(`focus on ${await page.evaluate(() => document.activeElement?.id || document.activeElement?.textContent?.trim() || document.activeElement?.tagName)}`); });
      assert.ok((await describedWords(page, target)).length > 0, 'no words tied to the field');
      assert.equal(await page.locator('.sa-recheck').count(), 0);
    } catch (caught) { failures.push(`${label} ${locale}: ${String(caught.message ?? caught).split('\n')[0]}`); }
    finally { await s?.context.close(); }
  }
  // Another form of Flow: a password reset link with nothing typed.
  checks++; let s;
  try {
    s = await fresh(browser, { ...screen, prepare: undefined }, locale); const { page } = s;
    const helper = page.locator('ul.sa-people > li').filter({ has: page.locator('h2', { hasText: 'Browser Helper' }) });
    await helper.locator('button', { hasText: t(locale, 'Password reset link', 'Lien de réinitialisation du mot de passe') }).click();
    const box = helper.locator('input[name=identityCheck]'); await box.waitFor();
    await helper.locator('.sa-form button[type=submit]').click();
    await page.waitForFunction(() => document.querySelector('input[name=identityCheck]')?.getAttribute('aria-invalid') === 'true', null, { timeout: 4000 });
    await page.waitForFunction(() => document.activeElement?.getAttribute('name') === 'identityCheck', null, { timeout: 3000 })
      .catch(async () => { throw new Error(`focus on ${await page.evaluate(() => document.activeElement?.id || document.activeElement?.textContent?.trim() || document.activeElement?.tagName)}`); });
  } catch (caught) { failures.push(`F4 reset link refused ${locale}: ${String(caught.message ?? caught).split('\n')[0]}`); }
  finally { await s?.context.close(); }
}

/**
 * Contract 0.13.2: an empty optional address is never sent as "". The audit log's person filter, left
 * empty or white space only, is left out of the search; a gift's address for updates, the box ticked
 * and nothing typed, is refused on the screen; the box left unticked, no address is sent.
 */
async function emptyChecks(browser, locale) {
  const audit = SCREENS.find(x => x.key === 'audit person filter'); const gift = SCREENS.find(x => x.key === 'gift updates address');
  for (const typed of ['', '   ' + ch(0xa0)]) {
    checks++; let s;
    try {
      s = await fresh(browser, audit, locale); const { page } = s; const before = posted(s, audit);
      await page.locator('#audit-person').fill(typed); await formOf(page, '#audit-person').locator('button[type=submit]').click();
      for (let i = 0; i < 50 && posted(s, audit) === before; i++) await sleep(100);
      const searches = s.calls.filter(c => c.method === 'POST' && c.path === audit.sentPath);
      assert.equal(searches.length, before + 1, 'the search was not made');
      assert.equal('person' in (searches.at(-1).body ?? {}), false, `person sent as ${JSON.stringify(searches.at(-1).body?.person)}`);
      assert.equal(await page.locator('#audit-person').getAttribute('aria-invalid'), null);
    } catch (caught) { failures.push(`empty audit person ${locale} ${JSON.stringify(typed)}: ${String(caught.message ?? caught).split('\n')[0]}`); }
    finally { await s?.context.close(); }
  }
  for (const typed of ['', '  ']) await check(browser, 'empty', gift, locale, typed, { words: ['Enter the email address for updates, or untick the box.', 'Saisissez l’adresse e-mail pour les nouvelles, ou décochez la case.'] });
  checks++; let s;
  try {
    s = await fresh(browser, { ...gift, prepare: async (page, l, calls) => { await gift.prepare(page, l, calls); await page.locator('input[aria-describedby="updates-hint"]').uncheck(); } }, locale);
    const { page } = s;
    await formOf(page, '#amount').locator('button[type=submit]').click();
    for (let i = 0; i < 50 && posted(s, gift) === 0; i++) await sleep(100);
    const reports = s.calls.filter(c => c.method === 'POST' && c.path === gift.sentPath);
    assert.equal(reports.length, 1, 'the gift was not reported');
    assert.equal('updatesEmail' in reports[0].body, false, `updatesEmail sent as ${JSON.stringify(reports[0].body.updatesEmail)}`);
  } catch (caught) { failures.push(`gift box unticked ${locale}: ${String(caught.message ?? caught).split('\n')[0]}`); }
  finally { await s?.context.close(); }
}

async function screenChecks(browser, screen, locale) {
  const full = locale === 'en';
  for (const typed of [IDN]) await check(browser, 'F3', screen, locale, typed, {});
  for (const typed of full ? [KELVIN, VARIA] : [KELVIN]) await check(browser, 'F5', screen, locale, typed, {});
  await check(browser, 'F6', screen, locale, LONG, {});
  for (const typed of full ? STOPPED : STOPPED.slice(0, 1)) await check(browser, 'F2 refused', screen, locale, typed, {});
  for (const typed of full ? SCREENS_TRIM : SCREENS_TRIM.slice(0, 1)) await check(browser, 'F1', screen, locale, typed, { sent: typed.trim() });
  for (const typed of full ? UNICODE_TRIM : UNICODE_TRIM.slice(0, 1)) await check(browser, 'F2 trimmed', screen, locale, typed, { sent: typed.trim() });
  if (screen.identity) {
    // Every check the browser made is the site's own now: nothing typed is refused on the field, in the page's language.
    await check(browser, 'required', screen, locale, '', { words: identityWords.required });
    await check(browser, 'required', screen, locale, ch(0xa0, 0x20, 0x3000), { words: identityWords.required });
    if (screen.key === 'sign-in') {
      await check(browser, 'required password', screen, locale, GOOD, { emptyPassword: true, on: 'password', words: identityWords.required });
      await check(browser, 'password kept', screen, locale, 'a@[127.0.0.1]', { passwordKept: true });
    }
  }
}

try {
  for (let i = 0; i < 100; i++) {
    try { const response = await fetch(origin); if (response.ok) break; } catch { /* not yet */ }
    if (i === 99) throw new Error('preview did not start'); await sleep(100);
  }
  const browser = process.env.APV_TEST_BROWSER_WS ? await engines[engine].connect(process.env.APV_TEST_BROWSER_WS) : await engines[engine].launch({ headless: true });
  try {
    for (const locale of ['en', 'fr']) {
      for (const screen of SCREENS) {
        const failed = failures.length; await screenChecks(browser, screen, locale);
        console.log(`${failures.length === failed ? 'PASS' : 'FAIL'} ${screen.key}: ${locale}`);
      }
      let failed = failures.length; await flowFocus(browser, locale);
      console.log(`${failures.length === failed ? 'PASS' : 'FAIL'} focus after a refusal in Flow (F4): ${locale}`);
      failed = failures.length; await emptyChecks(browser, locale);
      console.log(`${failures.length === failed ? 'PASS' : 'FAIL'} an empty optional address is never sent as "": ${locale}`);
    }
  } finally { await browser.close(); }
  for (const line of failures) console.log('  ' + line);
  for (const line of errors) console.log('  ' + line);
  if (failures.length || errors.length) throw new Error(`${failures.length} of ${checks} checks failed, ${errors.length} page errors`);
  console.log(`PASS address fields on nine screens (${engine}, ${checks} checks, ${loads} page loads); intercepted responses only`);
} finally { if (server.exitCode === null) { server.kill(); await once(server, 'exit'); } }
