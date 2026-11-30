// Team of the About page, joint run, env A (dev profile, disposable database, two fictional
// members seeded). Real browser, real backend, real PostgreSQL; nothing mocked. Covers the
// browser-only scenarios of contract/tests/team-acceptance.md (1.12, 4.10, 6a.15, 6a.16, 7.11,
// 7.12, 8.2) and the screens end to end. Needs the dev backend on 8080 and the preview on 4173.
import fs from 'node:fs';
import path from 'node:path';
import { PNG } from 'pngjs';
import { assert, check, EVIDENCE, psql, profile, closeBrowser, secret, staffSignIn, sleep } from './lib.mjs';
const ENV = 'A: dev profile, HTTP preview', origin = 'http://127.0.0.1:4173', api = 'http://127.0.0.1:8080/api';
const DB = process.env.M2_DB ?? 'apv-m1b-accept-dev'; psql(DB, 'delete from auth_throttle'); psql(DB, 'delete from donation_throttle');
const log = fs.readFileSync(path.join(EVIDENCE, 'backend-dev.log'), 'utf8');
const owner = log.match(/super_admin\s+(\S+)\s+password:\s+(\S+)\s+authenticator secret:\s+(\S+)/);
assert.ok(owner, 'development super administrator not found in the backend log');
const staff = { email: owner[1], password: secret('password', owner[2]), secret: secret('authenticator secret', owner[3]) };
const team = async () => (await (await fetch(api + '/team')).json()).members;
const picture = shade => { const image = new PNG({ width: 420, height: 360 }); for (let i = 0; i < image.data.length; i += 4) { image.data[i] = shade; image.data[i + 1] = (i / 4) % 255; image.data[i + 2] = 90; image.data[i + 3] = 255; } return { name: 'photo.png', mimeType: 'image/png', buffer: PNG.sync.write(image) }; };
const loaded = (page, selector) => page.waitForFunction(s => { const i = document.querySelector(s); return i && (i.tagName === 'CANVAS' ? i.dataset.state === 'shown' : i.complete && i.naturalWidth > 0); }, selector, { timeout: 15000 });
const shot = page => page.locator('.team-photo-preview').evaluate(c => c.toDataURL());
const tag = Date.now().toString(36); const NAME = `Zeinab <b>Test</b> ${tag}`;
const posts = (P, t) => P.log.responses.filter(r => r.at >= t && r.method === 'POST').map(r => `${r.path.replace('/api', '')} ${r.status}`);

const V = await profile(origin); const visitor = await V.context.newPage();
const S = await profile(origin); const admin = await S.context.newPage();

await check('t-about', ENV, 'The About page shows the published members from the server, a photo with its description, and the title in the language of the page; the Contact page shows the address', async () => {
  const members = await team(); assert.ok(members.length >= 2, 'seeded members missing'); const withPhoto = members.find(m => m.photo); assert.ok(withPhoto, 'no seeded photo');
  assert.deepEqual(Object.keys(members[0]).sort(), ['bio', 'name', 'photo', 'title']);
  await visitor.goto(origin + '/about?lang=en'); await visitor.locator('.member-card').first().waitFor({ timeout: 15000 });
  assert.equal(await visitor.locator('.member-card').count(), members.length); await loaded(visitor, '.member-card img');
  const img = visitor.locator('.member-card img').first(); assert.equal(await img.getAttribute('alt'), withPhoto.photo.alt.en); assert.match(await img.getAttribute('src'), /^\/media\/public\//);
  assert.equal(await visitor.locator('.member-role').first().innerText().then(t => t.toLowerCase()), members[0].title.en.toLowerCase());
  await visitor.goto(origin + '/about?lang=fr'); await visitor.locator('.member-card').first().waitFor(); assert.equal(await visitor.locator('.member-role').first().getAttribute('lang'), 'fr');
  assert.equal((await visitor.locator('.member-role').first().innerText()).toLowerCase(), members[0].title.fr.toLowerCase());
  await visitor.goto(origin + '/contact?lang=en'); assert.equal(await visitor.locator('a.contact-address').getAttribute('href'), 'mailto:info@apv.life');
  return `${members.length} members, one with a photo`;
});
await check('t-other', ENV, 'The giving page offers "Another way" after the listed methods; it leads to the contact page and sends no request', async () => {
  await visitor.goto(origin + '/give?lang=en'); await visitor.locator('.donation-recipient').waitFor({ timeout: 15000 }); const t = Date.now();
  await visitor.locator('.donation-other a').click(); await visitor.locator('a.contact-address').waitFor(); assert.deepEqual(posts(V, t), []);
});
await check('t-no-access', ENV, 'Scenario 7.12: without the permission the managing screen is not offered; an anonymous browser is sent to sign-in and the API answers 401', async () => {
  await visitor.goto(origin + '/admin/team'); await visitor.locator('.identity-panel h1', { hasText: 'Sign in' }).waitFor({ timeout: 15000 });
  assert.equal((await fetch(api + '/admin/team/members')).status, 401);
});
await admin.goto(origin + '/sign-in'); await staffSignIn(admin, staff);
let memberUrl = '';
await check('t-list', ENV, 'The super administrator reaches the team from the account page and sees every member', async () => {
  await admin.locator('a', { hasText: 'Manage team' }).click(); await admin.locator('.team-roster li').first().waitFor({ timeout: 15000 });
  assert.equal(await admin.locator('.team-roster li').count(), (await team()).length);
});
await check('t-create', ENV, 'Half of a language pair is refused before anything is sent; a value the server refuses is tied to its field; a created member is not public and its name is shown as text (8.2)', async () => {
  await admin.locator('a', { hasText: 'Add a member' }).click(); await admin.locator('#team-name').waitFor();
  await admin.locator('#team-name').fill(NAME); await admin.locator('#team-title-en').fill('Treasurer'); await admin.locator('#team-title-fr').fill('Trésorière'); await admin.locator('#team-bio-en').fill('Keeps the books.');
  let t = Date.now(); await admin.locator('button', { hasText: 'Create member' }).click(); await admin.locator('#team-bio-fr-error').waitFor(); assert.deepEqual(posts(S, t), []);
  assert.equal(await admin.locator('#team-bio-fr').getAttribute('aria-invalid'), 'true'); assert.equal(await admin.evaluate(() => document.activeElement?.id), 'team-bio-fr');
  await admin.locator('#team-bio-fr').fill('Tient les comptes.');
  await admin.locator('#team-name').fill('Bad‮name ' + tag); t = Date.now(); await admin.locator('button', { hasText: 'Create member' }).click(); await admin.locator('#team-name-error').waitFor({ timeout: 15000 });
  assert.deepEqual(posts(S, t), ['/admin/team/members 400']); assert.equal(await admin.locator('#team-name').getAttribute('aria-invalid'), 'true');
  await admin.locator('#team-name').fill(NAME); t = Date.now(); await admin.locator('button', { hasText: 'Create member' }).click(); await admin.locator('h1 bdi', { hasText: NAME }).waitFor({ timeout: 15000 });
  assert.deepEqual(posts(S, t), ['/admin/team/members 201']); assert.equal(await admin.locator('h1 b').count(), 0, 'markup was interpreted');
  memberUrl = admin.url(); assert.ok(!(await team()).some(m => m.name === NAME), 'an unpublished member is public');
});
await check('t-publish', ENV, 'Scenario 7.11: both statements are shown in full with unticked boxes; nothing is sent without the first; published without a photo, the member is public with no picture', async () => {
  const boxes = admin.locator('form .team-check input'); assert.equal(await boxes.count(), 1, 'the photo statement is offered without a photo');
  assert.equal(await boxes.first().isChecked(), false); assert.match(await admin.locator('form .team-check').first().innerText(), /is an adult and agreed to appear on the public About page with the name, the title and the text shown/);
  assert.match(await admin.locator('form.donation-action', { hasText: 'Publication' }).innerText(), /up to five minutes/);
  let t = Date.now(); await admin.locator('button', { hasText: /^Publish$/ }).click(); await admin.locator('text=Tick the first statement').waitFor(); assert.deepEqual(posts(S, t), []);
  await boxes.first().check(); t = Date.now(); await admin.locator('button', { hasText: /^Publish$/ }).click(); await admin.locator('text=Published since').waitFor({ timeout: 15000 });
  assert.equal(posts(S, t).length, 1); const mine = (await team()).find(m => m.name === NAME); assert.ok(mine); assert.equal(mine.photo, null);
  await visitor.goto(origin + '/about?lang=en'); await visitor.locator('.member-card bdi', { hasText: NAME }).waitFor({ timeout: 15000 }); assert.equal(await visitor.locator('.member-card b').count(), 0);
});
let firstUrl = '';
await check('t-photo', ENV, 'Scenarios 6a.15 and 6a.16: for a published member the statement is shown with an unticked box each time a picture is chosen; no upload leaves without it; with it the photo is public at once; the tick is not kept for the next upload, which the server refuses without the header', async () => {
  await admin.locator('#team-photo-file').setInputFiles(picture(120)); const box = admin.locator('.team-attest input'); assert.equal(await box.isChecked(), false);
  let t = Date.now(); await admin.locator('button', { hasText: /^Upload$/ }).click(); await admin.locator('text=Write the photo description').waitFor(); assert.deepEqual(posts(S, t), []);
  await admin.locator('#team-photoAlt-en').fill('Zeinab at her desk'); await admin.locator('#team-photoAlt-fr').fill('Zeinab à son bureau'); await admin.locator('button', { hasText: /^Save$/ }).click(); await admin.locator('.donation-ok', { hasText: /^Saved\.$/ }).waitFor({ timeout: 15000 });
  t = Date.now(); await admin.locator('button', { hasText: /^Upload$/ }).click(); await admin.locator('text=Tick the statement to replace').waitFor(); assert.deepEqual(posts(S, t), []);
  assert.match(await admin.locator('.team-attest').innerText(), /is an adult, agreed to appear on the public About page with the name, the title and the text shown, and agreed to show this photo/);
  await box.check(); t = Date.now(); await admin.locator('button', { hasText: /^Upload$/ }).click(); await admin.locator('text=Photo stored.').waitFor({ timeout: 20000 });
  const sent = S.log.requests.filter(r => r.at >= t && r.method === 'POST' && r.path.endsWith('/photo')); assert.equal(sent.length, 1);
  await loaded(admin, '.team-photo-preview'); assert.ok(S.log.responses.some(r => r.at >= t && r.method === 'GET' && /^\/api\/admin\/team\/members\/[^/]+\/photo$/.test(r.path) && r.status === 200), 'the photo was not read from the staff route');
  const mine = (await team()).find(m => m.name === NAME); assert.ok(mine.photo, 'the photo is not public'); firstUrl = mine.photo.url; assert.equal((await fetch('http://127.0.0.1:8080' + firstUrl)).status, 200);
  assert.ok(mine.photo.width <= 800 && mine.photo.height <= 800);
  // The next picture: the box is unticked again, and a request without the header is refused by the server.
  await admin.locator('#team-photo-file').setInputFiles(picture(200)); assert.equal(await admin.locator('.team-attest input').isChecked(), false, 'the tick was kept for the next upload');
  const refused = await admin.evaluate(async id => { const token = (await (await fetch('/api/auth/csrf')).json()).token; const r = await fetch(`/api/admin/team/members/${id}/photo`, { method: 'POST', headers: { 'Content-Type': 'image/png', 'X-CSRF-TOKEN': token }, body: new Blob([new Uint8Array(64)], { type: 'image/png' }) }); return [r.status, (await r.json()).error.code]; }, memberUrl.split('/').pop());
  assert.deepEqual(refused, [409, 'team_attestation_required']);
  return 'first upload without the tick: 0 requests; with it: 1 request, photo public';
});
await check('t-replace', ENV, 'Replacing the photo of a published member in one step: a new public address, the old one answers 404 at once, the screen shows the new picture, and the member stays published', async () => {
  const staffBytes = () => admin.evaluate(async id => { const r = await fetch(`/api/admin/team/members/${id}/photo`, { cache: 'no-store' }); const d = await crypto.subtle.digest('SHA-256', await r.arrayBuffer()); return r.status + ' ' + [...new Uint8Array(d)].slice(0, 6).map(x => x.toString(16).padStart(2, '0')).join(''); }, memberUrl.split('/').pop());
  const bytesBefore = await staffBytes();
  await admin.locator('.team-attest input').check(); const before = await shot(admin);
  await admin.locator('button', { hasText: 'Replace the photo' }).click(); await admin.locator('text=Photo stored.').waitFor({ timeout: 20000 }); await loaded(admin, '.team-photo-preview');
  const mine = (await team()).find(m => m.name === NAME); assert.ok(mine?.photo, 'the member or its photo left the public list'); assert.notEqual(mine.photo.url, firstUrl);
  assert.equal((await fetch('http://127.0.0.1:8080' + firstUrl)).status, 404); assert.equal((await fetch('http://127.0.0.1:8080' + mine.photo.url)).status, 200);
  const bytesAfter = await staffBytes(); assert.notEqual(bytesAfter, bytesBefore, `the staff route still serves the previous file (${bytesBefore})`);
  const after = await shot(admin); const reads = S.log.responses.filter(r => r.method === 'GET' && /\/photo$/.test(r.path)).length;
  assert.notEqual(after, before, `the screen still shows the previous picture (staff bytes ${bytesBefore} -> ${bytesAfter}, ${reads} photo reads so far, canvas state ${await admin.locator('.team-photo-preview').getAttribute('data-state')})`); firstUrl = mine.photo.url;
});
await check('t-order', ENV, 'Scenario 4.10: moving a member in the list changes the public order', async () => {
  await admin.locator('a', { hasText: 'Back to the team' }).click(); await admin.locator('.team-roster li').first().waitFor({ timeout: 15000 });
  const row = admin.locator('.team-roster li', { hasText: tag }); const up = row.locator('button').first();
  while (await up.isEnabled()) { await up.click(); await admin.locator('.donation-ok', { hasText: 'Order saved.' }).waitFor({ timeout: 15000 }); await sleep(150); }
  assert.equal((await team())[0].name, NAME);
  await visitor.goto(origin + '/about?lang=en'); await visitor.locator('.member-card').first().waitFor(); assert.match(await visitor.locator('.member-card').first().innerText(), new RegExp(tag));
});
await check('t-screens', ENV, 'The list and the member page in French, dark theme, at phone width: French wording, no sideways scrolling, every field labelled', async () => {
  for (const url of [origin + '/admin/team', memberUrl]) {
    await admin.setViewportSize({ width: 390, height: 844 }); await admin.goto(url); await admin.waitForLoadState('networkidle'); await admin.evaluate(() => { localStorage.setItem('apv-locale', 'fr'); localStorage.setItem('apv-theme', 'dark'); }); await admin.reload(); await admin.locator('.donation-admin-panel h1').waitFor({ timeout: 15000 }); await sleep(300);
    const m = await admin.evaluate(() => ({ lang: document.documentElement.lang, theme: document.documentElement.dataset.theme, overflow: document.documentElement.scrollWidth > document.documentElement.clientWidth,
      unlabelled: [...document.querySelectorAll('.donation-admin-panel input, .donation-admin-panel textarea')].filter(i => !(i.labels && i.labels.length) && !i.getAttribute('aria-label')).map(i => i.id || i.type) }));
    assert.deepEqual(m, { lang: 'fr', theme: 'dark', overflow: false, unlabelled: [] }, url);
  }
  assert.match(await admin.locator('.donation-admin-panel').innerText(), /Publication|Supprimer/);
  await admin.waitForLoadState('networkidle'); await admin.evaluate(() => { localStorage.setItem('apv-locale', 'en'); localStorage.setItem('apv-theme', 'light'); }); await admin.setViewportSize({ width: 1280, height: 900 }); await admin.reload(); await admin.locator('.donation-admin-panel h1').waitFor();
});
await check('t-unpublish-delete', ENV, 'Unpublishing takes the member and its photo off the site at once; deleting asks first and then removes the member for good', async () => {
  await admin.goto(memberUrl); await admin.locator('button', { hasText: 'Unpublish' }).waitFor({ timeout: 15000 }); await admin.locator('button', { hasText: 'Unpublish' }).click(); await admin.locator('.donation-ok', { hasText: 'Unpublished.' }).waitFor({ timeout: 15000 });
  assert.ok(!(await team()).some(m => m.name === NAME)); assert.equal((await fetch('http://127.0.0.1:8080' + firstUrl)).status, 404);
  await loaded(admin, '.team-photo-preview');   // still stored, private, shown from the staff route
  let t = Date.now(); await admin.locator('button', { hasText: 'Delete this member' }).click(); assert.deepEqual(posts(S, t), []);
  await admin.locator('button', { hasText: 'Yes, delete for good' }).click(); await admin.locator('.team-roster').waitFor({ timeout: 15000 });
  assert.equal(await admin.locator('.team-roster li', { hasText: tag }).count(), 0);
  const gone = await admin.evaluate(async id => (await fetch(`/api/admin/team/members/${id}/photo`)).status, memberUrl.split('/').pop()); assert.equal(gone, 404);
});
await check('t-clean', ENV, 'No content-policy violation, page error or request to another site in either browser during the run', async () => {
  for (const X of [V, S]) { assert.deepEqual(X.log.violations, []); assert.deepEqual(X.log.pageErrors, []); assert.deepEqual(X.log.external, []); }
});
await V.close(); await S.close(); await closeBrowser();
