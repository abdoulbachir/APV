// Currencies joint run (env A, dev profile): contract/currencies.md 0.11.0 through the real frontend,
// the real backend and the harness's own mail catcher; the B and M scenarios of
// contract/tests/currency-acceptance.md. The visitor's currency from the browser's settings, the
// rate note, conversions and their rounding; the super administrator's rate screen; gifts in
// dollars, euros and FCFA from the giving form to confirmation, with the rate named and a rate
// that changes in between; what staff, donors and visitors see; the emails. Fictional accounts.
// Run after m5.mjs. Pages open where they are used: a page left at once has its requests cut, which
// WebKit reports as page errors.
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { assert, check, EVIDENCE, psql, profile, closeBrowser, secret, sleep, quiet, staffSignIn, signIn, settle, mailTo, donorByEmail, fcfa } from './lib.mjs';

const ENV = 'A: dev profile, HTTP preview, local mail catcher', origin = 'http://127.0.0.1:4173', api = 'http://127.0.0.1:8080/api', DB = 'apv-m1b-accept-dev';
const devLog = fs.readFileSync(path.join(EVIDENCE, 'backend-dev.log'), 'utf8');
const o = devLog.match(/super_admin\s+(\S+)\s+password:\s+(\S+)\s+authenticator secret:\s+(\S+)/);
const owner = { email: o[1], password: secret('password', o[2]), secret: secret('authenticator secret', o[3]) };
const tag = crypto.randomBytes(3).toString('hex');
const today = new Intl.DateTimeFormat('en-CA', { timeZone: 'America/Chicago' }).format(new Date());
const clear = () => { psql(DB, 'delete from auth_throttle'); psql(DB, 'delete from donation_throttle'); };
const hurry = () => { psql(DB, "update case_email_job set due_at = date_trunc('second', now()) where handled_at is null and abandoned_at is null"); psql(DB, "update gift_email_event set due_at = created_at - interval '1 second' where handled_at is null"); };
const every = []; const open = async opts => { const p = await profile(origin, opts); every.push(p); return p; };
const json = async url => (await fetch(api + url)).json();
const button = (page, text) => page.locator('button', { hasText: text });

// Exact arithmetic, independent of the frontend's: a rate in ten-thousandths, halves go up.
const units = rate => { const [w, f = ''] = String(rate).split('.'); return BigInt(w + f.padEnd(4, '0')); };
const counted = (minor, rate) => Number((BigInt(minor) * units(rate) * 2n + 1000000n) / 2000000n);
const converted = (xof, rate) => Number((BigInt(xof) * 20000n + units(rate)) / (2n * units(rate)));
const rateOf = async code => (await json('/currencies')).currencies.find(c => c.code === code).xofPerUnit;
// "$82.46" / "82,46 $US"; whole: "$500" / "500 $US"; euros: "€75" / "75 €".
const usd = (text, fr = false) => fr ? new RegExp(text.replace('.', ',') + '\\s\\$') : new RegExp('\\$' + text.replace('.', '\\.') + '(?!\\d|\\.\\d)');
const eur = (text, fr = false) => fr ? new RegExp(text.replace('.', ',') + '\\s€') : new RegExp('€' + text.replace('.', '\\.') + '(?!\\d|\\.\\d)');
// FCFA in one word, after the number, everywhere (contract 0.11.1, tests 5.12 and 7.6).
function spelled(text, where) { assert.doesNotMatch(text, /F[ \u00a0\u202f]+CFA/, `"F CFA" in the ${where}`); assert.doesNotMatch(text, /FCFA[ \u00a0\u202f]*[\d+-]/, `FCFA before a number in the ${where}`); }
async function mailWith(address, since, needle, timeout = 150000) {
  const end = Date.now() + timeout;
  while (Date.now() < end) {
    hurry();
    for (const m of await mailTo(address)) if (Date.parse(m.Created) >= since - 1000) {
      const full = await (await fetch(`http://127.0.0.1:58025/api/v1/message/${m.ID}`)).json();
      if (full.Text.includes(needle)) { spelled(full.Text, 'email text'); spelled(full.HTML.replace(/<[^>]*>/g, ' ').replace(/&nbsp;|&#160;/g, ' '), 'email HTML'); return full; }
    }
    await sleep(3000);
  }
  throw new Error(`no email to ${address} containing ${needle}`);
}
/** A report through the giving form; returns the tracking code and the receipt's answer. */
async function give(P, page, { code, method, amount, payer, email = null, since = Date.now() }) {
  clear(); await page.goto(`${origin}/give?case=${code}`); await page.locator('.donation-recipient').waitFor({ timeout: 15000 });
  await page.locator(`input[name=method][value="${method}"]`).check();
  await page.locator('#amount').fill(amount); await page.locator('#payerName').fill(payer);
  if (email) { await page.locator('.identity-check input[type=checkbox]').first().check(); await page.locator('#updatesEmail').fill(email); }
  await page.locator('.identity-panel form button[type=submit]').click(); await page.locator('.donation-tracking').waitFor({ timeout: 15000 });
  const receipt = P.log.responses.filter(r => r.at >= since && r.method === 'POST' && r.path === '/api/donations').at(-1);
  return { tracking: secret('tracking code', (await page.locator('.donation-tracking').innerText()).trim()), receipt: receipt.body };
}
const idOf = payer => psql(DB, `select public_id from donation where payer_name = '${payer}' order by id desc limit 1`);
async function setRate(page, currency, value) {
  await page.goto(origin + '/admin/exchange-rates'); const card = page.locator('.staff-card').filter({ has: page.locator('#rate-' + currency) });
  await card.locator('#rate-' + currency).fill(value); await card.locator('button[type=submit]').click(); await card.locator('.donation-summary').waitFor({ timeout: 15000 });
  await card.locator('.donation-summary .identity-primary').click(); await card.locator('.donation-ok').waitFor({ timeout: 15000 });
}
clear();

// ---------------------------------------------------------------- the development data (2.7)
const methods = (await json('/giving/methods')).methods;
const byCurrency = { USD: methods.find(m => m.currency === 'USD'), EUR: methods.find(m => m.currency === 'EUR'), XOF: methods.find(m => !m.currency) };
await check('m6-dev-data', ENV, 'The development data: USD at 600, EUR at 655.957, and an active method in each currency (test 2.7)', async () => {
  const list = (await json('/currencies')).currencies; assert.deepEqual(list.map(c => c.code), ['XOF', 'USD', 'EUR']);
  assert.equal(list[1].xofPerUnit, '600'); assert.equal(list[2].xofPerUnit, '655.957'); assert.equal(list[0].xofPerUnit, null);
  for (const [k, m] of Object.entries(byCurrency)) assert.ok(m, 'no active method in ' + k);
  return Object.entries(byCurrency).map(([k, m]) => `${k}: ${m.id}`).join(', ');
});

// A published case still collecting, with room under its goal and money to hand over later.
let code = ''; let item = null;
for (const c of (await json('/cases?status=active&pageSize=48')).items) {
  const d = await json('/cases/' + c.code);
  if (d.case.kind === 'case' && d.case.acceptingDonations && d.case.goal && d.case.goal - d.case.received >= 3000 && d.financials.available >= 30000) { code = c.code; item = d.case; break; }
}
assert.ok(code, 'no fixture case still collecting with 30,000 FCFA available');

// ---------------------------------------------------------------- what visitors see (5.1 to 5.4)
await check('m6-default-currency', ENV, 'The default from the browser\'s settings: Niamey FCFA, Paris euros, Chicago dollars; UTC with fr-SN FCFA, with de-DE euros (tests 5.1 to 5.3)', async () => {
  const seen = [];
  for (const [zone, languages, expected] of [['Africa/Niamey', 'en-US', 'XOF'], ['Europe/Paris', 'en-US', 'EUR'], ['America/Chicago', 'en-US', 'USD'], ['UTC', 'fr-SN', 'XOF'], ['UTC', 'de-DE', 'EUR']]) {
    const V = await open({ currency: null, zone, languages }); const v = await V.open('/cases/' + code); await v.locator('h1').waitFor({ timeout: 15000 });
    await v.waitForFunction(x => document.querySelector('header .currency-switch select')?.value === x, expected, { timeout: 15000 });
    if (expected === 'XOF') { await sleep(500); assert.equal(await v.locator('.rate-note').count(), 0); const shown = await v.locator('main').innerText(); assert.match(shown, fcfa(item.goal)); spelled(shown, `${zone} case page`); }
    else await v.locator('.rate-note').waitFor({ timeout: 15000 });
    seen.push(`${zone}/${languages}: ${expected}`); await V.close();
  }
  return seen.join('; ');
});

await check('m6-choice-kept', ENV, 'Euros chosen in a Chicago browser stay chosen after a reload; no request carries the choice (test 5.4)', async () => {
  const V = await open({ currency: null, zone: 'America/Chicago' }); const v = await V.open('/cases/' + code); await v.locator('.rate-note').waitFor({ timeout: 15000 });
  await v.locator('header .currency-switch select').first().selectOption('EUR'); await v.locator('.rate-note', { hasText: '655.957' }).waitFor();
  await v.reload(); await v.locator('.rate-note', { hasText: '655.957' }).waitFor({ timeout: 15000 });
  assert.equal(await v.locator('header .currency-switch select').first().inputValue(), 'EUR');
  assert.equal(await v.evaluate(() => localStorage.getItem('apv-currency')), 'EUR');
  assert.ok(V.log.requests.every(r => !/currency=|EUR/.test(r.url)), 'a request carried the choice');
  assert.match(await v.locator('main').innerText(), eur(String(converted(item.goal, '655.957'))));
});

await check('m6-conversion', ENV, 'The case goal converted at three rates set by the owner: whole dollars, halves up; the bar from FCFA (tests 5.5, 5.6)', async () => {
  const PO = await open(); const po = await PO.open('/sign-in'); clear(); await staffSignIn(po, owner);
  const V = await open({ currency: 'USD' }); const v = await V.open('/cases/' + code); await v.locator('h1').waitFor({ timeout: 15000 });
  const seen = [];
  for (const rate of ['606.35', '606.0606', '603.8647']) {
    await setRate(po, 'USD', rate);
    await v.reload(); await v.locator('.rate-note', { hasText: rate }).waitFor({ timeout: 15000 });
    const shown = converted(item.goal, rate); assert.match(await v.locator('.goal-label').innerText(), usd(String(shown)), `${rate}`); seen.push(`${rate}: $${shown}`);
  }
  // The bar is drawn from FCFA, not from the rounded dollars.
  const width = await v.locator('.funding-received').evaluate(e => parseFloat(e.style.width));
  assert.ok(Math.abs(width - Math.min(100, item.received / item.goal * 100)) < 0.001, `bar ${width}`);
  await setRate(po, 'USD', '600'); await PO.close();
  return seen.join(', ') + `; bar ${width.toFixed(3)} %`;
});

// ---------------------------------------------------------------- the rate screen (1.2, 1.6)
const PO = await open({ currency: 'USD' }); const po = await PO.open('/sign-in'); clear(); await staffSignIn(po, owner);
await check('m6-rate-screen', ENV, 'The owner reaches the rate screen from the dashboard; 600 → 810 says the summary in words and "35 % more", and nothing is sent before "Yes"; 650 is set, shown with its date and audited (tests 1.2, 1.6)', async () => {
  await po.goto(origin + '/admin'); await po.locator('a[href="/admin/exchange-rates"]').click();
  const card = po.locator('.staff-card').filter({ has: po.locator('#rate-USD') }); await card.waitFor({ timeout: 15000 }); assert.match(await card.innerText(), /= 600\sFCFA/); assert.match(await card.textContent(), /1\u00a0\$ = 600\u00a0FCFA/, 'a rate keeps a no-break space before FCFA and after 1');
  const t = Date.now(); await card.locator('#rate-USD').fill('810'); await card.locator('button[type=submit]').click();
  assert.match(await card.locator('.donation-summary').innerText(), /From now on, 1\s\$ counts as 810\sFCFA/);
  assert.match(await card.locator('.donation-summary [role=alert]').innerText(), /35 % more/);
  await card.locator('.donation-summary .donation-secondary').click(); assert.equal(PO.sentPosts(t).filter(r => /exchange-rates/.test(r.path)).length, 0, 'sent before "Yes"');
  const audited = () => Number(psql(DB, "select count(*) from audit_event where event_type = 'exchange_rate.set'"));
  const before = audited(); await setRate(po, 'USD', '650');
  const usdNow = (await json('/currencies')).currencies.find(c => c.code === 'USD'); assert.equal(usdNow.xofPerUnit, '650'); assert.ok(Date.now() - Date.parse(usdNow.setAt) < 120000);
  assert.equal(audited(), before + 1, 'one audit record');
  await setRate(po, 'USD', '600'); return `audited ${before} → ${audited()}`;
});

// ---------------------------------------------------------------- gifts in dollars (2.3, 2.5, 3.1, 3.3, 6.x)
const donorEmail = `donor.${tag}@example.test`; const donorPassword = secret('password', 'Dv6 copper-harbour lantern 4471');
await donorByEmail('http://127.0.0.1:8080', donorEmail, donorPassword, 'Currency Donor ' + tag);
const PD = await open(); const pd = await PD.open('/sign-in'); clear(); await signIn(pd, donorEmail, donorPassword); await settle(pd);
let usdGift = null;
await check('m6-give-usd', ENV, 'A signed-in donor gives $82.46 by the dollar method from the case page: the hint says what the case needs in dollars; the receipt says 8246 in USD; the tracking page shows $82.46 (tests 2.3, 2.5)', async () => {
  const fresh = (await json('/cases/' + code)).case; const left = fresh.goal - fresh.received;
  await pd.goto(`${origin}/give?case=${code}`); await pd.locator('.donation-recipient').waitFor({ timeout: 15000 });
  await pd.locator(`input[name=method][value="${byCurrency.USD.id}"]`).check();
  await pd.waitForFunction(() => /\$\d/.test(document.querySelector('#amount-hint')?.textContent ?? ''), null, { timeout: 15000 });   // once the rates are read
  assert.match(await pd.locator('#amount-hint').innerText(), usd(String(Math.max(1, converted(left, '600')))));
  usdGift = await give(PD, pd, { code, method: byCurrency.USD.id, amount: '82.46', payer: 'USD Payer ' + tag });
  assert.equal(usdGift.receipt.amount, 8246); assert.equal(usdGift.receipt.currency, 'USD');
  await pd.goto(origin + '/track'); await pd.locator('#code').fill(usdGift.tracking); await pd.locator('form button[type=submit]').click();
  await pd.locator('.donation-status').waitFor({ timeout: 15000 }); assert.match(await pd.locator('.donation-status').innerText(), usd('82.46'));
  return `hint for ${left} FCFA left`;
});

await check('m6-rate-changed', ENV, 'The confirmation of a dollar gift shows a summary naming $82.46, the rate and 49,476 FCFA; the rate changed in another tab before "Yes" gives 409 with nothing recorded and a new summary at the new rate (tests 6.3, 3.3)', async () => {
  const before = (await json('/cases/' + code)).financials.externalDonations;
  await po.goto(origin + '/admin/donations/' + idOf('USD Payer ' + tag)); await po.locator('#caseCode').waitFor({ timeout: 15000 });
  assert.match(await po.locator('label[for=confirmedAmount]').innerText(), /US dollars/);
  await po.locator('#caseCode').fill(code); await po.locator('#confirmedAmount').fill('82.46'); await po.locator('#receivedOn').fill(today); await po.locator('#listing').selectOption('as_requested');
  const t = Date.now(); await po.locator('.donation-action button.identity-primary').first().click(); await po.locator('.donation-summary').waitFor({ timeout: 15000 });
  const said = await po.locator('.donation-summary').innerText();
  assert.match(said, /\$82\.46/); assert.match(said, /1\s\$ = 600\sFCFA/); assert.match(said, fcfa(49476)); assert.equal(PO.sentPosts(t).filter(r => /confirm$/.test(r.path)).length, 0);
  const other = await PO.context.newPage(); await setRate(other, 'USD', '610'); await other.close();
  await po.locator('.donation-summary .identity-primary').click(); await po.locator('.donation-summary', { hasText: '610' }).waitFor({ timeout: 15000 });
  assert.match(await po.locator('.donation-summary').innerText(), fcfa(counted(8246, '610')));
  const refused = PO.log.responses.filter(r => r.at >= t && /confirm$/.test(r.path)); assert.deepEqual(refused.map(r => r.status), [409]); assert.equal(refused[0].body.error.code, 'exchange_rate_changed');
  assert.equal((await json('/cases/' + code)).financials.externalDonations, before, 'recorded on a 409');
  await po.locator('.donation-summary .donation-secondary').click();
  const back = await PO.context.newPage(); await setRate(back, 'USD', '600'); await back.close();
  return '409 exchange_rate_changed; the new summary said ' + counted(8246, '610') + ' FCFA';
});

await check('m6-confirm-usd', ENV, 'Confirmed at 600: one donation entry of 49,476 FCFA; the gift keeps counted 49476 and rate 600; staff, tracking page and My gifts show $82.46 "counted as 49,476 FCFA (1 $ = 600 FCFA)" (tests 3.1, 6.2)', async () => {
  const before = (await json('/cases/' + code)).financials.externalDonations;
  const t = Date.now(); await po.locator('.donation-action button.identity-primary').first().click(); await po.locator('.donation-summary').waitFor({ timeout: 15000 });
  const answer = po.waitForResponse(r => r.request().method() === 'POST' && /\/confirm$/.test(new URL(r.url()).pathname));
  await po.locator('.donation-summary .identity-primary').click(); const sent = await answer; await po.locator('.donation-ok').waitFor({ timeout: 15000 });
  assert.equal(PO.log.responses.filter(r => r.at >= t && /confirm$/.test(r.path)).length, 1); assert.equal(sent.status(), 200);
  const confirmed = await sent.json(); assert.equal(confirmed.counted, 49476); assert.equal(confirmed.rate, '600');
  assert.equal((await json('/cases/' + code)).financials.externalDonations, before + 49476);
  const panel = await po.locator('.donation-admin-panel').innerText();
  assert.match(panel, /Counted as/); assert.match(panel, fcfa(49476)); assert.match(panel, /1\s\$ = 600\sFCFA/);
  await pd.goto(origin + '/track'); await pd.locator('#code').fill(usdGift.tracking); await pd.locator('form button[type=submit]').click();
  await pd.locator('.donation-status').waitFor({ timeout: 15000 }); const status = await pd.locator('.donation-status').innerText();
  assert.match(status, usd('82.46')); assert.match(status, fcfa(49476)); assert.match(status, /1\s\$ = 600\sFCFA/);
  await pd.goto(origin + '/account/gifts'); await pd.locator('.account-gift').first().waitFor({ timeout: 15000 });
  const mine = await pd.locator('.account-gift').first().innerText(); assert.match(mine, usd('82.46')); assert.match(mine, fcfa(49476));
});

await check('m6-email-en', ENV, 'The confirmation email of that gift says $82.46, counted as 49,476 FCFA (test 7.1, English)', async () => {
  const m = await mailWith(donorEmail, Date.now() - 300000, '82.46'); assert.match(m.Text, fcfa(49476)); return m.Subject;
});

await check('m6-ledger-eur', ENV, 'For a visitor in euros, the gift\'s ledger entry is converted like any other (€75) and says "$82.46, counted as 49,476 FCFA" (test 5.9)', async () => {
  // The rates arrive after the page: the note says they were read, and the amounts are then converted.
  const V = await open({ currency: 'EUR' }); const v = await V.open('/cases/' + code); await v.locator('.ledger-list').waitFor({ timeout: 15000 }); await v.locator('.rate-note').waitFor({ timeout: 15000 });
  const line = v.locator('.ledger-list li').filter({ hasText: '$82.46' }).first(); const text = await line.innerText();
  assert.match(text, eur(String(converted(49476, '655.957')))); assert.match(text, fcfa(49476));
  const entry = (await json(`/cases/${code}/ledger?pageSize=48`)).items.find(e => e.paid?.currency === 'USD' && e.paid?.amount === 8246);
  assert.ok(entry, 'paid on the public entry'); assert.equal(entry.amount, 49476); return text.replace(/\s+/g, ' ');
});

// ---------------------------------------------------------------- a French guest in dollars; FCFA; euros (2.4, 7.1 fr)
const PF = await open({ locale: 'fr' }); const pf = await PF.open(); const french = `invite.${tag}@example.test`;
await check('m6-email-fr', ENV, 'A French guest\'s dollar gift with an address for updates, confirmed: the email says 82,46 $US, counted as 49 476 FCFA (test 7.1, French)', async () => {
  await give(PF, pf, { code, method: byCurrency.USD.id, amount: '82,46', payer: 'Payeur USD ' + tag, email: french });
  await po.goto(origin + '/admin/donations/' + idOf('Payeur USD ' + tag)); await po.locator('#caseCode').waitFor({ timeout: 15000 });
  await po.locator('#caseCode').fill(code); await po.locator('#confirmedAmount').fill('82.46'); await po.locator('#receivedOn').fill(today); await po.locator('#listing').selectOption('as_requested');
  await po.locator('.donation-action button.identity-primary').first().click(); await po.locator('.donation-summary .identity-primary').click(); await po.locator('.donation-ok').waitFor({ timeout: 15000 });
  const m = await mailWith(french, Date.now() - 300000, '82,46'); assert.match(m.Text, /82,46\s\$US/); assert.match(m.Text, fcfa(49476)); return m.Subject;
});

const fcfaGuest = `fcfa.${tag}@example.test`;
await check('m6-give-fcfa', ENV, 'By the FCFA method the form takes no decimals; 50000 is reported with no currency and shown as FCFA 50,000; confirmed at once without a summary (test 2.4)', async () => {
  clear(); const PG = await open(); const g = await PG.open(`/give?case=${code}`); await g.locator('.donation-recipient').waitFor({ timeout: 15000 });
  await g.locator(`input[name=method][value="${byCurrency.XOF.id}"]`).check(); await g.locator('#amount').fill('50000.5'); await g.locator('#payerName').fill('XOF Payer ' + tag);
  const t = Date.now(); await g.locator('.identity-panel form button[type=submit]').click(); await g.locator('#amount-error').waitFor({ timeout: 15000 });
  assert.equal(PG.sentPosts(t).filter(r => r.path === '/api/donations').length, 0);
  const gift = await give(PG, g, { code, method: byCurrency.XOF.id, amount: '50000', payer: 'XOF Payer ' + tag, email: fcfaGuest });
  assert.equal(gift.receipt.amount, 50000); assert.ok(!('currency' in gift.receipt), 'a currency on an FCFA gift');
  await po.goto(origin + '/admin/donations/' + idOf('XOF Payer ' + tag)); await po.locator('#caseCode').waitFor({ timeout: 15000 });
  assert.match(await po.locator('.donation-admin-panel').innerText(), fcfa(50000));
  await po.locator('#caseCode').fill(code); await po.locator('#confirmedAmount').fill('50000'); await po.locator('#receivedOn').fill(today); await po.locator('#listing').selectOption('as_requested');
  await po.locator('.donation-action button.identity-primary').first().click(); await po.locator('.donation-ok').waitFor({ timeout: 15000 });
  assert.equal(await po.locator('.donation-summary').count(), 0);
});

const twoGifts = `two.${tag}@example.test`;
await check('m6-give-eur', ENV, 'The same guest gives in dollars, then in euros (€100 counted 65,596 FCFA); both confirmed', async () => {
  clear(); const PG = await open(); const g = await PG.open();
  await give(PG, g, { code, method: byCurrency.USD.id, amount: '10', payer: 'Two USD ' + tag, email: twoGifts });
  await give(PG, g, { code, method: byCurrency.EUR.id, amount: '100', payer: 'Two EUR ' + tag, email: twoGifts });
  for (const [payer, amount] of [['Two USD ' + tag, '10'], ['Two EUR ' + tag, '100']]) {
    await po.goto(origin + '/admin/donations/' + idOf(payer)); await po.locator('#caseCode').waitFor({ timeout: 15000 });
    await po.locator('#caseCode').fill(code); await po.locator('#confirmedAmount').fill(amount); await po.locator('#receivedOn').fill(today); await po.locator('#listing').selectOption('as_requested');
    await po.locator('.donation-action button.identity-primary').first().click(); await po.locator('.donation-summary .identity-primary').click(); await po.locator('.donation-ok').waitFor({ timeout: 15000 });
  }
  assert.match(await po.locator('.donation-admin-panel').innerText(), fcfa(65596));
});

// ---------------------------------------------------------------- manual entry; small amounts (3.5, 5.7)
await check('m6-manual-small', ENV, 'Manual entries of 200 and 300 FCFA to the general fund (another way, FCFA, no summary); a visitor in dollars sees "less than $1" and "$1" (test 5.7)', async () => {
  for (const amount of ['200', '300']) {
    await po.goto(origin + '/admin/donations/new'); await po.locator('#caseCode').waitFor({ timeout: 15000 });
    await po.locator('#caseCode').fill('FUND'); await po.locator('#amount').fill(amount); await po.locator('#receivedOn').fill(today);
    await po.locator('#methodId').selectOption('__other'); await po.locator('#methodDescription').fill('cash, in person'); await po.locator('#entryCurrency').selectOption('XOF');
    await po.locator('#payerName').fill('Small Giver ' + tag); await po.locator('#note').fill('Joint run: small amount ' + amount);
    await po.locator('.donation-action button.identity-primary').click(); await po.waitForURL(/\/admin\/donations\/don_/, { timeout: 15000 }); await quiet(po);
  }
  const V = await open({ currency: 'USD' }); const v = await V.open('/fund'); await v.locator('.ledger-list li').first().waitFor({ timeout: 15000 }); await v.locator('.rate-note').waitFor({ timeout: 15000 });
  const [newest, before] = [await v.locator('.ledger-list li').nth(0).innerText(), await v.locator('.ledger-list li').nth(1).innerText()];
  assert.match(newest, /\$1\b/); assert.ok(!/less than/.test(newest), newest); assert.match(before, /less than \$1/);
});

await check('m6-manual-eur', ENV, 'A manual entry "cash, in person" in euros: €100 with a summary naming 655.957 and 65,596 FCFA; recorded with expectedRate (test 3.5)', async () => {
  await po.goto(origin + '/admin/donations/new'); await po.locator('#caseCode').waitFor({ timeout: 15000 });
  await po.locator('#caseCode').fill('FUND'); await po.locator('#receivedOn').fill(today);
  await po.locator('#methodId').selectOption('__other'); await po.locator('#methodDescription').fill('cash, in person'); await po.locator('#entryCurrency').selectOption('EUR');
  await po.locator('#amount').fill('100'); await po.locator('#payerName').fill('Euro Giver ' + tag); await po.locator('#note').fill('Joint run: euros in person');
  const t = Date.now(); await po.locator('.donation-action button.identity-primary').click(); await po.locator('.donation-summary').waitFor({ timeout: 15000 });
  const said = await po.locator('.donation-summary').innerText(); assert.match(said, /655\.957/); assert.match(said, fcfa(65596));
  const answer = po.waitForResponse(r => r.request().method() === 'POST' && new URL(r.url()).pathname === '/api/admin/donations');
  await po.locator('.donation-summary .identity-primary').click(); const made = await answer; const body = await made.json();
  await po.waitForURL(/\/admin\/donations\/don_/, { timeout: 15000 }); await quiet(po);
  assert.equal(made.status(), 201); assert.equal(body.counted, 65596); assert.equal(body.currency, 'EUR'); assert.equal(body.rate, '655.957');
  assert.equal(PO.log.requests.filter(r => r.at >= t && r.method === 'POST' && r.path === '/api/admin/donations').length, 1);
});

// ---------------------------------------------------------------- staff screens in FCFA (6.1)
await check('m6-staff-fcfa', ENV, 'With the switch on dollars, the money page, the case editor and the review list keep case money in FCFA (test 6.1)', async () => {
  // Only once the rates are read would dollars show, if a staff page converted.
  const read = po.waitForResponse(r => new URL(r.url()).pathname === '/api/currencies' && r.status() === 200);
  await po.goto(`${origin}/admin/cases/${code}/money`); await read; await po.locator('.money-totals').waitFor({ timeout: 15000 }); await sleep(500);
  const totals = await po.locator('.money-totals').innerText(); assert.match(totals, /FCFA/); assert.ok(!/\$/.test(totals), 'dollars on the money page');
  await po.goto(`${origin}/admin/cases/${code}`); await po.locator('[name=goal]').waitFor({ timeout: 15000 });
  assert.equal(await po.locator('[name=goal]').inputValue(), String((await json('/cases/' + code)).case.goal));
  await po.goto(origin + '/admin/donations?status=confirmed'); await po.locator('.donation-list').waitFor({ timeout: 15000 });
  assert.match(await po.locator('.donation-list').innerText(), fcfa(50000));
});

// ---------------------------------------------------------------- the rate note (5.8)
await check('m6-rate-note', ENV, 'The rate note appears once per page, with the rate and its date, in English and French (test 5.8)', async () => {
  const seen = [];
  for (const [locale, currency, rate] of [['en', 'USD', '600'], ['fr', 'EUR', '655,957']]) {
    const V = await open({ locale, currency }); const v = await V.open();
    for (const page of ['/', '/cases', '/cases/' + code, '/fund']) {
      await v.goto(origin + page); await v.locator('.rate-note').first().waitFor({ timeout: 15000 }); await sleep(300);
      assert.equal(await v.locator('.rate-note').count(), 1, `${locale} ${page}`); const note = await v.locator('.rate-note').innerText();
      assert.ok(note.includes(rate), note); assert.match(note, /20\d\d/); seen.push(`${locale} ${page}`);
    }
  }
  return seen.length + ' pages';
});

// ---------------------------------------------------------------- help delivered (7.2 to 7.4)
await check('m6-help-delivered', ENV, '"Help delivered": the dollar donor reads the FCFA amount and about the same in dollars; the FCFA donor the FCFA amount only; the donor whose latest gift is in euros, about that in euros; "Your gifts" in each donor\'s own currencies with the FCFA in brackets, in English and French (tests 7.2 to 7.5)', async () => {
  await po.goto(`${origin}/admin/cases/${code}/money`); await po.locator('.money-totals').waitFor({ timeout: 15000 });
  const form = po.locator('form').filter({ has: po.locator('select[name=method]') });
  await form.locator('[name=amount]').fill('30000'); await form.locator('[name=deliveredOn]').fill(today); await form.locator('button[type=submit]').click();
  await po.locator('.money-confirm .identity-primary').click(); await form.locator('.donation-ok').waitFor({ timeout: 15000 });
  await po.goto(`${origin}/admin/cases/${code}`); await po.locator('[name="handover.en"]').waitFor({ timeout: 15000 });
  await po.locator('[name="handover.en"]').fill('The help was handed over today. ' + tag);
  const since = Date.now(); await button(po, 'Mark the help as delivered').last().click(); await po.locator('.donation-ok', { hasText: 'Marked as delivered.' }).waitFor({ timeout: 15000 });
  const delivered = (await json('/cases/' + code)).financials.delivered;
  const toDollar = await mailWith(donorEmail, since, 'handed over'); const toFcfa = await mailWith(fcfaGuest, since, 'handed over'); const toEuro = await mailWith(twoGifts, since, 'handed over');
  assert.match(toDollar.Text, fcfa(delivered)); assert.match(toDollar.Text, usd(converted(delivered, '600').toLocaleString('en-US')));
  assert.match(toFcfa.Text, fcfa(delivered)); assert.ok(!/\$|€/.test(toFcfa.Text.split('\n').find(l => fcfa(delivered).test(l)) ?? ''), 'another currency for the FCFA donor');
  assert.match(toEuro.Text, eur(converted(delivered, '655.957').toLocaleString('en-US')));
  // "Your gifts" (CU 8, 0.11.1): what each paid that stands, in its own currencies in the order XOF, USD, EUR, then the FCFA in brackets.
  const yours = (m, label) => { const at = m.Text.indexOf(label); assert.ok(at >= 0, `no "${label}" in ${m.Subject}`); return m.Text.slice(at, at + 160).split('\n').slice(0, 2).join(' '); };
  const dollar = yours(toDollar, 'Your gifts'); assert.match(dollar, /Your gifts:?\s*\$82\.46\s*\(/); assert.match(dollar, fcfa(49476));
  const only = yours(toFcfa, 'Your gifts'); assert.match(only, new RegExp('Your gifts:?\\s*' + fcfa(50000).source + '(?!\\s*\\()'));
  const two = yours(toEuro, 'Your gifts'); assert.match(two, /\$10(\.00)?\s+and\s+€100(\.00)?\s*\(/); assert.match(two, fcfa(counted(1000, '600') + counted(10000, '655.957')));
  const toFrench = await mailWith(french, since, 'Vos dons'); const vos = yours(toFrench, 'Vos dons'); assert.match(vos, /82,46\s\$US\s*\(/); assert.match(vos, fcfa(49476));
  return `${delivered} FCFA delivered; ${dollar.slice(0, 60)} | ${two.slice(0, 70)} | ${vos.slice(0, 60)}`;
});

// ---------------------------------------------------------------- rates that cannot be read (1.10)
await check('m6-rates-unread', ENV, 'With the rates\' own counter spent, a visitor in dollars sees FCFA and a sentence, with no error; once it allows again, the next page shows dollars (test 1.10)', async () => {
  // The counter counts by clock minute (600 a minute): reads that run across the start of a minute
  // are split between two counts and may stay under 600 in each. Start them early in a minute.
  if (new Date().getSeconds() > 40) await sleep((60 - new Date().getSeconds()) * 1000 + 500);
  let refused = 0; for (let i = 0; i < 700 && refused === 0; i++) if ((await fetch(api + '/currencies')).status === 429) refused = i + 1;
  assert.ok(refused > 0, 'the counter never refused');
  const V = await open({ currency: 'USD' }); const v = await V.open('/cases/' + code);
  await v.locator('.rate-note', { hasText: 'could not be read' }).waitFor({ timeout: 15000 }); assert.match(await v.locator('.goal-label').innerText(), /FCFA/);
  assert.deepEqual(V.log.pageErrors, []);
  const end = Date.now() + 90000; while (Date.now() < end && (await fetch(api + '/currencies')).status === 429) await sleep(5000);
  await v.locator('header a[href="/cases"]:visible').first().click(); await v.locator('.rate-note', { hasText: '600' }).waitFor({ timeout: 15000 });
  return `refused after ${refused} reads`;
});

await check('m6-no-rate', ENV, 'With no dollar rate, a visitor in dollars sees FCFA with no note and the dollar method is not offered; the owner then sets 600 again from "no rate yet" (tests 5.10, 2.2)', async () => {
  // Rates are never edited or deleted; on this disposable database the table is emptied and the euro's row put back as the migration writes it.
  psql(DB, 'truncate exchange_rate'); psql(DB, "insert into exchange_rate (currency, xof_per_unit, set_at, set_by) values ('EUR', 655.957, date_trunc('second', now()), 'migration')");
  assert.equal(await rateOf('USD'), null); assert.equal(await rateOf('EUR'), '655.957');
  assert.ok(!(await json('/giving/methods')).methods.some(m => m.currency === 'USD'), 'the dollar method is offered without a rate');
  const V = await open({ currency: 'USD' }); const v = await V.open('/cases/' + code); await v.locator('.goal-label').waitFor({ timeout: 15000 }); await sleep(1000);
  const goal = await v.locator('.goal-label').innerText(); assert.match(goal, fcfa(item.goal)); assert.ok(!goal.includes('$'), goal);
  assert.equal(await v.locator('.rate-note').count(), 0);
  await po.goto(origin + '/admin/exchange-rates'); const card = po.locator('.staff-card').filter({ has: po.locator('#rate-USD') });
  await card.waitFor({ timeout: 15000 }); assert.match(await card.innerText(), /No rate yet/);
  await setRate(po, 'USD', '600'); assert.equal(await rateOf('USD'), '600');
  assert.notEqual(psql(DB, "select count(*) from audit_event where event_type = 'exchange_rate.set' and details->>'currency' = 'USD' and details->>'previous' = 'none'"), '0', 'the previous rate recorded as none');
});

await check('m6-clean', ENV, 'Across every browser of the run: no content-policy violation, no request to another origin, no page error', async () => {
  for (const p of every) { assert.deepEqual(p.log.violations, []); assert.deepEqual(p.log.external, []); assert.deepEqual(p.log.pageErrors, []); }
  return `${every.length} browsers`;
});

fs.writeFileSync(path.join(EVIDENCE, 'm6-refusals.json'), JSON.stringify(every.flatMap(p => p.log.responses.filter(r => r.status >= 400).map(r => ({ method: r.method, path: r.path, status: r.status, error: r.body?.error ?? null }))), null, 1));
await closeBrowser();
