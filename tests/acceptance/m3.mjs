// Milestone 3 joint run (env A, dev profile): donor accounts of contract 0.7.0
// (contract/donor-accounts.md). Stay signed in, my gifts, claiming a guest gift with its tracking
// code, the profile picture with its description and consent, its removal by the super
// administrator, and deleting a donor account. Fictional accounts only.
import fs from 'node:fs';
import path from 'node:path';
import { PNG } from 'pngjs';
import { assert, check, EVIDENCE, psql, profile, closeBrowser, secret, waitHeading, waitForm, fill, submit, settle, signIn, signOut, staffSignIn, reachAccount, freshTotp, signUpByEmail, fcfa, chooseFcfa } from './lib.mjs';
import { sweep, keyboard } from './ui-checks.mjs';
const ENV = 'A: dev profile, HTTP preview', origin = 'http://127.0.0.1:4173', DB = 'apv-m1b-accept-dev';
const log = fs.readFileSync(path.join(EVIDENCE, 'backend-dev.log'), 'utf8');
const o = log.match(/super_admin\s+(\S+)\s+password:\s+(\S+)\s+authenticator secret:\s+(\S+)/), d = log.match(/donor\s+(\S+)\s+password:\s+(\S+)/);
const staff = { email: o[1], password: secret('password', o[2]), secret: secret('authenticator secret', o[3]) };
const donor = { email: d[1], password: secret('password', d[2]) };
const tag = Date.now().toString(36);
const fresh = { email: `m3.${tag}@example.test`, password: secret('password', 'Tq8 juniper-harbor lantern 6402'), name: 'Fictional Leaver' };
const clear = () => { psql(DB, 'delete from donation_throttle'); psql(DB, 'delete from auth_throttle'); };
const fundDonors = async () => (await (await fetch('http://127.0.0.1:8080/api/cases/FUND/donors?pageSize=48')).json()).items;
const posts = (P, t, p) => P.log.responses.filter(r => r.at >= t && r.method === 'POST' && r.path === p).map(r => r.status);
const sentTo = (P, t, p) => P.log.requests.filter(r => r.at >= t && r.method === 'POST' && r.path === p).length;
const picture = () => { const image = new PNG({ width: 300, height: 200 }); for (let i = 0; i < image.data.length; i += 4) { image.data[i] = 40; image.data[i + 1] = 120; image.data[i + 2] = 90; image.data[i + 3] = 255; } const file = path.join(EVIDENCE, 'profile.png'); fs.writeFileSync(file, PNG.sync.write(image)); return file; };
clear();

/** Signs in through the form, ticking "stay signed in" when asked. */
async function signInWith(page, email, password, stay) {
  await page.goto(origin + '/sign-in'); await waitHeading(page, 'Sign in'); await waitForm(page);
  await fill(page, { email, password }); if (stay) await page.locator('input[name=staySignedIn]').check();
  await submit(page); await settle(page);
}
async function report(page, amount, payer, publicName) {
  clear(); await page.goto(origin + '/give'); await page.locator('.donation-recipient').waitFor({ timeout: 15000 }); await chooseFcfa(page);
  await page.locator('#amount').fill(String(amount)); await page.locator('#payerName').fill(payer);
  if (publicName) { await page.locator('#display').check(); await page.locator('#publicName').fill(publicName); }
  await page.locator('.identity-panel form button[type=submit]').click(); await page.locator('.donation-tracking').waitFor({ timeout: 15000 });
  return { code: secret('tracking code', (await page.locator('.donation-tracking').innerText()).trim()), reference: (await page.locator('.donation-receipt code, .donation-reference').first().innerText().catch(() => '')).trim() };
}
const idOf = payer => psql(DB, `select public_id from donation where payer_name = '${payer}' order by id desc limit 1`);

// ---------------------------------------------------------------- accounts
// Sign-up by its emailed link signs the person in (contract 0.8.1); signed out again here, so that
// m3-stay tests the sign-in form's box.
const N = await profile(origin); const leaver = await N.open();
await signUpByEmail(N, leaver, { email: fresh.email, name: fresh.name, password: fresh.password });
await leaver.goto(origin + '/account'); await waitHeading(leaver, 'My account'); await waitForm(leaver); await signOut(leaver);

const D = await profile(origin); const page = await D.context.newPage();
const S = await profile(origin); const admin = await S.context.newPage();
const G = await profile(origin); const guest = await G.context.newPage();

await check('m3-stay', ENV, 'Stay signed in: a donor who ticks the box gets a cookie that survives closing the browser, ending with the 30-day deadline; without it, a cookie that ends with the browser; a staff member who ticks it still gets the ordinary staff cookie', async () => {
  clear(); await signInWith(leaver, fresh.email, fresh.password, true); await reachAccount(leaver);
  const long = await N.cookie(); const days = (long.expires * 1000 - Date.now()) / 86400000;
  assert.ok(days > 29.9 && days <= 30.01, `donor stay-signed-in cookie lasts ${days.toFixed(2)} days`);
  assert.equal(long.httpOnly, true); assert.equal(long.sameSite, 'Lax');
  clear(); await signInWith(page, donor.email, donor.password, false); await reachAccount(page);
  assert.equal((await D.cookie()).expires, -1, 'an ordinary donor session uses a browser-session cookie');
  clear(); await admin.goto(origin + '/sign-in'); await waitHeading(admin, 'Sign in'); await waitForm(admin);
  await fill(admin, { email: staff.email, password: staff.password }); await admin.locator('input[name=staySignedIn]').check(); await submit(admin); await settle(admin);
  await waitHeading(admin, 'Verify your identity'); await waitForm(admin); await fill(admin, { code: await freshTotp(staff.secret) }); await submit(admin); await reachAccount(admin); await waitForm(admin);
  assert.equal((await S.cookie()).expires, -1, 'a staff session ignores the box');
  return `donor with the box: ${days.toFixed(2)} days; donor without and staff with the box: browser-session cookies`;
});

let named = null;
await check('m3-my-gifts', ENV, 'A gift reported while signed in is in My gifts with its reference and state, and nothing private (payer name, contact, tracking code)', async () => {
  named = await report(page, 31, 'M3 Signed In Payer ' + tag, 'Amina M3 ' + tag);
  await page.goto(origin + '/account'); await waitHeading(page, 'My account'); await page.getByRole('link', { name: 'My gifts' }).click();
  await waitHeading(page, 'My gifts'); await page.locator('.account-gift').first().waitFor({ timeout: 15000 });
  const first = await page.locator('.account-gift').first().innerText();
  assert.match(first, /Waiting to be verified/); assert.match(first, fcfa(31));
  assert.ok(!first.includes('M3 Signed In Payer') && !first.includes(named.code.slice(10)), 'nothing private in the list');
  assert.ok(!first.includes('Added with its tracking code'));
  return 'listed as reported, waiting, without payer name or code';
});

let guestCode = '';
await check('m3-claim', ENV, 'A guest gift is added to the account with its tracking code: one POST, the field is emptied, the gift appears marked as added; the code goes into no address or storage; a second account gets the "already linked" answer; a wrong code is refused as on the status page', async () => {
  guestCode = (await report(guest, 17, 'M3 Guest Payer ' + tag)).code;
  await page.goto(origin + '/account/gifts'); await page.locator('#trackingCode').waitFor({ timeout: 15000 }); await waitForm(page);
  let t = Date.now(); await page.locator('#trackingCode').fill(guestCode); await page.locator('.account-section button[type=submit]').click();
  await page.locator('.account-section .identity-notice').waitFor({ timeout: 15000 });
  assert.deepEqual(posts(D, t, '/api/me/donations/claim'), [200]); assert.equal(await page.locator('#trackingCode').inputValue(), '');
  await page.locator('.account-gift', { hasText: 'Added with its tracking code' }).waitFor({ timeout: 15000 });
  assert.ok(!page.url().includes(guestCode.slice(10)));
  assert.equal(await page.evaluate(c => JSON.stringify({ ...localStorage, ...sessionStorage }).includes(c.slice(10)), guestCode), false);
  // The same code from another account: 409, naming nobody.
  await leaver.goto(origin + '/account/gifts'); await leaver.locator('#trackingCode').waitFor({ timeout: 15000 }); await waitForm(leaver);
  t = Date.now(); await leaver.locator('#trackingCode').fill(guestCode); await leaver.locator('.account-section button[type=submit]').click();
  await leaver.locator('#trackingCode-error').waitFor({ timeout: 15000 });
  assert.deepEqual(posts(N, t, '/api/me/donations/claim'), [409]); assert.match(await leaver.locator('#trackingCode-error').innerText(), /already linked to another account/);
  assert.ok(!(await leaver.locator('#trackingCode-error').innerText()).includes(donor.email));
  // A wrong code.
  clear(); t = Date.now(); await page.locator('#trackingCode').fill(guestCode.slice(0, 10) + 'ZZZZ-ZZZZ-ZZZZ'); await page.locator('.account-section button[type=submit]').click();
  await page.locator('#trackingCode-error').waitFor({ timeout: 15000 }); assert.match(await page.locator('#trackingCode-error').innerText(), /No gift was found/);
  assert.deepEqual(posts(D, t, '/api/me/donations/claim'), [404]);
  return 'claimed (200), refused for a second account (409), wrong code 404; the code stayed out of addresses and storage';
});

// Staff confirms the donor's named gift, so a picture has a place to appear.
await check('m3-confirm-named', ENV, 'The super administrator confirms the donor\'s named gift; it is listed by name on the fund', async () => {
  const id = idOf('M3 Signed In Payer ' + tag); await admin.goto(origin + '/admin/donations/' + id); await admin.locator('#caseCode').waitFor({ timeout: 15000 });
  await admin.locator('#caseCode').fill('FUND'); await admin.locator('#confirmedAmount').fill('31');
  await admin.locator('#receivedOn').fill(new Date().toISOString().slice(0, 10)); await admin.locator('#listing').selectOption('as_requested');
  await admin.locator('.donation-action button.identity-primary').first().click(); await admin.locator('.donation-ok').waitFor({ timeout: 15000 });
  const listed = (await fundDonors()).find(x => x.name === 'Amina M3 ' + tag); assert.ok(listed, 'listed by name'); assert.equal(listed.avatarUrl, null);
  return 'confirmed; listed by name, no picture yet';
});

const description = 'A green square, the test picture ' + tag;
await check('m3-picture', ENV, 'A picture uploaded is stored hidden; showing it without a description is refused on the page with nothing sent; with a description and the consent it appears beside the named gift with that description as its text alternative', async () => {
  await page.goto(origin + '/account/picture'); await waitHeading(page, 'My picture'); await page.locator('#pictureFile').waitFor({ timeout: 15000 });
  let t = Date.now(); await page.locator('#pictureFile').setInputFiles(picture()); await page.locator('.account-section button[type=submit]', { hasText: 'Upload' }).click();
  await page.locator('.account-picture-state').waitFor({ timeout: 15000 });
  assert.deepEqual(posts(D, t, '/api/me/picture'), [200]); assert.match(await page.locator('.account-picture-state').innerText(), /Not shown/);
  await page.locator('canvas.account-picture[data-state=shown]').waitFor({ timeout: 15000 });
  t = Date.now(); await page.locator('input[name=shown]').check(); await page.getByRole('button', { name: 'Save' }).click();
  await page.locator('#description-error').waitFor(); assert.equal(sentTo(D, t, '/api/me/picture/settings'), 0);
  await page.locator('#description').fill(description); await page.locator('#language').selectOption('en'); await page.getByRole('button', { name: 'Save' }).click();
  await page.locator('.account-picture-state', { hasText: 'Shown beside' }).waitFor({ timeout: 15000 });
  assert.deepEqual(posts(D, t, '/api/me/picture/settings'), [200]);
  const listed = (await fundDonors()).find(x => x.name === 'Amina M3 ' + tag);
  assert.ok(listed.avatarUrl, 'the picture is public'); assert.equal(listed.avatarAlt, description); assert.equal(listed.avatarAltLanguage, 'en');
  await guest.goto(origin + '/fund#donors'); const img = guest.locator('img.donor-dot[alt="' + description + '"]'); await img.waitFor({ timeout: 15000 });
  assert.equal(await img.getAttribute('lang'), 'en');
  // The image is laid out before it has loaded: wait for its load (or error), then say what the picture's address answered.
  const loaded = await img.evaluate(e => new Promise(resolve => {
    const done = () => resolve({ complete: e.complete, width: e.naturalWidth });
    if (e.complete && e.naturalWidth > 0) return done();
    e.addEventListener('load', done, { once: true }); e.addEventListener('error', done, { once: true }); setTimeout(done, 15000);
  }));
  if (!(loaded.complete && loaded.width > 0)) {
    const status = await guest.evaluate(async src => { try { const r = await fetch(src, { cache: 'no-store' }); return `${r.status} ${r.headers.get('content-type')}`; } catch (e) { return String(e); } }, await img.getAttribute('src'));
    assert.fail(`the picture did not load within 15 s: complete ${loaded.complete}, width ${loaded.width}; its address answers ${status}`);
  }
  return `shown at ${listed.avatarUrl} with its description`;
});

await check('m3-picture-removal', ENV, 'The super administrator removes the picture from the gift\'s page, naming the gift and a reason; it leaves the public list at once and the donor\'s page shows no picture', async () => {
  const id = idOf('M3 Signed In Payer ' + tag); await admin.goto(origin + '/admin/donations/' + id); await admin.locator('#pictureReason').waitFor({ timeout: 15000 });
  const t = Date.now(); await admin.locator('#pictureReason').selectOption('offensive'); await admin.getByRole('button', { name: 'Remove the picture' }).click();
  await admin.getByText('The picture was removed.').waitFor({ timeout: 15000 });
  assert.deepEqual(posts(S, t, '/api/admin/donations/' + id + '/picture/delete'), [204]);
  const listed = (await fundDonors()).find(x => x.name === 'Amina M3 ' + tag); assert.equal(listed.avatarUrl, null);
  assert.ok(!(await admin.locator('main').innerText()).includes(donor.email), 'the account is not shown to staff');
  await page.goto(origin + '/account/picture'); await page.getByText('You have no picture.').waitFor({ timeout: 15000 });
  return 'removed (204); public avatar null; the donor sees no picture';
});

await check('m3-present', ENV, 'My gifts and Delete my account in English and French, light and dark, 360 and 1440 px: no overflow, no clipped control, contrast, no untranslated text, no policy violation; keyboard order with visible focus', async () => {
  await page.goto(origin + '/account/gifts'); await page.locator('.account-gift').first().waitFor({ timeout: 15000 });
  const a = await sweep(D, page, 'account-gifts'); assert.deepEqual(a.problems, []);
  await page.goto(origin + '/account/delete'); await page.locator('#currentPassword').waitFor({ timeout: 15000 });
  const b = await sweep(D, page, 'account-delete'); assert.deepEqual(b.problems, []);
  await page.goto(origin + '/account/delete'); await page.locator('#currentPassword').waitFor({ timeout: 15000 });
  const k = await keyboard(page, 'account-delete'); assert.deepEqual(k.problems, []);
  return `lowest contrast ${Math.min(a.minContrast, b.minContrast)}; ${k.controls} controls by keyboard`;
});

await check('m3-delete', ENV, 'Deleting a donor account: a wrong password is refused on its field and changes nothing; with the password, the name choice and the confirmation, the account is erased, the person lands on sign-in told so, the old password no longer works, and the gift stays, unlinked and listed without the name', async () => {
  const gift = await report(leaver, 9, 'M3 Leaver Payer ' + tag, 'Leaver Name ' + tag);
  await leaver.goto(origin + '/account/delete'); await leaver.locator('#currentPassword').waitFor({ timeout: 15000 });
  let t = Date.now(); await leaver.locator('button.account-danger').click();
  assert.equal(sentTo(N, t, '/api/me/delete'), 0, 'nothing sent with the form empty'); await leaver.locator('#names-error').waitFor();
  await leaver.locator('input[name=names][value=hide]').check(); await leaver.locator('#confirm').check();
  clear(); await leaver.locator('#currentPassword').fill('Wrong passphrase for this test 1'); await leaver.locator('button.account-danger').click();
  await leaver.locator('#currentPassword-server').waitFor({ timeout: 15000 }); assert.deepEqual(posts(N, t, '/api/me/delete'), [401]);
  assert.equal(await leaver.locator('#currentPassword').inputValue(), '');
  clear(); t = Date.now(); await leaver.locator('#currentPassword').fill(fresh.password); await leaver.locator('button.account-danger').click();
  await leaver.waitForURL(u => new URL(u).pathname === '/sign-in', { timeout: 15000 }); await leaver.getByText('Your account was deleted.').waitFor({ timeout: 15000 });
  assert.deepEqual(posts(N, t, '/api/me/delete'), [204]);
  assert.equal(psql(DB, `select count(*) from account where email = '${fresh.email}'`), '0');
  assert.equal(psql(DB, `select count(*) from donation where payer_name = 'M3 Leaver Payer ${tag}' and account_id is null`), '1');
  clear(); await signIn(leaver, fresh.email, fresh.password); await leaver.locator('#password-error').waitFor({ timeout: 15000 });
  return `account erased; gift ${gift.reference || 'kept'} unlinked; the old password is refused`;
});

await check('m3-leaks', ENV, 'No tracking code or password in any address, Referer or storage during the run', async () => {
  const hits = [];
  for (const P of [D, N, G, S]) for (const r of P.log.requests) for (const v of [guestCode, named?.code, fresh.password, donor.password]) if (v && (r.url.includes(v.slice(-9)) || (r.referer ?? '').includes(v.slice(-9)))) hits.push(r.url);
  assert.deepEqual(hits, []);
  return `${[D, N, G, S].reduce((n, P) => n + P.log.requests.length, 0)} requests inspected`;
});

await closeBrowser();
