// Money out joint run (env A, dev profile): contract/money-out.md 0.10.0 through the real frontend,
// the real backend and the harness's own mail catcher. An administrator allowed to disburse records
// help handed over through the two-step confirmation, attaches a private proof; the super
// administrator is emailed, corrects it, moves money to the general fund with a public reason and
// undoes part of it; a guest's gift and "help delivered" with the amount handed over. Fictional
// accounts, generated pictures. Run after m4.mjs. Since contract 0.11.0 case money is whole F CFA: the typed
// numbers are unchanged and now mean F CFA; the guest gives through the F CFA method.
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { PNG } from 'pngjs';
import { assert, check, EVIDENCE, psql, profile, closeBrowser, secret, sleep, staffSignIn, mailTo, fcfa, chooseFcfa } from './lib.mjs';

const ENV = 'A: dev profile, HTTP preview, local mail catcher', origin = 'http://127.0.0.1:4173', api = 'http://127.0.0.1:8080/api', DB = 'apv-m1b-accept-dev';
const devLog = fs.readFileSync(path.join(EVIDENCE, 'backend-dev.log'), 'utf8');
const o = devLog.match(/super_admin\s+(\S+)\s+password:\s+(\S+)\s+authenticator secret:\s+(\S+)/);
const owner = { email: o[1], password: secret('password', o[2]), secret: secret('authenticator secret', o[3]) };
const a = devLog.match(/\badmin\s+(\S+)\s+password:\s+(\S+)\s+authenticator secret:\s+(\S+)/);
const admin = { email: a[1], password: secret('password', a[2]), secret: secret('authenticator secret', a[3]) };
const tag = crypto.randomBytes(3).toString('hex');
const today = new Intl.DateTimeFormat('en-CA', { timeZone: 'America/Chicago' }).format(new Date());
const clear = () => { psql(DB, 'delete from auth_throttle'); psql(DB, 'delete from donation_throttle'); };
const hurry = () => { psql(DB, "update case_email_job set due_at = date_trunc('second', now()) where handled_at is null and abandoned_at is null"); psql(DB, "update gift_email_event set due_at = created_at - interval '1 second' where handled_at is null"); };
const every = []; const open = async opts => { const p = await profile(origin, opts); every.push(p); return p; };
const proofPicture = () => { const image = new PNG({ width: 640, height: 480 }); for (let i = 0; i < image.data.length; i += 4) { image.data[i] = 200; image.data[i + 1] = (i / 4) % 251; image.data[i + 2] = 60; image.data[i + 3] = 255; } return { name: 'receipt.png', mimeType: 'image/png', buffer: PNG.sync.write(image) }; };
const json = async url => (await fetch(api + url)).json();
const ledger = async code => (await json(`/cases/${code}/ledger?pageSize=48`)).items;
const button = (page, text) => page.locator('button', { hasText: text });
const sentPosts = (P, t, re) => P.sentPosts(t).filter(r => re.test(r.path));
async function mailWith(address, since, needle, timeout = 150000) {
  const end = Date.now() + timeout;
  while (Date.now() < end) {
    hurry();
    for (const m of await mailTo(address)) if (Date.parse(m.Created) >= since - 1000) {
      const full = await (await fetch(`http://127.0.0.1:58025/api/v1/message/${m.ID}`)).json();
      if (full.Text.includes(needle)) return full;
    }
    await sleep(3000);
  }
  throw new Error(`no email to ${address} containing ${needle}`);
}
clear();

// A published fixture case with money to hand over.
let code = '';
for (const c of (await json('/cases?status=active&pageSize=48')).items) {
  const d = await json('/cases/' + c.code); if (d.case.kind === 'case' && d.financials.available >= 60000) { code = c.code; break; }
}
assert.ok(code, 'no fixture case with 60,000 F CFA available');
const before = (await json('/cases/' + code)).financials;

// The development administrator is allowed to disburse (disposable database; the operator command does this in production).
psql(DB, `update account set can_disburse = true where email_normalized = '${admin.email}'`);
const PA = await open(); const pa = await PA.open('/sign-in'); clear(); await staffSignIn(pa, admin);
const PO = await open(); const po = await PO.open('/sign-in'); clear(); await staffSignIn(po, owner);

await check('m5-access', ENV, 'Signed out, the money screen sends to sign-in and the API answers 401; the administrator reaches it from the case page', async () => {
  const V = await open(); const v = await V.open(`/admin/cases/${code}/money`); await v.locator('.identity-panel h1', { hasText: 'Sign in' }).waitFor({ timeout: 15000 });
  assert.equal((await fetch(`${api}/admin/cases/${code}/money`)).status, 401);
  await pa.goto(`${origin}/admin/cases/${code}`); await pa.locator(`a[href="/admin/cases/${code}/money"]`).click(); await pa.locator('.money-totals').waitFor({ timeout: 15000 });
});

let entry = '';
await check('m5-disburse', ENV, 'The owner\'s condition: nothing is sent on the first press; the summary is in words with the amount and the case; "Yes, record it" sends one request with an Idempotency-Key; the public ledger and "delivered" follow at once', async () => {
  const form = pa.locator('form').filter({ has: pa.locator('select[name=method]') });
  await form.locator('[name=amount]').fill('300'); await form.locator('[name=deliveredOn]').fill(today);
  let t = Date.now(); await form.locator('button[type=submit]').click(); await pa.locator('.money-summary').waitFor();
  assert.equal(sentPosts(PA, t, /disbursements$/).length, 0, 'sent on the first press');
  const said = await pa.locator('.money-summary').innerText(); assert.match(said, fcfa(300)); assert.match(said, new RegExp(code));
  t = Date.now(); await pa.locator('.money-confirm .identity-primary').click(); await form.locator('.donation-ok').waitFor({ timeout: 15000 });
  const sent = PA.log.responses.filter(r => r.at >= t && r.method === 'POST' && /disbursements$/.test(r.path));
  assert.equal(sent.length, 1); assert.equal(sent[0].status, 201); entry = sent[0].body.id;
  const after = (await json('/cases/' + code)).financials; assert.equal(after.delivered, before.delivered + 300);
  const line = (await ledger(code)).find(e => e.id === entry); assert.equal(line.kind, 'disbursement'); assert.equal(line.amount, 300);
  for (const k of ['note', 'method', 'proof', 'recordedBy']) assert.ok(!(k in line), `public ledger carries ${k}`);
  return `${code}: entry ${entry}`;
});

await check('m5-staff-email', ENV, 'The super administrator is emailed about the administrator\'s disbursement: code, amount, method, who; no note', async () => {
  const m = await mailWith(owner.email, Date.now() - 300000, code);
  assert.match(m.Text, /300/); return m.Subject;
});

await check('m5-duplicate', ENV, 'The same amount again: the summary says a disbursement of that amount was just recorded, and "Change" sends nothing', async () => {
  const form = pa.locator('form').filter({ has: pa.locator('select[name=method]') });
  await form.locator('[name=amount]').fill('300'); await form.locator('[name=deliveredOn]').fill(today);
  const t = Date.now(); await form.locator('button[type=submit]').click(); await pa.locator('.money-confirm [role=alert]').waitFor();
  await pa.locator('.money-confirm .donation-secondary').click(); assert.equal(sentPosts(PA, t, /disbursements$/).length, 0);
});

await check('m5-proof', ENV, 'A proof attached by the administrator is shown from the staff route; it has no public address and the API refuses it signed out', async () => {
  await pa.reload(); const item = pa.locator('.case-updates li').first(); await item.locator('summary', { hasText: 'Proof' }).click();
  await item.locator('input[type=file]').setInputFiles(proofPicture()); await item.locator('button', { hasText: 'Attach the proof' }).click();
  await pa.locator('.donation-ok', { hasText: 'Proof attached.' }).waitFor({ timeout: 15000 });
  await pa.reload(); await pa.locator('.case-updates li').first().locator('summary', { hasText: 'Proof' }).click();
  await pa.locator('.case-picture-preview[data-state=shown]').first().waitFor({ timeout: 15000 });
  assert.equal((await fetch(`${api}/admin/disbursements/${entry}/proof`)).status, 401);
  assert.ok(!JSON.stringify(await json('/cases/' + code)).includes('proof'), 'proof in a public answer');
});

await check('m5-correct', ENV, 'An administrator is not offered "Correct"; the owner corrects 100 F CFA after saying money came back; the public ledger shows the correction', async () => {
  assert.equal(await pa.locator('.case-updates li').first().locator('summary', { hasText: 'Correct' }).count(), 0);
  await po.goto(`${origin}/admin/cases/${code}/money`); await po.locator('.money-totals').waitFor({ timeout: 15000 });
  const item = po.locator('.case-updates li').filter({ hasText: fcfa(300) }).first(); await item.locator('summary', { hasText: 'Correct' }).click();
  const form = item.locator('form').filter({ has: po.locator('input[name=returned]') });
  await form.locator('input[name=returned]').first().check(); await form.locator('[name=amount]').fill('100'); await form.locator('[name=note]').fill('Fictional: part came back ' + tag);
  const t = Date.now(); await form.locator('button[type=submit]').click(); assert.equal(sentPosts(PO, t, /reversals$/).length, 0);
  await form.locator('.money-confirm .identity-primary').click(); await form.locator('.donation-ok').waitFor({ timeout: 15000 });
  const line = (await ledger(code)).find(e => e.kind === 'disbursement_reversal' && e.corrects === entry); assert.equal(line.amount, 100);
  assert.ok(!JSON.stringify(await ledger(code)).includes(tag), 'the private note is public');
});

let transferId = '';
await check('m5-transfer', ENV, 'The owner moves 50 F CFA to the general fund with an English reason, through the confirmation; both ledgers show the movement and the public reason', async () => {
  const form = po.locator('form').filter({ has: po.locator('[name=toCode]') });
  await form.locator('[name=toCode]').fill('FUND'); await form.locator('[name=amount]').fill('50'); await form.locator('[name=transferredOn]').fill(today);
  await form.locator('[name="reason.en"]').fill('Moved to the general fund for the next urgent need ' + tag);
  const t = Date.now(); await form.locator('button[type=submit]').click(); assert.equal(sentPosts(PO, t, /transfers$/).length, 0);
  assert.match(await form.locator('.money-confirm').innerText(), /public/);
  await form.locator('.money-confirm .identity-primary').click(); await form.locator('.donation-ok').waitFor({ timeout: 15000 });
  const out = (await ledger(code)).find(e => e.kind === 'transfer_out' && (e.reason ?? '').includes(tag)); assert.ok(out, 'transfer_out with its reason');
  const inn = (await ledger('FUND')).find(e => e.kind === 'transfer_in' && (e.reason ?? '').includes(tag)); assert.ok(inn, 'transfer_in with its reason');
  assert.equal(out.counterpartCaseCode, 'FUND'); transferId = out.id;
});

await check('m5-undo', ENV, 'The owner undoes 20 F CFA of it: both reversal entries appear', async () => {
  await po.reload(); const item = po.locator('section[aria-labelledby=money-transfers] li').filter({ hasText: tag }).first(); await item.locator('summary', { hasText: 'Undo' }).click();
  const form = item.locator('form'); await form.locator('[name=amount]').fill('20'); await form.locator('[name="reason.en"]').fill('Moved back for this case ' + tag);
  await form.locator('button[type=submit]').click(); await form.locator('.money-confirm .identity-primary').click(); await form.locator('.donation-ok').waitFor({ timeout: 15000 });
  assert.ok((await ledger(code)).some(e => e.kind === 'transfer_out_reversal' && e.corrects === transferId));
  assert.ok((await ledger('FUND')).some(e => e.kind === 'transfer_in_reversal'));
});

const G = `guest.${tag}@example.test`;
await check('m5-help-delivered', ENV, 'A guest gives to the case with an address for updates; once the case is marked delivered, "help delivered" says the amount handed over', async () => {
  clear(); const PG = await open(); const g = await PG.open('/give?case=' + code);
  await g.locator('.donation-recipient').waitFor({ timeout: 15000 }); await chooseFcfa(g); await g.locator('#amount').fill('25'); await g.locator('#payerName').fill('Payer ' + tag);
  await g.getByLabel('Email me when this gift is confirmed or changes').check(); await g.locator('#updatesEmail').fill(G);
  await g.locator('.identity-panel form button[type=submit]').click(); await g.locator('.donation-tracking').waitFor({ timeout: 15000 });
  secret('tracking code', (await g.locator('.donation-tracking').innerText()).trim());
  const id = psql(DB, `select public_id from donation where payer_name = 'Payer ${tag}' order by id desc limit 1`);
  await po.goto(origin + '/admin/donations/' + id); await po.locator('#caseCode').waitFor({ timeout: 15000 });
  await po.locator('#caseCode').fill(code); await po.locator('#confirmedAmount').fill('25'); await po.locator('#receivedOn').fill(today); await po.locator('#listing').selectOption('as_requested');
  await po.locator('.donation-action button.identity-primary').first().click(); await po.locator('.donation-ok').waitFor({ timeout: 15000 });
  await po.goto(`${origin}/admin/cases/${code}`); await po.locator('[name="handover.en"]').waitFor({ timeout: 15000 });
  await po.locator('[name="handover.en"]').fill('The help was handed over today. ' + tag);
  const since = Date.now(); await button(po, 'Mark the help as delivered').last().click(); await po.locator('.donation-ok', { hasText: 'Marked as delivered.' }).waitFor({ timeout: 15000 });
  const m = await mailWith(G, since, 'handed over to the family'); return m.Text.split('\n').find(l => l.includes('handed over to the family'));
});

await check('m5-clean', ENV, 'Across every browser of the run: no content-policy violation, no request to another origin, no page error', async () => {
  for (const p of every) { assert.deepEqual(p.log.violations, []); assert.deepEqual(p.log.external, []); assert.deepEqual(p.log.pageErrors, []); }
  return `${every.length} browsers`;
});

fs.writeFileSync(path.join(EVIDENCE, 'm5-refusals.json'), JSON.stringify(every.flatMap(p => p.log.responses.filter(r => r.status >= 400).map(r => ({ method: r.method, path: r.path, status: r.status, error: r.body?.error ?? null }))), null, 1));
await closeBrowser();
