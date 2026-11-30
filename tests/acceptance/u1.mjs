// Env A: the changes from the owner's second manual round (2026-11-29). Pages open at the top; the
// giving form and the staff forms show every problem at once, on each field and in a summary; the
// general fund has its own page and an entry on the case list; sign-in returns to the page that
// asked or lands on the home page or the staff dashboard; the review list is searched by reference;
// a private screen survives being hidden and shown again. Run after m2b.mjs, against the same servers.
import fs from 'node:fs';
import path from 'node:path';
import { assert, check, EVIDENCE, psql, profile, closeBrowser, secret, waitHeading, waitForm, signIn, sleep, freshTotp } from './lib.mjs';
const ENV = 'A: dev profile, HTTP preview', origin = 'http://127.0.0.1:4173', DB = 'apv-m1b-accept-dev';
const log = fs.readFileSync(path.join(EVIDENCE, 'backend-dev.log'), 'utf8');
const o = log.match(/super_admin\s+(\S+)\s+password:\s+(\S+)\s+authenticator secret:\s+(\S+)/), d = log.match(/donor\s+(\S+)\s+password:\s+(\S+)/);
const staff = { email: o[1], password: secret('password', o[2]), secret: secret('authenticator secret', o[3]) };
const donor = { email: d[1], password: secret('password', d[2]) };
psql(DB, 'delete from donation_throttle'); psql(DB, 'delete from auth_throttle');
const sent = (P, t, p) => P.log.requests.filter(r => r.at >= t && r.method === 'POST' && new URL(r.url).pathname === p).length;
const invalid = page => page.evaluate(() => [...document.querySelectorAll('[aria-invalid="true"]')].map(e => e.id).filter(Boolean).sort());
const setLocale = async (page, locale) => { await page.evaluate(l => localStorage.setItem('apv-locale', l), locale); };

const P = await profile(origin); const page = await P.context.newPage();

// ---------------------------------------------------------------- scroll
await check('u-scroll-top', ENV, 'A link inside the site opens the next page at its top; Back returns to where the previous page was', async () => {
  await page.goto(origin + '/'); await page.waitForLoadState('networkidle'); await page.mouse.wheel(0, 2500); await sleep(400);
  const before = await page.evaluate(() => scrollY); assert.ok(before > 800, 'home did not scroll: ' + before);
  await page.locator('.site-footer a[href="/about"]').click(); await page.waitForFunction(() => location.pathname === '/about'); await sleep(300);
  assert.equal(await page.evaluate(() => scrollY), 0);
  await page.locator('.site-footer').scrollIntoViewIfNeeded(); await page.locator('.site-footer a[href="/contact"]').click(); await page.waitForFunction(() => location.pathname === '/contact'); await sleep(300);
  assert.equal(await page.evaluate(() => scrollY), 0);
  return `home scrolled to ${Math.round(before)}; About and Contact opened at 0`;
});

// ---------------------------------------------------------------- giving form
const openGive = async (locale = 'en') => { await setLocale(page, locale); psql(DB, 'delete from donation_throttle'); await page.goto(origin + '/give'); await page.locator('.donation-recipient').waitFor({ timeout: 15000 }); };
for (const locale of ['en', 'fr']) {
  await check(`u-give-all-at-once-${locale}`, ENV, `Giving form (${locale}): amount 0, a date after tomorrow, a card number as payer name and an empty public name are all reported at once, on their fields and in a summary that takes the focus; nothing is sent`, async () => {
    await openGive(locale);
    await page.locator('#amount').fill('0'); await page.locator('#paidOn').fill('2099-01-01'); await page.locator('#payerName').fill('4111 1111 1111 1111');
    await page.locator('#display').check(); await page.locator('#publicName').waitFor();
    const t = Date.now(); await page.locator('.identity-panel form button[type=submit]').click(); await sleep(500);
    assert.equal(sent(P, t, '/api/donations'), 0, 'a report was sent');
    assert.deepEqual(await invalid(page), ['amount', 'paidOn', 'payerName', 'publicName']);
    for (const id of ['amount', 'paidOn', 'payerName', 'publicName']) {
      const said = await page.locator('#' + id + '-error').innerText(); assert.ok(said.length > 5, id + ' has no sentence');
      assert.ok((await page.locator('#' + id).getAttribute('aria-describedby')).split(' ').includes(id + '-error'));
    }
    const summary = page.locator('.identity-panel .identity-error[role=alert]');
    assert.equal(await summary.locator('li').count(), 4); assert.ok(await summary.evaluate(e => document.activeElement === e), 'the summary does not have the focus');
    const colours = await page.evaluate(() => { const e = document.querySelector('.identity-error'); const body = getComputedStyle(document.body).color; return { error: getComputedStyle(e).color, body }; });
    assert.notEqual(colours.error, colours.body, 'the summary has the colour of ordinary text');
    const card = await page.locator('#payerName-error').innerText(); assert.match(card, locale === 'en' ? /card number/ : /numéro de carte/);
    return `4 fields marked, 4 lines in the summary, focus on it, error colour ${colours.error}`;
  });
}
await check('u-give-server-field', ENV, 'A refusal the page cannot foresee (an invisible character in the payer name) is shown on its field, in words', async () => {
  await openGive('en'); await page.locator('#amount').fill('5'); await page.locator('#payerName').fill('Ama​Diallo');
  const t = Date.now(); await page.locator('.identity-panel form button[type=submit]').click();
  await page.locator('#payerName-error').waitFor({ timeout: 15000 }); assert.equal(sent(P, t, '/api/donations'), 1);
  assert.deepEqual(await invalid(page), ['payerName']); const said = await page.locator('#payerName-error').innerText();
  assert.ok(!/invalid_format|payerName/.test(said), 'raw code shown: ' + said);
  return said;
});

// ---------------------------------------------------------------- the fund
await setLocale(page, 'en');
await check('u-cases-fund-entry', ENV, 'The case list always offers the general fund: give, and the fund\'s own page', async () => {
  await page.goto(origin + '/cases'); await page.locator('.fund-entry').waitFor();
  assert.equal(await page.locator('.fund-entry a[href="/give"]').count(), 1); assert.equal(await page.locator('.fund-entry a[href="/fund"]').count(), 1);
});
await check('u-fund-page', ENV, 'The fund has its own page at /fund, told as a fund (no goal, no beneficiary line, fund rules); /cases/FUND leads there', async () => {
  await page.goto(origin + '/cases/FUND'); await page.waitForFunction(() => location.pathname === '/fund');
  await page.locator('.case-identity h1').waitFor();
  const text = await page.locator('article.case-page').innerText();
  assert.ok(!/\bGoal\b/.test(text), 'a goal is shown'); assert.ok(!/One story\. One clear need\./i.test(text)); assert.match(text, /Moved to cases/); assert.match(text, /never pays a beneficiary directly/);
  assert.equal(await page.locator('.case-title').count(), 0); assert.equal(await page.locator('.case-code').count(), 0);
  assert.match(await page.locator('.case-primary-action').innerText(), /Give to the general fund/);
});
await check('u-fund-see-who', ENV, 'The home page\'s fund panel links to who gave, and the link lands on that part of the fund page', async () => {
  await page.goto(origin + '/'); await page.locator('.fund-see').click(); await page.waitForFunction(() => location.pathname === '/fund');
  await page.locator('#donors').waitFor(); await sleep(800);
  const top = await page.locator('#donors').evaluate(e => e.getBoundingClientRect().top); assert.ok(top < 300, 'donors are not in view: ' + top);
});
await check('u-dock-footer', ENV, 'The floating give button steps aside while the footer is in view', async () => {
  await page.goto(origin + '/fund'); await page.locator('.case-identity h1').waitFor(); await page.mouse.wheel(0, 900); await page.locator('.give-dock').waitFor();
  assert.equal(await page.locator('.give-dock').getAttribute('data-hidden'), null);
  await page.locator('.site-footer').scrollIntoViewIfNeeded(); await sleep(500);
  assert.equal(await page.locator('.give-dock').getAttribute('data-hidden'), 'true');
});
await check('u-ticker', ENV, 'Recent supporters move only from five names, are hidden from screen readers (the list below has them), pause on request, and do not move for a visitor who asked for less motion', async () => {
  const counts = psql(DB, `select c.code from aid_case c where c.status <> 'draft' order by c.code`).split('\n');
  let found = null;
  for (const code of counts) { await page.goto(origin + (code === 'FUND' ? '/fund' : '/cases/' + code)); await page.locator('.case-identity h1').waitFor(); if (await page.locator('.donor-ticker').count()) { found = code; break; } }
  if (!found) return 'no case in the fixture shows five listed donors: not shown, as intended';
  assert.equal(await page.locator('.ticker-window').getAttribute('aria-hidden'), 'true');
  assert.notEqual(await page.locator('.ticker-row').evaluate(e => getComputedStyle(e).animationName), 'none');
  await page.locator('.ticker-toggle').click(); assert.equal(await page.locator('.ticker-row').evaluate(e => getComputedStyle(e).animationPlayState), 'paused');
  await page.emulateMedia({ reducedMotion: 'reduce' }); assert.equal(await page.locator('.ticker-row').evaluate(e => getComputedStyle(e).animationName), 'none'); await page.emulateMedia({ reducedMotion: null });
  return 'shown on ' + found;
});

await check('u-home-supporters', ENV, 'The home page shows recent supporters of all cases from GET /api/donors/recent: names or "Anonymous" with where they gave, no amount; the moving row is hidden from screen readers and the same names are given once, still', async () => {
  const t = Date.now(); await page.goto(origin + '/'); await page.waitForLoadState('networkidle');
  const reads = P.log.responses.filter(r => r.at >= t && r.path === '/api/donors/recent');
  // A conditional answer (304) is correct when the browser already holds this read; the body is then read once more without the cache.
  assert.equal(reads.length, 1); assert.ok([200, 304].includes(reads[0].status), String(reads[0].status));
  const body = reads[0].body ?? await page.evaluate(async () => (await fetch('/api/donors/recent?limit=20', { cache: 'no-store', headers: { 'Accept-Language': 'en' } })).json());
  reads[0].body = body;
  for (const item of body.items) assert.deepEqual(Object.keys(item).sort(), ['caseCode', 'caseTitle', 'date', 'id', 'name']);
  if (reads[0].body.items.length < 5) { assert.equal(await page.locator('.home-supporters').count(), 0); return 'fewer than five: not shown'; }
  assert.equal(await page.locator('.home-supporters .ticker-window').getAttribute('aria-hidden'), 'true');
  assert.equal(await page.locator('.home-supporters .screen-reader-only li').count(), reads[0].body.items.length);
  assert.ok(!/\$\d/.test(await page.locator('.home-supporters').innerText()), 'an amount is shown');
  return `${reads[0].body.items.length} supporters`;
});

// ---------------------------------------------------------------- sign-in destination
await check('u-signin-returns', ENV, 'Signing in from the header on the giving page comes back to the giving page', async () => {
  psql(DB, 'delete from auth_throttle');
  await page.goto(origin + '/give'); await page.locator('.donation-recipient').waitFor(); await page.locator('.header-account').click();
  await signIn(page, donor.email, donor.password); await page.waitForFunction(() => location.pathname === '/give', null, { timeout: 15000 });
  await page.locator('.header-account').click(); await waitHeading(page, 'My account'); await waitForm(page);
  await page.locator('button.identity-primary', { hasText: /^Sign out$/ }).click(); await page.waitForFunction(() => location.pathname === '/sign-in');
});
const S = await profile(origin); const s = await S.context.newPage();
await check('u-staff-dashboard', ENV, 'Staff land on the dashboard after signing in: gifts waiting, review, record by hand, team, account, and what comes later', async () => {
  psql(DB, 'delete from auth_throttle');
  await s.goto(origin + '/sign-in'); await signIn(s, staff.email, staff.password); await waitHeading(s, 'Verify your identity'); await waitForm(s);
await s.locator('#code').fill(await freshTotp(staff.secret)); await s.locator('.identity-panel form button[type=submit]').click();
  await s.waitForFunction(() => location.pathname === '/admin' && !!document.querySelector('.staff-dashboard h1'), null, { timeout: 15000 });
  await s.locator('.staff-count').waitFor(); const text = await s.locator('.staff-dashboard').innerText();
  for (const words of ['Review gifts', 'Record a gift by hand', 'Manage the team', 'Coming later']) assert.ok(text.includes(words), words);
  return text.split('\n').find(l => /waiting/.test(l));
});

// ---------------------------------------------------------------- review screens
await check('u-review-search', ENV, 'The review list finds a gift by its reference typed loosely (lower case, no dash, a whole tracking code works too); only the reference goes to the server', async () => {
  const ref = psql(DB, `select reference from donation order by reported_at desc nulls last limit 1`) || null;
  if (!ref) return 'no gift in the database';
  await s.goto(origin + '/admin/donations'); await s.locator('#reference').waitFor();
  const loose = ref.replace('-', '').toLowerCase() + 'zzzz';
  const t = Date.now(); await s.locator('#reference').fill(loose); await s.locator('form.donation-search button[type=submit]').click();
  await s.waitForFunction(r => new URL(location.href).searchParams.get('reference') === r, ref);
  await s.locator('.donation-list li, .donation-admin-panel p').first().waitFor(); await sleep(800);
  const asked = P.log && S.log.requests.filter(r => r.at >= t && r.path === '/api/admin/donations').map(r => new URL(r.url).searchParams.get('reference'));
  assert.ok(asked.every(a => a === ref), JSON.stringify(asked)); assert.ok(!S.log.requests.some(r => r.at >= t && r.url.toLowerCase().includes('zzzz')), 'more than the reference was sent');
  assert.equal(await s.locator('.donation-list li').count(), 1);
  return ref;
});
await check('u-confirm-form', ENV, 'Confirming: "How to list it" starts at "As the donor asked"; an empty case and amount are reported at once on their fields; nothing is sent', async () => {
  const id = psql(DB, `select public_id from donation where state = 'reported' order by reported_at limit 1`);
  if (!id) return 'no gift waiting';
  await s.goto(origin + '/admin/donations/' + id); await s.locator('#caseCode').waitFor();
  assert.equal(await s.locator('#listing').inputValue(), 'as_requested');
  await s.locator('#receivedOn').fill(''); const t = Date.now();
  await s.locator('form.donation-action', { has: s.locator('#caseCode') }).locator('button[type=submit]').click(); await sleep(500);
  assert.equal(S.log.requests.filter(r => r.at >= t && r.method === 'POST').length, 0);
  const marked = await invalid(s); for (const field of ['caseCode', 'confirmedAmount', 'receivedOn']) assert.ok(marked.includes(field), field + ' not marked');
  assert.ok(await s.locator('.identity-error[role=alert]').evaluate(e => document.activeElement === e));
  return marked.join(', ');
});
await check('u-manual-entry', ENV, 'Recording by hand: the method is chosen from a list by name or "another way" with a description; the correction of an earlier entry is folded away; empty fields are reported at once', async () => {
  await s.goto(origin + '/admin/donations/new'); await s.locator('#methodId option').nth(1).waitFor({ state: 'attached' });
  const options = await s.locator('#methodId option').allInnerTexts(); assert.ok(options.length >= 3, JSON.stringify(options));
  assert.equal(await s.locator('#methodDescription').count(), 0);
  await s.locator('#methodId').selectOption('__other'); await s.locator('#methodDescription').waitFor();
  assert.equal(await s.locator('details.donation-reentry').getAttribute('open'), null);
  const t = Date.now(); await s.locator('form.donation-action button[type=submit]').click(); await sleep(500);
  assert.equal(S.log.requests.filter(r => r.at >= t && r.method === 'POST').length, 0);
  const marked = await invalid(s); for (const field of ['caseCode', 'amount', 'methodDescription', 'payerName', 'note']) assert.ok(marked.includes(field), field + ' not marked: ' + marked);
  return options.join(' | ');
});

// ---------------------------------------------------------------- a hidden private screen
await check('u-hidden-keeps', ENV, 'A private screen hidden and shown again (another app on a phone) is covered while hidden, re-checked with GET /me on return, and keeps what it held for the same person', async () => {
  await s.goto(origin + '/account/password'); await waitHeading(s, 'Change password'); await waitForm(s);
  await s.locator('#newPassword').fill('typed before switching apps');
  const t = Date.now();
  await s.evaluate(() => { Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => 'hidden' }); document.dispatchEvent(new Event('visibilitychange')); });
  assert.equal(await s.evaluate(() => document.documentElement.dataset.identitySuspended), 'true');
  assert.equal(await s.locator('.identity-session-content').first().isVisible(), false);
  await s.evaluate(() => { Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => 'visible' }); document.dispatchEvent(new Event('visibilitychange')); });
  await s.waitForFunction(() => document.documentElement.dataset.identitySuspended === undefined, null, { timeout: 10000 });
  assert.equal(await s.locator('#newPassword').inputValue(), 'typed before switching apps');
  const me = S.log.responses.filter(r => r.at >= t && r.path === '/api/me').map(r => r.status); assert.deepEqual(me, [200]);
  await s.locator('#newPassword').fill('');
  return 'covered while hidden; one GET /me on return; the form kept its content';
});

await P.close(); await S.close(); await closeBrowser();
