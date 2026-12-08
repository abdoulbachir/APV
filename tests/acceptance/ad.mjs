// Email addresses joint run (contract 0.13.1, identity-and-security.md 2.1, tests 1.4b and 1.4c of
// contract/tests/security-acceptance.md): the one list contract/tests/email-addresses.json, over HTTP
// wherever an address is accepted, on the screens before anything is sent, and through the real
// outbox to the harness's mail catcher, so an address the site accepts is one it can send to. Then
// the operator command create-admin on the production-rule database. Fictional addresses only. Run
// after m8.mjs.
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { assert, check, ROOT, psql, profile, closeBrowser, secret, sleep, signIn, waitHeading, waitForm, fill, submit, reachAccount, totpAt, mailMessage, signUpByEmail, operator, MAIL_API } from './lib.mjs';

const ENV = 'A: dev profile, HTTP preview, local mail catcher', origin = 'http://127.0.0.1:4173', DB = 'apv-m1b-accept-dev';
const ENV_B = 'B: production rules, HTTPS, email off', DB_B = 'apv-m1b-accept-prod';
const ORGANISERS = 'info@apv.life';
const LIST = JSON.parse(fs.readFileSync(path.join(ROOT, '..', '..', 'contract', 'tests', 'email-addresses.json'), 'utf8'));
const devLog = fs.readFileSync(path.join(ROOT, 'evidence', 'backend-dev.log'), 'utf8');
const o = devLog.match(/super_admin\s+(\S+)\s+password:\s+(\S+)\s+authenticator secret:\s+(\S+)/);
const owner = { email: o[1], password: secret('password', o[2]), secret: secret('authenticator secret', o[3]) };
const tag = crypto.randomBytes(3).toString('hex');
const clear = () => { psql(DB, 'delete from auth_throttle'); psql(DB, 'delete from donation_throttle'); psql(DB, 'delete from contact_throttle'); };
const every = []; const open = async (opts) => { const p = await profile(origin, opts); every.push(p); return p; };
const shown = a => JSON.stringify(a.length > 48 ? a.slice(0, 20) + '…' + a.slice(-20) + ` (${a.length})` : a);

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
const call = (page, method, apiPath, body = undefined) => page.evaluate(async ({ method, apiPath, body }) => {
  const headers = {};
  if (method !== 'GET') headers['X-CSRF-TOKEN'] = (await (await fetch('/api/auth/csrf')).json()).token;
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  const r = await fetch('/api' + apiPath, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) });
  const json = await r.json().catch(() => null);
  return { status: r.status, code: json?.error?.code ?? null, fields: json?.error?.fields ?? null, body: json };
}, { method, apiPath, body });
const field = r => (r.fields ?? []).map(f => f.name + ':' + f.code).join('+');
/** A failure list short enough for one result line: per place, how many went wrong, with the first two. */
function none(wrong) {
  if (wrong.length === 0) return;
  const by = new Map(); for (const w of wrong) { const k = w.split(' ')[0]; by.set(k, [...(by.get(k) ?? []), w]); }
  throw new Error([...by].map(([k, ws]) => `${k}: ${ws.length} wrong, e.g. ${ws.slice(0, 2).map(w => w.slice(k.length + 1)).join('; ')}`).join(' || '));
}
/** Every message the catcher holds that was created since `since`: { ID, To: [{ Address }], ... }. */
async function mailSince(since) {
  const r = await fetch(MAIL_API + '/messages?limit=1000'); if (!r.ok) throw new Error('mail catcher ' + r.status);
  return ((await r.json()).messages ?? []).filter(m => Date.parse(m.Created) >= since - 1000);
}
const ageContact = () => psql(DB, "update contact_message set received_at = received_at - interval '2 hours' where received_at > now() - interval '60 minutes'");
const outboxSince = since => psql(DB, `select count(*) filter (where sent_at is null and abandoned_at is null) || ' ' || count(*) filter (where abandoned_at is not null) || ' ' || coalesce(string_agg(distinct abandon_reason, ','), '-') from email_outbox where created_at >= to_timestamp(${since / 1000})`).split(' ');

const PV = await open(); const pv = await PV.open('/'); await pv.waitForLoadState('load');
const PO = await open(); const po = await PO.open();
clear(); await po.goto(origin + '/sign-in'); await signIn(po, owner.email, owner.password); await waitHeading(po, 'Verify your identity'); await waitForm(po);
await fill(po, { code: await code(owner) }); await submit(po); await reachAccount(po);

// ---------------------------------------------------------------- the list over HTTP (1.4b)
let listSince = 0;
await check('ad-list-http', ENV, `Every address of contract/tests/email-addresses.json (${LIST.accepted.length} accepted, ${LIST.refused.length} refused) at sign-up, sign-in, a new sign-up link, a reset request and the audit log's person filter: each accepted one taken (202; 401 invalid_credentials at sign-in; 200 for the filter), each refused one 400 on its field with the list's code (test 1.4b)`, async () => {
  listSince = Date.now(); const wrong = [];
  const places = [
    ['sign-up', pv, '/auth/register', a => ({ email: a, locale: 'en' }), [202, null], 'email'],
    ['sign-in', pv, '/auth/login', a => ({ email: a, password: 'Not the password of anyone 7' }), [401, 'invalid_credentials'], 'email'],
    ['reset', pv, '/auth/password-reset', a => ({ email: a }), [202, null], 'email'],
    ['resend', pv, '/auth/verify-email/resend', a => ({ email: a }), [202, null], 'email'],
    ['audit person', po, '/admin/audit/search', a => ({ person: a }), [200, null], 'person'],
  ];
  for (const [where, page, apiPath, body, ok, name] of places) {
    for (const { address } of LIST.accepted) {
      clear(); const r = await call(page, 'POST', apiPath, body(address));
      if (r.status !== ok[0] || r.code !== ok[1]) wrong.push(`${where} ${shown(address)}: ${r.status} ${r.code} ${field(r)}, expected ${ok.join(' ')}`);
    }
    for (const { address, code: expected } of LIST.refused) {
      clear(); const r = await call(page, 'POST', apiPath, body(address));
      if (r.status !== 400 || field(r) !== `${name}:${expected}`) wrong.push(`${where} ${shown(address)}: ${r.status} ${r.code} ${field(r)}, expected 400 ${name}:${expected}`);
    }
  }
  none(wrong);
  return `${places.length} places × ${LIST.accepted.length + LIST.refused.length} addresses`;
});

// ---------------------------------------------------------------- the rule and the sender agree (1.4c)
await check('ad-list-mail', ENV, 'Every accepted address of the list, given at sign-up, receives its email in the mail catcher; the outbox abandons none (test 1.4c)', async () => {
  assert.ok(listSince > 0, 'ad-list-http did not run');
  const end = Date.now() + 120000; let missing = [];
  for (;;) {
    const got = new Set((await mailSince(listSince)).flatMap(m => (m.To ?? []).map(t => t.Address.toLowerCase())));
    missing = LIST.accepted.map(x => x.address).filter(a => !got.has(a.toLowerCase()));
    if (missing.length === 0 || Date.now() > end) break; await sleep(2000);
  }
  const [pending, abandoned, reasons] = outboxSince(listSince);
  assert.deepEqual(missing.map(shown), [], `no email to these accepted addresses (outbox: ${pending} pending, ${abandoned} abandoned, ${reasons})`);
  assert.equal(abandoned, '0', 'abandoned messages: ' + reasons);
  return `${LIST.accepted.length} addresses each received their email; ${pending} still pending in the outbox, none abandoned`;
});

// ---------------------------------------------------------------- an empty address and the length in code points (1.4d, contract 0.13.2)
await check('ad-empty-length', ENV, 'An empty address is 400 required where the address is required (sign-up, sign-in, a new sign-up link, a reset request, the contact form) and too_short where it is optional (the audit log\'s person filter); "😀@b.c" (5 code points, 6 UTF-16 units) is too_short at all six (test 1.4d)', async () => {
  const wrong = []; const msg = 'Hello, could you tell me how to give by bank transfer, please?'; ageContact();
  const places = [
    ['sign-up', pv, '/auth/register', a => ({ email: a, locale: 'en' }), 'email', 'required'],
    ['sign-in', pv, '/auth/login', a => ({ email: a, password: 'Not the password of anyone 7' }), 'email', 'required'],
    ['reset', pv, '/auth/password-reset', a => ({ email: a }), 'email', 'required'],
    ['resend', pv, '/auth/verify-email/resend', a => ({ email: a }), 'email', 'required'],
    ['contact', pv, '/contact', a => ({ name: 'Fictional Sender', email: a, topic: 'other', message: msg }), 'email', 'required'],
    ['audit', po, '/admin/audit/search', a => ({ person: a }), 'person', 'too_short'],
  ];
  for (const [where, page, apiPath, body, name, empty] of places)
    for (const [a, expected] of [['', empty], ['\u{1F600}@b.c', 'too_short']]) {
      clear(); const r = await call(page, 'POST', apiPath, body(a));
      if (r.status !== 400 || field(r) !== `${name}:${expected}`) wrong.push(`${where} ${shown(a)}: ${r.status} ${r.code} ${field(r)}, expected 400 ${name}:${expected}`);
    }
  none(wrong);
});

// ---------------------------------------------------------------- the contact form and an address change (1.4b)
await check('ad-contact', ENV, 'The contact form: every refused address 400 on email with the list\'s code and nothing stored; an accepted unusual address is stored and the organisers\' copy is sent with it as the Reply-To (test 1.4b)', async () => {
  const msg = 'Hello, I sent a gift on Monday and it still shows as reported. Could you check it, please?';
  const recent = Number(psql(DB, "select count(*) from contact_message where received_at > now() - interval '60 minutes'"));
  if (recent > 15) psql(DB, "update contact_message set received_at = received_at - interval '2 hours' where received_at > now() - interval '60 minutes'");
  const before = Number(psql(DB, 'select count(*) from contact_message')); const wrong = [];
  for (const { address, code: expected } of LIST.refused) {
    clear(); const r = await call(pv, 'POST', '/contact', { name: 'Fictional Sender', email: address, topic: 'other', message: msg });
    if (r.status !== 400 || field(r) !== `email:${expected}`) wrong.push(`contact ${shown(address)}: ${r.status} ${field(r)}, expected email:${expected}`);
  }
  none(wrong); assert.equal(Number(psql(DB, 'select count(*) from contact_message')), before, 'a refused message was stored');
  const sender = `x_y-z.${tag}+o'brien@mail.example-site.org`; const t = Date.now();
  clear(); const r = await call(pv, 'POST', '/contact', { name: 'Fictional Sender', email: sender, topic: 'other', message: msg });
  assert.equal(r.status, 202, JSON.stringify(r.body));
  const end = Date.now() + 90000; let copy = null;
  while (!copy && Date.now() < end) { copy = (await mailSince(t)).find(m => (m.To ?? []).some(x => x.Address === ORGANISERS) && (m.ReplyTo ?? []).some(x => x.Address === sender)); if (!copy) await sleep(2000); }
  assert.ok(copy, `no organisers' copy with Reply-To ${sender} (outbox: ${outboxSince(t).join(' ')})`);
  assert.deepEqual((await mailMessage(copy.ID)).ReplyTo.map(x => x.Address), [sender]);
  psql(DB, `delete from contact_message where email = '${sender.replace(/'/g, "''")}'`);
  return 'refused: ' + LIST.refused.length + '; sent with Reply-To ' + sender;
});

// ---------------------------------------------------------------- the screens refuse first (1.4b)
const DOTS = ['sample.@example.org', '.sample@example.org', 'sam..ple@example.org'];
/**
 * For each refused address: opens the form afresh (`reopen`), fills `selector`, submits with `send`, and
 * expects the field marked with its error text and no POST to `apiPath`.
 */
async function refusedOnScreen(where, P, page, selector, reopen, send, apiPath, addresses = DOTS) {
  const wrong = [];
  for (const address of addresses) {
    clear(); await reopen(); const t = Date.now(); await page.locator(selector).fill(address); await send();
    let marked = true; try { await page.locator(`${selector}[aria-invalid="true"]`).waitFor({ timeout: 8000 }); } catch { marked = false; }
    await sleep(500); const sent = P.sentPosts(t).filter(r => r.path === '/api' + apiPath).length;
    if (sent) wrong.push(`${where} ${shown(address)}: sent to ${apiPath}`);
    if (!marked) { wrong.push(`${where} ${shown(address)}: not marked`); continue; }
    const described = await page.locator(selector).getAttribute('aria-describedby', { timeout: 3000 }).catch(() => null);
    const text = described ? (await Promise.all(described.split(/\s+/).map(id => page.locator('#' + id).innerText({ timeout: 3000 }).catch(() => '')))).join(' ').trim() : '';
    if (!text) wrong.push(`${where} ${shown(address)}: no error text`);
  }
  return wrong;
}
await check('ad-screens', ENV, 'On the screens, an address with a dot first, last or twice before the "@" is refused before anything is sent, on its own field with its error text: sign-up, sign-in, the contact form, a gift\'s address for updates, adding an administrator, the audit log\'s person filter (test 1.4b)', async () => {
  const wrong = [];
  const PS = await open(); const ps = await PS.open();
  wrong.push(...await refusedOnScreen('sign-up', PS, ps, '#email', async () => { await ps.goto(origin + '/sign-up'); await waitHeading(ps, 'Join our community'); await waitForm(ps); }, () => submit(ps), '/auth/register'));
  wrong.push(...await refusedOnScreen('sign-in', PS, ps, '#email', async () => { await ps.goto(origin + '/sign-in'); await waitHeading(ps, 'Sign in'); await waitForm(ps); await ps.locator('#password').fill('Not the password of anyone 7'); }, () => submit(ps), '/auth/login'));
  wrong.push(...await refusedOnScreen('contact', PS, ps, '#contact-email', async () => {
    await ps.goto(origin + '/contact'); await ps.locator('#contact-name').waitFor({ timeout: 15000 });
    await ps.locator('#contact-name').fill('Fictional Sender'); await ps.locator('#contact-topic').selectOption('other'); await ps.locator('#contact-message').fill('Hello, could you tell me how to give by bank transfer, please?');
  }, () => ps.locator('.contact-form button[type=submit]').click(), '/contact'));
  wrong.push(...await refusedOnScreen('gift', PS, ps, '#updatesEmail', async () => {
    await ps.goto(origin + '/give'); await ps.locator('.donation-recipient').waitFor({ timeout: 15000 });
    await ps.locator('label.donation-method', { has: ps.locator('input[name=method]') }).filter({ has: ps.locator('.donation-currency', { hasText: 'FCFA' }) }).first().locator('input[name=method]').check();
    await ps.locator('#amount').fill('23'); await ps.locator('#payerName').fill('Address Rule Payer'); await ps.getByLabel('Email me when this gift is confirmed or changes').check();
  }, () => ps.locator('.identity-panel form button[type=submit]').click(), '/donations'));
  await PS.close();
  const add = po.locator('.staff-card').filter({ has: po.locator('h2', { hasText: /^Add an administrator$/ }) });
  wrong.push(...await refusedOnScreen('staff', PO, po, '#staff-new-email', async () => {
    await po.goto(origin + '/admin/staff'); await po.locator('ul.sa-people > li').first().waitFor({ timeout: 15000 });
    await add.locator('.sa-flow > button').click(); await add.locator('#staff-new-name').fill('Address Rule Helper');
  }, () => add.locator('form button[type=submit]').click(), '/admin/staff'));
  wrong.push(...await refusedOnScreen('audit', PO, po, '#audit-person', async () => {
    await po.goto(origin + '/admin/audit'); await po.locator('#audit-person').waitFor({ timeout: 15000 }); await sleep(1000);
  }, () => po.locator('form.audit-filters button[type=submit]').click(), '/admin/audit/search'));
  none(wrong);
});

let donor = null; // the account ad-unusual-sign-up makes, for the address change screen
await check('ad-unusual-sign-up', ENV, 'A whole sign-up on the screens with an unusual address the rule accepts (an apostrophe, a +tag, a hyphenated domain): the email arrives, its link works, the account is made; then an address change to a refused address is 400 invalid_format on newEmail (tests 1.4b, 1.4c)', async () => {
  const email = `o'brien.${tag}+gifts@mail.example-site.org`; const password = secret('password', `Fictional ${tag} long password`);
  const PS = await open(); const ps = await PS.open(); clear();
  await signUpByEmail(PS, ps, { email, name: 'Fictional Address Donor', password });
  assert.equal(psql(DB, `select count(*) from account where email_normalized = '${email.toLowerCase().replace(/'/g, "''")}'`), '1');
  const wrong = [];
  for (const address of DOTS) { clear(); const r = await call(ps, 'POST', '/me/email/change', { currentPassword: password, newEmail: address }); if (r.status !== 400 || field(r) !== 'newEmail:invalid_format') wrong.push(`change ${shown(address)}: ${r.status} ${field(r)}`); }
  none(wrong); await PS.close(); donor = { email, password };
  return email;
});

// ---------------------------------------------------------------- the screens read the address as typed (reviewer F1 to F6, owner 2026-12-07)
const IDENTITY = new Set(['sign-up', 'sign-in', 'new-link', 'reset']);
const PLAIN = 'sample.donor@example.org';
const SCREEN_TRIM = LIST.refused.filter(x => (x.trimmedBy ?? []).includes('screens')).map(x => x.address);
const WIDE = [PLAIN + ' ', '　' + PLAIN, PLAIN + ' ']; // white space outside ASCII that String.prototype.trim() removes
const ODD = ['a@[127.0.0.1]', '"quoted"@example.org', 'Sample <sample@example.org>']; // the browser's own check used to stop these first
const IDN = 'donor@bücher.example'; // Chromium's email field sent it as xn--bcher-kva
const LONG = 'a'.repeat(64) + '@' + ('b'.repeat(63) + '.').repeat(2) + 'c'.repeat(63); // 256 characters; cut to 254 it would pass
/** The nine screens that take an address, each opened afresh: [where, P, page, selector, reopen, send, apiPath, key]. */
function nine(PS, ps, PD, pd) {
  const add = po.locator('.staff-card').filter({ has: po.locator('h2', { hasText: /^Add an administrator$/ }) });
  return [
    ['sign-up', PS, ps, '#email', async () => { await ps.goto(origin + '/sign-up'); await waitHeading(ps, 'Join our community'); await waitForm(ps); }, () => submit(ps), '/auth/register', 'email'],
    ['sign-in', PS, ps, '#email', async () => { await ps.goto(origin + '/sign-in'); await waitHeading(ps, 'Sign in'); await waitForm(ps); await ps.locator('#password').fill('Not the password of anyone 7'); }, () => submit(ps), '/auth/login', 'email'],
    ['new-link', PS, ps, '#email', async () => { await ps.goto(origin + '/auth/verify-email'); await ps.locator('#email').waitFor({ timeout: 15000 }); await waitForm(ps); }, () => submit(ps), '/auth/verify-email/resend', 'email'],
    ['reset', PS, ps, '#email', async () => { await ps.goto(origin + '/auth/forgot-password'); await ps.locator('#email').waitFor({ timeout: 15000 }); await waitForm(ps); }, () => submit(ps), '/auth/password-reset', 'email'],
    ['change', PD, pd, '#newEmail', async () => {
      if (!donor) throw new Error('no account from ad-unusual-sign-up');
      await pd.goto(origin + '/account/email'); await pd.locator('#newEmail').waitFor({ timeout: 15000 }); await pd.locator('#currentPassword').fill(donor.password);
    }, () => pd.locator('section[aria-labelledby="change-email-title"] button[type=submit]').click(), '/me/email/change', 'newEmail'],
    ['contact', PS, ps, '#contact-email', async () => {
      await ps.goto(origin + '/contact'); await ps.locator('#contact-name').waitFor({ timeout: 15000 });
      await ps.locator('#contact-name').fill('Fictional Sender'); await ps.locator('#contact-topic').selectOption('other'); await ps.locator('#contact-message').fill('Hello, could you tell me how to give by bank transfer, please?');
    }, () => ps.locator('.contact-form button[type=submit]').click(), '/contact', 'email'],
    ['gift', PS, ps, '#updatesEmail', async () => {
      await ps.goto(origin + '/give'); await ps.locator('.donation-recipient').waitFor({ timeout: 15000 });
      await ps.locator('label.donation-method', { has: ps.locator('input[name=method]') }).filter({ has: ps.locator('.donation-currency', { hasText: 'FCFA' }) }).first().locator('input[name=method]').check();
      await ps.locator('#amount').fill('23'); await ps.locator('#payerName').fill('Address Rule Payer'); await ps.getByLabel('Email me when this gift is confirmed or changes').check();
    }, () => ps.locator('.identity-panel form button[type=submit]').click(), '/donations', 'updatesEmail'],
    ['staff', PO, po, '#staff-new-email', async () => {
      await po.goto(origin + '/admin/staff'); await po.locator('ul.sa-people > li').first().waitFor({ timeout: 15000 });
      await add.locator('.sa-flow > button').click(); await add.locator('#staff-new-name').fill('Address Rule Helper');
    }, () => add.locator('form button[type=submit]').click(), '/admin/staff', 'email'],
    ['audit', PO, po, '#audit-person', async () => { await po.goto(origin + '/admin/audit'); await po.locator('#audit-person').waitFor({ timeout: 15000 }); await sleep(1000); },
      () => po.locator('form.audit-filters button[type=submit]').click(), '/admin/audit/search', 'person'],
  ];
}
/** Sends the form and returns the value of `key` in the body POSTed to `apiPath`, or undefined if nothing was sent. */
async function sentAs(page, apiPath, key, send) {
  const req = page.waitForRequest(r => r.method() === 'POST' && new URL(r.url()).pathname === '/api' + apiPath, { timeout: 10000 }).catch(() => null);
  await send(); const r = await req; if (!r) return undefined;
  try { return JSON.parse(r.postData() ?? 'null')?.[key]; } catch { return undefined; }
}
async function donorPage() {
  const PD = await open(); const pd = await PD.open(); if (!donor) return [PD, pd];
  clear(); await pd.goto(origin + '/sign-in'); await signIn(pd, donor.email, donor.password); await reachAccount(pd); return [PD, pd];
}

await check('ad-screens-trim', ENV, 'The screens trim as String.prototype.trim() does, then send: at sign-up, sign-in, a new sign-up link and a reset request, the list\'s "screens" entries (a space first, a tab or a line break last) and a no-break space, U+3000 or U+2028 at an end are sent trimmed in every browser; the address change, contact, gift and audit screens too (reviewer F1, F2; I&S 2.1)', async () => {
  const wrong = []; const PS = await open(); const ps = await PS.open(); const [PD, pd] = await donorPage(); ageContact();
  for (const [where, , page, selector, reopen, send, apiPath, key] of nine(PS, ps, PD, pd)) {
    if (where === 'staff') continue; // goes on to the re-check step, nothing is sent yet; its reading is checked in ad-screens-typed
    for (const a of IDENTITY.has(where) ? [...SCREEN_TRIM, ...WIDE] : [SCREEN_TRIM[0], WIDE[0]]) {
      clear(); try { await reopen(); await page.locator(selector).fill(a); } catch (e) { wrong.push(`${where} ${shown(a)}: ${String(e.message).split('\n')[0]}`); continue; }
      const got = await sentAs(page, apiPath, key, send); if (got !== PLAIN) wrong.push(`${where} ${shown(a)}: sent ${got === undefined ? 'nothing' : shown(got)}`);
    }
  }
  await PS.close(); await PD.close(); ageContact(); none(wrong);
});

await check('ad-screens-site', ENV, 'The screens check the address as typed, never the browser: an address literal, a quoted part and a display name are refused by the site, on the field with its words, at sign-up, sign-in, a new sign-up link and a reset request; "donor@bücher.example" is refused at all nine screens, nothing sent (reviewer F2, F3; owner: refuse)', async () => {
  const wrong = []; const PS = await open(); const ps = await PS.open(); const [PD, pd] = await donorPage();
  for (const [where, P, page, selector, reopen, send, apiPath] of nine(PS, ps, PD, pd)) {
    try { wrong.push(...await refusedOnScreen(where, P, page, selector, reopen, send, apiPath, IDENTITY.has(where) ? [...ODD, IDN] : [IDN])); }
    catch (e) { wrong.push(`${where}: ${String(e.message).split('\n')[0]}`); }
  }
  await PS.close(); await PD.close(); none(wrong);
});

await check('ad-screens-typed', ENV, 'Adding an administrator: a refused address puts focus on the address field; a Kelvin sign or a Greek varia is refused as typed, not changed by NFC; a 256-character address is refused there and at the audit filter, not cut to 254 (reviewer F4, F5, F6)', async () => {
  const wrong = []; const S = Object.fromEntries(nine(null, null, null, null).map(e => [e[0], e]));
  wrong.push(...await refusedOnScreen(...S.staff.slice(0, 7), ['Kelvin@example.org', 'o`brien@example.org', LONG]));
  wrong.push(...await refusedOnScreen(...S.audit.slice(0, 7), [LONG]));
  clear(); await S.staff[4](); await po.locator('#staff-new-email').fill('.sample@example.org'); await S.staff[5]();
  await po.locator('#staff-new-email[aria-invalid="true"]').waitFor({ timeout: 8000 }).catch(() => {}); await sleep(300);
  const focused = await po.evaluate(() => document.activeElement?.id || document.activeElement?.tagName);
  if (focused !== 'staff-new-email') wrong.push(`staff focus: on ${focused} after a refused address`);
  none(wrong);
});

// ---------------------------------------------------------------- the operator command (1.4b)
await check('ad-operator', ENV_B, 'create-admin with an address with a dot last before the "@": refused with a message, no account; with an unusual address the rule accepts: created (test 1.4b)', async () => {
  const before = psql(DB_B, 'select count(*) from account');
  for (const address of DOTS) {
    const r = await operator('create-admin', [address, 'Address Rule Admin']);
    assert.notEqual(r.code, 0, `${address} accepted: ${r.out.slice(-300)}`); assert.match(r.out, /address|email/i, r.out.slice(-300));
  }
  assert.equal(psql(DB_B, 'select count(*) from account'), before, 'an account was made');
  const good = `first.last+ops.${tag}@example-site.org`; const made = await operator('create-admin', [good, 'Address Rule Admin']);
  assert.equal(made.code, 0, made.out.slice(-300)); if (made.credential) secret('one-time credential', made.credential);
  assert.equal(psql(DB_B, `select count(*) from account where email_normalized = '${good.toLowerCase()}'`), '1');
  return `${DOTS.length} refused; ${good} created`;
});

for (const p of every) await p.close().catch(() => {});
await closeBrowser();
