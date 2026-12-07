// Super administration joint run (contract 0.12.0, contract/super-administration.md): the B and M
// scenarios of contract/tests/super-admin-acceptance.md through the real frontend, the real backend
// and the harness's own mail catcher. Environment A (dev profile, email on): the re-check and its
// refusals, the payment-method screens from creation to deactivation, a stale publication from a
// second session, the staff screens from adding an administrator to recovering their access, lost
// answers, the emails, and every link searched for where it must not be. Environment B (production
// rules, email off): the screens offer no change. Fictional accounts only. Run last, after t1.mjs:
// it reorders the methods and adds one.
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { assert, check, EVIDENCE, psql, profile, closeBrowser, secret, findSecrets, sleep, signIn, settle, waitHeading, waitForm, fill, submit, reachAccount, pathOf, totpAt, wrongTotp, freshTotp, operator, mailTo, mailMessage, waitMail, linkIn } from './lib.mjs';

const ENV = 'A: dev profile, HTTP preview, local mail catcher', origin = 'http://127.0.0.1:4173', DB = 'apv-m1b-accept-dev';
const ENV_B = 'B: production rules, HTTPS, email off', originB = 'https://localhost:8443';
const logFile = path.join(EVIDENCE, 'backend-dev.log'); const logStart = fs.statSync(logFile).size;
const devLog = fs.readFileSync(logFile, 'utf8');
const o = devLog.match(/super_admin\s+(\S+)\s+password:\s+(\S+)\s+authenticator secret:\s+(\S+)/);
const owner = { email: o[1], name: 'Dev Owner', password: secret('password', o[2]), secret: secret('authenticator secret', o[3]) };
const a = devLog.match(/\badmin\s+(\S+)\s+password:\s+(\S+)\s+authenticator secret:\s+(\S+)/);
const admin = { email: a[1], password: secret('password', a[2]), secret: secret('authenticator secret', a[3]) };
const tag = crypto.randomBytes(3).toString('hex'); const started = Date.now();
const clear = () => { psql(DB, 'delete from auth_throttle'); psql(DB, 'delete from donation_throttle'); };
const every = []; const open = async opts => { const p = await profile(origin, opts); every.push(p); return p; };
const exact = text => new RegExp('^\\s*' + text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&') + '\\s*$');
const card = (page, title) => page.locator('.staff-card').filter({ has: page.locator('h2', { hasText: exact(title) }) });
const person = (page, name) => page.locator('ul.sa-people > li').filter({ has: page.locator('h2', { hasText: exact(name) }) });
const dayIn = (zone, offsetDays = 0) => new Intl.DateTimeFormat('en-CA', { timeZone: zone }).format(new Date(Date.now() + offsetDays * 86400000));

// One code per time step and account: the current step, or the next one, which the server also
// accepts (one step either side). Every sign-in and change of this script draws from here. The
// scripts before this one may have used the step current when it starts, never a later one.
const lastStep = new Map(); const startStep = Math.floor(Date.now() / 30000);
async function code(account) {
  for (;;) {
    const now = Math.floor(Date.now() / 30000); const step = Math.max((lastStep.get(account.email) ?? startStep) + 1, now);
    if (step <= now + 1) { lastStep.set(account.email, step); return totpAt(account.secret, step * 30); }
    await sleep(500);
  }
}
async function staffIn(page, account) {
  clear(); await page.goto(origin + '/sign-in'); await signIn(page, account.email, account.password); await waitHeading(page, 'Verify your identity'); await waitForm(page);
  await fill(page, { code: await code(account) }); await submit(page); await reachAccount(page);
}
/** Fills the re-check of this card and confirms; returns the code typed. */
async function confirmIn(scope, account, { password = account.password, value = null } = {}) {
  const form = scope.locator('.sa-recheck'); await form.waitFor({ timeout: 15000 });
  const typed = value ?? await code(account); clear();
  await form.locator('input[name=currentPassword]').fill(password); await form.locator('input[name=code]').fill(typed);
  await form.locator('button[type=submit]').click();
  return typed;
}
/** The answers to POST `apiPath` since `since`, as [status, error code], once `n` have arrived. */
async function answered(P, since, apiPath, n = 1, timeout = 20000) {
  const end = Date.now() + timeout;
  for (;;) {
    const found = P.log.responses.filter(r => r.at >= since && r.method === 'POST' && r.path === '/api' + apiPath);
    if (found.length >= n) { await sleep(500); return found.map(r => [r.status, r.body?.error?.code ?? null]); }
    if (Date.now() > end) throw new Error(`no answer to POST ${apiPath} (${P.log.responses.filter(r => r.at >= since && r.method === 'POST').map(r => r.path + ' ' + r.status).join(', ')})`);
    await sleep(200);
  }
}
const bodyOf = (P, since, apiPath) => P.log.responses.filter(r => r.at >= since && r.method === 'POST' && r.path === '/api' + apiPath).at(-1)?.body;
/** The page's next POST to this path is processed by the server; its answer never reaches the page. */
async function loseOnce(P, apiPath) {
  const lost = { done: false, status: null, body: null, sent: null };
  await P.context.route('**/api' + apiPath, async route => {
    if (lost.done || route.request().method() !== 'POST') return route.fallback();
    lost.done = true; lost.sent = JSON.parse(route.request().postData());
    const answer = await route.fetch(); lost.status = answer.status(); lost.body = await answer.json().catch(() => null);
    await route.abort('connectionreset');
  });
  lost.stop = () => P.context.unroute('**/api' + apiPath);
  return lost;
}
/** The same request sent again from the page, with its session and token. */
const resend = (page, apiPath, body) => page.evaluate(async ({ apiPath, body }) => {
  const token = (await (await fetch('/api/auth/csrf')).json()).token;
  const r = await fetch('/api' + apiPath, { method: 'POST', headers: { 'Content-Type': 'application/json', 'X-CSRF-TOKEN': token }, body: JSON.stringify(body) });
  return [r.status, (await r.json().catch(() => null))?.error?.code ?? null];
}, { apiPath, body });
const read = (page, apiPath) => page.evaluate(async p => { const r = await fetch('/api' + p); return { status: r.status, cache: r.headers.get('cache-control'), body: await r.json().catch(() => null) }; }, apiPath);
const stored = page => page.evaluate(() => JSON.stringify({ ...localStorage }) + JSON.stringify({ ...sessionStorage }) + document.cookie);
const linkShown = async page => { const text = (await page.locator('.sa-link code').innerText()).trim(); secret('staff link', text); secret('staff link token', text.split('#')[1]); return text; };

// The emails each change must send to the owner (5.1, 5.5), checked together at the end.
const expected = [];
const SUBJECTS = /Payment method|recipient details|offered to donors|no longer offered|reordered|^Currency of|Administrator added|activation link for|^Password reset for|^Access recovery for|record help handed over|can now sign in|account (enabled|disabled)/;

// Emails queued before this script (the development data's own set-up, earlier scripts) are let
// out first and left out of the count.
for (let i = 0; i < 60 && psql(DB, 'select count(*) from email_outbox where sent_at is null and abandoned_at is null') !== '0'; i++) await sleep(2000);
const earlier = new Set((await mailTo(owner.email)).map(m => m.ID));
const ownersNew = async () => (await mailTo(owner.email)).filter(m => !earlier.has(m.ID) && Date.parse(m.Created) >= started - 1000 && SUBJECTS.test(m.Subject));

// ---------------------------------------------------------------- dashboard and reads (7.1, 2.2, 3.1)
const PO = await open(); const po = await PO.open(); await staffIn(po, owner);
await check('m7-dashboard', ENV, 'The owner\'s dashboard has the "Payment methods" and "Staff" cards and /me lists both permissions; an administrator has neither card, neither permission, and the staff screen says so (tests 7.1, 2.2)', async () => {
  await po.goto(origin + '/admin'); await po.locator('a[href="/admin/payment-methods"]').waitFor({ timeout: 15000 }); assert.equal(await po.locator('a[href="/admin/staff"]').count(), 1);
  const me = (await read(po, '/me')).body; assert.ok(me.permissions.includes('payment_methods.manage') && me.permissions.includes('staff.manage'), me.permissions.join(','));
  const PA = await open(); const pa = await PA.open(); await staffIn(pa, admin);
  await pa.goto(origin + '/admin'); await pa.locator('.staff-dashboard h1').waitFor({ timeout: 15000 }); await sleep(500);
  assert.equal(await pa.locator('a[href="/admin/payment-methods"], a[href="/admin/staff"]').count(), 0);
  const adminMe = (await read(pa, '/me')).body; assert.ok(!adminMe.permissions.includes('payment_methods.manage') && !adminMe.permissions.includes('staff.manage'));
  await pa.goto(origin + '/admin/staff'); await pa.locator('main [role=alert]', { hasText: 'Only the super administrator' }).waitFor({ timeout: 15000 });
  assert.equal(PA.log.responses.filter(r => r.path.startsWith('/api/admin/staff')).length, 0, 'the screen read the staff list for an administrator');
  await PA.close();
});

let methodsBefore = [];
await check('m7-method-list', ENV, 'The list: every method by position, active or not, with its currency; exactly the methods no gift names can change currency, and the screen offers no change for the others; no history in the list; no-store (test 3.1)', async () => {
  await po.goto(origin + '/admin/payment-methods'); await po.locator('table.sa-table tbody tr').first().waitFor({ timeout: 15000 });
  const list = PO.log.responses.filter(r => r.method === 'GET' && r.path === '/api/admin/payment-methods').at(-1);
  assert.equal(list.status, 200); assert.equal(list.headers['cache-control'], 'no-store');
  methodsBefore = list.body.methods; const ids = methodsBefore.map(m => m.id);
  assert.deepEqual(methodsBefore.map(m => m.position), ids.map((_, i) => i + 1));
  assert.equal(Number(psql(DB, 'select count(*) from payment_method')), ids.length, 'every method');
  for (const m of methodsBefore) { assert.ok(['XOF', 'USD', 'EUR'].includes(m.currency), m.id + ' currency'); assert.equal(m.history, undefined, m.id + ' history in the list'); }
  const named = psql(DB, 'select distinct payment_method_id from donation where payment_method_id is not null').split('\n').filter(Boolean);
  for (const m of methodsBefore) assert.equal(m.currencyChangeable, !named.includes(m.id), m.id + ' currencyChangeable');
  const rows = await po.locator('table.sa-table tbody tr td:nth-child(2)').allInnerTexts(); assert.deepEqual(rows.map(r => r.trim()), ids);
  const fixed = methodsBefore.find(m => !m.currencyChangeable);
  if (fixed) { await po.goto(origin + '/admin/payment-methods/' + fixed.id); await card(po, 'Currency').locator('.sa-hint').waitFor({ timeout: 15000 }); assert.equal(await card(po, 'Currency').locator('button').count(), 0, 'a currency change offered for ' + fixed.id); }
  return ids.join(', ') + `; named by gifts: ${named.join(', ') || 'none'}`;
});

// ---------------------------------------------------------------- the re-check (1.2, 1.3, 1.4, 7.3)
const publicBefore = (await read(po, '/giving/methods')).body.methods.map(m => m.id);
const refusedBefore = Number(psql(DB, "select count(*) from audit_event where event_type = 'reauth.refused'"));
let held = '';
await check('m7-recheck-refusals', ENV, 'Creating wave_money: a wrong password with a right code, then a wrong code, each 401 with the form kept and emptied, nothing created, still signed in; the same right code then works (tests 1.2, 1.3, 7.3)', async () => {
  await po.goto(origin + '/admin/payment-methods'); const add = card(po, 'Add a payment method'); await add.locator('.sa-flow > button').click();
  await add.locator('#method-new-id').fill('wave_money'); await add.locator('#method-new-en').fill('Wave'); await add.locator('#method-new-fr').fill('Wave');
  await add.locator('form button[type=submit]').click();
  assert.match(await add.locator('.sa-recheck').innerText(), /A recovery code doesn’t work here/);
  held = await code(owner); let t = Date.now();
  await confirmIn(add, owner, { password: 'Not the owner password 0000', value: held });
  assert.deepEqual(await answered(PO, t, '/admin/payment-methods'), [[401, 'invalid_credentials']]);
  await add.locator('.sa-recheck [role=alert]', { hasText: 'The password is not right' }).waitFor();
  assert.equal(await add.locator('input[name=currentPassword]').inputValue(), '', 'the password kept after the answer');
  assert.equal((await read(po, '/me')).status, 200, 'signed out by a wrong password');
  t = Date.now(); await confirmIn(add, owner, { value: wrongTotp(owner.secret) });
  assert.deepEqual(await answered(PO, t, '/admin/payment-methods'), [[401, 'mfa_code_invalid']]);
  assert.match(await add.locator('.sa-recheck small').innerText(), /Wait for a new code/);
  assert.equal(psql(DB, "select count(*) from payment_method where id = 'wave_money'"), '0');
  t = Date.now(); await confirmIn(add, owner, { value: held });
  assert.deepEqual(await answered(PO, t, '/admin/payment-methods'), [[201, null]]); await add.locator('.donation-ok').waitFor();
  expected.push('Payment method Wave created');
  assert.ok(!(await stored(po)).includes(owner.password), 'the password kept in the browser');
  const refused = psql(DB, `select details::text from audit_event where event_type = 'reauth.refused' order by id desc limit 2`).split('\n');
  assert.equal(Number(psql(DB, "select count(*) from audit_event where event_type = 'reauth.refused'")), refusedBefore + 2, 'two reauth.refused records');
  return 'refusals audited: ' + refused.join(' ; ');
});

await check('m7-create', ENV, 'wave_money is created inactive, in FCFA, last, without details; the public list is unchanged (test 3.2)', async () => {
  await po.locator('table.sa-table tbody tr', { hasText: 'wave_money' }).waitFor({ timeout: 15000 });
  const m = (await read(po, '/admin/payment-methods/wave_money')).body;
  assert.deepEqual({ active: m.active, currency: m.currency, position: m.position, current: m.current, changeable: m.currencyChangeable }, { active: false, currency: 'XOF', position: methodsBefore.length + 1, current: null, changeable: true });
  assert.deepEqual((await read(po, '/giving/methods')).body.methods.map(x => x.id), publicBefore);
});

let order = [];
await check('m7-order', ENV, 'The order reversed on the screen: the code already used is refused (401), the next one applies; positions 1, 2, 3…; the giving page lists the methods in that order (tests 1.3, 1.4, 3.5)', async () => {
  await po.goto(origin + '/admin/payment-methods'); const box = card(po, 'Change the order'); await box.locator('.sa-flow > button').click();
  const items = box.locator('.sa-order li'); await items.first().waitFor(); const n = await items.count();
  for (let k = 0; k < n - 1; k++) for (let j = n - 1; j > k; j--) await items.nth(j).locator('button').first().click();
  await box.locator('.sa-flow > .sa-form > div > button.identity-primary').click();
  let t = Date.now(); await confirmIn(box, owner, { value: held });
  assert.deepEqual(await answered(PO, t, '/admin/payment-method-order'), [[401, 'mfa_code_invalid']], 'a used code');
  t = Date.now(); await confirmIn(box, owner);
  assert.deepEqual(await answered(PO, t, '/admin/payment-method-order'), [[200, null]]); await box.locator('.donation-ok').waitFor();
  expected.push('Payment methods reordered');
  order = [...methodsBefore.map(m => m.id), 'wave_money'].reverse();
  const now = (await read(po, '/admin/payment-methods')).body.methods; assert.deepEqual(now.map(m => m.id), order); assert.deepEqual(now.map(m => m.position), order.map((_, i) => i + 1));
  assert.deepEqual((await read(po, '/giving/methods')).body.methods.map(m => m.id), order.filter(id => publicBefore.includes(id)));
  return order.join(', ');
});

await check('m7-currency', ENV, 'wave_money set to euros on its page (test 3.7)', async () => {
  await po.goto(origin + '/admin/payment-methods/wave_money'); const box = card(po, 'Currency'); await box.locator('.sa-flow > button').click({ timeout: 15000 });
  await box.locator('#method-currency').selectOption('EUR'); await box.locator('form button[type=submit]').click();
  const t = Date.now(); await confirmIn(box, owner);
  assert.deepEqual(await answered(PO, t, '/admin/payment-methods/wave_money/currency'), [[200, null]]); await box.locator('.donation-ok').waitFor();
  expected.push('Currency of Wave changed');
  assert.match(await box.innerText(), /Euros/);
});

// ---------------------------------------------------------------- recipient details (3.8, 3.9, 3.10, 7.2)
const details = page => card(page, 'Recipient details now');
/** Opens "Publish new details" and goes through the three looks up to the re-check. */
async function prepare(page, { instructions, value, extra = null }) {
  const box = details(page); await box.locator('.sa-flow > button').click({ timeout: 15000 });
  await box.locator('#details-en').fill(instructions); await box.locator('#details-fr').fill(instructions.replace('Send', 'Envoyez'));
  await box.locator('#details-0-en').fill('Wave number'); await box.locator('#details-0-fr').fill('Numéro Wave'); await box.locator('#details-0-value').fill(value);
  if (extra) {
    if (await box.locator('#details-1-value').count() === 0) await box.locator('button', { hasText: 'Add a field' }).click();
    await box.locator('#details-1-en').fill('Page'); await box.locator('#details-1-fr').fill('Page'); await box.locator('#details-1-value').fill(extra); await box.locator('#details-1-format').selectOption('link');
  }
  await box.locator('.sa-steps button[type=submit]').click(); await box.locator('.sa-compare').waitFor();
  const compared = await box.locator('.sa-compare').innerText();
  await box.locator('.sa-steps .identity-primary').click(); await box.locator('.donation-recipient').first().waitFor();
  const previewed = await box.locator('.sa-steps').innerText();
  await box.locator('.sa-steps .identity-primary').click(); await box.locator('#details-confirm-id').fill('wave_money'); await box.locator('.sa-steps button[type=submit]').click();
  await box.locator('.sa-recheck').waitFor();
  return { box, compared, previewed };
}
const revisions = () => Number(psql(DB, "select count(*) from payment_method_details d join payment_method m on m.id = d.method_id where m.id = 'wave_money'"));
await check('m7-publish', ENV, 'Details published on the screen: new beside current, then as donors see them, then the identifier, then the re-check, sent once; revision 1, then 2 superseding it at its publication time, by the owner (tests 3.8, 3.9, 7.2)', async () => {
  await po.goto(origin + '/admin/payment-methods/wave_money');
  let t = Date.now(); let step = await prepare(po, { instructions: 'Send the gift to this fictional Wave number, then report it here.', value: '+227 90 11 22 01' });
  assert.match(step.compared, /\+227 90 11 22 01/); assert.match(step.previewed, /Envoyez the gift to this fictional Wave number/, 'the French text previewed');
  assert.equal(PO.sentPosts(t).filter(r => r.path.endsWith('/details')).length, 0, 'sent before the re-check');
  await confirmIn(step.box, owner); assert.deepEqual(await answered(PO, t, '/admin/payment-methods/wave_money/details'), [[201, null]]); await step.box.locator('.donation-ok').waitFor();
  expected.push('New recipient details for Wave');
  const first = (await read(po, '/admin/payment-methods/wave_money')).body;
  assert.deepEqual({ revision: first.current.revision, by: first.current.publishedBy, history: first.history.length }, { revision: 1, by: owner.name, history: 1 });
  t = Date.now(); step = await prepare(po, { instructions: 'Send the gift to this fictional Wave number, then report it here.', value: '+227 90 11 22 02', extra: 'https://pay.example.test/wave' });
  assert.match(step.compared, /\+227 90 11 22 01[\s\S]*\+227 90 11 22 02|\+227 90 11 22 02[\s\S]*\+227 90 11 22 01/, 'the current and the new side by side');
  await confirmIn(step.box, owner); assert.deepEqual(await answered(PO, t, '/admin/payment-methods/wave_money/details'), [[201, null]]); await step.box.locator('.donation-ok').waitFor();
  expected.push('New recipient details for Wave');
  const second = (await read(po, '/admin/payment-methods/wave_money')).body; const old = second.history.find(v => v.revision === 1);
  assert.equal(second.current.revision, 2); assert.equal(old.supersededAt, second.current.publishedAt);
  assert.equal(PO.sentPosts(t).filter(r => r.path.endsWith('/details')).length, 1, 'sent once');
  await card(po, 'Earlier versions').locator('li', { hasText: '+227 90 11 22 01' }).waitFor();
});

await check('m7-stale', ENV, 'A second session of the owner, ready to publish from revision 2, confirms after the first published revision 3: 409 payment_details_stale, nothing published, the screen shows revision 3 and starts again from it (test 3.10)', async () => {
  const PS = await open(); const ps = await PS.open(); await staffIn(ps, owner); await ps.goto(origin + '/admin/payment-methods/wave_money');
  const late = await prepare(ps, { instructions: 'Send the gift to this fictional Wave number (second session).', value: '+227 90 11 22 99' });
  await po.goto(origin + '/admin/payment-methods/wave_money');
  let t = Date.now(); const step = await prepare(po, { instructions: 'Send the gift to this fictional Wave number, then report it here.', value: '+227 90 11 22 03' });
  await confirmIn(step.box, owner); assert.deepEqual(await answered(PO, t, '/admin/payment-methods/wave_money/details'), [[201, null]]);
  expected.push('New recipient details for Wave');
  const count = revisions(); t = Date.now();
  await confirmIn(late.box, owner); assert.deepEqual(await answered(PS, t, '/admin/payment-methods/wave_money/details'), [[409, 'payment_details_stale']]);
  await details(ps).locator('.sa-flow > [role=alert]', { hasText: 'Someone published other details meanwhile' }).waitFor();
  await details(ps).locator('.sa-details', { hasText: '+227 90 11 22 03' }).first().waitFor({ timeout: 15000 });
  assert.equal(revisions(), count, 'published anyway');
  await details(ps).locator('.sa-flow > button').click(); assert.equal(await details(ps).locator('#details-0-value').inputValue(), '+227 90 11 22 03', 'starts again from revision 2');
  await PS.close();
});

// ---------------------------------------------------------------- activation, a gift, names (3.13, 3.4, 3.7)
const zone = 'Africa/Niamey';
await check('m7-activate', ENV, 'Activated with an attestation (who, when, what): stored and shown; the giving page now offers it in its place (tests 3.13 in dev, 5.3)', async () => {
  await po.goto(origin + '/admin/payment-methods/wave_money'); await po.locator('h1').waitFor({ timeout: 15000 });
  const box = card(po, 'Offered to donors'); await box.locator('.sa-flow > button', { hasText: 'Activate' }).click();
  await box.locator('#attest-by').fill('Fictional Checker'); await box.locator('#attest-on').fill(dayIn(zone, 1)); await box.locator('#attest-notes').fill('Fictional provider terms read: personal transfers allowed.');
  // Since 0.13.0 (M8A O3) the attestation shows its own error on its field, not one alert for the form.
  let t = Date.now(); await box.locator('form button[type=submit]').click(); await box.locator('#attest-on-error').waitFor();
  assert.equal(PO.sentPosts(t).length, 0, 'tomorrow sent');
  await box.locator('#attest-on').fill(dayIn(zone, -1)); await box.locator('form button[type=submit]').click();
  t = Date.now(); await confirmIn(box, owner); assert.deepEqual(await answered(PO, t, '/admin/payment-methods/wave_money/activate'), [[200, null]]); await box.locator('.donation-ok').waitFor();
  expected.push('Wave offered to donors');
  const m = (await read(po, '/admin/payment-methods/wave_money')).body;
  assert.deepEqual(m.attestation, { checkedBy: 'Fictional Checker', checkedOn: dayIn(zone, -1), notes: 'Fictional provider terms read: personal transfers allowed.' });
  assert.match(await box.innerText(), /Fictional Checker/);
  const shown = (await read(po, '/giving/methods')).body.methods; assert.deepEqual(shown.map(x => x.id), order.filter(id => publicBefore.includes(id) || id === 'wave_money'));
});

const payer = `Wave Payer ${tag}`; let giftId = '';
await check('m7-gift-names', ENV, 'A gift reported with wave_money; renamed "Wave Mobile" on the screen: the giving page and the gift\'s review show the new names; the currency is now fixed (tests 3.4, 3.7)', async () => {
  clear(); const PV = await open({ currency: null }); const pv = await PV.open('/give'); await pv.locator('input[name=method][value="wave_money"]').check({ timeout: 15000 });
  await pv.locator('#amount').fill('10'); await pv.locator('#payerName').fill(payer);
  await pv.locator('.identity-panel form button[type=submit]').click(); await pv.locator('.donation-tracking').waitFor({ timeout: 15000 });
  await PV.close();
  giftId = psql(DB, `select public_id from donation where payer_name = '${payer}'`); assert.ok(giftId, 'gift stored');
  await po.goto(origin + '/admin/payment-methods/wave_money'); const box = card(po, 'Names'); await box.locator('.sa-flow > button').click({ timeout: 15000 });
  await box.locator('#method-name-en').fill('Wave Mobile'); await box.locator('#method-name-fr').fill('Wave Mobile'); await box.locator('form button[type=submit]').click();
  const t = Date.now(); await confirmIn(box, owner); assert.deepEqual(await answered(PO, t, '/admin/payment-methods/wave_money'), [[200, null]]); await box.locator('.donation-ok').waitFor();
  expected.push('Payment method wave_money renamed');
  await box.locator('.sa-flow > button').click(); await box.locator('form button[type=submit]').click(); await box.locator('.identity-field-error', { hasText: 'already its names' }).waitFor();
  await box.locator('.sa-form > button.donation-secondary').click();
  assert.equal((await read(po, '/giving/methods')).body.methods.find(m => m.id === 'wave_money').labels.en, 'Wave Mobile');
  assert.equal(await card(po, 'Currency').locator('button').count(), 0, 'currency still changeable after a gift');
  await po.goto(origin + '/admin/donations/' + giftId); await po.locator('.donation-facts').first().waitFor({ timeout: 15000 });
  assert.match(await po.locator('.donation-facts').first().innerText(), /Wave Mobile\s+wave_money/);
});

// ---------------------------------------------------------------- lost answers on methods (7.5)
await check('m7-lost-methods', ENV, 'Lost answers on a deactivation, a rename and a publication: the screen reads the method again and shows what is now true, with focus on what happened; each sent again is 409, never applied twice; the gift review still names the method no longer offered (test 7.5; review F2, N2)', async () => {
  const seen = [];
  for (const [what, apiPath, act, after] of [
    ['deactivate', '/admin/payment-methods/wave_money/deactivate', async () => { const box = card(po, 'Offered to donors'); await box.locator('.sa-flow > button', { hasText: 'Deactivate' }).click(); return box; }, async () => card(po, 'Offered to donors').locator('.sa-flow > button', { hasText: 'Activate' }).waitFor({ timeout: 15000 })],
    ['rename', '/admin/payment-methods/wave_money', async () => { const box = card(po, 'Names'); await box.locator('.sa-flow > button').click(); await box.locator('#method-name-en').fill('Wave Pay'); await box.locator('#method-name-fr').fill('Wave Pay'); await box.locator('form button[type=submit]').click(); return box; }, async () => po.locator('h1', { hasText: 'Wave Pay' }).waitFor({ timeout: 15000 })],
    ['publish', '/admin/payment-methods/wave_money/details', async () => (await prepare(po, { instructions: 'Send the gift to this fictional Wave number, then report it here.', value: '+227 90 11 22 04' })).box, async () => details(po).locator('.sa-details', { hasText: '+227 90 11 22 04' }).first().waitFor({ timeout: 15000 })],
  ]) {
    await po.goto(origin + '/admin/payment-methods/wave_money'); await po.locator('h1').waitFor({ timeout: 15000 });
    const lost = await loseOnce(PO, apiPath); const box = await act(); const reads = PO.log.responses.filter(r => r.method === 'GET' && r.path === '/api/admin/payment-methods/wave_money').length;
    await confirmIn(box, owner); await box.locator('.sa-flow > [role=alert]', { hasText: 'The answer was lost' }).waitFor({ timeout: 20000 }); await lost.stop();
    await po.waitForFunction(() => document.activeElement?.matches('.sa-flow > [role=alert]'), null, { timeout: 5000 }); // review F2: not the top of the page
    assert.ok([200, 201].includes(lost.status), `${what}: the server answered ${lost.status}`);
    await after(); assert.ok(PO.log.responses.filter(r => r.method === 'GET' && r.path === '/api/admin/payment-methods/wave_money').length > reads, `${what}: not read again`);
    const again = await resend(po, apiPath, lost.sent); assert.equal(again[0], 409, `${what} sent again: ${again}`);
    seen.push(`${what} ${lost.status}, again ${again.join(' ')}`);
  }
  expected.push('Wave Mobile no longer offered', 'Payment method wave_money renamed', 'New recipient details for Wave Pay');
  assert.equal(revisions(), 4, 'one version per publication');
  // Review N2: no longer offered, the method is still named on the gift's review, from the super administrator list.
  assert.ok(giftId, 'the gift of m7-gift-names');
  await po.goto(origin + '/admin/donations/' + giftId); await po.locator('.donation-facts', { hasText: /Wave Pay\s+wave_money/ }).first().waitFor({ timeout: 15000 });
  return seen.join('; ');
});

// ---------------------------------------------------------------- a recovery code is not a code here (1.8d)
await check('m7-recovery-code', ENV, 'Signed in with a recovery code: the screens read; the re-check refuses a recovery code in the browser, sends nothing, and the server answers 400 for one (test 1.8d)', async () => {
  await po.goto(origin + '/account/recovery-codes'); await po.locator('#currentPassword').waitFor({ timeout: 15000 });
  await po.locator('#currentPassword').fill(owner.password); await po.locator('#code').fill(await code(owner)); await submit(po); await waitHeading(po, 'Save your recovery codes');
  const codes = await po.locator('ol.identity-codes code').allInnerTexts(); codes.forEach(c => secret('recovery code', c));
  await po.locator('button.identity-primary', { hasText: 'I have saved my codes' }).click(); await reachAccount(po);
  const PR = await open(); const pr = await PR.open(); clear(); await pr.goto(origin + '/sign-in'); await signIn(pr, owner.email, owner.password); await waitHeading(pr, 'Verify your identity');
  await pr.locator('button.identity-link', { hasText: 'Use a recovery code instead' }).click(); await fill(pr, { code: codes[0] }); await submit(pr); await reachAccount(pr);
  await pr.goto(origin + '/admin/payment-methods'); await pr.locator('table.sa-table tbody tr').first().waitFor({ timeout: 15000 });
  const box = card(pr, 'Add a payment method'); await box.locator('.sa-flow > button').click();
  await box.locator('#method-new-id').fill('recovery_only'); await box.locator('#method-new-en').fill('Recovery'); await box.locator('#method-new-fr').fill('Recovery'); await box.locator('form button[type=submit]').click();
  const t = Date.now(); await confirmIn(box, owner, { value: codes[1] });
  await box.locator('.sa-recheck [role=alert]', { hasText: 'six digits of a new code' }).waitFor();
  assert.equal(PR.sentPosts(t).length, 0, 'a recovery code was sent');
  const direct = await resend(pr, '/admin/payment-methods', { id: 'recovery_only', labels: { en: 'Recovery', fr: 'Recovery' }, currency: 'XOF', reauth: { currentPassword: owner.password, code: codes[1] } });
  assert.deepEqual(direct, [400, 'validation_error']); assert.equal(psql(DB, "select count(*) from payment_method where id = 'recovery_only'"), '0');
  await PR.close();
});

// ---------------------------------------------------------------- staff (4.1, 4.2, 7.4, 7.6)
const helper = { email: `helper.${tag}@example.test`, name: 'Sample Helper', password: secret('password', 'Hv7 amber-orchard lantern 3381') };
const second = { email: `second.${tag}@example.test`, name: 'Sample Second' };
let activation = '';
await check('m7-staff-list', ENV, 'The staff list: super administrators first, without actions and with the operator line; no donor; no secret, counter, session or address (tests 4.1, 7.6)', async () => {
  await po.goto(origin + '/admin/staff'); await po.locator('ul.sa-people > li').first().waitFor({ timeout: 15000 });
  const list = PO.log.responses.filter(r => r.method === 'GET' && r.path === '/api/admin/staff').at(-1); assert.equal(list.headers['cache-control'], 'no-store');
  const accounts = list.body.accounts; const roles = accounts.map(x => x.role);
  assert.ok(roles.indexOf('admin') === -1 || roles.lastIndexOf('super_admin') < roles.indexOf('admin'), 'super administrators first');
  assert.ok(accounts.every(x => ['admin', 'super_admin'].includes(x.role)) && !accounts.some(x => x.email === 'dev.donor@example.test'), 'a donor listed');
  const keys = ['id', 'email', 'displayName', 'role', 'canDisburse', 'state', 'mfaEnrolled', 'pendingLink', 'createdAt'];
  for (const x of accounts) assert.deepEqual(Object.keys(x).sort(), [...keys].sort(), x.email);
  assert.equal(await person(po, owner.name).locator('button').count(), 0); assert.match(await person(po, owner.name).innerText(), /Managed with the operator commands/);
  return accounts.map(x => `${x.displayName} ${x.role} ${x.state}`).join('; ');
});

await check('m7-add', ENV, 'Sample Helper added (French, can record help handed over): the link shown once with its copy button and 60 minutes, focus on it; the list shows "Not activated yet" with the activation waiting; no email to the helper; gone after leaving the page (tests 4.2, 7.4)', async () => {
  const add = card(po, 'Add an administrator'); await add.locator('.sa-flow > button').click();
  await add.locator('#staff-new-email').fill(helper.email); await add.locator('#staff-new-name').fill(helper.name); await add.locator('#staff-new-locale').selectOption('fr'); await add.locator('#staff-new-disburse').check();
  await add.locator('form button[type=submit]').click(); const t = Date.now(); await confirmIn(add, owner);
  assert.deepEqual(await answered(PO, t, '/admin/staff'), [[201, null]]); expected.push('Administrator added: Sample Helper');
  const answer = bodyOf(PO, t, '/admin/staff'); assert.deepEqual(Object.keys(answer).sort(), ['expiresAt', 'link', 'purpose']);
  const minutes = (Date.parse(answer.expiresAt) - Date.now()) / 60000; assert.ok(minutes > 58 && minutes <= 60, `${minutes} minutes`);
  assert.equal(psql(DB, `select locale from account where email_normalized = '${helper.email}'`), 'fr', 'the language chosen');
  activation = await linkShown(po); assert.equal(activation, answer.link); assert.match(activation, /^http:\/\/127\.0\.0\.1:4173\/auth\/set-password#[A-Za-z0-9_-]+$/);
  assert.equal(await po.evaluate(() => document.activeElement?.id), 'sa-link-title');
  assert.equal(await po.locator('.sa-link button.donation-copy').count(), 1);
  await person(po, helper.name).waitFor({ timeout: 15000 }); assert.match(await person(po, helper.name).innerText(), /Not activated yet[\s\S]*Activation, until/);
  assert.ok(!(await stored(po)).includes(activation.split('#')[1]), 'the link stored');
  await po.goto(origin + '/admin'); await po.goto(origin + '/admin/staff'); await person(po, helper.name).waitFor({ timeout: 15000 });
  assert.equal(await po.locator('.sa-link').count(), 0, 'the link shown again');
  await sleep(3000); assert.equal((await mailTo(helper.email)).length, 0, 'an email to the helper');
  return `${Math.round(minutes)} minutes`;
});

/** A link opened in a browser of its own: choose the password; then sign in and enroll. */
async function useLink(link, account, { enroll }) {
  const P = await open(); const page = await P.open(); await page.goto(link); await waitHeading(page, 'Choose a new password'); await waitForm(page);
  assert.ok(!page.url().includes('#'), 'the token left in the address bar');
  const t = Date.now(); await fill(page, { newPassword: account.password }); await submit(page); await settle(page);
  const answers = P.log.responses.filter(r => r.at >= t && r.path === '/api/auth/set-password').map(r => [r.status, r.body?.error?.code ?? null]);
  if (answers[0]?.[0] !== 204) { await P.close(); return { answers }; }
  assert.equal(pathOf(page), '/sign-in'); clear(); await signIn(page, account.email, account.password);
  if (enroll) {
    await waitHeading(page, 'Set up an authenticator'); await waitForm(page);
    const e = Date.now(); await page.locator('button.identity-primary', { hasText: 'Start authenticator setup' }).click(); await page.locator('#code').waitFor();
    account.secret = P.log.responses.find(r => r.at >= e && r.path === '/api/auth/mfa/enroll').body.secret; lastStep.delete(account.email);
    await fill(page, { code: await code(account) }); await submit(page); await waitHeading(page, 'Save your recovery codes');
    await page.locator('button.identity-primary', { hasText: 'I have saved my codes' }).click();
    await page.waitForFunction(() => location.pathname === '/admin' && !!document.querySelector('.staff-dashboard h1'), null, { timeout: 15000 });
  } else {
    await waitHeading(page, 'Verify your identity'); await waitForm(page); await fill(page, { code: await code(account) }); await submit(page); await reachAccount(page);
  }
  return { answers, P, page };
}
const accountId = email => psql(DB, `select public_id from account where email_normalized = '${email}'`);
const helperId = async () => accountId(helper.email);
const permissionsOf = async page => (await read(page, '/me')).body?.permissions ?? null;

let H = null, hp = null;
await check('m7-activation', ENV, 'The helper opens the link, chooses a password, signs in and enrolls: an administrator with disbursements.record; the list shows them active; the owner is told they can sign in (tests 4.3, 5.5)', async () => {
  const used = await useLink(activation, helper, { enroll: true }); assert.deepEqual(used.answers, [[204, null]]); H = used.P; hp = used.page;
  assert.ok((await permissionsOf(hp)).includes('disbursements.record'));
  expected.push('Sample Helper can now sign in');
  await po.reload(); await person(po, helper.name).locator('dd', { hasText: /^Active$/ }).waitFor({ timeout: 15000 });
});

let lostLink = '';
await check('m7-lost-add', ENV, 'A lost answer on adding Sample Second: the list shows them not activated and no link; a new activation link is offered and shown; the lost link then fails (400 credential_invalid); adding them again is 409 account_exists (tests 7.5, 4.5, 4.4)', async () => {
  const lost = await loseOnce(PO, '/admin/staff'); const add = card(po, 'Add an administrator'); await add.locator('.sa-flow > button').click();
  await add.locator('#staff-new-email').fill(second.email); await add.locator('#staff-new-name').fill(second.name); await add.locator('form button[type=submit]').click();
  await confirmIn(add, owner); await add.locator('.sa-flow > [role=alert]', { hasText: 'The answer was lost' }).waitFor({ timeout: 20000 }); await lost.stop();
  assert.equal(lost.status, 201); lostLink = lost.body.link; secret('staff link', lostLink); secret('staff link token', lostLink.split('#')[1]); expected.push('Administrator added: Sample Second');
  await person(po, second.name).waitFor({ timeout: 15000 }); assert.equal(await po.locator('.sa-link').count(), 0);
  const t = Date.now(); await person(po, second.name).locator('.sa-flow > button', { hasText: 'New activation link' }).click(); await confirmIn(person(po, second.name), owner);
  assert.deepEqual(await answered(PO, t, `/admin/staff/${accountId(second.email)}/activation`), [[200, null]]);
  await po.locator('.sa-link').waitFor({ timeout: 20000 }); const fresh = await linkShown(po); assert.notEqual(fresh, lostLink); expected.push('New activation link for Sample Second');
  const old = await useLink(lostLink, { email: second.email, password: secret('password', 'Sv2 slate-river lantern 5521') }, { enroll: true }); assert.deepEqual(old.answers, [[400, 'credential_invalid']]);
  const again = Date.now(); await add.locator('.sa-flow > button').click(); await add.locator('#staff-new-email').fill(second.email.toUpperCase()); await add.locator('#staff-new-name').fill(second.name); await add.locator('form button[type=submit]').click();
  await confirmIn(add, owner); assert.deepEqual(await answered(PO, again, '/admin/staff'), [[409, 'account_exists']]);
  await add.locator('[role=alert]', { hasText: 'already has an account' }).waitFor();
});

// ---------------------------------------------------------------- reset, recovery, permission, disabling (4.6, 4.7, 4.9, 4.10)
const check6 = 'Called them on the number we already had (fictional).';
await check('m7-reset', ENV, 'A reset link for the helper with an identity check (30 minutes): with it the helper sets a password, their session is ended, they sign in with their authenticator; the owner\'s email quotes the check; the helper gets a notice in the language of their last use, English (tests 4.6, 5.5, 5.6; email.md 2.5)', async () => {
  const since = Date.now(); const box = person(po, helper.name); await box.locator('.sa-flow > button', { hasText: 'Password reset link' }).click();
  await box.locator('[name=identityCheck]').fill(check6); await box.locator('form button[type=submit]').click();
  const t = Date.now(); await confirmIn(box, owner); assert.deepEqual(await answered(PO, t, `/admin/staff/${await helperId()}/password-reset`), [[200, null]]); expected.push('Password reset for Sample Helper');
  const answer = bodyOf(PO, t, `/admin/staff/${await helperId()}/password-reset`); const minutes = (Date.parse(answer.expiresAt) - Date.now()) / 60000; assert.ok(minutes > 28 && minutes <= 30, `${minutes} minutes`);
  const link = await linkShown(po); assert.equal(answer.purpose, 'password_reset');
  await waitMail(helper.email, { since, subject: /^A password reset link was issued for your account$/ });
  helper.password = secret('password', 'Hv7 amber-orchard lantern 4492');
  const used = await useLink(link, helper, { enroll: false }); assert.deepEqual(used.answers, [[204, null]]);
  await hp.goto(origin + '/account'); await waitHeading(hp, 'Sign in'); await H.close(); H = used.P; hp = used.page;
  return `${Math.round(minutes)} minutes`;
});

let pendingChange = null;
await check('m7-recovery', ENV, 'Access recovery for the helper, who has an address change waiting: their session ends, the old password and the address-change link stop working; with the recovery link they set a password and enroll again; the owner is told (tests 4.7, 5.5, 5.5b, 5.6)', async () => {
  const newAddress = `helper.new.${tag}@example.test`;
  await hp.goto(origin + '/account'); await hp.getByRole('link', { name: 'Email settings' }).click(); await hp.locator('#newEmail').waitFor({ timeout: 15000 });
  let t = Date.now(); await hp.locator('#newEmail').fill(newAddress); await hp.locator('#currentPassword').fill(helper.password); await hp.locator('#currentPassword').press('Enter');
  await hp.getByText('Open the link we sent to the new address').waitFor({ timeout: 15000 });
  pendingChange = linkIn(await waitMail(newAddress, { since: t }), origin, '/auth/confirm-email');
  const since = Date.now(); await po.goto(origin + '/admin/staff'); const box = person(po, helper.name); await box.locator('.sa-flow > button', { hasText: 'Recover access' }).click({ timeout: 15000 });
  await box.locator('[name=identityCheck]').fill(check6); await box.locator('form button[type=submit]').click();
  t = Date.now(); await confirmIn(box, owner); assert.deepEqual(await answered(PO, t, `/admin/staff/${await helperId()}/recovery`), [[200, null]]); expected.push('Access recovery for Sample Helper');
  const answer = bodyOf(PO, t, `/admin/staff/${await helperId()}/recovery`); const minutes = (Date.parse(answer.expiresAt) - Date.now()) / 60000; assert.ok(minutes > 58 && minutes <= 60, `${minutes} minutes`);
  const link = await linkShown(po); assert.equal(answer.purpose, 'staff_recovery');
  await hp.goto(origin + '/account'); await waitHeading(hp, 'Sign in');
  clear(); t = Date.now(); await signIn(hp, helper.email, helper.password); const oldPassword = H.log.responses.filter(r => r.at >= t && r.path === '/api/auth/login')[0]; assert.equal(oldPassword.status, 401, 'the old password still works');
  const PX = await open(); const px = await PX.open(); await px.goto(pendingChange.url); await waitHeading(px, 'Confirm your email address'); await waitForm(px);
  t = Date.now(); await px.locator('.identity-panel button.identity-primary').click(); await settle(px);
  const confirmAnswer = PX.log.responses.filter(r => r.at >= t && r.path === '/api/auth/email-change/confirm').map(r => r.status); assert.ok(confirmAnswer.length && confirmAnswer[0] !== 204, `the address-change link still worked: ${confirmAnswer}`); await PX.close();
  await waitMail(helper.email, { since, subject: /^An access recovery link was issued for your account$/ });
  helper.password = secret('password', 'Hv7 amber-orchard lantern 5503');
  const used = await useLink(link, helper, { enroll: true }); assert.deepEqual(used.answers, [[204, null]]); expected.push('Sample Helper can now sign in');
  await H.close(); H = used.P; hp = used.page;
  return `${Math.round(minutes)} minutes; address-change confirm answered ${confirmAnswer[0]}`;
});

await check('m7-permission-disable', ENV, '"Stop recording help handed over": the helper is signed out and lacks disbursements.record at the next sign-in; disabled: signed out, sign-in refused, no notice; enabled: signs in again; notices for the permission and the enabling (tests 4.9, 4.10, 5.6)', async () => {
  let box = person(po, helper.name); await box.locator('.sa-flow > button', { hasText: 'Stop recording help handed over' }).click();
  let t = Date.now(); await confirmIn(box, owner); assert.deepEqual(await answered(PO, t, `/admin/staff/${await helperId()}/can-disburse`), [[200, null]]); expected.push('Sample Helper can no longer record help handed over');
  await hp.goto(origin + '/account'); await waitHeading(hp, 'Sign in'); await staffIn(hp, helper);
  assert.ok(!(await permissionsOf(hp)).includes('disbursements.record'), 'still has disbursements.record');
  await waitMail(helper.email, { since: t, subject: /^Your permission to record help handed over changed$/ });
  await po.reload(); box = person(po, helper.name); await box.locator('.sa-flow > button', { hasText: 'Disable' }).click({ timeout: 15000 });
  t = Date.now(); await confirmIn(box, owner); assert.deepEqual(await answered(PO, t, `/admin/staff/${await helperId()}/disable`), [[200, null]]); expected.push("Sample Helper's account disabled");
  const off = PO.log.responses.filter(r => r.at >= t && r.path.endsWith('/disable')).at(-1).at;
  await hp.goto(origin + '/account'); await waitHeading(hp, 'Sign in');
  clear(); t = Date.now(); await signIn(hp, helper.email, helper.password); const refusedIn = H.log.responses.filter(r => r.at >= t && r.path === '/api/auth/login')[0]; assert.ok(refusedIn.status >= 400 && refusedIn.status < 500, `a disabled account signed in: ${refusedIn.status}`);
  await box.locator('dd', { hasText: /^Disabled$/ }).waitFor({ timeout: 15000 });
  await box.locator('.sa-flow > button', { hasText: 'Enable' }).click();
  t = Date.now(); await confirmIn(box, owner); assert.deepEqual(await answered(PO, t, `/admin/staff/${await helperId()}/enable`), [[200, null]]); expected.push("Sample Helper's account enabled");
  await staffIn(hp, helper); await waitMail(helper.email, { since: t, subject: /^Your account was enabled again$/ }); await sleep(3000);
  assert.deepEqual((await mailTo(helper.email)).filter(m => Date.parse(m.Created) > off).map(m => m.Subject), ['Your account was enabled again'], 'the helper\'s emails after the disabling');
  return `disabled sign-in answered ${refusedIn.status} ${refusedIn.body?.error?.code}`;
});

await check('m7-lost-reset', ENV, 'A lost answer on a reset: the list is read again and still offers a reset; the new one cancels the lost link (test 7.5, SA 2.5)', async () => {
  await po.goto(origin + '/admin/staff'); const box = person(po, helper.name); const lost = await loseOnce(PO, `/admin/staff/${await helperId()}/password-reset`);
  await box.locator('.sa-flow > button', { hasText: 'Password reset link' }).click({ timeout: 15000 }); await box.locator('[name=identityCheck]').fill(check6); await box.locator('form button[type=submit]').click();
  await confirmIn(box, owner); await box.locator('.sa-flow > [role=alert]', { hasText: 'The answer was lost' }).waitFor({ timeout: 20000 }); await lost.stop();
  assert.equal(lost.status, 200); const lostReset = lost.body.link; secret('staff link', lostReset); secret('staff link token', lostReset.split('#')[1]); expected.push('Password reset for Sample Helper');
  await box.locator('.sa-flow > button', { hasText: 'Password reset link' }).click(); await box.locator('[name=identityCheck]').fill(check6); await box.locator('form button[type=submit]').click();
  const t = Date.now(); await confirmIn(box, owner); assert.deepEqual(await answered(PO, t, `/admin/staff/${await helperId()}/password-reset`), [[200, null]]); expected.push('Password reset for Sample Helper');
  await linkShown(po);
  const old = await useLink(lostReset, { ...helper, password: 'Hv7 amber-orchard lantern 6614' }, { enroll: false }); assert.deepEqual(old.answers, [[400, 'credential_invalid']]);
});

const third = { email: `third.${tag}@example.test`, name: 'Sample Third' };
await check('m7-link-close', ENV, '"I have passed it on" puts focus on the heading of the card the link was for: Sample Third just added, closed with the mouse; a new activation link for Sample Second, closed with the keyboard, the next Tab staying in that card (test 7.7, SA 8)', async () => {
  const focused = () => po.evaluate(() => document.activeElement?.id || document.activeElement?.tagName);
  await po.goto(origin + '/admin/staff'); const add = card(po, 'Add an administrator'); await add.locator('.sa-flow > button').click({ timeout: 15000 });
  await add.locator('#staff-new-email').fill(third.email); await add.locator('#staff-new-name').fill(third.name); await add.locator('form button[type=submit]').click();
  let t = Date.now(); await confirmIn(add, owner); assert.deepEqual(await answered(PO, t, '/admin/staff'), [[201, null]]); expected.push('Administrator added: Sample Third');
  await linkShown(po); await person(po, third.name).waitFor({ timeout: 15000 });
  await po.locator('.sa-link button', { hasText: 'I have passed it on' }).click(); await po.locator('.sa-link').waitFor({ state: 'detached', timeout: 5000 });
  assert.equal(await focused(), `staff-${accountId(third.email)}`, 'focus after closing with the mouse');
  const box = person(po, second.name); t = Date.now(); await box.locator('.sa-flow > button', { hasText: 'New activation link' }).click(); await confirmIn(box, owner);
  assert.deepEqual(await answered(PO, t, `/admin/staff/${accountId(second.email)}/activation`), [[200, null]]); expected.push('New activation link for Sample Second');
  await po.locator('.sa-link').waitFor({ timeout: 20000 }); await linkShown(po);
  await po.locator('.sa-link button', { hasText: 'I have passed it on' }).focus(); await po.keyboard.press('Enter'); await po.locator('.sa-link').waitFor({ state: 'detached', timeout: 5000 });
  assert.equal(await focused(), `staff-${accountId(second.email)}`, 'focus after closing with the keyboard');
  await po.keyboard.press('Tab'); const next = await focused();
  assert.ok(await box.evaluate(li => li.contains(document.activeElement) && !/^H2$/.test(document.activeElement.tagName)), `the next Tab went to ${next}, outside the card`);
  return `next Tab: ${next}`;
});

// ---------------------------------------------------------------- presentation and keyboard (7.7)
await check('m7-presentation', ENV, 'The three screens in English and French, light and dark, 360 and 1440 pixels: language, theme, no overflow, every field labelled, no repeated id, French text; the re-check by keyboard (test 7.7, partly)', async () => {
  const problems = []; let loads = 0;
  for (const target of ['/admin/payment-methods', '/admin/payment-methods/wave_money', '/admin/staff']) {
    const titles = {};
    for (const locale of ['en', 'fr']) for (const theme of ['light', 'dark']) for (const width of [360, 1440]) {
      await po.setViewportSize({ width, height: 900 }); await po.evaluate(({ locale, theme }) => { localStorage.setItem('apv-locale', locale); localStorage.setItem('apv-theme', theme); }, { locale, theme });
      await po.goto(origin + target); await po.locator('.sa-page h1').waitFor({ timeout: 15000 }); await po.locator('.sa-flow').first().waitFor({ timeout: 15000 }); loads++;
      const m = await po.evaluate(() => { const ids = [...document.querySelectorAll('[id]')].map(e => e.id);
        return { lang: document.documentElement.lang, theme: document.documentElement.dataset.theme, overflow: document.documentElement.scrollWidth > innerWidth + 1, h1: document.querySelector('.sa-page h1').textContent,
          repeated: ids.filter((id, i) => ids.indexOf(id) !== i), unlabelled: [...document.querySelectorAll('input, select, textarea')].filter(e => e.type !== 'hidden' && e.labels.length === 0 && !e.getAttribute('aria-label')).map(e => e.name || e.id) }; });
      const at = `${target} ${locale}/${theme}/${width}`;
      if (m.lang !== locale) problems.push(`${at}: lang ${m.lang}`); if (m.theme !== theme) problems.push(`${at}: theme ${m.theme}`); if (m.overflow) problems.push(`${at}: horizontal overflow`);
      if (m.repeated.length) problems.push(`${at}: repeated ids ${m.repeated}`); if (m.unlabelled.length) problems.push(`${at}: unlabelled ${m.unlabelled}`);
      titles[locale] = m.h1;
    }
    if (target !== '/admin/payment-methods/wave_money' && titles.en === titles.fr) problems.push(`${target}: the same title in both languages`);
  }
  await po.setViewportSize({ width: 1280, height: 900 }); await po.evaluate(() => { localStorage.setItem('apv-locale', 'en'); localStorage.setItem('apv-theme', 'light'); });
  await po.goto(origin + '/admin/payment-methods/wave_money'); const box = card(po, 'Names'); await box.locator('.sa-flow > button').click({ timeout: 15000 });
  await box.locator('#method-name-en').fill('Wave Keys'); await box.locator('form button[type=submit]').click(); await box.locator('.sa-recheck').waitFor();
  const order = [];
  for (let i = 0; i < 3; i++) { await po.keyboard.press('Tab'); order.push(await po.evaluate(() => document.activeElement?.getAttribute('name') ?? document.activeElement?.textContent)); }
  assert.deepEqual(order, ['currentPassword', 'code', 'Confirm the change'], 'keyboard order');
  await box.locator('.sa-recheck button.donation-secondary').click();
  assert.deepEqual(problems, []); return `${loads} page loads`;
});

// ---------------------------------------------------------------- emails (5.1, 5.2, 5.3, 5.5, 5.7, 5.8)
await check('m7-emails', ENV, 'One email to the owner per change, in English, none other; details beside the previous ones; the attestation; the identity check quoted; no password, code, credential or set-password link in any email; FCFA in one word (tests 5.1 to 5.3, 5.5, 5.7, 5.8)', async () => {
  const end = Date.now() + 120000; let mine = [];
  while (Date.now() < end) {
    mine = await ownersNew();
    if (mine.length >= expected.length) break; await sleep(3000);
  }
  await sleep(5000); mine = await ownersNew();
  assert.deepEqual(mine.map(m => m.Subject).sort(), [...expected].sort());
  const full = []; for (const m of [...mine, ...(await mailTo(helper.email)).filter(x => Date.parse(x.Created) >= started - 1000)]) full.push(await mailMessage(m.ID));
  const bySubject = s => full.find(m => m.Subject === s);
  // Revision 2: its own new fields, then revision 1 as the previous ones (revision 3's email names revision 2 as its previous one).
  const published = full.filter(m => m.Subject === 'New recipient details for Wave').map(m => m.Text).find(t => /^New\b[^\n]*\+227 90 11 22 02\s*$/m.test(t));
  assert.ok(published && /^Before\b[^\n]*\+227 90 11 22 01\s*$/m.test(published) && /^New\b[^\n]*https:\/\/pay\.example\.test\/wave\s*$/m.test(published), 'the new fields beside the previous ones');
  assert.match(bySubject('Wave offered to donors').Text, /Fictional Checker[\s\S]*Fictional provider terms read/);
  assert.ok(full.filter(m => /^(Password reset|Access recovery) for/.test(m.Subject)).every(m => m.Text.includes(check6)), 'the identity check quoted');
  assert.match(bySubject('Currency of Wave changed').Text, /FCFA/);
  for (const m of full) {
    const text = m.Text + ' ' + m.HTML.replace(/<[^>]*>/g, ' ');
    assert.ok(!/set-password#|auth\/set-password/.test(text), `a set-password link in "${m.Subject}"`);
    assert.deepEqual(findSecrets(text), [], `a secret in "${m.Subject}"`);
    assert.doesNotMatch(text, /F[   ]+CFA/, `"F CFA" in "${m.Subject}"`);
  }
  return `${mine.length} emails to the owner; ${full.length - mine.length} to the helper`;
});

// ---------------------------------------------------------------- leaks (4.13, 1.9)
await check('m7-leaks', ENV, 'No link, password, recovery code or authenticator secret in the staff lists, any address or referrer, storage, consoles, the backend log written during this run, or the audit (tests 4.13, 1.9)', async () => {
  await sleep(1000); const hits = [];
  for (const P of every) {
    for (const r of P.log.requests) { const h = findSecrets(r.url + ' ' + (r.referer ?? '')); if (h.length) hits.push(`request ${r.path}: ${h}`); }
    for (const r of P.log.responses) if (!(r.method === 'POST' && /^\/api\/admin\/staff/.test(r.path)) && !/^\/api\/auth\/(csrf|mfa)/.test(r.path)) { const h = findSecrets(JSON.stringify(r.body ?? '')); if (h.length) hits.push(`answer ${r.method} ${r.path}: ${h}`); }
    const h = findSecrets(P.log.console.join('\n')); if (h.length) hits.push('console: ' + h);
    for (const page of P.context.pages()) { const s = findSecrets(await stored(page).catch(() => '')); if (s.length) hits.push('storage: ' + s); }
  }
  const logged = fs.readFileSync(logFile, 'utf8').slice(logStart); const l = findSecrets(logged); if (l.length) hits.push('backend log: ' + [...new Set(l)]);
  const audit = psql(DB, `select details::text from audit_event where occurred_at >= to_timestamp(${started / 1000})`); const au = findSecrets(audit); if (au.length) hits.push('audit: ' + [...new Set(au)]);
  if (/set-password#/.test(audit + logged)) hits.push('a link in the audit or the log');
  assert.deepEqual(hits, []);
  const staffAnswers = PO.log.responses.filter(r => r.method === 'GET' && r.path === '/api/admin/staff'); assert.ok(staffAnswers.every(r => !JSON.stringify(r.body).includes('#')), 'a link in a staff list');
  return `${staffAnswers.length} staff lists, ${audit.split('\n').length} audit records`;
});

// ---------------------------------------------------------------- email off (2.6, 2.7), environment B
process.env.NODE_TLS_REJECT_UNAUTHORIZED = '0';
await check('m7-email-off', ENV_B, 'A server with email off: the operator\'s create-super-admin says nothing was emailed; the new super administrator\'s screens read but offer no change and say why; a change is 403 email_unavailable before its body (tests 2.6, 2.7)', async () => {
  const keeper = { email: `keeper.${tag}@example.test`, name: 'Email Off Keeper', password: secret('password', 'Kv3 basalt-harbour lantern 8840') };
  const made = await operator('create-super-admin', [keeper.email, keeper.name]); assert.equal(made.code, 0, made.out.slice(-300)); secret('one-time credential', made.credential);
  assert.match(made.out, /Nothing was emailed/);
  const SB = await profile(originB, { https: true }); every.push(SB); const sb = await SB.open();
  await sb.goto(originB + '/auth/set-password'); await waitHeading(sb, 'Set or reset your password'); await waitForm(sb);
  await fill(sb, { credential: made.credential, newPassword: keeper.password }); await submit(sb); await settle(sb);
  await signIn(sb, keeper.email, keeper.password); await waitHeading(sb, 'Set up an authenticator'); await waitForm(sb);
  const e = Date.now(); await sb.locator('button.identity-primary', { hasText: 'Start authenticator setup' }).click(); await sb.locator('#code').waitFor();
  const sec = SB.log.responses.find(r => r.at >= e && r.path === '/api/auth/mfa/enroll').body.secret;
  await fill(sb, { code: await freshTotp(sec) }); await submit(sb); await waitHeading(sb, 'Save your recovery codes');
  await sb.locator('button.identity-primary', { hasText: 'I have saved my codes' }).click(); await sb.waitForFunction(() => location.pathname === '/admin', null, { timeout: 15000 });
  assert.equal(SB.log.responses.filter(r => r.path === '/api/auth/options').at(-1)?.body?.emailAvailable ?? (await read(sb, '/auth/options')).body.emailAvailable, false);
  for (const [target, ready] of [['/admin/payment-methods', 'table.sa-table'], ['/admin/staff', 'ul.sa-people > li']]) {
    await sb.goto(originB + target); await sb.locator(ready).first().waitFor({ timeout: 15000 }); await sb.locator('.identity-notice', { hasText: 'does not send email' }).waitFor({ timeout: 15000 });
    assert.equal(await sb.locator('.sa-flow').count(), 0, target + ' offers a change');
  }
  const refused = await resend(sb, '/admin/payment-methods', { id: 'Not Valid', unexpected: true });
  assert.deepEqual(refused, [403, 'email_unavailable']);
  await SB.close();
});

await closeBrowser();
