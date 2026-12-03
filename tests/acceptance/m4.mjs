// Case administration joint run (env A, dev profile): contract/case-administration.md 0.9.0 through the
// real frontend, the real backend and the harness's own mail catcher. An administrator writes and
// submits a case in one language; the super administrator sends it back, then completes, describes,
// attests consent and approves it; the staff and new-case emails; an update; consent narrowed; a gift,
// the end of the collection, delivery and the donor emails; withdrawal; featured cases; the fund text.
// Fictional accounts, generated pictures. Run after e1.mjs.
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { PNG } from 'pngjs';
import { assert, check, EVIDENCE, psql, profile, closeBrowser, secret, sleep, staffSignIn, mailTo, signUpByEmail, signOut, fcfa, chooseFcfa } from './lib.mjs';

const ENV = 'A: dev profile, HTTP preview, local mail catcher', origin = 'http://127.0.0.1:4173', api = 'http://127.0.0.1:8080/api', DB = 'apv-m1b-accept-dev';
const devLog = fs.readFileSync(path.join(EVIDENCE, 'backend-dev.log'), 'utf8');
const o = devLog.match(/super_admin\s+(\S+)\s+password:\s+(\S+)\s+authenticator secret:\s+(\S+)/);
const owner = { email: o[1], password: secret('password', o[2]), secret: secret('authenticator secret', o[3]) };
const a = devLog.match(/\badmin\s+(\S+)\s+password:\s+(\S+)\s+authenticator secret:\s+(\S+)/);
const author = { email: a[1], password: secret('password', a[2]), secret: secret('authenticator secret', a[3]) };
const tag = crypto.randomBytes(3).toString('hex');
// Today in the organisation's zone (America/Chicago): a consent day after it is refused as in the future.
const today = new Intl.DateTimeFormat('en-CA', { timeZone: 'America/Chicago' }).format(new Date());
const clear = () => { psql(DB, 'delete from auth_throttle'); psql(DB, 'delete from donation_throttle'); };
const hurry = () => { psql(DB, "update case_email_job set due_at = date_trunc('second', now()) where handled_at is null and abandoned_at is null"); psql(DB, "update gift_email_event set due_at = created_at - interval '1 second' where handled_at is null"); };
const posts = (P, t) => P.posts(t).map(r => `${r.path.replace('/api', '')} ${r.status}`);
const every = []; const open = async opts => { const p = await profile(origin, opts); every.push(p); return p; };
const picture = shade => { const image = new PNG({ width: 640, height: 480 }); for (let i = 0; i < image.data.length; i += 4) { image.data[i] = shade; image.data[i + 1] = (i / 4) % 251; image.data[i + 2] = 120; image.data[i + 3] = 255; } return { name: 'picture.png', mimeType: 'image/png', buffer: PNG.sync.write(image) }; };
const publicCase = async code => { const r = await fetch(api + '/cases/' + code); return { status: r.status, body: r.ok ? await r.json() : null }; };
const status = async url => (await fetch(origin + url)).status;
const button = (page, text) => page.locator('button', { hasText: text });
const ok = (page, text) => page.locator('.donation-ok', { hasText: text }).first().waitFor({ timeout: 20000 });
async function mailWith(address, since, needle, timeout = 150000) {
  const end = Date.now() + timeout;
  while (Date.now() < end) {
    hurry();
    for (const m of await mailTo(address)) if (Date.parse(m.Created) >= since - 1000) {
      const full = await (await fetch(`http://127.0.0.1:58025/api/v1/message/${m.ID}`)).json();
      if (full.Text.includes(needle)) { full.headers = await (await fetch(`http://127.0.0.1:58025/api/v1/message/${m.ID}/headers`)).json(); return full; }
    }
    await sleep(3000);
  }
  throw new Error(`no email to ${address} containing ${needle}`);
}
clear();

// ---------------------------------------------------------------- people
const PA = await open(); const admin = await PA.open('/sign-in');
clear(); await staffSignIn(admin, author);   // the development administrator (dev profile)
const PO = await open(); const reviewer = await PO.open('/sign-in'); clear(); await staffSignIn(reviewer, owner);
const subscriber = { email: `subscriber.${tag}@example.test`, password: secret('password', 'Nv4 cobalt-meadow heron 8822') };
const quiet = { email: `quiet.${tag}@example.test`, password: secret('password', 'Nv4 cobalt-meadow heron 8823') };
const PS = await open(); const ps = await PS.open(); await signUpByEmail(PS, ps, { email: subscriber.email, name: 'Fictional Subscriber', password: subscriber.password, newCases: true });
const PQ = await open(); const pq = await PQ.open(); await signUpByEmail(PQ, pq, { email: quiet.email, name: 'Fictional Quiet', password: quiet.password });
let code = '';

await check('m4-access', ENV, 'An anonymous browser is sent to sign-in from /admin/cases and the API answers 401; an administrator finds Cases on the dashboard', async () => {
  const V = await open(); const v = await V.open('/admin/cases'); await v.locator('.identity-panel h1', { hasText: 'Sign in' }).waitFor({ timeout: 15000 });
  assert.equal((await fetch(api + '/admin/cases')).status, 401);
  await admin.goto(origin + '/admin'); await admin.locator('a[href="/admin/cases"]').waitFor({ timeout: 15000 });
});

await check('m4-draft', ENV, 'An administrator writes a draft in English only; the server assigns HELP-NNN; nothing is public (GET /cases/{code} 404)', async () => {
  await admin.goto(origin + '/admin/cases/new'); await admin.locator('[name="title.en"]').waitFor({ timeout: 15000 });
  await admin.locator('[name="title.en"]').fill('School fees for three children ' + tag);
  await admin.locator('[name="story.en"]').fill('Fictional sample. A mother of three raises her children alone and needs help with school fees this term.');
  await admin.locator('[name="goal"]').fill('300');
  const t = Date.now(); await button(admin, 'Create the draft').click();
  await admin.waitForURL(/\/admin\/cases\/HELP-\d{3,6}$/, { timeout: 15000 }); code = admin.url().split('/').pop();
  assert.deepEqual(posts(PA, t), ['/admin/cases 201']);
  assert.equal((await publicCase(code)).status, 404);
  return code;
});

await check('m4-submit-sendback', ENV, 'The author submits; every super administrator gets "waiting for review"; the reviewer sends it back with a comment; the author gets it by email; the case is a draft again showing the comment', async () => {
  let since = Date.now(); await button(admin, 'Submit for review').click(); await admin.locator('.case-state', { hasText: 'In review' }).waitFor({ timeout: 15000 });
  const waiting = await mailWith(owner.email, since, code);
  await reviewer.goto(origin + '/admin/cases'); await reviewer.locator('#case-waiting').waitFor({ timeout: 15000 });
  await reviewer.goto(origin + '/admin/cases/' + code); await reviewer.locator('[name=comment]').waitFor({ timeout: 15000 });
  const comment = 'Please add the French texts and a summary ' + tag;
  since = Date.now(); await reviewer.locator('[name=comment]').fill(comment); await button(reviewer, 'Send back to the author').click(); await ok(reviewer, 'Sent back to the author.');
  const back = await mailWith(author.email, since, comment);
  await admin.reload(); await admin.locator('.case-comments', { hasText: comment }).waitFor({ timeout: 15000 });
  assert.equal(psql(DB, `select count(*) from audit_event where details::text like '%${tag}%'`), '0', 'a review comment reached the audit details');
  return `review email "${waiting.Subject}", sent-back email "${back.Subject}"`;
});

await check('m4-review-approve', ENV, 'Submitted again, the reviewer adds French and summaries, a cover with both descriptions, consent (story, pictures), and approves; the case and its cover are public; the author is emailed', async () => {
  await button(admin, 'Submit for review').click(); await admin.locator('.case-state', { hasText: 'In review' }).waitFor({ timeout: 15000 });
  await reviewer.reload(); await reviewer.locator('[name="title.fr"]').waitFor({ timeout: 15000 });
  await reviewer.locator('[name="title.fr"]').fill('Frais de scolarité pour trois enfants ' + tag);
  await reviewer.locator('[name="summary.en"]').fill('A mother of three needs help with school fees this term.');
  await reviewer.locator('[name="summary.fr"]').fill('Une mère de trois enfants a besoin d’aide pour la scolarité.');
  await reviewer.locator('[name="story.fr"]').fill('Exemple fictif. Une mère de trois enfants les élève seule et a besoin d’aide pour la scolarité.');
  const texts = reviewer.locator('form').filter({ has: reviewer.locator('[name="title.fr"]') });
  await texts.locator('button[type=submit]').click(); await texts.locator('.donation-ok', { hasText: 'Saved.' }).waitFor({ timeout: 15000 });
  await reviewer.locator('#case-cover-file').setInputFiles(picture(80)); await button(reviewer, 'Upload the cover').click(); await ok(reviewer, 'Picture stored.');
  await reviewer.locator('.case-picture-preview[data-state=shown]').first().waitFor({ timeout: 15000 });
  const alts = reviewer.locator('form').filter({ has: reviewer.locator('button', { hasText: 'Save the descriptions' }) });
  await alts.locator('input[lang=en]').fill('A table with school supplies'); await alts.locator('input[lang=fr]').fill('Une table avec des fournitures scolaires');
  await button(reviewer, 'Save the descriptions').click(); await ok(reviewer, 'Saved.');
  const consent = reviewer.locator('form').filter({ has: reviewer.locator('[name=consentGivenOn]') });
  for (const box of await consent.locator('input[type=checkbox]').all()) assert.equal(await box.isChecked(), false, 'a consent box was ticked for the person');
  await consent.locator('input[type=checkbox]').nth(0).check(); await consent.locator('input[type=checkbox]').nth(2).check();
  await reviewer.locator('[name=consentGivenOn]').fill(today); await button(reviewer, 'Record this consent').click(); await ok(reviewer, 'Consent recorded.');
  const since = Date.now(); await button(reviewer, 'Approve and publish').click(); await button(reviewer, 'Yes, publish this case').click();
  await reviewer.locator('.case-state', { hasText: 'Collecting' }).waitFor({ timeout: 15000 });
  const pub = await publicCase(code); assert.equal(pub.status, 200); assert.equal(pub.body.case.summary, 'A mother of three needs help with school fees this term.');
  assert.ok(pub.body.case.photoUrl, 'the cover is public'); assert.equal(await status(pub.body.case.photoUrl), 200);
  const approved = await mailWith(author.email, since, code);
  return `published; author email "${approved.Subject}"`;
});

await check('m4-new-case-email', ENV, 'After the hold, the new-case email reaches the account that ticked the box when signing up and not the one that did not; it has the summary, the safety line, no picture (no pictures-in-emails consent), no remote image, List-Unsubscribe to the account page', async () => {
  const m = await mailWith(subscriber.email, Date.now() - 600000, code);
  assert.ok(m.Text.includes('A mother of three needs help with school fees this term.'), 'summary');
  assert.match(m.Text, /never asks for a payment/i); assert.equal(m.Inline.length, 1, 'only the logo inline');
  assert.ok(!/<img[^>]+src=["']https?:/i.test(m.HTML), 'remote image');
  assert.match(m.headers['List-Unsubscribe'].join(' '), /\/account/);
  await sleep(5000); assert.equal((await mailTo(quiet.email)).filter(x => x.Subject.includes(code) || x.Snippet?.includes(code)).length, 0, 'the account without the box got it');
  return m.Subject;
});

await check('m4-update', ENV, 'An administrator posts an update in French only; it is public at once with its language', async () => {
  await admin.reload(); await admin.locator('[name="update.fr"]').waitFor({ timeout: 15000 });
  await admin.locator('[name="update.fr"]').fill('Les fournitures ont été achetées aujourd’hui. ' + tag);
  await button(admin, 'Post an update').last().click(); await admin.locator('.case-updates li').first().waitFor({ timeout: 15000 });
  const u = await (await fetch(api + `/cases/${code}/updates`)).json();
  assert.ok(u.items.some(x => x.text.includes(tag) && x.textLanguage === 'fr'), 'update public in French');
});

await check('m4-narrow', ENV, 'An administrator narrows consent (pictures taken away): the cover address answers 404 from the next request', async () => {
  const before = (await publicCase(code)).body.case.photoUrl;
  const consent = admin.locator('form').filter({ has: admin.locator('[name=consentGivenOn]') });
  await consent.locator('input[type=checkbox]').nth(0).check(); await admin.locator('[name=consentGivenOn]').fill(today);
  await admin.locator('.donation-note[role=status]').first().waitFor({ timeout: 15000 });
  await button(admin, 'Record this consent').click(); await ok(admin, 'Consent recorded.');
  assert.equal(await status(before), 404); assert.equal((await publicCase(code)).body.case.photoUrl, null);
});

const G = `guest.${tag}@example.test`;
await check('m4-collection-ended', ENV, 'A guest gives to the case with an address for updates; the gift is confirmed; staff end the collection; after the hold the guest gets "collection ended" with their own amount; gifts are no longer accepted', async () => {
  clear(); const PG = await open(); const g = await PG.open('/give?case=' + code);   // given to this case from its own page
  await g.locator('.donation-recipient').waitFor({ timeout: 15000 }); await chooseFcfa(g); await g.locator('#amount').fill('40'); await g.locator('#payerName').fill('Payer ' + tag);
  await g.getByLabel('Email me when this gift is confirmed or changes').check(); await g.locator('#updatesEmail').fill(G);
  await g.locator('.identity-panel form button[type=submit]').click(); await g.locator('.donation-tracking').waitFor({ timeout: 15000 });
  secret('tracking code', (await g.locator('.donation-tracking').innerText()).trim());
  const id = psql(DB, `select public_id from donation where payer_name = 'Payer ${tag}' order by id desc limit 1`);
  await reviewer.goto(origin + '/admin/donations/' + id); await reviewer.locator('#caseCode').waitFor({ timeout: 15000 });
  await reviewer.locator('#caseCode').fill(code); await reviewer.locator('#confirmedAmount').fill('40');
  await reviewer.locator('#receivedOn').fill(today); await reviewer.locator('#listing').selectOption('as_requested');
  await reviewer.locator('.donation-action button.identity-primary').first().click(); await reviewer.locator('.donation-ok').waitFor({ timeout: 15000 });
  await admin.reload(); await button(admin, 'End the collection').click(); const since = Date.now(); await button(admin, 'Yes, end the collection').click(); await ok(admin, 'Collection ended.');
  assert.equal((await publicCase(code)).body.case.acceptingDonations, false);
  const m = await mailWith(G, since, code); assert.match(m.Text, fcfa(40)); assert.match(m.Text, /\/track/);
  return m.Subject;
});

await check('m4-help-delivered', ENV, 'Staff mark the help delivered with a handover update; after the hold the guest gets "help delivered" with the update text and no picture', async () => {
  await admin.reload(); await admin.locator('[name="handover.en"]').waitFor({ timeout: 15000 });
  await admin.locator('[name="handover.en"]').fill('The school fees were paid today. ' + tag);
  const since = Date.now(); await button(admin, 'Mark the help as delivered').last().click(); await ok(admin, 'Marked as delivered.');
  const m = await mailWith(G, since, 'The school fees were paid today.'); assert.equal(m.Inline.length, 1, 'only the logo inline');
  return m.Subject;
});

await check('m4-withdraw', ENV, 'Withdrawing the case replaces its texts with the approved notice and keeps its totals; the staff screen says it is withdrawn', async () => {
  await button(admin, 'Withdraw this case').click(); await button(admin, 'Yes, withdraw for good').click(); await ok(admin, 'Withdrawn.');
  const pub = (await publicCase(code)).body.case; assert.equal(pub.title, 'Case withdrawn'); assert.equal(pub.publicName, ''); assert.equal(pub.received, 4000);
  const search = await (await fetch(api + '/cases?q=' + tag)).json(); assert.equal(search.items.length, 0, 'the old title is still found');
});

await check('m4-featured', ENV, 'The featured list takes a published case that accepts gifts and refuses one that does not', async () => {
  const live = (await (await fetch(api + '/cases?status=active&pageSize=48')).json()).items.find(c => c.acceptingDonations);
  await admin.goto(origin + '/admin/featured'); await admin.locator('[name=code0]').waitFor({ timeout: 15000 });
  for (const i of [1, 2, 3]) await admin.locator(`[name=code${i}]`).fill('');
  await admin.locator('[name=code0]').fill(code); let t = Date.now(); await button(admin, 'Save the featured cases').click();
  await admin.locator('[role=alert]').first().waitFor({ timeout: 15000 }); assert.deepEqual(posts(PA, t), ['/admin/featured 409']);
  await admin.locator('[name=code0]').fill(live.code); t = Date.now(); await button(admin, 'Save the featured cases').click(); await ok(admin, 'Saved.');
  assert.deepEqual(posts(PA, t), ['/admin/featured 200']);
});

await check('m4-fund', ENV, 'Only the super administrator edits the fund text: an administrator is told the account cannot; the owner\'s change is public', async () => {
  await admin.goto(origin + '/admin/fund'); await admin.locator('[role=alert]').first().waitFor({ timeout: 15000 });
  await reviewer.goto(origin + '/admin/fund'); await reviewer.locator('[name="story.en"]').waitFor({ timeout: 15000 });
  const before = await reviewer.locator('[name="story.en"]').inputValue();
  // The development fund has no summary yet (reported to the backend): give one so the form can be saved.
  if (!(await reviewer.locator('[name="summary.en"]').inputValue())) { await reviewer.locator('[name="summary.en"]').fill('Gifts that are not for one case, allocated as needed.'); await reviewer.locator('[name="summary.fr"]').fill('Des dons qui ne sont pas pour un cas, attribués selon les besoins.'); }
  await reviewer.locator('[name="story.en"]').fill(before + ' ' + tag); await button(reviewer, 'Save the fund text').click(); await ok(reviewer, 'Saved.');
  assert.ok((await publicCase('FUND')).body.case.story.includes(tag));
  await reviewer.locator('[name="story.en"]').fill(before); await button(reviewer, 'Save the fund text').click(); await ok(reviewer, 'Saved.');
});

await check('m4-clean', ENV, 'Across every browser of the run: no content-policy violation, no request to another origin, no page error', async () => {
  for (const p of every) { assert.deepEqual(p.log.violations, []); assert.deepEqual(p.log.external, []); assert.deepEqual(p.log.pageErrors, []); }
  return `${every.length} browsers`;
});

// Every refused API answer of the run, for the evidence folder (bodies are error envelopes, no secret).
fs.writeFileSync(path.join(EVIDENCE, 'm4-refusals.json'), JSON.stringify(every.flatMap(p => p.log.responses.filter(r => r.status >= 400).map(r => ({ method: r.method, path: r.path, status: r.status, error: r.body?.error ?? null }))), null, 1));
await signOut(ps).catch(() => undefined);
await closeBrowser();
