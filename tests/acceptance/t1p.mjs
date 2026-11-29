// Team of the About page under production rules (env B: HTTPS, no profile, a database never
// marked disposable, nothing seeded). Run after b1.mjs.
import fs from 'node:fs';
import path from 'node:path';
import { PNG } from 'pngjs';
import { assert, check, EVIDENCE, psql, provisionStaff, profile, closeBrowser, secret, findSecrets, sleep } from './lib.mjs';
process.env.NODE_TLS_REJECT_UNAUTHORIZED = '0';
const ENV = 'B: production rules, HTTPS', DB = 'apv-m1b-accept-prod', origin = 'https://localhost:8443';
const get = async p => { const r = await fetch(origin + p); return { status: r.status, headers: r.headers, body: await r.json().catch(() => null) }; };
const picture = () => { const image = new PNG({ width: 1200, height: 900 }); for (let i = 0; i < image.data.length; i += 4) { image.data[i] = (i / 7) % 255; image.data[i + 1] = 140; image.data[i + 2] = (i / 4) % 200; image.data[i + 3] = 255; } return { name: 'portrait.png', mimeType: 'image/png', buffer: PNG.sync.write(image) }; };
const tag = Date.now().toString(36); const NAME = secret('member name before publication', 'Prod Member ' + tag);

const V = await profile(origin, { https: true }); const visitor = await V.context.newPage();
await check('tp-empty', ENV, 'On a real database nothing is seeded: the public read answers an empty list, cacheable with revalidation, and the About page shows no team section and no name', async () => {
  const r = await get('/api/team'); assert.equal(r.status, 200); assert.deepEqual(r.body, { members: [] }); assert.equal(r.headers.get('cache-control'), 'no-cache'); assert.ok(r.headers.get('etag'));
  await visitor.goto(origin + '/about?lang=en'); await visitor.locator('.site-page h1').waitFor({ timeout: 15000 }); await sleep(500);
  assert.equal(await visitor.locator('#team-title').count(), 0); assert.equal(await visitor.locator('.member-card').count(), 0);
});
const S = await profile(origin, { https: true }); const admin = await S.context.newPage();
await provisionStaff(S, admin, 'create-super-admin', `team.${tag}@example.test`, 'Team Keeper', secret('password', 'Vr4 cobalt-meadow lantern 7714'));
let photoUrl = '', memberPath = '';
await check('tp-manage', ENV, 'A super administrator made by the operator creates a member, uploads a photo (stored private), and publishes with both statements: the member and a re-encoded photo of at most 800 pixels are public over HTTPS', async () => {
  await admin.locator('a', { hasText: 'Manage team' }).click(); await admin.locator('text=No member yet.').waitFor({ timeout: 15000 });
  await admin.locator('a', { hasText: 'Add a member' }).click(); await admin.locator('#team-name').fill(NAME); await admin.locator('#team-title-en').fill('Founder'); await admin.locator('#team-title-fr').fill('Fondateur');
  await admin.locator('#team-photoAlt-en').fill('Portrait of the founder'); await admin.locator('#team-photoAlt-fr').fill('Portrait du fondateur');
  await admin.locator('button', { hasText: 'Create member' }).click(); await admin.locator('h1 bdi', { hasText: NAME }).waitFor({ timeout: 15000 }); memberPath = new URL(admin.url()).pathname;
  await admin.locator('#team-photo-file').setInputFiles(picture()); assert.equal(await admin.locator('.team-attest').count(), 0, 'an attestation is asked for an unpublished member');
  await admin.locator('button', { hasText: /^Upload$/ }).click(); await admin.locator('text=Photo stored.').waitFor({ timeout: 20000 }); await admin.locator('text=This photo is not public.').waitFor();
  assert.deepEqual((await get('/api/team')).body, { members: [] });
  const boxes = admin.locator('form .team-check input'); assert.equal(await boxes.count(), 2); await boxes.nth(0).check(); await boxes.nth(1).check();
  await admin.locator('button', { hasText: /^Publish$/ }).click(); await admin.locator('text=Published since').waitFor({ timeout: 15000 });
  const members = (await get('/api/team')).body.members; assert.equal(members.length, 1); assert.equal(members[0].name, NAME); const photo = members[0].photo; assert.ok(photo);
  assert.ok(Math.max(photo.width, photo.height) <= 800, `${photo.width}x${photo.height}`); photoUrl = photo.url;
  const served = await fetch(origin + photoUrl); assert.equal(served.status, 200); assert.match(served.headers.get('content-type'), /^image\/(png|jpeg)/); assert.equal(served.headers.get('x-content-type-options'), 'nosniff');
  await visitor.goto(origin + '/about?lang=fr'); await visitor.locator('.member-card bdi', { hasText: NAME }).waitFor({ timeout: 15000 });
  await visitor.waitForFunction(() => { const i = document.querySelector('.member-card img'); return i && i.complete && i.naturalWidth > 0; }, null, { timeout: 15000 });
  assert.equal(await visitor.locator('.member-card img').getAttribute('alt'), 'Portrait du fondateur');
  return `stored ${photo.width}x${photo.height} from 1200x900`;
});
const P = await profile(origin, { https: true }); const plain = await P.context.newPage();
await provisionStaff(P, plain, 'create-admin', `plainteam.${tag}@example.test`, 'Plain Admin', secret('password', 'Vr4 cobalt-meadow lantern 7715'));
await check('tp-admin-no-permission', ENV, 'An administrator who is not the super administrator has no team link, is told so on the page, and the API answers 403 for the list, a member and a photo alike', async () => {
  assert.equal(await plain.locator('a', { hasText: 'Manage team' }).count(), 0);
  await plain.goto(origin + '/admin/team'); await plain.locator('text=cannot manage the team').waitFor({ timeout: 15000 });
  const id = memberPath.split('/').pop();
  const r = await plain.evaluate(async id => { const out = []; for (const p of ['/api/admin/team/members', `/api/admin/team/members/${id}/photo`, '/api/admin/team/members/mem_0000000000000000000000/photo']) { const x = await fetch(p); out.push(x.status, (await x.json()).error.code); } return out; }, id);
  assert.deepEqual(r, [403, 'forbidden', 403, 'forbidden', 403, 'forbidden']);
});
await check('tp-unpublish', ENV, 'Unpublishing removes the member and its photo from public reach at once; the About page has no team section again', async () => {
  await admin.locator('button', { hasText: 'Unpublish' }).click(); await admin.locator('.donation-ok', { hasText: 'Unpublished.' }).waitFor({ timeout: 15000 });
  assert.deepEqual((await get('/api/team')).body, { members: [] }); assert.equal((await fetch(origin + photoUrl)).status, 404);
  await visitor.goto(origin + '/about?lang=en'); await visitor.locator('.site-page h1').waitFor(); await sleep(500); assert.equal(await visitor.locator('.member-card').count(), 0);
});
await check('tp-leaks', ENV, 'Nothing private in the server log, any address or the audit details: passwords, authenticator secrets, and the name of a member while it was not public', async () => {
  await sleep(500); assert.deepEqual(findSecrets(fs.readFileSync(path.join(EVIDENCE, 'backend-prod.log'), 'utf8')), []);
  for (const X of [V, S, P]) { assert.deepEqual(findSecrets(X.log.requests.map(r => r.url + ' ' + (r.referer ?? '')).join('\n')), []); assert.deepEqual(X.log.violations, []); assert.deepEqual(X.log.pageErrors, []); }
  const events = psql(DB, "select count(*) from audit_event where event_type like 'team%'"); assert.ok(Number(events) >= 4, 'team audit rows: ' + events);
  return `${events} team audit rows`;
});
await V.close(); await S.close(); await P.close(); await closeBrowser();
