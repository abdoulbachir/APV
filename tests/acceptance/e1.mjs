// Email milestone joint run (env A, dev profile): contract/email.md 0.8.0 and 0.8.1 through the real
// frontend, the real backend and the harness's own mail catcher. Sign-up by its link, the messages
// themselves, used and replaced links, an address that already has an account, a lost answer on the
// finishing page, password reset by email, changing and proving the address, gift emails to a guest
// and to an account, opting out, and a search for every link token. Fictional accounts only.
// Run after m3.mjs: it proves the development donor's address.
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { assert, check, EVIDENCE, psql, profile, closeBrowser, secret, secrets, findSecrets, sleep, waitHeading, waitForm, fill, submit, settle, signIn, signOut, staffSignIn,
  reachAccount, pathOf, noticeText, alertText, fieldError, loseAnswerOnce, waitMail, mailTo, mailCount, linkIn, signUpByEmail, chooseFcfa } from './lib.mjs';

const ENV = 'A: dev profile, HTTP preview, local mail catcher', origin = 'http://127.0.0.1:4173', DB = 'apv-m1b-accept-dev';
const devLog = () => fs.readFileSync(path.join(EVIDENCE, 'backend-dev.log'), 'utf8');
const o = devLog().match(/super_admin\s+(\S+)\s+password:\s+(\S+)\s+authenticator secret:\s+(\S+)/), d = devLog().match(/donor\s+(\S+)\s+password:\s+(\S+)/);
const staff = { email: o[1], password: secret('password', o[2]), secret: secret('authenticator secret', o[3]) };
const devDonor = { email: d[1], password: secret('password', d[2]) };
const tag = crypto.randomBytes(3).toString('hex');
const person = (who, pw) => ({ email: `${who}.${tag}@example.test`, name: 'Fictional ' + who, password: secret('password', pw) });
const clear = () => { psql(DB, 'delete from auth_throttle'); psql(DB, 'delete from donation_throttle'); };
const posts = (P, t, p) => P.posts(t).filter(r => !p || r.path === p).map(r => [r.path, r.status]);
const html = m => m.HTML ?? '';
const every = [];                                     // every profile, for the leak search at the end
const open = async (opts) => { const p = await profile(origin, opts); every.push(p); return p; };
clear();

// ---------------------------------------------------------------- sign-up, in French
const F = person('lea', 'Nv4 cobalt-meadow heron 5523');
const PF = await open({ locale: 'fr' }); const pf = await PF.open();
const { message: welcomeMail, link: firstLink } = await signUpByEmail(PF, pf, { email: F.email, name: F.name, password: F.password, locale: 'fr' });
await check('e1-message', ENV, 'The sign-up email (French, as the page was): from APV-GAKASINAY <info@apv.life>, Reply-To info@apv.life, an HTML part and a plain-text copy, the logo attached inline by Content-ID, no remote image, and one link {origin}/auth/verify-email#{43 base64url characters}', async () => {
  const m = welcomeMail;
  assert.equal(m.From.Address, 'info@apv.life'); assert.equal(m.From.Name, 'APV-GAKASINAY');
  assert.deepEqual(m.ReplyTo.map(r => r.Address), ['info@apv.life']);
  assert.ok(m.Text.length > 100 && html(m).length > 500, 'both parts');
  assert.match(m.Subject, /inscription|compte/i, 'French subject: ' + m.Subject);
  assert.equal(m.Inline.length, 1); assert.equal(m.Inline[0].ContentType, 'image/png');
  assert.ok(html(m).includes('cid:' + m.Inline[0].ContentID), 'the HTML shows the inline logo');
  assert.ok(!/<img[^>]+src=["']https?:/i.test(html(m)), 'a remote image');
  assert.match(firstLink.token, /^[A-Za-z0-9_-]{43}$/);
  assert.equal((m.Text.match(/#[A-Za-z0-9_-]{43}/g) ?? []).length, 1, 'one token in the text');
  assert.ok(!html(m).includes(F.password), 'nothing typed');
  return `subject "${m.Subject}"; inline ${m.Inline[0].ContentType}; ${m.Text.length} characters of text`;
});
await check('e1-signup-fr', ENV, 'The French sign-up ends signed in on the welcome screen, and the account is a donor with a verified address, in French', async () => {
  assert.equal(pathOf(pf), '/auth/verify-email');
  const m = await pf.evaluate(() => fetch('/api/me', { credentials: 'same-origin' }).then(r => r.json()));
  assert.equal(m.email, F.email); assert.equal(m.emailVerified, true); assert.equal(m.role, 'donor');
  return 'welcome shown; /me 200, verified';
});

// ---------------------------------------------------------------- a used link
await check('e1-used-link', ENV, 'The same link opened again, in another browser: the page checks it (400 credential_invalid), says it no longer works and offers a new one; nothing changes', async () => {
  const X = await open(); const x = await X.open(); const t = Date.now();
  await x.goto(firstLink.url); await waitHeading(x, 'Create your account'); await x.locator('.identity-panel .identity-error').waitFor({ timeout: 15000 });
  assert.deepEqual(posts(X, t), [['/api/auth/verify-email/check', 400]]);
  assert.match(await alertText(x), /no longer works/); assert.equal(await x.locator('#displayName').count(), 0);
  assert.equal(await x.locator('#email').count(), 1, 'a form for a new link');
  assert.equal(psql(DB, `select count(*) from account where email_normalized='${F.email}'`), '1');
  return 'one check, refused; the resend form is offered';
});

// ---------------------------------------------------------------- resend: only the newest link works
const N = person('noor', 'Pk2 ember-willow thistle 8840');
await check('e1-resend', ENV, '"Resend email" on the check-your-email view: one POST (202) per press, a second email arrives; the first link then no longer works, the second does', async () => {
  clear(); const PN = await open(); const pn = await PN.open(); let t = Date.now();
  await pn.goto(origin + '/sign-up'); await waitHeading(pn, 'Join our community'); await waitForm(pn);
  await fill(pn, { email: N.email }); await submit(pn); await waitHeading(pn, 'Check your email');
  const first = linkIn(await waitMail(N.email, { since: t }), origin, '/auth/verify-email');
  t = Date.now(); await pn.locator('.identity-panel form button[type=submit]').click(); await settle(pn);
  assert.deepEqual(posts(PN, t), [['/api/auth/verify-email/resend', 202]]); assert.match(await noticeText(pn), /we sent a new link/);
  const second = linkIn(await waitMail(N.email, { count: 1 }), origin, '/auth/verify-email');
  assert.notEqual(first.token, second.token);
  t = Date.now(); await pn.goto(first.url); await pn.locator('.identity-panel .identity-error').waitFor({ timeout: 15000 });
  assert.deepEqual(posts(PN, t), [['/api/auth/verify-email/check', 400]]);
  // A new load: a goto that changes only the fragment would not restart the application.
  await pn.goto(origin + '/'); t = Date.now(); await pn.goto(second.url); await pn.locator('#displayName').waitFor({ timeout: 15000 });
  assert.deepEqual(posts(PN, t), [['/api/auth/verify-email/check', 200]]);
  return 'two emails; the first link refused, the second accepted';
});

// ---------------------------------------------------------------- an address that already has an account
await check('e1-existing', ENV, 'Signing up with an address that already has an account: the same 202 and the same screen; no pending sign-up; the owner of the address gets an email that carries no sign-up link', async () => {
  clear(); const PX = await open(); const px = await PX.open(); const before = await mailCount(F.email); const t = Date.now();
  await px.goto(origin + '/sign-up'); await waitHeading(px, 'Join our community'); await waitForm(px);
  await fill(px, { email: F.email }); await submit(px); await waitHeading(px, 'Check your email');
  assert.deepEqual(posts(PX, t), [['/api/auth/register', 202]]);
  assert.equal(psql(DB, `select count(*) from pending_signup where email_normalized='${F.email}'`), '0');
  const m = await waitMail(F.email, { count: before });
  assert.ok(!m.Text.includes('/auth/verify-email'), 'a sign-up link'); assert.ok(m.Text.includes(origin + '/sign-in'), 'the sign-in link');
  return `"${m.Subject}" (French, the account's language), with the sign-in link`;
});

// ---------------------------------------------------------------- lost answer on the finishing page
await check('e1-lost-finish', ENV, 'The answer of the finishing page is lost after the server created the account: the page reads GET /me, finds the person signed in and welcomes them; the request is not sent again', async () => {
  clear(); const L = person('lost', 'Qm7 copper-lagoon wren 3391'); const PL = await open(); const pl = await PL.open(); let t = Date.now();
  await pl.goto(origin + '/sign-up'); await waitHeading(pl, 'Join our community'); await waitForm(pl);
  await fill(pl, { email: L.email }); await submit(pl); await waitHeading(pl, 'Check your email');
  const link = linkIn(await waitMail(L.email, { since: t }), origin, '/auth/verify-email');
  await pl.goto(link.url); await pl.locator('#displayName').waitFor({ timeout: 15000 });
  const lost = await loseAnswerOnce(PL, '/api/auth/verify-email', { keepCookie: true }); t = Date.now();
  await fill(pl, { displayName: L.name, password: L.password, passwordConfirm: L.password }); await submit(pl);
  await waitHeading(pl, 'You’re part of the community!', 20000); await lost.stop();
  assert.equal(lost.status, 200); assert.equal(PL.sentPosts(t).filter(r => r.path === '/api/auth/verify-email').length, 1);
  assert.equal(psql(DB, `select count(*) from account where email_normalized='${L.email}'`), '1');
  return 'one POST (200, answer dropped), then the welcome from GET /me';
});

// ---------------------------------------------------------------- password reset by email
const R = person('rami', 'Bx9 tundra-poplar finch 1176'); const R2pw = secret('password', 'Bx9 tundra-poplar finch 2287');
const PR = await open(); const pr = await PR.open(); clear();
await signUpByEmail(PR, pr, { email: R.email, name: R.name, password: R.password });   // stays signed in: "another device"
await check('e1-reset', ENV, 'Forgot password, from the sign-in screen: the same answer for any address; the link opens the reset page, which asks for the new password only; on success every session of the account ends, a notice is emailed, the new password signs in and the old one does not', async () => {
  clear(); const PA = await open(); const pa = await PA.open('/sign-in'); await waitHeading(pa, 'Sign in'); await waitForm(pa);
  await pa.getByRole('link', { name: 'Forgot your password?' }).click(); await waitHeading(pa, 'Reset your password'); await waitForm(pa);
  const outboxBefore = psql(DB, 'select count(*) from email_outbox');
  let t = Date.now(); await fill(pa, { email: `nobody.${tag}@example.test` }); await submit(pa); await settle(pa);
  assert.deepEqual(posts(PA, t), [['/api/auth/password-reset', 202]]); assert.match(await noticeText(pa), /If an account exists for this address/);
  assert.equal(psql(DB, 'select count(*) from email_outbox'), outboxBefore, 'nothing queued for an unknown address');
  const before = await mailCount(R.email); t = Date.now();
  await fill(pa, { email: R.email }); await submit(pa); await settle(pa);
  assert.deepEqual(posts(PA, t), [['/api/auth/password-reset', 202]]);
  const link = linkIn(await waitMail(R.email, { count: before }), origin, '/auth/set-password');
  t = Date.now(); await pa.goto(link.url); await waitHeading(pa, 'Choose a new password'); await waitForm(pa);
  assert.equal(await pa.locator('#credential').count(), 0); assert.equal(PA.sentPosts(t).length, 0, 'opening the link sends nothing');
  assert.ok(!pa.url().includes('#'));
  const notices = await mailCount(R.email); t = Date.now();
  await fill(pa, { newPassword: R2pw }); await submit(pa); await settle(pa);
  assert.deepEqual(posts(PA, t, '/api/auth/set-password'), [['/api/auth/set-password', 204]]);
  assert.equal(pathOf(pa), '/sign-in'); assert.match(await noticeText(pa), /Your password is set/);
  await pr.goto(origin + '/account'); await waitHeading(pr, 'Sign in');
  const notice = await waitMail(R.email, { count: notices }); assert.ok(!/#[A-Za-z0-9_-]{43}/.test(notice.Text), 'the notice carries no link token');
  await signIn(pa, R.email, R.password); assert.match(await fieldError(pa, 'password'), /could not sign you in/);
  clear(); await pa.locator('#password').fill(R2pw); await pa.locator('#email').fill(R.email); t = Date.now(); await submit(pa); await settle(pa);
  assert.equal(PA.posts(t)[0].status, 200);
  return `unknown address: 202 and nothing queued; reset link 204; the other session signed out; notice "${notice.Subject}"`;
});
await check('e1-reset-staff', ENV, 'Forgot password for a staff address: the same answer; the email carries no reset link (staff are reset by the operator)', async () => {
  clear(); const PS = await open(); const ps = await PS.open('/auth/forgot-password'); await waitHeading(ps, 'Reset your password'); await waitForm(ps);
  const before = await mailCount(staff.email); const t = Date.now();
  await fill(ps, { email: staff.email }); await submit(ps); await settle(ps);
  assert.deepEqual(posts(PS, t), [['/api/auth/password-reset', 202]]);
  const m = await waitMail(staff.email, { count: before }); assert.ok(!m.Text.includes('/auth/set-password#'), 'a reset link went to staff');
  return `"${m.Subject}", no link`;
});

// ---------------------------------------------------------------- changing the address
const Rnew = `rami.new.${tag}@example.test`;
/** The body of the last GET /me answered 200: the log keeps an answer as soon as it arrives and its body once read, so wait for the body. */
async function meRead(P) {
  let m; for (let i = 0; i < 50 && !(m = P.log.responses.filter(r => r.path === '/api/me' && r.status === 200).at(-1))?.body; i++) await sleep(100);
  return m.body;
}

await check('e1-change', ENV, 'Changing the address: a wrong password is refused on its field and the session stays; with the password, a link goes to the new address and nothing changes yet; opened in another browser, the page sends nothing until its button is pressed (204); every session ends, the old address gets a notice with the new one masked, and the new address signs in, verified', async () => {
  clear(); await pr.goto(origin + '/sign-in'); await signIn(pr, R.email, R2pw); await reachAccount(pr);
  await pr.getByRole('link', { name: 'Email settings' }).click(); await pr.locator('#newEmail').waitFor({ timeout: 15000 });
  let t = Date.now(); await pr.locator('#newEmail').fill(Rnew); await pr.locator('#currentPassword').fill('not the password at all 00');
  await pr.locator('#currentPassword').press('Enter'); await pr.locator('#currentPassword-server').waitFor({ timeout: 15000 });
  assert.deepEqual(posts(PR, t, '/api/me/email/change'), [['/api/me/email/change', 401]]);
  t = Date.now(); await pr.locator('#currentPassword').fill(R2pw); await pr.locator('#currentPassword').press('Enter');
  await pr.getByText('Open the link we sent to the new address').waitFor({ timeout: 15000 });
  assert.deepEqual(posts(PR, t, '/api/me/email/change'), [['/api/me/email/change', 202]]);
  assert.equal(psql(DB, `select count(*) from account where email_normalized='${R.email}'`), '1', 'nothing changes yet');
  const link = linkIn(await waitMail(Rnew, { since: t }), origin, '/auth/confirm-email');
  const oldBefore = await mailCount(R.email);
  const PX = await open(); const px = await PX.open(); t = Date.now();
  await px.goto(link.url); await waitHeading(px, 'Confirm your email address'); await waitForm(px); await sleep(500);
  assert.equal(PX.sentPosts(t).length, 0, 'opening the page sent something');
  t = Date.now(); await px.locator('.identity-panel button.identity-primary').click(); await px.getByText('Your email address is confirmed.').waitFor({ timeout: 15000 });
  assert.deepEqual(posts(PX, t, '/api/auth/email-change/confirm'), [['/api/auth/email-change/confirm', 204]]);
  await pr.goto(origin + '/account'); await waitHeading(pr, 'Sign in');
  const notice = await waitMail(R.email, { count: oldBefore }); assert.match(notice.Text, /•/, 'the new address masked'); assert.ok(!notice.Text.includes(Rnew), 'the new address in clear');
  clear(); await signIn(pr, Rnew, R2pw); await reachAccount(pr);
  const m = await meRead(PR); assert.equal(m.email, Rnew); assert.equal(m.emailVerified, true);
  return `401 then 202; confirm 204 from another browser; the old session signed out; notice "${notice.Subject}" to the old address`;
});

// ---------------------------------------------------------------- proving the current address (accounts made before 0.8.0)
await check('e1-prove', ENV, 'The development donor (an account from before 0.8.0, address not proved) asks for a confirmation link from Email settings; opening it in the same browser and pressing the button proves the address (204) and ends no session', async () => {
  clear(); const PD = await open(); const pd = await PD.open('/sign-in'); await signIn(pd, devDonor.email, devDonor.password); await reachAccount(pd);
  await pd.getByRole('link', { name: 'Email settings' }).click(); await pd.getByText('Not confirmed yet').waitFor({ timeout: 15000 });
  let t = Date.now(); await pd.getByRole('button', { name: 'Send me a confirmation link' }).click(); await pd.getByText('Open the link we sent to your address').waitFor({ timeout: 15000 });
  assert.deepEqual(posts(PD, t, '/api/me/email/verify'), [['/api/me/email/verify', 202]]);
  const link = linkIn(await waitMail(devDonor.email, { since: t }), origin, '/auth/confirm-email');
  await pd.goto(link.url); await waitHeading(pd, 'Confirm your email address'); await waitForm(pd);
  t = Date.now(); await pd.locator('.identity-panel button.identity-primary').click(); await pd.getByText('Your email address is confirmed.').waitFor({ timeout: 15000 });
  assert.deepEqual(posts(PD, t, '/api/auth/email-change/confirm'), [['/api/auth/email-change/confirm', 204]]);
  await pd.goto(origin + '/account'); await waitHeading(pd, 'My account');
  const m = await meRead(PD); assert.equal(m.emailVerified, true);
  return 'proved; still signed in';
});

// ---------------------------------------------------------------- gift emails
const PS = await open(); const admin = await PS.open('/sign-in'); clear(); await staffSignIn(admin, staff);
const hurry = () => psql(DB, "update gift_email_event set due_at = created_at - interval '1 second' where handled_at is null");
async function outcome(payer, timeout = 120000) {
  const end = Date.now() + timeout;
  while (Date.now() < end) {
    hurry(); const v = psql(DB, `select coalesce(e.outcome, '') from gift_email_event e join donation g on g.id = e.donation_id where g.payer_name = '${payer}' order by e.id desc limit 1`);
    if (v) return v; await sleep(2000);
  }
  throw new Error('no outcome for ' + payer);
}
async function report(page, payer, updatesEmail = null) {
  clear(); await page.goto(origin + '/give'); await page.locator('.donation-recipient').waitFor({ timeout: 15000 }); await chooseFcfa(page);
  await page.locator('#amount').fill('23'); await page.locator('#payerName').fill(payer);
  if (updatesEmail) { await page.getByLabel('Email me when this gift is confirmed or changes').check(); await page.locator('#updatesEmail').fill(updatesEmail); }
  await page.locator('.identity-panel form button[type=submit]').click(); await page.locator('.donation-tracking').waitFor({ timeout: 15000 });
  return secret('tracking code', (await page.locator('.donation-tracking').innerText()).trim());
}
const idOf = payer => psql(DB, `select public_id from donation where payer_name = '${payer}' order by id desc limit 1`);
async function confirm(payer) {
  clear(); await admin.goto(origin + '/admin/donations/' + idOf(payer)); await admin.locator('#caseCode').waitFor({ timeout: 15000 });
  await admin.locator('#caseCode').fill('FUND'); await admin.locator('#confirmedAmount').fill('23');
  await admin.locator('#receivedOn').fill(new Date().toISOString().slice(0, 10)); await admin.locator('#listing').selectOption('as_requested');
  await admin.locator('.donation-action button.identity-primary').first().click(); await admin.locator('.donation-ok').waitFor({ timeout: 15000 });
}
async function reject(payer, silent) {
  clear(); await admin.goto(origin + '/admin/donations/' + idOf(payer)); await admin.locator('#reason').waitFor({ timeout: 15000 });
  await admin.locator('#reason').selectOption('not_received'); if (silent) await admin.locator('input[name=silent]').check();
  await admin.locator('.donation-action button.donation-secondary').click(); await admin.locator('.donation-ok').waitFor({ timeout: 15000 });
}

const G = `guest.${tag}@example.test`;
const PG = await open(); const guest = await PG.open();
let optOut = null;
await check('e1-gift-guest', ENV, 'A guest gives with "Email me when this gift is confirmed or changes": once confirmed and the hold has passed, the confirmed-gift email reaches that address: the general-fund wording, the reference, "Track this donation" to /track, the not-a-tax-receipt notice, the opt-out link in its footer and in List-Unsubscribe; never the tracking code, the payer name or the amount typed', async () => {
  const payer = 'E1 Guest Payer ' + tag; const code = await report(guest, payer, G);
  assert.equal(psql(DB, `select count(*) from donation where payer_name='${payer}' and updates_email is not null`), '1');
  await confirm(payer); assert.equal(await outcome(payer), 'queued');
  const m = await waitMail(G, { subject: /confirmed/ });
  assert.match(m.Subject, /^Your donation is confirmed · \S+/);
  for (const part of [m.Text, html(m), JSON.stringify(m.headers)]) { assert.ok(!part.includes(code), 'the tracking code'); assert.ok(!part.includes(code.replace(/-/g, '')), 'the tracking code, ungrouped'); assert.ok(!part.includes(payer), 'the payer name'); }
  assert.match(m.Text, /Fund: General fund/); assert.ok(!/Case:|family's|fundraising goal/i.test(m.Text), 'case wording on a fund email');
  assert.ok(m.Text.includes(origin + '/track'), 'Track this donation'); assert.match(m.Text, /not a tax receipt/);
  optOut = linkIn(m, origin, '/email/opt-out');
  assert.ok((m.headers['List-Unsubscribe'] ?? []).join(' ').includes(optOut.url), 'List-Unsubscribe');
  assert.ok(!m.Text.includes(origin + '/account'), 'an account link in a guest email');
  return `"${m.Subject}"`;
});
await check('e1-opt-out', ENV, 'The opt-out link, opened in a fresh browser: the page names no account and sends nothing on load; its one button sends one POST (204); a later gift reported with that address and confirmed sends nothing (the address is suppressed)', async () => {
  const PO = await open(); const po = await PO.open(); let t = Date.now();
  await po.goto(optOut.url); await waitHeading(po, 'Stop gift emails'); await waitForm(po); await sleep(500);
  assert.equal(PO.sentPosts(t).length, 0); assert.ok(!po.url().includes('#'));
  assert.ok(!/account|sign in/i.test(await po.locator('.identity-panel').innerText()), 'the page speaks of an account');
  const suppressed = Number(psql(DB, 'select count(*) from email_suppression'));
  t = Date.now(); await po.locator('.identity-panel button.identity-primary').click(); await po.getByText('Done. We will not send gift emails').waitFor({ timeout: 15000 });
  assert.deepEqual(posts(PO, t), [['/api/email/opt-out', 204]]);
  assert.equal(Number(psql(DB, 'select count(*) from email_suppression')), suppressed + 1);
  const payer = 'E1 Guest Again ' + tag; const before = await mailCount(G); await report(guest, payer, G); await confirm(payer);
  const out = await outcome(payer); await sleep(20000);
  assert.equal(await mailCount(G), before, 'an email after opting out'); assert.notEqual(out, 'queued');
  return `204; suppression +1; the next confirmed gift: outcome ${out}, no email`;
});
await check('e1-reject', ENV, 'A rejected guest gift is emailed without the amount typed; "do not tell the donor" on the review screen sends nothing', async () => {
  const H = `guest.r.${tag}@example.test`;
  const told = 'E1 Rejected Told ' + tag; await report(guest, told, H); await reject(told, false); assert.equal(await outcome(told), 'queued');
  const m = await waitMail(H); assert.ok(!/\$\s?23\b|\b23(\.00)?\s?(\$|USD)/.test(m.Text + html(m)), 'the amount typed'); assert.ok(!m.Text.includes(told));
  const quiet = 'E1 Rejected Quiet ' + tag; const before = await mailCount(H); await report(guest, quiet, H); await reject(quiet, true);
  await sleep(2000); hurry(); await sleep(50000);   // the hold worker runs every 30 s, the outbox every 15 s
  assert.equal(await mailCount(H), before, 'a silent rejection was emailed');
  return `told: "${m.Subject}"; silent: no email`;
});
await check('e1-gift-account', ENV, 'A gift reported while signed in (the changed, verified address): the email goes to the account\'s address with "Manage email preferences" to /account and no opt-out token; after turning gift emails off in Email settings, the next confirmed gift sends nothing', async () => {
  const payer = 'E1 Account Payer ' + tag; await report(pr, payer); await confirm(payer); assert.equal(await outcome(payer), 'queued');
  const m = await waitMail(Rnew, { subject: /confirmed/ });
  assert.ok(m.Text.includes(origin + '/account'), 'Manage email preferences'); assert.ok(!m.Text.includes('/email/opt-out'), 'an opt-out token');
  assert.ok(m.Text.includes(origin + '/account/gifts'), 'Track your donations');
  clear(); await pr.goto(origin + '/account/email'); const box = pr.getByLabel(/Email me when one of my gifts/); await box.waitFor({ timeout: 15000 });
  // The switch shows the saved value: it changes once the server has answered.
  const t = Date.now(); await box.click(); await pr.getByText('Saved.').waitFor({ timeout: 15000 }); assert.equal(await box.isChecked(), false);
  assert.deepEqual(posts(PR, t, '/api/me/email-preferences'), [['/api/me/email-preferences', 200]]);
  const again = 'E1 Account Again ' + tag; const before = await mailCount(Rnew); await report(pr, again); await confirm(again);
  const out = await outcome(again); await sleep(20000); assert.equal(await mailCount(Rnew), before); assert.notEqual(out, 'queued');
  return `"${m.Subject}" to the account; after turning them off: outcome ${out}, no email`;
});

// ---------------------------------------------------------------- the link tokens went nowhere else
await check('e1-leaks', ENV, 'No link token of this run in any address, Referer, page storage or console of any browser, nor in the backend log', async () => {
  const tokens = [...secrets].filter(([, k]) => k === 'email link token').map(([v]) => v); assert.ok(tokens.length >= 8, 'tokens found: ' + tokens.length);
  for (const p of every) {
    for (const r of p.log.requests) for (const v of tokens) { assert.ok(!r.url.includes(v), 'in an address: ' + r.path); assert.ok(!(r.referer ?? '').includes(v), 'in a Referer'); }
    for (const line of p.log.console) for (const v of tokens) assert.ok(!line.includes(v), 'in the console');
    for (const page of p.context.pages()) { if (page.isClosed() || !page.url().startsWith(origin)) continue;
      const stored = await page.evaluate(() => JSON.stringify({ ...localStorage }) + JSON.stringify({ ...sessionStorage })); for (const v of tokens) assert.ok(!stored.includes(v), 'in storage'); }
  }
  const leaked = findSecrets(devLog()).filter(k => k === 'email link token'); assert.deepEqual(leaked, []);
  return `${tokens.length} tokens; ${every.length} browsers; backend log clean`;
});
await closeBrowser();
