// Site administration joint run (contract 0.13.0, contract/site-administration.md "SI"): the B and
// API scenarios of contract/tests/site-admin-acceptance.md that need both the real frontend and the
// real backend, with the harness's own mail catcher. Environment A (dev profile, email on):
// categories from creation to deactivation and what the public pages then offer, the contact form
// signed out and signed in, its refusals and limits, the organisers' copy, the messages screen, the
// audit log and its signed cursor, who acted, and every typed address, card number and tracking
// code searched for where it must not be. Environment B (production rules, email off): a message is
// stored and nothing is queued. Then the fixes of the M8 review (c74fbf9): a draft's inactive
// category, encoded words in the organisers' subject, no-break spaces at a name's ends, the
// messages cursor, refusals on the messages screen, the audit filters at phone widths, a failed
// event read, a tracking code joined to a letter; the re-check's R1. Then the cleanup after M8: a
// card number in a recipient label or the instructions, refused on the screen too, and every
// subject written as encoded words. Fictional accounts only. Run last, after m7.mjs:
// it reorders the categories and adds some.
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { assert, check, EVIDENCE, psql, profile, closeBrowser, secret, findSecrets, sleep, signIn, settle, waitHeading, waitForm, fill, submit, reachAccount, totpAt, mailTo, mailMessage, waitMail, donorByEmail, MAIL_API } from './lib.mjs';

const ENV = 'A: dev profile, HTTP preview, local mail catcher', origin = 'http://127.0.0.1:4173', DB = 'apv-m1b-accept-dev';
const ENV_B = 'B: production rules, HTTPS, email off', originB = 'https://localhost:8443', DB_B = 'apv-m1b-accept-prod';
const ORGANISERS = 'info@apv.life';
const logFile = path.join(EVIDENCE, 'backend-dev.log'); const logStart = fs.statSync(logFile).size;
const devLog = fs.readFileSync(logFile, 'utf8');
const o = devLog.match(/super_admin\s+(\S+)\s+password:\s+(\S+)\s+authenticator secret:\s+(\S+)/);
const owner = { email: o[1], password: secret('password', o[2]), secret: secret('authenticator secret', o[3]) };
const a = devLog.match(/\badmin\s+(\S+)\s+password:\s+(\S+)\s+authenticator secret:\s+(\S+)/);
const admin = { email: a[1], password: secret('password', a[2]), secret: secret('authenticator secret', a[3]) };
const tag = crypto.randomBytes(3).toString('hex'); const started = Date.now();
const CARD = secret('card number', '4111111111111111'); secret('card number', '4111 1111 1111 1111');
const TRACKING = secret('tracking code', 'ABCD-2345-EFGH-6789-JKMN');
const clear = () => { psql(DB, 'delete from auth_throttle'); psql(DB, 'delete from donation_throttle'); psql(DB, 'delete from contact_throttle'); };
const every = []; const open = async (opts, at = origin) => { const p = await profile(at, opts); every.push(p); return p; };
const dbId = email => psql(DB, `select id from account where email_normalized = '${email.toLowerCase()}'`);
const auditSince = (since, type) => psql(DB, `select coalesce(actor_account_id::text, '-') || ' ' || coalesce(target_account_id::text, '-') || ' ' || outcome || ' ' || details::text from audit_event where event_type = '${type}' and occurred_at >= to_timestamp(${since / 1000}) order by id`).split('\n').filter(Boolean);
const outboxSince = since => Number(psql(DB, `select count(*) from email_outbox where created_at >= to_timestamp(${since / 1000})`));

// A code works once per 30-second step and only after the account's last accepted step: run right
// after m7.mjs, that step can be one ahead of now, so the first code here starts after it.
const lastStep = new Map(); const startStep = Math.floor(Date.now() / 30000);
const acceptedStep = email => Number(psql(DB, `select coalesce(max(t.last_accepted_step), 0) from account_totp t join account a on a.id = t.account_id where a.email_normalized = '${email.toLowerCase()}'`));
async function code(account) {
  if (!lastStep.has(account.email)) lastStep.set(account.email, Math.max(startStep, acceptedStep(account.email)));
  for (;;) {
    const now = Math.floor(Date.now() / 30000); const step = Math.max(lastStep.get(account.email) + 1, now);
    if (step <= now + 1) { lastStep.set(account.email, step); return totpAt(account.secret, step * 30); }
    await sleep(500);
  }
}
async function staffIn(page, account) {
  clear(); await page.goto(origin + '/sign-in'); await signIn(page, account.email, account.password); await waitHeading(page, 'Verify your identity'); await waitForm(page);
  await fill(page, { code: await code(account) }); await submit(page); await reachAccount(page);
}
/** The answers to `method apiPath` since `since`, as [status, error code], once `n` have arrived. */
async function answered(P, since, apiPath, { n = 1, method = 'POST', timeout = 20000 } = {}) {
  const end = Date.now() + timeout;
  for (;;) {
    const found = P.log.responses.filter(r => r.at >= since && r.method === method && r.path === '/api' + apiPath);
    if (found.length >= n) { await sleep(400); return found.map(r => [r.status, r.body?.error?.code ?? null]); }
    if (Date.now() > end) throw new Error(`no answer to ${method} ${apiPath} (${P.log.responses.filter(r => r.at >= since).map(r => r.method + ' ' + r.path + ' ' + r.status).join(', ')})`);
    await sleep(200);
  }
}
/** A request from the page, with its session, its language and a fresh CSRF token. */
const call = (page, method, apiPath, body = undefined) => page.evaluate(async ({ method, apiPath, body }) => {
  const headers = {};
  if (method !== 'GET') headers['X-CSRF-TOKEN'] = (await (await fetch('/api/auth/csrf')).json()).token;
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  const r = await fetch('/api' + apiPath, { method, headers, body: body === undefined ? undefined : typeof body === 'string' ? body : JSON.stringify(body) });
  const json = await r.json().catch(() => null);
  return { status: r.status, code: json?.error?.code ?? null, fields: json?.error?.fields ?? null, retryAfter: r.headers.get('retry-after'), cache: r.headers.get('cache-control'), body: json };
}, { method, apiPath, body });
const site = async page => (await call(page, 'GET', '/site')).body;
const categoryCard = (page, id) => page.locator('ol.sa-categories > li', { has: page.locator('#category-' + id) });
const message = (n = '') => `Hello, I sent a gift on Monday${n} and it still shows as reported.\nCould you check it, please?`;

const PO = await open(); const po = await PO.open(); await staffIn(po, owner);
const ownerId = dbId(owner.email), adminId = dbId(admin.email);

// ---------------------------------------------------------------- dashboard and permissions (5.5, 1.2)
await check('m8-dashboard', ENV, 'The owner\'s dashboard has the "Categories", "Audit log" and "Messages" cards, the last with the open count, and /me lists categories.manage, audit.read and contact_messages.read; an administrator has none of them, and the three screens say so without one admin request (tests 5.5, 1.2)', async () => {
  await po.goto(origin + '/admin');
  for (const href of ['/admin/categories', '/admin/audit', '/admin/messages']) await po.locator(`a[href="${href}"]`).waitFor({ timeout: 15000 });
  const me = (await call(po, 'GET', '/me')).body; for (const p of ['categories.manage', 'audit.read', 'contact_messages.read']) assert.ok(me.permissions.includes(p), p);
  const PA = await open(); const pa = await PA.open(); await staffIn(pa, admin);
  await pa.goto(origin + '/admin'); await pa.locator('main h1').first().waitFor({ timeout: 15000 }); await sleep(1000);
  assert.equal(await pa.locator('a[href="/admin/categories"], a[href="/admin/audit"], a[href="/admin/messages"]').count(), 0);
  const adminMe = (await call(pa, 'GET', '/me')).body; for (const p of ['categories.manage', 'audit.read', 'contact_messages.read']) assert.ok(!adminMe.permissions.includes(p), p);
  for (const target of ['/admin/categories', '/admin/audit', '/admin/messages']) { await pa.goto(origin + target); await pa.locator('.identity-panel p[role=alert]', { hasText: 'Only the super administrator' }).waitFor({ timeout: 15000 }); }
  const asked = PA.log.responses.filter(r => /^\/api\/admin\/(categor|audit|contact-messages)/.test(r.path)).map(r => r.method + ' ' + r.path);
  assert.deepEqual(asked, [], 'admin requests from an administrator\'s screens');
  for (const [m, p] of [['GET', '/admin/categories'], ['POST', '/admin/categories/food/deactivate'], ['GET', '/admin/contact-messages'], ['GET', '/admin/audit/events/1']]) {
    const r = await call(pa, m, p); assert.deepEqual([r.status, r.code], [403, 'forbidden'], m + ' ' + p);
  }
  await PA.close();
  const open_ = Number(psql(DB, 'select count(*) from contact_message where answered_at is null'));
  await po.goto(origin + '/admin'); const card = po.locator('section', { has: po.locator('a[href="/admin/messages"]') }).last();
  await card.locator('.staff-count strong').waitFor({ timeout: 15000 }); const shown = await card.locator('.staff-count').innerText();
  assert.equal(await card.locator('.staff-count strong').innerText(), String(open_), `the Messages card says "${shown}", ${open_} open`);
  return `${open_} open messages`;
});

// ---------------------------------------------------------------- categories (2.2 to 2.13)
const foodId = `food-${tag}`; const food = { en: `Food ${tag}`, fr: `Alimentation ${tag}` };
await check('m8-category-create', ENV, 'A category created on the screen: 201, active and last; in GET /site, the public filter and the case form at the next page; one category.created by the owner; nothing emailed (tests 2.2, 2.13)', async () => {
  const t = Date.now(); const before = (await site(po)).categories.length;
  await po.goto(origin + '/admin/categories'); await po.locator('ol.sa-categories > li').first().waitFor({ timeout: 15000 });
  await po.locator('#category-add').click(); await po.locator('#category-new-id').fill(foodId); await po.locator('#category-new-en').fill(food.en); await po.locator('#category-new-fr').fill(food.fr);
  await po.locator('section[aria-labelledby=category-add-title] button[type=submit]').click();
  assert.deepEqual(await answered(PO, t, '/admin/categories'), [[201, null]]);
  await categoryCard(po, foodId).waitFor({ timeout: 15000 });
  const list = PO.log.responses.filter(r => r.at >= t && r.method === 'GET' && r.path === '/api/admin/categories').at(-1); assert.equal(list.headers['cache-control'], 'no-store');
  const mine = list.body.categories.find(c => c.id === foodId); assert.deepEqual([mine.active, mine.cases, mine.position], [true, 0, list.body.categories.length]);
  const s = await site(po); assert.equal(s.categories.length, before + 1); assert.equal(s.categories.at(-1).id, foodId);
  const PV = await open(); const pv = await PV.open(); await pv.goto(origin + '/cases'); await pv.locator(`option[value="${foodId}"]`).waitFor({ state: 'attached', timeout: 15000 }); await PV.close();
  await po.goto(origin + '/admin/cases/new'); await po.locator(`#case-category option[value="${foodId}"]`).waitFor({ state: 'attached', timeout: 15000 });
  const audit = auditSince(t, 'category.created'); assert.equal(audit.length, 1); assert.ok(audit[0].startsWith(`${ownerId} - success`), audit[0]);
  assert.equal(outboxSince(t), 0, 'an email for a category change');
});

await check('m8-category-rename-order', ENV, 'Renamed on the screen, then moved first one place at a time: each answer 200, the public pages show the new names and the new order, one category.renamed and one category.order_set per move (tests 2.6, 2.7, 2.13)', async () => {
  await po.goto(origin + '/admin/categories'); await categoryCard(po, foodId).waitFor({ timeout: 15000 });
  const t = Date.now(); const box = categoryCard(po, foodId);
  await po.locator(`#category-${foodId}-rename`).click(); await po.locator(`#category-${foodId}-name-en`).fill(`Food and water ${tag}`); await po.locator(`#category-${foodId}-name-fr`).fill(`Nourriture et eau ${tag}`);
  await box.locator('form button[type=submit]').click(); assert.deepEqual(await answered(PO, t, `/admin/categories/${foodId}`), [[200, null]]);
  let moves = 0;
  for (;;) {
    const up = po.locator(`#category-${foodId}-up`); await up.waitFor({ timeout: 15000 }); await po.waitForFunction(id => !document.querySelector(`#category-${id}-up`)?.closest('fieldset[disabled]'), foodId);
    if (await up.isDisabled()) break;
    const m = Date.now(); await up.click(); moves++; assert.deepEqual(await answered(PO, m, '/admin/category-order'), [[200, null]]); await sleep(300);
    if (moves > 20) throw new Error('never reached the top');
  }
  const s = await site(po); assert.equal(s.categories[0].id, foodId); assert.equal(s.categories[0].labels.en, `Food and water ${tag}`);
  const PV = await open({ locale: 'fr' }); const pv = await PV.open(); await pv.goto(origin + '/cases'); await pv.locator(`option[value="${foodId}"]`).waitFor({ state: 'attached', timeout: 15000 });
  const options = await pv.locator('select option').evaluateAll(os => os.map(o => o.value)); assert.equal(options[options.indexOf('all') + 1], foodId, options.join(','));
  assert.ok((await pv.locator(`option[value="${foodId}"]`).innerText()).includes(`Nourriture et eau ${tag}`)); await PV.close();
  assert.equal(auditSince(t, 'category.renamed').length, 1); assert.equal(auditSince(t, 'category.order_set').length, moves);
  return `${moves} moves`;
});

let usedId = null;
await check('m8-category-deactivate', ENV, 'A category a public case uses, deactivated: the case keeps it, GET /site lists it inactive, the public filter no longer offers it but ?category= still finds the case, the case form no longer offers it; a category no public case uses leaves GET /site; both reactivated (tests 2.8, 2.9)', async () => {
  const t = Date.now(); const cases = (await call(po, 'GET', '/cases?status=active')).body;
  usedId = cases.items.map(i => i.category).find(c => c !== foodId); assert.ok(usedId, 'a public case with a category');
  await po.goto(origin + '/admin/categories'); const box = categoryCard(po, usedId); await box.waitFor({ timeout: 15000 });
  await box.locator('.staff-actions button').last().click(); assert.deepEqual(await answered(PO, t, `/admin/categories/${usedId}/deactivate`), [[200, null]]);
  const s = await site(po); assert.equal(s.categories.find(c => c.id === usedId)?.active, false, 'GET /site keeps it, inactive');
  assert.ok((await call(po, 'GET', `/cases?status=active&category=${usedId}`)).body.items.length > 0, '?category= still finds its cases');
  const PV = await open(); const pv = await PV.open(); await pv.goto(origin + '/cases'); await pv.locator('option[value="all"]').waitFor({ state: 'attached', timeout: 15000 }); await sleep(500);
  assert.equal(await pv.locator(`option[value="${usedId}"]`).count(), 0, 'the public filter offers an inactive category'); await PV.close();
  await po.goto(origin + '/admin/cases/new'); await po.locator('#case-category option').first().waitFor({ state: 'attached', timeout: 15000 });
  assert.equal(await po.locator(`#case-category option[value="${usedId}"]`).count(), 0, 'a new case can pick an inactive category');
  const d = Date.now(); await po.goto(origin + '/admin/categories'); await categoryCard(po, foodId).locator('.staff-actions button').last().click();
  assert.deepEqual(await answered(PO, d, `/admin/categories/${foodId}/deactivate`), [[200, null]]);
  assert.equal((await site(po)).categories.some(c => c.id === foodId), false, 'an unused inactive category in GET /site');
  for (const id of [usedId, foodId]) { const r = Date.now(); await categoryCard(po, id).locator('.staff-actions button').last().click(); assert.deepEqual(await answered(PO, r, `/admin/categories/${id}/activate`), [[200, null]]); await sleep(300); }
  assert.ok((await site(po)).categories.filter(c => [usedId, foodId].includes(c.id)).every(c => c.active));
  assert.equal(auditSince(t, 'category.deactivated').length, 2); assert.equal(auditSince(t, 'category.activated').length, 2);
  return `deactivated ${usedId} and ${foodId}, both active again`;
});

await check('m8-category-refusals', ENV, 'Over HTTP: an identifier used again, a name another category has in another case, a direction or invisible character, a re-check field, a body where none is defined, a category already in the state asked, an unknown one (tests 2.3 to 2.5, 2.11, 1.5)', async () => {
  const medical = (await site(po)).categories.find(c => c.id === 'medical') ?? (await site(po)).categories.find(c => c.id !== foodId);
  const cases = [
    ['POST', '/admin/categories', { id: foodId, labels: { en: 'Another ' + tag, fr: 'Autre ' + tag } }, 409, 'category_exists'],
    ['POST', '/admin/categories', { id: `x-${tag}`, labels: { en: medical.labels.en.toUpperCase(), fr: 'Unique ' + tag } }, 409, 'category_label_taken'],
    ['POST', '/admin/categories', { id: `y-${tag}`, labels: { en: 'Left\u202Eright', fr: 'Unique ' + tag } }, 400, 'validation_error'],
    ['POST', '/admin/categories', { id: `z-${tag}`, labels: { en: 'Zero\u200Bwidth', fr: 'Unique ' + tag } }, 400, 'validation_error'],
    ['POST', '/admin/categories', { id: 'Food', labels: { en: 'Upper ' + tag, fr: 'Upper ' + tag } }, 400, 'validation_error'],
    ['POST', `/admin/categories/${foodId}`, { labels: { en: 'R ' + tag, fr: 'R ' + tag }, reauth: { currentPassword: 'x', code: '123456' } }, 400, 'validation_error'],
    ['POST', `/admin/categories/${foodId}/deactivate`, { anything: true }, 400, 'validation_error'],
    ['POST', `/admin/categories/${foodId}/activate`, undefined, 409, 'category_state_conflict'],
    ['POST', `/admin/categories/nothing-${tag}/deactivate`, undefined, 404, 'category_not_found'],
  ];
  const got = []; for (const [m, p, b] of cases) { const r = await call(po, m, p, b); got.push([r.status, r.code, (r.fields ?? []).map(f => f.code).join('+')]); }
  assert.deepEqual(got.map(g => g.slice(0, 2)), cases.map(c => [c[3], c[4]]), JSON.stringify(got));
  assert.equal(got[2][2], 'invalid_format'); assert.equal(got[3][2], 'invalid_format'); assert.equal(got[5][2], 'unknown_field');
  assert.equal(Number(psql(DB, `select count(*) from category where id like '%-${tag}' and id <> '${foodId}'`)), 0, 'a refused category was created');
});

// ---------------------------------------------------------------- the contact form (4.1 to 4.12)
const sender = { name: 'Fictional Sender', email: `sender.${tag}@example.test` };
let firstId = null;
await check('m8-contact-signed-out', ENV, 'Signed out, in French: the form sends exactly what was typed and answers 202; the message is stored with the reference, the language fr and no account; the organisers\' copy goes to info@apv.life in English with Reply-To the sender, the message as its own block and no contact line; nothing goes to the sender (tests 4.1, 4.5, 4.6 F3)', async () => {
  clear(); const t = Date.now(); const PS = await open({ locale: 'fr' }); const ps = await PS.open(); await ps.goto(origin + '/contact');
  await ps.locator('#contact-name').waitFor({ timeout: 15000 });
  await ps.locator('#contact-name').fill(sender.name); await ps.locator('#contact-email').fill(sender.email); await ps.locator('#contact-topic').selectOption('gift');
  await ps.locator('#contact-reference').fill('abcd-2345'); await ps.locator('#contact-message').fill(message());
  await ps.locator('.contact-form button[type=submit]').click(); assert.deepEqual(await answered(PS, t, '/contact'), [[202, null]]);
  await ps.locator('.contact-form .donation-ok[role=status]').waitFor({ timeout: 15000 }); assert.equal(await ps.locator('#contact-message').inputValue(), '');
  await PS.close();
  const row = psql(DB, `select public_id || '|' || topic || '|' || coalesce(gift_reference, '-') || '|' || locale || '|' || coalesce(account_id::text, '-') || '|' || (message like '%' || chr(10) || '%') from contact_message where email = '${sender.email}'`);
  const [id, topic, ref, locale, account, lf] = row.split('|'); firstId = id;
  assert.deepEqual([topic, ref, locale, account, lf], ['gift', 'ABCD-2345', 'fr', '-', 'true'], row);
  const copy = await waitMail(ORGANISERS, { since: t, subject: /^Contact form: a gift, from Fictional Sender$/ });
  const replyTo = (copy.ReplyTo ?? []).map(r => r.Address); assert.deepEqual(replyTo, [sender.email], 'Reply-To ' + JSON.stringify(copy.ReplyTo));
  assert.ok(copy.Text.includes('Could you check it, please?') && copy.Text.includes('ABCD-2345') && copy.Text.includes('/admin/messages'), copy.Text.slice(0, 600));
  assert.ok(!/Questions\? Reply|Des questions/.test(copy.Text), 'a contact line in the organisers\' copy');
  assert.ok(/French/.test(copy.Text), 'the language in words');
  await sleep(3000); assert.equal((await mailTo(sender.email)).length, 0, 'an email to the address typed in the form');
  assert.equal(psql(DB, `select count(*) from audit_event where occurred_at >= to_timestamp(${t / 1000}) and (event_type like 'contact%' or details::text like '%${sender.email}%')`), '0', 'the message in the audit log');
  return id;
});

const donor = { email: `donor.${tag}@example.test`, password: secret('password', 'Dn8 cobalt-meadow lantern 5521'), name: 'Fictional Donor' };
let donorMessage = null;
await check('m8-contact-signed-in', ENV, '"Other" on the giving page opens the form with "giving another way" chosen; a signed-in donor finds their name and address filled in; the message records their account; the next email of the site has Reply-To info@apv.life again (tests 4.2, 4.3, 4.11)', async () => {
  clear(); await donorByEmail(origin, donor.email, donor.password, donor.name);
  const signUpMail = (await mailTo(donor.email))[0]; const m = await mailMessage(signUpMail.ID);
  assert.deepEqual((m.ReplyTo ?? []).map(r => r.Address), [ORGANISERS], 'Reply-To of another email');
  const PD = await open(); const pd = await PD.open(); await pd.goto(origin + '/sign-in'); await signIn(pd, donor.email, donor.password); await settle(pd);
  await pd.goto(origin + '/give'); await pd.locator('.donation-other a').waitFor({ timeout: 15000 }); await pd.locator('.donation-other a').click();
  await pd.waitForURL('**/contact?topic=giving'); await pd.locator('#contact-topic').waitFor({ timeout: 15000 });
  assert.equal(await pd.locator('#contact-topic').inputValue(), 'giving');
  await pd.waitForFunction(email => document.querySelector('#contact-email')?.value === email, donor.email, { timeout: 15000 });
  assert.equal(await pd.locator('#contact-name').inputValue(), donor.name);
  const t = Date.now(); await pd.locator('#contact-message').fill('I would like to give by bank transfer from abroad. How can I do that?');
  await pd.locator('.contact-form button[type=submit]').click(); assert.deepEqual(await answered(PD, t, '/contact'), [[202, null]]);
  donorMessage = psql(DB, `select public_id from contact_message where email = '${donor.email}'`);
  assert.equal(psql(DB, `select account_id from contact_message where public_id = '${donorMessage}'`), dbId(donor.email));
  await PD.close();
});

await check('m8-contact-refusals', ENV, 'Refused over HTTP and never stored: a card number inside a sentence, a whole tracking code inside a sentence or as the reference, a carriage return, a direction character in the name; on the screen, a card number shows the advice on the field; the hidden field, filled with 10,000 characters, is answered 202 and dropped; long numbers written as advised and a hexadecimal token are accepted (tests 4.4, 4.4b, 4.6)', async () => {
  clear(); const PS = await open(); const ps = await PS.open(); await ps.goto(origin + '/contact'); await ps.locator('#contact-name').waitFor({ timeout: 15000 });
  const base = { name: 'Fictional Sender', email: `refused.${tag}@example.test`, topic: 'gift' };
  const refused = [
    [{ ...base, message: `My card is ${CARD.replace(/(\d{4})(?=\d)/g, '$1 ')} please check.` }, 'message', 'card_number'],
    [{ ...base, message: `My code is ${TRACKING.toLowerCase().replace(/-/g, ' ')} please check.` }, 'message', 'tracking_code'],
    [{ ...base, giftReference: TRACKING, message: message() }, 'giftReference', null],
    [{ ...base, message: 'Line one\r\nLine two is here' }, 'message', 'invalid_format'],
    [{ ...base, name: 'Left\u202Eright', message: message() }, 'name', 'invalid_format'],
  ];
  const got = [];
  for (const [body, field, fieldCode] of refused) { clear(); const r = await call(ps, 'POST', '/contact', body); got.push([r.status, (r.fields ?? []).find(f => f.name === field)?.code ?? 'none']); if (fieldCode) assert.equal(got.at(-1)[1], fieldCode, JSON.stringify(r.fields)); }
  assert.ok(got.every(g => g[0] === 400), JSON.stringify(got)); assert.ok(['tracking_code', 'invalid_format'].includes(got[2][1]), 'whole code as reference: ' + got[2][1]);
  assert.equal(Number(psql(DB, `select count(*) from contact_message where email = '${base.email}'`)), 0, 'a refused message was stored');
  clear(); const h = Date.now(); const hidden = await call(ps, 'POST', '/contact', { ...base, email: `robot.${tag}@example.test`, message: message(), website: 'w'.repeat(10000) });
  assert.equal(hidden.status, 202); assert.equal(Number(psql(DB, `select count(*) from contact_message where email = 'robot.${tag}@example.test'`)), 0, 'the hidden field\'s message was stored');
  assert.equal(outboxSince(h), 0, 'the hidden field\'s message was emailed');
  clear(); for (const text of ['Our reference is 1234.5678.9012.3456.7890, sent on Monday.', 'The transfer hash is 9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08 from my bank.', 'Call me on +227 90 00 00 01. Thanks.']) {
    const r = await call(ps, 'POST', '/contact', { ...base, email: `accepted.${tag}@example.test`, message: text }); assert.equal(r.status, 202, text + ' ' + JSON.stringify(r.fields)); clear();
  }
  await ps.locator('#contact-name').fill(base.name); await ps.locator('#contact-email').fill(base.email); await ps.locator('#contact-topic').selectOption('gift');
  await ps.locator('#contact-message').fill(`My card is ${CARD} please check.`); const s = Date.now(); await ps.locator('.contact-form button[type=submit]').click();
  await ps.locator('#contact-message-error').waitFor({ timeout: 10000 }); assert.match(await ps.locator('#contact-message-error').innerText(), /dot or a slash/);
  assert.equal(PS.log.requests.filter(r => r.at >= s && r.path === '/api/contact').length, 0, 'the screen sent a card number');
  await PS.close(); psql(DB, `delete from contact_message where email = 'accepted.${tag}@example.test'`);
  return JSON.stringify(got);
});

await check('m8-contact-limits', ENV, 'Three messages an hour from one address, the fourth refused before its body is read (429, Retry-After at most an hour, the page\'s text); with 20 messages stored in the last 60 minutes the form is closed (503 contact_paused, one contact.paused, the page\'s text) while the hidden field is still answered 202; deleting messages reopens it (tests 4.7, 4.8, 4.9, SI 5.3)', async () => {
  clear(); const PS = await open(); const ps = await PS.open(); await ps.goto(origin + '/contact'); await ps.locator('#contact-name').waitFor({ timeout: 15000 });
  const base = { name: 'Fictional Sender', email: `limit.${tag}@example.test`, topic: 'other', message: message() };
  for (let i = 0; i < 3; i++) assert.equal((await call(ps, 'POST', '/contact', base)).status, 202);
  const malformed = await call(ps, 'POST', '/contact', '{"name": '); assert.deepEqual([malformed.status, malformed.code], [429, 'rate_limited'], 'a malformed body after three');
  assert.ok(Number(malformed.retryAfter) > 0 && Number(malformed.retryAfter) <= 3600, 'Retry-After ' + malformed.retryAfter);
  await ps.locator('#contact-name').fill(base.name); await ps.locator('#contact-email').fill(base.email); await ps.locator('#contact-topic').selectOption('other'); await ps.locator('#contact-message').fill(base.message);
  let t = Date.now(); await ps.locator('.contact-form button[type=submit]').click(); assert.deepEqual(await answered(PS, t, '/contact'), [[429, 'rate_limited']]);
  await ps.locator('.contact-form [role=alert]', { hasText: 'You have sent several messages already' }).waitFor({ timeout: 10000 });
  psql(DB, `delete from contact_message where email = '${base.email}'`); clear();
  const recent = Number(psql(DB, "select count(*) from contact_message where received_at > now() - interval '60 minutes'"));
  const fill_ = Math.max(0, 20 - recent);
  psql(DB, `insert into contact_message (public_id, received_at, name, email, topic, message, locale) select 'cmsg_' || substr(md5(random()::text) || md5(random()::text), 1, 22), now() - interval '5 minutes', 'Flood Sender', 'flood.${tag}@example.test', 'other', 'A message of the flood.', 'en' from generate_series(1, ${fill_})`);
  t = Date.now(); await ps.locator('.contact-form button[type=submit]').click(); assert.deepEqual(await answered(PS, t, '/contact'), [[503, 'contact_paused']]);
  const paused = PS.log.responses.filter(r => r.at >= t && r.path === '/api/contact').at(-1); assert.ok(Number(paused.headers['retry-after']) <= 3600, 'Retry-After ' + paused.headers['retry-after']);
  await ps.locator('.contact-form [role=alert]', { hasText: 'The form is closed for the moment' }).waitFor({ timeout: 10000 });
  assert.equal(auditSince(t, 'contact.paused').length, 1, 'one contact.paused');
  clear(); assert.equal((await call(ps, 'POST', '/contact', { ...base, email: `robot2.${tag}@example.test`, website: 'x' })).status, 202, 'the hidden field while closed');
  psql(DB, `delete from contact_message where email = 'flood.${tag}@example.test'`); clear();
  t = Date.now(); await ps.locator('.contact-form button[type=submit]').click(); assert.deepEqual(await answered(PS, t, '/contact'), [[202, null]]);
  await PS.close(); psql(DB, `delete from contact_message where email = '${base.email}'`); clear();
  return `${fill_} messages added to reach 20`;
});

// ---------------------------------------------------------------- contact messages (5.1 to 5.6)
await check('m8-messages', ENV, 'The messages screen lists the signed-out sender\'s message with its line breaks and a mailto: link; marked answered, then open again; the donor\'s message deleted after the confirmation (204), its audit record without its text; reading writes nothing (tests 5.1 to 5.3, 5.6)', async () => {
  const t = Date.now(); await po.goto(origin + '/admin/messages');
  const item = po.locator('ol.sa-messages > li', { has: po.locator(`a[href="mailto:${sender.email}"]`) }); await item.waitFor({ timeout: 15000 });
  assert.ok((await item.innerText()).includes('Could you check it, please?'));
  const list = PO.log.responses.filter(r => r.at >= t && r.method === 'GET' && r.path === '/api/admin/contact-messages').at(-1); assert.equal(list.headers['cache-control'], 'no-store');
  assert.equal(auditSince(t, 'contact_message.answered').length, 0);
  let s = Date.now(); await item.locator('button', { hasText: 'Mark answered' }).click(); assert.deepEqual(await answered(PO, s, `/admin/contact-messages/${firstId}/answered`), [[200, null]]);
  assert.equal(psql(DB, `select answered_by_account_id from contact_message where public_id = '${firstId}'`), ownerId);
  await po.locator('main [role=group] button', { hasText: 'Answered' }).click();
  const answeredItem = po.locator('ol.sa-messages > li', { has: po.locator(`a[href="mailto:${sender.email}"]`) }); await answeredItem.waitFor({ timeout: 15000 });
  s = Date.now(); await answeredItem.locator('button', { hasText: 'Mark open' }).click(); assert.deepEqual(await answered(PO, s, `/admin/contact-messages/${firstId}/answered`), [[200, null]]);
  await po.locator('main [role=group] button', { hasText: 'All' }).click();
  const donorItem = po.locator('ol.sa-messages > li', { has: po.locator(`a[href="mailto:${donor.email}"]`) }); await donorItem.waitFor({ timeout: 15000 });
  s = Date.now(); await donorItem.locator('button', { hasText: 'Delete' }).click(); await po.locator('button', { hasText: 'Delete the message' }).click();
  assert.deepEqual(await answered(PO, s, `/admin/contact-messages/${donorMessage}/delete`), [[204, null]]);
  assert.equal(psql(DB, `select count(*) from contact_message where public_id = '${donorMessage}'`), '0');
  const deleted = auditSince(s, 'contact_message.deleted'); assert.equal(deleted.length, 1);
  assert.ok(!/bank transfer|Fictional Donor|donor\./.test(deleted[0]), 'the deletion record holds the message: ' + deleted[0]);
  assert.equal(auditSince(t, 'contact_message.answered').length, 1); assert.equal(auditSince(t, 'contact_message.reopened').length, 1);
  return deleted[0];
});

// ---------------------------------------------------------------- the audit log (3.1 to 3.11)
await check('m8-who-acted', ENV, 'Who acted, from 0.13.0: a wrong password with the administrator\'s address has no actor and the administrator as target, shown as the system; the owner\'s own sign-in has the owner as actor and no target (tests 3.5, 3.5b)', async () => {
  clear(); const t = Date.now(); const PX = await open(); const px = await PX.open(); await px.goto(origin + '/sign-in'); await signIn(px, admin.email, 'Not the right password 1234'); await PX.close();
  const failed = auditSince(t, 'session.sign_in').filter(r => r.includes(' failure ')); assert.equal(failed.length, 1, auditSince(t, 'session.sign_in').join(' / '));
  assert.ok(failed[0].startsWith(`- ${adminId} failure`), failed[0]);
  const ownSignIn = psql(DB, `select coalesce(actor_account_id::text, '-') || ' ' || coalesce(target_account_id::text, '-') from audit_event where event_type = 'session.sign_in' and outcome = 'success' and actor_account_id = ${ownerId} order by id desc limit 1`);
  assert.equal(ownSignIn, `${ownerId} -`);
  const found = (await call(po, 'POST', '/admin/audit/search', { person: admin.email, outcome: 'failure' })).body.events.find(e => e.type === 'session.sign_in');
  assert.equal(found.actor.kind, 'system'); assert.equal(found.target.kind, 'account'); assert.equal(found.target.email, admin.email.toLowerCase());
});

// A run of this script alone, on a fresh database, has fewer events than two pages: first pages of searches add some.
for (let n = Number(psql(DB, 'select count(*) from audit_event')); n < 60; n++) assert.equal((await call(po, 'POST', '/admin/audit/search', {})).status, 200);

await check('m8-audit-screen', ENV, 'The audit screen: opening it searches once (one audit.searched); the kind filter shows only category events, the owner\'s among them; a person filter goes in the body only (the address in no URL), and its record names the account as target; "Older" records nothing; opening an event shows its client address and writes audit.event_opened with the event\'s account as target (tests 3.1, 3.3, 3.7, 3.8, 3.10, 3.11)', async () => {
  const t = Date.now(); await po.goto(origin + '/admin/audit'); await po.locator('ol.audit-list > li').first().waitFor({ timeout: 15000 });
  assert.equal(PO.log.responses.filter(r => r.at >= t && r.path === '/api/admin/audit/search').length, 1); assert.equal(auditSince(t, 'audit.searched').length, 1);
  const first = PO.log.responses.filter(r => r.at >= t && r.path === '/api/admin/audit/search').at(-1);
  assert.equal(first.body.events.length, 50); assert.ok(first.body.next); assert.ok(first.body.events.every(e => !('clientAddress' in e)));
  assert.ok(!first.body.events.some(e => e.type === 'audit.searched' && Date.parse(e.occurredAt) >= t), 'the search\'s own record on its first page');
  let s = Date.now(); await po.locator('.audit-results button', { hasText: 'Older events' }).click(); await answered(PO, s, '/admin/audit/search');
  assert.equal(auditSince(t, 'audit.searched').length, 1, '"Older" wrote a record');
  s = Date.now(); await po.locator('#audit-kind').selectOption('categories'); await po.locator('form.audit-filters button[type=submit]').click(); await answered(PO, s, '/admin/audit/search');
  const kinds = PO.log.responses.filter(r => r.at >= s && r.path === '/api/admin/audit/search').at(-1).body.events;
  assert.ok(kinds.length >= 6 && kinds.every(e => e.kind === 'categories' && e.type.startsWith('category.')), kinds.map(e => e.type).join(','));
  assert.ok(kinds.some(e => e.actor.kind === 'account' && e.actor.email === owner.email.toLowerCase()));
  s = Date.now(); await po.locator('#audit-kind').selectOption(''); await po.locator('#audit-person').fill(donor.email); await po.locator('form.audit-filters button[type=submit]').click(); await answered(PO, s, '/admin/audit/search');
  assert.equal(new URL(po.url()).search, '', 'filters in the page address');
  assert.deepEqual(PO.log.requests.filter(r => r.at >= s && (r.url + (r.referer ?? '')).toLowerCase().includes(donor.email.split('@')[0])).map(r => r.url), [], 'the person filter in a URL');
  const searched = auditSince(s, 'audit.searched'); assert.equal(searched.length, 1); assert.ok(searched[0].startsWith(`${ownerId} ${dbId(donor.email)} success`), searched[0]);
  assert.ok(!searched[0].includes(donor.email), 'the typed address in the record');
  const line = po.locator('ol.audit-list > li').first(); await line.waitFor({ timeout: 15000 });
  const openButton = line.locator('button[id$="-open"]'); const eventId = (await openButton.getAttribute('id')).match(/^audit-(\d+)-open$/)[1];
  s = Date.now(); await openButton.click(); assert.deepEqual(await answered(PO, s, `/admin/audit/events/${eventId}`, { method: 'GET' }), [[200, null]]);
  await po.locator(`#audit-${eventId}-details dl`).first().waitFor({ timeout: 15000 });
  const detail = PO.log.responses.filter(r => r.at >= s && r.path === `/api/admin/audit/events/${eventId}`).at(-1).body; assert.ok('clientAddress' in detail && 'requestId' in detail);
  if (detail.clientAddress) assert.ok((await po.locator(`#audit-${eventId}-details`).innerText()).includes(detail.clientAddress), 'the client address on the screen');
  const opened = auditSince(s, 'audit.event_opened'); assert.equal(opened.length, 1); assert.ok(opened[0].startsWith(`${ownerId} ${dbId(donor.email)} `), opened[0]);
  return `${kinds.length} category events; opened event ${eventId}`;
});

await check('m8-audit-cursor', ENV, 'The "Older" cursor is the server\'s: changed by one character, used with other filters, or replaced by an event number, it is 400 on field before (invalid_value) and nothing is recorded (test 3.2b)', async () => {
  const first = await call(po, 'POST', '/admin/audit/search', {}); assert.equal(first.status, 200); const cursor = first.body.next; const t = Date.now();
  const flip = cursor.slice(0, -2) + (cursor.at(-2) === 'A' ? 'B' : 'A') + cursor.at(-1);
  const got = [];
  for (const body of [{ before: flip }, { before: cursor, kind: 'money' }, { before: '48190' }, { before: 48190 }]) { const r = await call(po, 'POST', '/admin/audit/search', body); got.push([r.status, (r.fields ?? []).map(f => f.name + ':' + f.code).join('+')]); }
  assert.deepEqual(got.slice(0, 3), [[400, 'before:invalid_value'], [400, 'before:invalid_value'], [400, 'before:invalid_value']], JSON.stringify(got)); assert.equal(got[3][0], 400);
  const ok = await call(po, 'POST', '/admin/audit/search', { before: cursor }); assert.equal(ok.status, 200);
  assert.equal(auditSince(t, 'audit.searched').length, 0);
  return JSON.stringify(got);
});

await check('m8-name-rule', ENV, 'The name rule over HTTP, before any re-check: a staff display name with U+202E, a category name with U+00AD and a contact name with U+200B are 400 invalid_format on their field (tests 6.1, 2.5, 4.4)', async () => {
  clear(); const staff = await call(po, 'POST', '/admin/staff', { email: `named.${tag}@example.test`, displayName: 'Sample\u202EAdmin', canDisburse: false, locale: 'en', reauth: { currentPassword: 'not checked here', code: '000000' } });
  assert.equal(staff.status, 400, JSON.stringify(staff.body)); assert.deepEqual(staff.fields.map(f => f.name + ':' + f.code), ['displayName:invalid_format']);
  clear(); const cat = await call(po, 'POST', '/admin/categories', { id: `soft-${tag}`, labels: { en: 'Soft\u00ADhyphen', fr: 'Douce ' + tag } });
  assert.equal(cat.status, 400, JSON.stringify(cat.body)); assert.equal(cat.fields.length, 1, JSON.stringify(cat.fields)); assert.ok(cat.fields.every(f => f.code === 'invalid_format'), JSON.stringify(cat.fields));
  const contact = await call(po, 'POST', '/contact', { name: 'Zero\u200Bwidth', email: `named.${tag}@example.test`, topic: 'other', message: message() });
  assert.equal(contact.status, 400); assert.deepEqual(contact.fields.map(f => f.name + ':' + f.code), ['name:invalid_format']);
  clear();
});

// ---------------------------------------------------------------- the review's fixes (M8 review c74fbf9: F1, F3 to F7, N1, N4)
const PF = await open(); const pf = await PF.open(); await staffIn(pf, admin);

await check('m8-fix-draft-category', ENV, 'A draft keeps its category once that category is deactivated and no public case uses it: the case editor shows it, selected and marked as no longer offered (the identifier for an administrator, the name for the owner), and saving only the public name keeps it (review F1; SI 2.5, CA 2)', async () => {
  const catId = `retired-${tag}`; const label = `Retired ${tag}`;
  assert.equal((await call(po, 'POST', '/admin/categories', { id: catId, labels: { en: label, fr: `Retirée ${tag}` } })).status, 201);
  const created = await call(pf, 'POST', '/admin/cases', { category: catId, title: { en: `Fictional draft ${tag}`, fr: null }, summary: { en: 'A fictional draft for the joint run.', fr: null },
    story: { en: 'Fictional sample. A draft whose category is deactivated before it is published.', fr: null }, publicName: 'Amina', goal: 120000, deadline: null });
  assert.equal(created.status, 201, JSON.stringify(created.body)); const caseCode = created.body.code;
  assert.equal((await call(po, 'POST', `/admin/categories/${catId}/deactivate`)).status, 200);
  assert.equal((await site(po)).categories.some(c => c.id === catId), false, 'GET /site lists a category only a draft uses');
  const shown = async (page, expected) => {
    await page.goto(origin + '/admin/cases/' + caseCode); await page.locator('#case-category').waitFor({ timeout: 15000 });
    await page.waitForFunction(() => document.querySelectorAll('#case-category option').length > 1, null, { timeout: 15000 });
    await page.waitForFunction(text => document.querySelector('#case-category option:checked')?.textContent.includes(text), expected, { timeout: 15000 }).catch(() => undefined);
    return [await page.locator('#case-category').inputValue(), (await page.locator('#case-category option:checked').innerText()).trim()];
  };
  const asAdmin = await shown(pf, catId); assert.equal(asAdmin[0], catId, 'the administrator\'s editor selects ' + asAdmin.join(': ')); assert.match(asAdmin[1], /no longer offered/, asAdmin[1]);
  const asOwner = await shown(po, label); assert.equal(asOwner[0], catId, 'the owner\'s editor selects ' + asOwner.join(': ')); assert.ok(asOwner[1].includes(label) && /no longer offered/.test(asOwner[1]), asOwner[1]);
  await shown(pf, catId); const form = pf.locator('form', { has: pf.locator('#case-category') });
  await form.locator('[name=publicName]').fill('Amina B'); const s = Date.now(); await form.locator('button[type=submit]').click();
  assert.deepEqual(await answered(PF, s, `/admin/cases/${caseCode}`), [[200, null]]);
  const after = (await call(pf, 'GET', `/admin/cases/${caseCode}`)).body; assert.deepEqual([after.category, after.publicName], [catId, 'Amina B']);
  return `${caseCode}: ${asAdmin[1]} / ${asOwner[1]}`;
});

await check('m8-fix-subject', ENV, 'A contact name written as an email encoded word reaches the organisers\' subject exactly as typed, never decoded into a direction character, a line break or other text (review F3; test 4.11)', async () => {
  const names = ['=?utf-8?q?Zo=C3=A9_=E2=80=AEevil?=', '=?utf-8?q?Zoe=0D=0ABcc:_x@evil.example?=', '=?utf-8?b?' + Buffer.from('Olive Owner (staff)').toString('base64') + '?='];
  const t = Date.now(); const by = new Map();
  for (const [i, name] of names.entries()) { clear(); const email = `encoded${i}.${tag}@example.test`; by.set(email, name); assert.equal((await call(po, 'POST', '/contact', { name, email, topic: 'other', message: message(` ${i}`) })).status, 202, name); }
  clear(); const end = Date.now() + 90000; let copies = [];
  while (Date.now() < end) { copies = (await mailTo(ORGANISERS)).filter(m => Date.parse(m.Created) >= t - 1000 && m.Subject.startsWith('Contact form: something else')); if (copies.length >= names.length) break; await sleep(1000); }
  assert.equal(copies.length, names.length, 'organisers\' copies');
  const wrong = [];
  for (const c of copies) { const m = await mailMessage(c.ID); const email = (m.ReplyTo ?? [])[0]?.Address; const want = `Contact form: something else, from ${by.get(email)}`; if (m.Subject !== want) wrong.push(JSON.stringify(m.Subject)); }
  assert.deepEqual(wrong, [], 'subjects not as typed');
  psql(DB, `delete from contact_message where email like 'encoded_.${tag}@example.test'`);
});

await check('m8-fix-white-space', ENV, 'A no-break space (U+00A0, U+2007 or U+202F) at either end of a category name, a contact name, a payment method\'s name or a case title is 400 invalid_format on its field, nothing created; inside a name it is accepted (review F4; SI 6.1)', async () => {
  clear(); const got = [];
  const field = r => (r.fields ?? []).map(f => f.name + ':' + f.code).join('+');
  let r = await call(po, 'POST', '/admin/categories', { id: `ws-a-${tag}`, labels: { en: `Housing ${tag}\u00A0`, fr: `Logement ${tag}` } }); got.push([r.status, field(r)]);
  r = await call(po, 'POST', '/admin/categories', { id: `ws-b-${tag}`, labels: { en: `Shelter ${tag}`, fr: `\u202FAbri ${tag}` } }); got.push([r.status, field(r)]);
  r = await call(po, 'POST', '/contact', { name: 'Fictional Sender\u2007', email: `ws.${tag}@example.test`, topic: 'other', message: message() }); got.push([r.status, field(r)]); clear();
  r = await call(po, 'POST', '/admin/payment-methods/orange_money', { labels: { en: 'Orange Money\u00A0', fr: 'Orange Money' }, reauth: { currentPassword: 'not checked here', code: '000000' } }); got.push([r.status, field(r)]); clear();
  r = await call(pf, 'POST', '/admin/cases', { category: 'education', title: { en: `\u00A0Fictional title ${tag}`, fr: null }, summary: { en: 'A fictional summary.', fr: null }, story: { en: 'Fictional sample. A draft whose title starts with a no-break space, refused.', fr: null }, publicName: 'Amina', goal: 120000, deadline: null }); got.push([r.status, field(r)]);
  assert.deepEqual(got, [[400, 'labels.en:invalid_format'], [400, 'labels.fr:invalid_format'], [400, 'name:invalid_format'], [400, 'labels.en:invalid_format'], [400, 'title.en:invalid_format']], JSON.stringify(got));
  assert.equal(psql(DB, `select count(*) from category where id like 'ws-_-${tag}'`), '0');
  const inside = await call(po, 'POST', '/contact', { name: 'Zoé\u00A0Lambert', email: `ws.${tag}@example.test`, topic: 'other', message: message() }); assert.equal(inside.status, 202, JSON.stringify(inside.body));
  psql(DB, `delete from contact_message where email = 'ws.${tag}@example.test'`); clear();
});

await check('m8-fix-messages-cursor', ENV, 'Following "next" through every page of contact messages lists each once, even when two messages at a page boundary arrived in the same second (review F5; SI 5.1)', async () => {
  const fixture = `f5.${tag}@example.test`;
  psql(DB, `insert into contact_message (public_id, received_at, name, email, topic, message, locale) select 'cmsg_' || substr(md5(random()::text) || md5(random()::text), 1, 22), now() - interval '2 hours' - n * interval '10 seconds', 'Fictional Sender', '${fixture}', 'other', 'A message of the page test.', 'en' from generate_series(1, 60) n`);
  const at = psql(DB, "select public_id || ' ' || email from contact_message where answered_at is null order by received_at desc, public_id desc offset 49 limit 2").split('\n').map(l => l.split(' '));
  assert.ok(at.length === 2 && at.every(([, e]) => e === fixture), 'messages 50 and 51 are the fixture\'s: ' + JSON.stringify(at));
  const [[fiftieth], [fiftyFirst]] = at;
  psql(DB, `update contact_message set received_at = date_trunc('second', (select received_at from contact_message where public_id = '${fiftieth}')) + interval '700 milliseconds' where public_id = '${fiftieth}'`);
  psql(DB, `update contact_message set received_at = date_trunc('second', (select received_at from contact_message where public_id = '${fiftieth}')) + interval '300 milliseconds' where public_id = '${fiftyFirst}'`);
  const results = [];
  for (const state of ['open', 'all']) {
    const seen = []; let before = null; let pages = 0;
    do { const r = await call(po, 'GET', `/admin/contact-messages?state=${state}` + (before ? `&before=${encodeURIComponent(before)}` : '')); assert.equal(r.status, 200); seen.push(...r.body.messages.map(m => m.id)); before = r.body.next; pages++; } while (before && pages < 20);
    const total = Number(psql(DB, `select count(*) from contact_message${state === 'open' ? ' where answered_at is null' : ''}`));
    assert.equal(new Set(seen).size, seen.length, state + ': a message listed twice'); assert.equal(seen.length, total, `${state}: ${seen.length} listed of ${total}`);
    assert.ok(seen.includes(fiftieth) && seen.includes(fiftyFirst), state + ': the same-second pair'); results.push(`${state} ${seen.length}/${total} in ${pages} pages`);
  }
  psql(DB, `delete from contact_message where email = '${fixture}'`);
  return results.join(', ');
});

await check('m8-fix-messages-refused', ENV, 'On the messages screen, "Mark answered" on a message another super administrator already marked (409), or deleted (404): the page is read again, the refusal is said at the top in words, and focus is not lost to the page (review F6; SI 10)', async () => {
  const results = [];
  for (const [what, change, status, errorCode] of [['answered elsewhere', id => psql(DB, `update contact_message set answered_at = now(), answered_by_account_id = ${ownerId} where public_id = '${id}'`), 409, 'contact_message_state_conflict'], ['deleted elsewhere', id => psql(DB, `delete from contact_message where public_id = '${id}'`), 404, 'contact_message_not_found']]) {
    const email = `f6.${results.length}.${tag}@example.test`;
    psql(DB, `insert into contact_message (public_id, received_at, name, email, topic, message, locale) values ('cmsg_' || substr(md5(random()::text) || md5(random()::text), 1, 22), now() - interval '90 minutes', 'Fictional Sender', '${email}', 'other', 'A message of the refusal test.', 'en')`);
    const id = psql(DB, `select public_id from contact_message where email = '${email}'`);
    await po.goto(origin + '/admin/messages'); const item = po.locator('ol.sa-messages > li', { has: po.locator(`a[href="mailto:${email}"]`) }); await item.waitFor({ timeout: 15000 });
    // Changed in the database, as another super administrator's request would: a request from this page would be logged with the click's answer.
    change(id);
    const s = Date.now(); await item.locator('button', { hasText: 'Mark answered' }).click(); assert.deepEqual(await answered(PO, s, `/admin/contact-messages/${id}/answered`), [[status, errorCode]]);
    const said = await po.waitForFunction(() => {
      const line = [...document.querySelectorAll('main [role=alert]')].find(e => !e.closest('ol.sa-messages') && e.textContent.trim() && e.getClientRects().length);
      const focus = document.activeElement; return line && focus && focus !== document.body ? line.textContent.trim() + ' | focus: ' + focus.tagName + (focus.id ? '#' + focus.id : '') : null;
    }, null, { timeout: 10000 }).then(h => h.jsonValue()).catch(async () => `nothing said, or focus lost (active: ${await po.evaluate(() => document.activeElement?.tagName)})`);
    assert.ok(!said.startsWith('nothing said'), what + ': ' + said); results.push(`${what}: ${said}`);
    psql(DB, `delete from contact_message where email = '${email}'`);
  }
  return results.join(' / ');
});

await check('m8-fix-audit-filters', ENV, 'The audit filters fit inside their card at 360, 375 and 390 px: no field, button or hint runs past the card\'s edge (review F7; SI 10)', async () => {
  const size = po.viewportSize(); const out = [];
  try {
    for (const width of [360, 375, 390]) {
      await po.setViewportSize({ width, height: 800 }); await po.goto(origin + '/admin/audit'); await po.locator('form.audit-filters #audit-from').waitFor({ timeout: 15000 }); await sleep(300);
      out.push(...await po.evaluate(w => { const form = document.querySelector('form.audit-filters'); const edge = form.getBoundingClientRect().right;
        return [...form.querySelectorAll('input, select, button, label, p')].filter(e => e.getClientRects().length && e.getBoundingClientRect().right > edge + 0.5).map(e => `${w}px ${e.tagName}${e.id ? '#' + e.id : ''} ends at ${Math.round(e.getBoundingClientRect().right)}, the card at ${Math.round(edge)}`); }, width));
    }
  } finally { if (size) await po.setViewportSize(size); }
  assert.deepEqual(out, []);
});

await check('m8-fix-event-read', ENV, 'On the audit screen, when an event\'s first read fails, closing its line reads nothing and records nothing (review N1)', async () => {
  await po.goto(origin + '/admin/audit'); const line = po.locator('ol.audit-list > li').first(); await line.waitFor({ timeout: 15000 });
  const openButton = line.locator('button[id$="-open"]'); const eventId = (await openButton.getAttribute('id')).match(/^audit-(\d+)-open$/)[1];
  await po.route(`**/api/admin/audit/events/${eventId}`, route => route.abort(), { times: 1 });
  await openButton.click(); await sleep(1500);
  const s = Date.now(); await openButton.click(); await sleep(2500);
  const reads = PO.log.requests.filter(r => r.at >= s && r.path === `/api/admin/audit/events/${eventId}`).length;
  assert.equal(reads, 0, 'reads after closing'); assert.equal(auditSince(s, 'audit.event_opened').length, 0, 'audit.event_opened after closing');
  await po.unroute(`**/api/admin/audit/events/${eventId}`);
});

await check('m8-fix-code-alone', ENV, 'The screen and the server agree on a tracking code standing alone: one joined to a letter such as "é" is no whole code, so the screen sends the message and the server stores it (review N4; SI 4.1, D11)', async () => {
  clear(); const PS = await open(); const ps = await PS.open(); await ps.goto(origin + '/contact'); await ps.locator('#contact-name').waitFor({ timeout: 15000 });
  const email = `alone.${tag}@example.test`;
  await ps.locator('#contact-name').fill('Fictional Sender'); await ps.locator('#contact-email').fill(email); await ps.locator('#contact-topic').selectOption('other');
  await ps.locator('#contact-message').fill('Ma note dit éDCBA-5432-HGFE-9876-NMKJ pour le virement.'); const s = Date.now(); await ps.locator('.contact-form button[type=submit]').click();
  const refusal = await ps.locator('#contact-message-error').waitFor({ timeout: 5000 }).then(() => ps.locator('#contact-message-error').innerText(), () => null);
  assert.equal(refusal, null, 'the screen refused it: ' + refusal);
  assert.deepEqual(await answered(PS, s, '/contact'), [[202, null]]); await PS.close();
  assert.equal(psql(DB, `select count(*) from contact_message where email = '${email}'`), '1'); psql(DB, `delete from contact_message where email = '${email}'`); clear();
});

await check('m8-fix-astral-letter', ENV, 'A tracking code right after or before a letter or digit outside the Basic Multilingual Plane (U+1D400, U+10437, U+1D7CE) is no whole code: the screen sends a message with one before and one after a code, and the server stores it; after such a letter and a space, or next to an emoji, the code stands alone and is refused (re-check R1; SI 4.1, D11)', async () => {
  const code = 'DCBA-5432-HGFE-9876-NMKJ', email = `astral.${tag}@example.test`, base = { name: 'Fictional Sender', email, topic: 'other' };
  // The words around the code must not join it: "says DCBA-5432-HGFE-9876" would itself be five groups standing alone.
  const say = text => `My note reads (${text}) for the transfer.`;
  clear(); const PS = await open(); const ps = await PS.open(); await ps.goto(origin + '/contact'); await ps.locator('#contact-name').waitFor({ timeout: 15000 });
  const fillForm = async text => { await ps.locator('#contact-name').fill(base.name); await ps.locator('#contact-email').fill(email); await ps.locator('#contact-topic').selectOption('other'); await ps.locator('#contact-message').fill(say(text)); };
  await fillForm(`\u{1D400}${code}) and (${code}\u{1D7CE}`); let s = Date.now(); await ps.locator('.contact-form button[type=submit]').click();
  const sent = await answered(PS, s, '/contact', { timeout: 8000 }).catch(() => null);
  const said = await ps.locator('#contact-message-error').innerText({ timeout: 1000 }).catch(() => null);
  assert.ok(sent, 'the screen refused it before sending: ' + said);
  assert.deepEqual(sent, [[202, null]], 'the server refused it; the screen says: ' + said);
  const stored = () => psql(DB, `select count(*) from contact_message where email = '${email}'`), forget = () => psql(DB, `delete from contact_message where email = '${email}'`);
  assert.equal(stored(), '1', 'not stored'); forget(); clear();
  const accepted = [];
  for (const text of [`\u{10437}${code}`, `${code}\u{1D7CE}`, `${code}\u{1D400}`]) { const r = await call(ps, 'POST', '/contact', { ...base, message: say(text) }); accepted.push(r.status + '/' + stored()); forget(); clear(); }
  assert.deepEqual(accepted, ['202/1', '202/1', '202/1'], 'a letter or digit outside the BMP next to the code (status/stored)');
  const refused = [];
  for (const text of [`\u{1D400} ${code}`, `\u{1F30D}${code}`, `${code}\u{1F30D}`]) { const r = await call(ps, 'POST', '/contact', { ...base, message: say(text) }); refused.push([r.status, (r.fields ?? []).find(f => f.name === 'message')?.code ?? 'none']); clear(); }
  assert.deepEqual(refused, [[400, 'tracking_code'], [400, 'tracking_code'], [400, 'tracking_code']], 'codes standing alone');
  await fillForm(`\u{1D400} ${code}`); s = Date.now(); await ps.locator('.contact-form button[type=submit]').click();
  await ps.locator('#contact-message-error').waitFor({ timeout: 5000 }); await sleep(1000);
  assert.equal(PS.log.requests.filter(r => r.at >= s && r.method === 'POST' && r.path === '/api/contact').length, 0, 'a code standing alone was sent');
  await PS.close(); assert.equal(stored(), '0', 'a refused message was stored'); forget(); clear();
  return 'sent and stored from the screen; 3 accepted and 3 refused over HTTP; refused on the screen after a letter and a space';
});

await PF.close();

// ---------------------------------------------------------------- leaks (3.10, 4.4)
// ---------------------------------------------------------------- cleanup after M8
await check('m8-cleanup-recipient-card', ENV, 'A recipient label or the instructions holding a payment card number: refused over HTTP with card_number on that field, and on the details screen before anything is sent, each on its own field (aria-invalid); nothing published (cleanup; SI 6.2, SA 3.5, test 6.5)', async () => {
  const method = 'orange_money', count = () => psql(DB, `select count(*) from payment_method_details where method_id = '${method}'`), before = count();
  const fr = 'Envoyez le don à ce numéro fictif, puis signalez-le ici.';
  const body = () => ({ replaces: null, instructions: { en: 'Send the gift to this fictional number, then report it here.', fr }, recipient: [{ labels: { en: 'Number', fr: 'Numéro' }, value: '+227 90 11 22 03', format: 'text' }], reauth: { currentPassword: 'not checked here', code: '000000' } });
  const field = r => (r.fields ?? []).map(f => f.name + ':' + f.code).join('+'); const got = [];
  for (const put of [b => { b.instructions.en = CARD; }, b => { b.instructions.fr = CARD; }, b => { b.recipient[0].labels.en = CARD; }, b => { b.recipient[0].labels.fr = CARD; }]) {
    clear(); const b = body(); put(b); const r = await call(po, 'POST', `/admin/payment-methods/${method}/details`, b); got.push([r.status, field(r)]);
  }
  clear();
  const want = [/^instructions\W*en:card_number$/, /^instructions\W*fr:card_number$/, /labels\W*en:card_number$/, /labels\W*fr:card_number$/];
  assert.ok(got.every(([status, f], i) => status === 400 && want[i].test(f)), 'over HTTP: ' + JSON.stringify(got));
  await po.goto(origin + `/admin/payment-methods/${method}`);
  const box = po.locator('.staff-card').filter({ has: po.locator('h2', { hasText: /^Recipient details now$/ }) });
  await box.locator('.sa-flow > button').click({ timeout: 15000 });
  await box.locator('#details-en').fill(CARD); await box.locator('#details-fr').fill(fr);
  await box.locator('#details-0-en').fill('Number'); await box.locator('#details-0-fr').fill(CARD); await box.locator('#details-0-value').fill('+227 90 11 22 03');
  const t = Date.now(); await box.locator('.sa-steps button[type=submit]').click();
  await box.locator('#details-0-fr[aria-invalid="true"]').waitFor({ timeout: 10000 });
  const marked = (await box.locator('[aria-invalid="true"]').evaluateAll(es => es.map(e => e.id))).sort();
  assert.deepEqual(marked, ['details-0-fr', 'details-en'], 'fields marked');
  assert.equal(await box.locator('.sa-compare').count(), 0, 'went on to the comparison');
  assert.equal(PO.sentPosts(t).filter(r => r.path.endsWith('/details')).length, 0, 'details sent');
  assert.match(await box.innerText(), /card/i, 'no word about a card number');
  assert.equal(count(), before, 'details published');
  return `4 refused over HTTP (${got.map(g => g[1]).join(', ')}); on the screen ${marked.join(' and ')} marked, nothing sent`;
});

await check('m8-cleanup-subjects', ENV, 'A payment method name and an administrator\'s display name typed as email encoded words reach the owner\'s subjects exactly as typed, never decoded; each Subject header is written as UTF-8 encoded words only, every line within 76 characters (cleanup: every subject encoded, as F3 did for the organisers\' copy)', async () => {
  const word = '=?utf-8?b?' + Buffer.from('Olive Owner').toString('base64') + '?=';
  const id = `enc_${tag}`, person = `${word} Sample`, email = `encoded.${tag}@example.test`; const t = Date.now();
  clear(); let r = await call(po, 'POST', '/admin/payment-methods', { id, labels: { en: word, fr: word }, currency: 'XOF', reauth: { currentPassword: owner.password, code: await code(owner) } });
  assert.equal(r.status, 201, `method: ${r.status} ${r.code}`);
  clear(); r = await call(po, 'POST', '/admin/staff', { email, displayName: person, canDisburse: false, locale: 'en', reauth: { currentPassword: owner.password, code: await code(owner) } });
  assert.ok([200, 201].includes(r.status), `administrator: ${r.status} ${r.code}`); clear();
  const end = Date.now() + 90000; let mails = [];
  while (Date.now() < end) { mails = (await mailTo(owner.email)).filter(m => Date.parse(m.Created) >= t - 1000 && /^(Payment method .* created|Administrator added: )/.test(m.Subject)); if (mails.length >= 2) break; await sleep(1000); }
  assert.equal(mails.length, 2, 'emails to the owner: ' + mails.map(m => m.Subject).join(' | '));
  assert.deepEqual(mails.map(m => m.Subject).sort(), [`Administrator added: ${person}`, `Payment method ${word} created`], 'subjects not as typed');
  const widths = [];
  for (const m of mails) {
    const raw = await (await fetch(`${MAIL_API}/message/${m.ID}/raw`)).text();
    const lines = raw.split(/\r?\n\r?\n/)[0].split(/\r?\n/); const i = lines.findIndex(l => /^Subject:/i.test(l)); assert.ok(i >= 0, 'no Subject header');
    const folded = [lines[i]]; for (let k = i + 1; k < lines.length && /^[ \t]/.test(lines[k]); k++) folded.push(lines[k]);
    widths.push(...folded.map(l => l.length)); assert.ok(folded.every(l => l.length <= 76), 'a Subject line over 76 characters');
    const words = folded.map((l, k) => (k ? l : l.replace(/^Subject:/i, '')).trim()).join(' ').split(/\s+/);
    assert.ok(words.every(w => /^=\?UTF-8\?[QB]\?[^?\s]*\?=$/i.test(w)), 'a Subject not written as encoded words only: ' + m.Subject);
  }
  return `2 subjects as typed; ${widths.length} encoded lines, the longest ${Math.max(...widths)} characters`;
});

await check('m8-leaks', ENV, 'No card number, tracking code, password, authenticator secret or audit person filter in any URL, referrer, console line, storage, backend log line written by this script, audit record or outbox-free email of this run; no content-policy violation or page error', async () => {
  const hits = [];
  for (const P of every) {
    for (const r of P.log.requests) { const f = findSecrets(r.url + ' ' + (r.referer ?? '')); if (f.length) hits.push(`${r.method} ${r.path}: ${f}`); }
    const c = findSecrets(P.log.console.join('\n')); if (c.length) hits.push('console: ' + c);
    if (P.log.violations.length) hits.push('CSP: ' + P.log.violations.join(', ')); if (P.log.pageErrors.length) hits.push('page errors: ' + P.log.pageErrors.join(', '));
  }
  const log = fs.readFileSync(logFile, 'utf8').slice(logStart); const l = findSecrets(log.replace(owner.password, '').replace(admin.password, '')); if (l.length) hits.push('backend log: ' + [...new Set(l)]);
  const audit = psql(DB, `select details::text from audit_event where occurred_at >= to_timestamp(${started / 1000})`); const au = findSecrets(audit); if (au.length) hits.push('audit: ' + [...new Set(au)]);
  for (const m of (await mailTo(ORGANISERS)).filter(x => Date.parse(x.Created) >= started - 1000)) { const full = await mailMessage(m.ID); const f = findSecrets(full.Text + full.HTML); if (f.length) hits.push('email: ' + f); }
  assert.deepEqual(hits, []);
});

// ---------------------------------------------------------------- email off (1.4, 4.10), environment B
process.env.NODE_TLS_REJECT_UNAUTHORIZED = '0';
await check('m8-email-off', ENV_B, 'A server with email off: a message sent from the contact page over HTTPS is answered 202 and stored, and nothing is queued for the organisers (tests 1.4, 4.10)', async () => {
  const t = Date.now(); const PB = await open({ https: true }, originB); const pb = await PB.open(); await pb.goto(originB + '/contact'); await pb.locator('#contact-name').waitFor({ timeout: 15000 });
  await pb.locator('#contact-name').fill('Fictional Sender'); await pb.locator('#contact-email').fill(`off.${tag}@example.test`); await pb.locator('#contact-topic').selectOption('case');
  await pb.locator('#contact-message').fill(message()); await pb.locator('.contact-form button[type=submit]').click(); assert.deepEqual(await answered(PB, t, '/contact'), [[202, null]]);
  assert.equal(psql(DB_B, `select count(*) from contact_message where email = 'off.${tag}@example.test'`), '1');
  assert.equal(psql(DB_B, `select count(*) from email_outbox where category = 'contact' and created_at >= to_timestamp(${t / 1000})`), '0');
  await PB.close();
});

await closeBrowser();
