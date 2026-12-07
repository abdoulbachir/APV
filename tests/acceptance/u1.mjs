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
// The site scrolls smoothly (`scroll-behavior: smooth`, off for reduced motion). A check that scrolls
// and then clicks asks for reduced motion, so a slow browser cannot click while the page still moves.
const calm = async fn => { await page.emulateMedia({ reducedMotion: 'reduce' }); try { return await fn(); } finally { await page.emulateMedia({ reducedMotion: null }); } };
await check('u-scroll-top', ENV, 'A link inside the site opens the next page at its top; Back returns to where the previous page was', () => calm(async () => {
  await page.goto(origin + '/'); await page.waitForLoadState('networkidle'); await page.mouse.wheel(0, 2500); await sleep(400);
  const before = await page.evaluate(() => scrollY); assert.ok(before > 800, 'home did not scroll: ' + before);
  await page.locator('.site-footer a[href="/about"]').click(); await page.waitForFunction(() => location.pathname === '/about'); await sleep(300);
  assert.equal(await page.evaluate(() => scrollY), 0);
  await page.locator('.site-footer').scrollIntoViewIfNeeded(); await page.locator('.site-footer a[href="/contact"]').click(); await page.waitForFunction(() => location.pathname === '/contact'); await sleep(300);
  assert.equal(await page.evaluate(() => scrollY), 0);
  return `home scrolled to ${Math.round(before)}; About and Contact opened at 0`;
}));

// ---------------------------------------------------------------- giving form
const openGive = async (locale = 'en') => { await setLocale(page, locale); psql(DB, 'delete from donation_throttle'); await page.goto(origin + '/give'); await page.locator('.donation-recipient').waitFor({ timeout: 15000 }); };
for (const locale of ['en', 'fr']) {
  await check(`u-give-all-at-once-${locale}`, ENV, `Giving form (${locale}): amount 0, a date after tomorrow, a card number as payer name and an empty public name are all reported at once, on their fields and in a summary that takes the focus; nothing is sent`, () => calm(async () => {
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
    const card = await page.locator('#payerName-error').innerText(); assert.match(card, locale === 'en' ? /card number/ : /carte bancaire/);
    return `4 fields marked, 4 lines in the summary, focus on it, error colour ${colours.error}`;
  }));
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
  // Seen, not only marked: the entrance animation once kept it drawn over the footer.
  const drawn = await page.locator('.give-dock').evaluate(e => { const c = getComputedStyle(e); return { visibility: c.visibility, opacity: c.opacity }; });
  assert.equal(drawn.visibility, 'hidden'); assert.equal(drawn.opacity, '0');
  assert.equal(await page.locator('.give-action').isVisible(), false);
  return `hidden over the footer (visibility ${drawn.visibility}, opacity ${drawn.opacity})`;
});
await check('u-give-date-zone', ENV, 'The giving form judges the date where the organization is (its time zone from /api/site): at 22:00 in Chicago, a day two days ahead there is refused on the page, with the other problems, even though it is only tomorrow in UTC', async () => {
  const site = await (await fetch(origin + '/api/site')).json(); assert.equal(site.timezone, 'America/Chicago');
  const z = await P.context.newPage();
  // 04:00 UTC is the evening before in Chicago, whatever the season.
  const at = new Date(); at.setUTCHours(4, 0, 0, 0); await z.clock.setFixedTime(at);
  const chicagoToday = new Intl.DateTimeFormat('en-CA', { timeZone: 'America/Chicago' }).format(at);
  const twoAhead = new Date(chicagoToday + 'T12:00:00Z'); twoAhead.setUTCDate(twoAhead.getUTCDate() + 2); const day = twoAhead.toISOString().slice(0, 10);
  assert.equal(day, new Date(at.getTime() + 86400000).toISOString().slice(0, 10), 'the chosen day is tomorrow in UTC');
  psql(DB, 'delete from donation_throttle'); await z.goto(origin + '/give'); await z.locator('.donation-recipient').waitFor({ timeout: 15000 });
  await z.locator('#amount').fill('5'); await z.locator('#paidOn').fill(day); await z.locator('#payerName').fill('4111 1111 1111 1111');
  const t = Date.now(); await z.locator('.identity-panel form button[type=submit]').click(); await sleep(500);
  assert.equal(sent(P, t, '/api/donations'), 0, 'a report was sent');
  assert.deepEqual(await invalid(z), ['paidOn', 'payerName'], 'the date and the card number are reported together');
  assert.equal(await z.locator('#paidOn').getAttribute('max'), new Date(new Date(chicagoToday + 'T12:00:00Z').getTime() + 86400000).toISOString().slice(0, 10));
  await z.waitForLoadState('networkidle'); await z.close();
  return `Chicago ${chicagoToday} 22:00; ${day} refused on the page with the card number`;
});
for (const locale of ['en', 'fr']) {
  await check(`u-required-marks-${locale}`, ENV, `Required fields (${locale}) carry a red asterisk hidden from screen readers (they hear "required"), optional ones carry none and no "(optional)", and the form says once what the asterisk means; one-box forms are not marked`, async () => {
    await openGive(locale);
    const marks = await page.evaluate(() => Object.fromEntries(['amount', 'paidOn', 'payerName', 'paymentReference', 'contact'].map(id => {
      const label = document.querySelector(`label[for="${id}"]`); const mark = label.querySelector('.required-mark');
      return [id, { mark: !!mark, hidden: mark?.getAttribute('aria-hidden') === 'true', required: document.getElementById(id).required, text: label.textContent }];
    })));
    for (const id of ['amount', 'paidOn', 'payerName']) assert.ok(marks[id].mark && marks[id].hidden && marks[id].required, id);
    for (const id of ['paymentReference', 'contact']) { assert.ok(!marks[id].mark && !marks[id].required, id); assert.doesNotMatch(marks[id].text, /optional|facultatif/i, id); }
    assert.equal(await page.locator('.identity-panel .required-note').count(), 1);
    assert.match(await page.locator('.identity-panel .required-note').innerText(), locale === 'en' ? /Fields marked \* are required/ : /Les champs marqués d’un \* sont obligatoires/);
    const colour = await page.locator('label[for="amount"] .required-mark').evaluate(e => getComputedStyle(e).color);
    assert.equal(colour, 'rgb(163, 33, 26)', 'the asterisk is not red');
    // The accessible name of a marked field is its label without the asterisk.
    assert.equal(await page.getByLabel(locale === 'en' ? 'Amount' : 'Montant', { exact: false }).first().getAttribute('id'), 'amount');
    // Leave only once the form's own reads are done: WebKit reports a read cut short by leaving as an access-control error.
    await page.waitForLoadState('networkidle'); await page.goto(origin + '/track'); await page.locator('#code').waitFor();
    assert.equal(await page.locator('.required-mark').count(), 0, 'the one-box tracking form is marked');
    return `marked: amount, paidOn, payerName; unmarked: paymentReference, contact; colour ${colour}`;
  });
}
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

await check('u-french-wording', ENV, 'French wording batch: the header and footer say "Se connecter"; a colon written by the code and the copy\'s question marks get French no-break spaces; the home page speaks of gifts, not dollars, in both languages', async () => {
  await setLocale(page, 'fr'); await page.goto(origin + '/'); await page.locator('.site-footer').waitFor(); await page.waitForLoadState('networkidle');
  assert.equal((await page.locator('.header-account').textContent()).trim(), 'Se connecter');
  assert.ok((await page.locator('.site-footer').textContent()).includes('Mon compte / Se connecter'));
  assert.ok(!/dollar/i.test(await page.locator('main').textContent()), 'no "dollar" on the French home page');
  await page.goto(origin + '/fund'); await page.locator('.case-identity h1').waitFor();
  assert.ok((await page.locator('main').textContent()).includes('Disponible : '), 'no-break space before the colon');
  await page.goto(origin + '/give'); await page.locator('.donation-recipient').waitFor(); await page.waitForLoadState('networkidle');
  assert.ok((await page.locator('main').textContent()).includes('apparaître ?'), 'narrow no-break space before the question mark');
  await setLocale(page, 'en'); await page.goto(origin + '/'); await page.locator('.site-footer').waitFor(); await page.waitForLoadState('networkidle');
  assert.ok(!/dollar/i.test(await page.locator('main').textContent()), 'no "dollar" on the English home page');
  return 'Se connecter in header and footer; "Disponible : " and "apparaître ?" with no-break spaces; no dollar on either home page';
});

await check('u-completed-cases', ENV, 'Completed cases have their own page at /completed, reached from the home page: exactly the cases the API lists as completed, each with its status instead of a deadline, no sort menu; a case opened from it shows its status and leads back to it', async () => {
  await setLocale(page, 'en');
  const api = await (await fetch(origin + '/api/cases?status=completed&pageSize=48')).json();
  await page.goto(origin + '/'); await page.locator('.completed-callout a').click(); await page.waitForURL(u => new URL(u).pathname === '/completed');
  await page.locator('h1', { hasText: 'Support that has arrived.' }).waitFor();
  if (api.totalItems === 0) { await page.locator('.directory-empty').waitFor(); return 'no completed case in this database: the empty state is shown'; }
  await page.locator('.compact-case').first().waitFor(); await page.waitForLoadState('networkidle');
  const codes = await page.locator('.compact-code').allInnerTexts();
  assert.deepEqual(codes, api.items.slice(0, codes.length).map(c => c.code));
  const statuses = await page.locator('.compact-status').allInnerTexts();
  assert.deepEqual(statuses, api.items.slice(0, codes.length).map(c => c.status === 'delivered' ? 'Support delivered' : 'Closed'));
  assert.equal(await page.getByText('Support by', { exact: false }).count(), 0, 'no deadline on a completed case');
  assert.equal(await page.locator('.directory-controls select').count(), 1, 'category only, no sort menu');
  await page.locator('.compact-link').first().click(); await page.locator('.deadline-pill').waitFor();
  assert.equal(await page.locator('.deadline-pill').innerText(), statuses[0]);
  await page.locator('.back-link').click(); await page.waitForURL(u => new URL(u).pathname === '/completed');
  return `${codes.length} completed case(s) (${codes.join(', ')}), statuses ${statuses.join(', ')}`;
});

// ---------------------------------------------------------------- sign-in destination
await setLocale(page, 'en');
await check('u-signin-returns', ENV, 'Signing in from the header on the giving page comes back to the giving page', async () => {
  psql(DB, 'delete from auth_throttle');
  await page.goto(origin + '/give'); await page.locator('.donation-recipient').waitFor(); await page.locator('.header-account').click();
  await signIn(page, donor.email, donor.password); await page.waitForFunction(() => location.pathname === '/give', null, { timeout: 15000 });
  await page.locator('.header-account').click(); await waitHeading(page, 'My account'); await waitForm(page);
  await page.locator('button.identity-primary', { hasText: /^Sign out$/ }).click(); await page.waitForFunction(() => location.pathname === '/sign-in');
});
const S = await profile(origin); const s = await S.context.newPage();
await check('u-staff-dashboard', ENV, 'Staff land on the dashboard after signing in: gifts waiting, review, record by hand, team, payment methods, staff, account; nothing left "coming later" since milestone 7', async () => {
  psql(DB, 'delete from auth_throttle');
  await s.goto(origin + '/sign-in'); await signIn(s, staff.email, staff.password); await waitHeading(s, 'Verify your identity'); await waitForm(s);
await s.locator('#code').fill(await freshTotp(staff.secret)); await s.locator('.identity-panel form button[type=submit]').click();
  await s.waitForFunction(() => location.pathname === '/admin' && !!document.querySelector('.staff-dashboard h1'), null, { timeout: 15000 });
  // Since 0.13.0 the super administrator's Messages card has a count too: the first is the gifts waiting.
  await s.locator('.staff-count').first().waitFor(); const text = await s.locator('.staff-dashboard').innerText();
  for (const words of ['Review gifts', 'Record a gift by hand', 'Manage the team', 'Manage payment methods', 'Manage staff']) assert.ok(text.includes(words), words);
  assert.ok(!text.includes('Coming later'), 'Coming later');
  const waiting = text.split('\n').find(l => /waiting/.test(l));
  // The staff pages lead back to the dashboard, not to the account page.
  await s.locator('.staff-dashboard a', { hasText: 'Manage the team' }).click(); await s.waitForFunction(() => location.pathname === '/admin/team');
  const back = s.locator('.donation-admin-panel .identity-eyebrow a'); await back.waitFor(); await s.waitForLoadState('networkidle');
  assert.equal(await back.textContent(), 'Dashboard'); assert.equal(await back.getAttribute('href'), '/admin');
  await back.click(); await s.waitForFunction(() => location.pathname === '/admin');
  return waiting + '; the team page leads back to the dashboard';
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
  await s.goto(origin + '/admin/donations/new'); await s.waitForFunction(() => document.querySelectorAll('#methodId option').length >= 3, null, { timeout: 15000 }); // "—" and "Another way" are always there; wait for the named methods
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
await check('u-staff-landing', ENV, 'Staff who sign in from a public page (the home page) land on the dashboard; staff sent to sign in from a staff page they tried to open (a saved link to the review list) come back to it', async () => {
  const L = await profile(origin); const l = await L.context.newPage();
  const mfa = async () => { await waitHeading(l, 'Verify your identity'); await waitForm(l); await l.locator('#code').fill(await freshTotp(staff.secret)); await l.locator('.identity-panel form button[type=submit]').click(); };
  psql(DB, 'delete from auth_throttle');
  await l.goto(origin + '/'); await l.locator('.header-account').click(); await signIn(l, staff.email, staff.password); await mfa();
  await l.waitForFunction(() => location.pathname === '/admin' && !!document.querySelector('.staff-dashboard h1'), null, { timeout: 15000 });
  await l.goto(origin + '/account'); await waitHeading(l, 'My account'); await waitForm(l);
  await l.locator('button.identity-primary', { hasText: /^Sign out$/ }).click(); await l.waitForFunction(() => location.pathname === '/sign-in');
  psql(DB, 'delete from auth_throttle');
  await l.goto(origin + '/admin/donations'); await signIn(l, staff.email, staff.password); await mfa();
  await l.waitForFunction(() => location.pathname === '/admin/donations', null, { timeout: 15000 }); await l.waitForLoadState('networkidle');
  await L.close();
  return 'from the home page: /admin; from /admin/donations: back to /admin/donations';
});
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
