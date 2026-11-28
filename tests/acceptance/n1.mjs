// Independent-review defect N1 (M2B, b79228f): simultaneous anonymous requests exhausted the
// database pool of 10 and froze the site for 30 seconds. This reproduces the reviewer's three
// shapes against env B (production rules, through the HTTPS front) and asserts that every request
// is answered promptly with the contract's status, and that a public read is answered meanwhile.
// Run after m2p.mjs (a payment method must be active). Env B trusts 127.0.0.1 as its proxy, so the
// X-Forwarded-For sent here stands for distinct client addresses.
import crypto from 'node:crypto';
import { assert, check } from './lib.mjs';
process.env.NODE_TLS_REJECT_UNAUTHORIZED = '0';
const ENV = 'B: production rules, HTTPS', origin = 'https://localhost:8443', LIMIT = 5000;
const tag = Date.now().toString(36); let serial = 0;
const address = () => { serial++; return `198.51.100.${serial}`; };
async function browser(ip) {
  const r = await fetch(origin + '/api/auth/csrf', { headers: { 'X-Forwarded-For': ip } }); assert.equal(r.status, 200);
  return { ip, cookie: r.headers.getSetCookie().map(c => c.split(';')[0]).join('; '), token: (await r.json()).token };
}
const timed = async p => { const t = Date.now(); const r = await p(); return { status: r.status, ms: Date.now() - t }; };
const method = (await (await fetch(origin + '/api/giving/methods')).json()).methods[0];
const report = (b, n) => timed(() => fetch(origin + '/api/donations', { method: 'POST',
  headers: { 'Content-Type': 'application/json', Origin: origin, Cookie: b.cookie, 'X-CSRF-TOKEN': b.token, 'X-Forwarded-For': b.ip, 'Idempotency-Key': crypto.randomUUID() },
  body: JSON.stringify({ caseCode: 'FUND', amount: 500 + n, paymentDetailsId: method.detailsId, paidOn: new Date().toISOString().slice(0, 10), payerName: `Pool Donor ${tag} ${n}`, display: { mode: 'anonymous' } }) }));
const alphabet = '0123456789ABCDEFGHJKMNPQRSTVWXYZ';
const code = () => Array.from(crypto.randomBytes(20), x => alphabet[x % 32]).join('');
const lookup = b => timed(() => fetch(origin + '/api/donations/status', { method: 'POST',
  headers: { 'Content-Type': 'application/json', Origin: origin, Cookie: b.cookie, 'X-CSRF-TOKEN': b.token, 'X-Forwarded-For': b.ip }, body: JSON.stringify({ trackingCode: code() }) }));
const publicRead = () => timed(() => fetch(origin + '/api/cases/FUND'));
const summary = (answers, read) => `${answers.length} requests: statuses ${JSON.stringify(Object.fromEntries([...new Set(answers.map(a => a.status))].map(s => [s, answers.filter(a => a.status === s).length])))}, slowest ${Math.max(...answers.map(a => a.ms))} ms; public read ${read.status} in ${read.ms} ms`;
function prompt(answers, read, expected) {
  const text = summary(answers, read);
  assert.ok(answers.every(a => a.status === expected), text); assert.ok(answers.every(a => a.ms < LIMIT), text);
  assert.equal(read.status, 200, text); assert.ok(read.ms < LIMIT, text); return text;
}
await check('n1-reports-two-addresses', ENV, 'The reviewer\'s reproduction: 12 reports at once from two addresses, six each, with a public read at the same moment', async () => {
  const two = [await browser(address()), await browser(address())];
  const [read, ...answers] = await Promise.all([publicRead(), ...Array.from({ length: 12 }, (_, i) => report(two[i % 2], i))]);
  return prompt(answers, read, 201);
});
await check('n1-reports-many-addresses', ENV, '24 reports at once from 24 addresses, with a public read at the same moment', async () => {
  const many = []; for (let i = 0; i < 24; i++) many.push(await browser(address()));
  const [read, ...answers] = await Promise.all([publicRead(), ...many.map((b, i) => report(b, 100 + i))]);
  return prompt(answers, read, 201);
});
await check('n1-status-lookups', ENV, '40 status lookups at once from 40 addresses (unknown codes), with a public read at the same moment', async () => {
  const many = []; for (let i = 0; i < 40; i++) many.push(await browser(address()));
  const [read, ...answers] = await Promise.all([publicRead(), ...many.map(b => lookup(b))]);
  return prompt(answers, read, 404);
});
