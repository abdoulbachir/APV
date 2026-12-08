// Browser-only frontend evidence for site administration (contract 0.13.0,
// contract/site-administration.md) against the real-mode dist and the actual HTTP content policy.
// The API is intercepted by a small in-memory stand-in. NOT a backend acceptance test: it shows what
// the screens send and say for the B scenarios of contract/tests/site-admin-acceptance.md (2.2, 2.6,
// 2.7, 2.8, 2.14, 3.7, 3.11, 4.1 to 4.4b, 4.7, 4.9, 5.1 to 5.3, 5.5, 6.1, 6.7); the backend's answers
// are the stand-in's. The dashboard cards and their permissions; the categories (add, names, order,
// state, every refusal in words, the list read again after a 409 or a lost answer); the audit log
// (filters kept out of the address, "Older", a refused cursor, an event opened once); the messages
// (states, counts, answered and open, delete with its confirmation, "Older"); the contact form (the
// screen's checks, the answers of SI 4.2, the hidden field, prefilled when signed in, ?topic=giving).
// Both languages, both themes, 360 and 1440 pixels; focus after each change; keyboard steps.
// The M8 review's fixes: F1 (the case editor keeps a category no longer offered, as a super
// administrator and as an administrator), F6 (a refusal of "Mark answered" or "Mark open" that reads
// the page again is said at the top and takes focus), F7 (every field and hint inside its card, the
// audit filters at 360, 375 and 390 pixels), N1 (closing an event's line never reads it). The re-check's R1:
// a tracking code next to a letter or digit outside the BMP is sent, in every engine.
// Chromium by default; APV_TEST_BROWSER=webkit or firefox runs it in that engine. APV_TEST_BROWSER_WS
// connects to a Playwright browser server instead of launching (it must reach 127.0.0.1:4187).
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { once } from 'node:events';
import { readFileSync } from 'node:fs';
import { pathToFileURL } from 'node:url';
import { contentSecurityPolicy } from '../security/content-policy.mjs';
import { createMockModel } from '../src/api/mock-model.ts';
const engines = await import(process.env.PLAYWRIGHT_MODULE ? pathToFileURL(process.env.PLAYWRIGHT_MODULE).href : 'playwright');
const engine = process.env.APV_TEST_BROWSER || 'chromium';
if (!['chromium', 'webkit', 'firefox'].includes(engine)) throw new Error(`APV_TEST_BROWSER must be chromium, webkit or firefox, not ${engine}`);
const origin = 'http://127.0.0.1:4187';
const server = spawn(process.execPath, ['node_modules/vite/bin/vite.js', 'preview', '--host', '127.0.0.1', '--port', '4187', '--strictPort'], { stdio: 'ignore', env: { ...process.env, VITE_API_MODE: 'real' } });
const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));
const model = createMockModel(JSON.parse(readFileSync(new URL('../src/api/dataset.public.json', import.meta.url))));
const token = 'fictional-site-admin-browser-token-0001';
const errors = []; let loads = 0;
// Optional evidence: SI_SCREENSHOTS=<directory> saves a picture of each screen.
const shot = async (page, name) => { if (process.env.SI_SCREENSHOTS) await page.screenshot({ path: `${process.env.SI_SCREENSHOTS}/${name}.png`, fullPage: true }); };
const session = { idleExpiresAt: '2099-11-25T02:00:00Z', absoluteExpiresAt: '2099-11-26T00:00:00Z' };
const owner = { id: 'acc_FictOwner00000000000001', email: 'owner@example.invalid', emailVerified: true, displayName: 'Browser Owner', role: 'super_admin',
  permissions: ['account.read_own', 'account.change_password', 'categories.manage', 'audit.read', 'contact_messages.read'],
  mfa: { required: true, enrolled: true, recoveryCodesRemaining: 10 }, locale: 'en', createdAt: '2026-11-25T00:00:00Z', session };
const helperSession = { ...owner, id: 'acc_FictHelper0000000000001', email: 'helper@example.invalid', displayName: 'Browser Helper', role: 'admin', permissions: ['account.read_own', 'account.change_password', 'donations.confirm'] };
const donor = { ...owner, id: 'acc_FictDonor00000000000001', email: 'donor@example.invalid', displayName: 'Fictional Donor', role: 'donor', permissions: ['account.read_own', 'account.change_password'],
  mfa: { required: false, enrolled: false, recoveryCodesRemaining: 0 } };
// F1: the case editor as a super administrator (with categories.manage) and as an administrator (without).
const caseOwner = { ...owner, permissions: [...owner.permissions, 'cases.manage', 'cases.review', 'case_updates.post'] };
const caseWriter = { ...owner, id: 'acc_FictWriter0000000000001', email: 'writer@example.invalid', displayName: 'Browser Writer', role: 'admin',
  permissions: ['account.read_own', 'account.change_password', 'cases.manage', 'cases.review', 'case_updates.post', 'donations.confirm'] };
const view = a => ({ kind: 'account', accountId: a.id, displayName: a.displayName, email: a.email });
const stamp = ms => new Date(ms).toISOString().replace(/\.\d+Z$/, 'Z');

function backend() {
  let account = owner; const flags = {}; const searches = []; const contacts = []; const detailReads = [];
  const fail = (status, code, fields, headers) => [status, { error: { code, message: 'x', ...(fields ? { fields } : {}) } }, headers];
  const categories = [['education', 'Education', 'Éducation', 4], ['medical', 'Medical', 'Santé', 3], ['housing', 'Housing', 'Logement', 2],
    ['family', 'Family', 'Famille', 2], ['emergency', 'Emergency', 'Urgence', 1], ['other', 'Other', 'Autre', 0]]
    .map(([id, en, fr, cases], i) => ({ id, labels: { en, fr }, position: i + 1, active: true, cases }));
  const sorted = () => categories.slice().sort((a, b) => a.position - b.position || (a.id < b.id ? -1 : 1));
  const listOf = () => ({ categories: structuredClone(sorted()) });
  const fold = text => text.normalize('NFC').toLowerCase();
  // SI 2.5: GET /site leaves out an inactive category that no public case uses (named here by the test).
  const offSite = new Set();
  const cases = new Map(); const now = '2026-12-05T09:00:00Z';
  const draft = (code, category) => ({ code, state: 'draft', author: { id: 'acc_FictAuthor0000000000001', displayName: 'Fictional Author' }, category,
    title: { en: 'Fictional sample ' + code, fr: null }, summary: { en: null, fr: null }, story: { en: 'Fictional sample. A story long enough for a draft of this case, ' + code + '.', fr: null },
    publicName: '', goal: null, deadline: null, deadlineTimezone: null, paused: false, acceptingDonations: false, collectionEndedAt: null, collectionGoalReached: null,
    withdrawnAt: null, reviewFlag: false, featuredRank: null, publishedAt: null, cover: null, gallery: [], consent: null, reviewComments: [], received: 0, delivered: 0, createdAt: now, updatedAt: now });
  const taken = (labels, except) => categories.some(c => c.id !== except && ['en', 'fr'].some(l => fold(c.labels[l]) === fold(labels[l])));

  // Twelve events, oldest first, six hours apart; newest first in every answer, five a page.
  const helper = view(helperSession); const me = view(owner);
  const specs = [
    ['category.created', 'categories', 'success', me, null, [{ name: 'category', value: 'education' }]],
    ['session.sign_in', 'access', 'success', helper, null, []],
    ['session.throttled', 'access', 'refused', helper, null, []],
    ['account.created', 'staff', 'success', { kind: 'operator', operator: 'apv-ops' }, helper, []],
    ['payment_method.renamed', 'payment_methods', 'success', me, null, [{ name: 'method', value: 'zelle' }]],
    ['donation.confirmed', 'money', 'success', helper, null, []],
    ['session.sign_in', 'access', 'failure', { kind: 'system' }, null, []],
    ['contact_message.expired', 'contact', 'success', { kind: 'system' }, null, [{ name: 'task', value: 'contact-message-expiry' }, { name: 'count', value: '2' }]],
    ['sample.future_event', 'other', 'success', { kind: 'deleted' }, null, []],
    ['session.sign_in', 'access', 'success', me, null, []],
    ['reauth.refused', 'access', 'refused', helper, helper, []],
    ['session.sign_in', 'access', 'success', helper, null, []],
  ];
  const base = Date.parse('2026-12-04T09:00:00Z');
  const events = specs.map(([type, kind, outcome, actor, target, details], i) => ({ id: i + 1, occurredAt: stamp(base + i * 6 * 3600e3), type, kind, outcome, actor, target, details }));
  const PAGE = 5;
  function search(body) {
    searches.push(structuredClone(body));
    const { before, ...filters } = body ?? {};
    const key = Buffer.from(JSON.stringify(Object.keys(filters).sort().map(k => [k, filters[k]]))).toString('base64url');
    let below = Infinity;
    if (before !== undefined) {
      if (flags.badCursor) { delete flags.badCursor; return fail(400, 'validation_error', [{ name: 'before', code: 'invalid_value' }]); }
      const [k, id] = String(before).split('.');
      if (k !== key || !/^\d+$/.test(id ?? '')) return fail(400, 'validation_error', [{ name: 'before', code: 'invalid_value' }]);
      below = Number(id);
    }
    const day = e => e.occurredAt.slice(0, 10); // the stand-in's events are far from midnight in Niamey
    const person = filters.person?.toLowerCase();
    const found = events.filter(e => e.id < below && (!filters.kind || e.kind === filters.kind) && (!filters.outcome || e.outcome === filters.outcome)
      && (!filters.from || day(e) >= filters.from) && (!filters.to || day(e) <= filters.to)
      && (!person || [e.actor, e.target].some(p => p?.kind === 'account' && p.email.toLowerCase() === person))).sort((a, b) => b.id - a.id);
    const page = found.slice(0, PAGE);
    return [200, { events: structuredClone(page), next: found.length > PAGE ? `${key}.${page.at(-1).id}` : null }];
  }

  // Six messages, newest first; three a page (the screen does not count on 50).
  const topics = ['gift', 'case', 'giving', 'other'];
  const messages = Array.from({ length: 6 }, (_, n) => { const i = n + 1; return {
    id: 'cm_Fict' + String(i).padStart(18, '0'), receivedAt: stamp(Date.parse('2026-12-05T08:00:00Z') - i * 3600e3), name: 'Fictional Sender ' + i,
    email: `sender${i}@example.invalid`, topic: topics[(i - 1) % 4], giftReference: i === 1 ? 'ABCD-2345' : null, message: `Line one of message ${i}.\nLine two.`,
    locale: i % 2 ? 'fr' : 'en', account: i === 1 ? view(donor) : i === 2 ? { kind: 'deleted' } : null,
    answeredAt: i === 6 ? '2026-12-04T10:00:00Z' : null, answeredBy: i === 6 ? 'Browser Owner' : null, expiresAt: '2027-12-05T08:00:00Z' }; });
  const MPAGE = 3;
  function messagePage(query) {
    const state = query.get('state') ?? 'open'; const before = query.get('before');
    const all = messages.filter(m => state === 'all' || (state === 'answered') === !!m.answeredAt).sort((a, b) => b.receivedAt.localeCompare(a.receivedAt))
      .filter(m => !before || m.receivedAt < before.slice(2));
    const page = all.slice(0, MPAGE);
    return [200, { messages: structuredClone(page), next: all.length > MPAGE ? 'n:' + page.at(-1).receivedAt : null,
      counts: { open: messages.filter(m => !m.answeredAt).length, answered: messages.filter(m => m.answeredAt).length } }];
  }

  return { flags, searches, contacts, detailReads, categories, offSite, cases, set session(a) { account = a; },
    draft(code, category) { cases.set(code, draft(code, category)); },
    /** Another super administrator answers, reopens or deletes message n meanwhile. */
    elsewhere(n, what) {
      const m = messages.find(x => x.id === 'cm_Fict' + String(n).padStart(18, '0'));
      if (what === 'deleted') messages.splice(messages.indexOf(m), 1);
      else Object.assign(m, what === 'answered' ? { answeredAt: '2026-12-05T09:30:00Z', answeredBy: 'Another Owner' } : { answeredAt: null, answeredBy: null });
    },
    hide(id, en, fr) { categories.push({ id, labels: { en, fr }, position: categories.length + 1, active: true, cases: 0 }); },
    async handle(path, method, query, body) {
      if (path === '/api/site') return [200, { ...model.site(), timezone: 'Africa/Niamey', categories: sorted().filter(c => !offSite.has(c.id)).map(({ cases, ...c }) => structuredClone(c)) }];
      if (path === '/api/stats') return [200, model.stats()];
      if (path === '/api/currencies') return [200, { kept: 'XOF', currencies: [{ code: 'XOF', minorUnit: 0, xofPerUnit: null, setAt: null }] }];
      if (path === '/api/giving/methods') return [200, { methods: [] }];
      if (path === '/api/me') return account ? [200, account] : fail(401, 'unauthenticated');
      if (path === '/api/auth/csrf') return [200, { headerName: 'X-CSRF-TOKEN', token }];
      if (path === '/api/auth/options') return [200, { registrationOpen: false, emailAvailable: true }];
      if (path === '/api/admin/donations') return [200, { items: [], pendingCount: 0, page: 1, pageSize: 20, total: 0 }];
      if (path === '/api/contact' && method === 'POST') {
        contacts.push(structuredClone(body));
        if (flags.contact) { const answer = flags.contact; delete flags.contact; return answer; }
        return [202, null];
      }
      const kase = /^\/api\/admin\/cases\/([^/]+)(\/consent|\/private)?$/.exec(path);
      if (kase) {
        if (!account?.permissions.includes('cases.manage')) return fail(403, 'forbidden');
        const c = cases.get(decodeURIComponent(kase[1])); if (!c) return fail(404, 'case_not_found');
        if (kase[2] === '/consent') return [200, { attestations: [] }];
        if (kase[2] === '/private') return [200, { fullName: '', contact: '', notes: '' }];
        if (method === 'POST') {
          // CA 2 and SI 2.5: a case keeps its inactive category; no case can choose one anew.
          const k = categories.find(x => x.id === body.category);
          if (!k || (!k.active && body.category !== c.category)) return fail(400, 'validation_error', [{ name: 'category', code: 'invalid_value' }]);
          Object.assign(c, body, { updatedAt: stamp(Date.now()) });
        }
        return [200, structuredClone(c)];
      }
      const need = path.startsWith('/api/admin/categor') ? 'categories.manage' : path.startsWith('/api/admin/audit') ? 'audit.read' : path.startsWith('/api/admin/contact-messages') ? 'contact_messages.read' : null;
      if (need && !account?.permissions.includes(need)) return fail(403, 'forbidden');
      if (path === '/api/admin/categories' && method === 'GET') return [200, listOf()];
      if (path === '/api/admin/categories' && method === 'POST') {
        if (!/^[a-z][a-z0-9-]{1,31}$/.test(body.id)) return fail(400, 'validation_error', [{ name: 'id', code: 'invalid_format' }]);
        if (categories.some(c => c.id === body.id)) return fail(409, 'category_exists');
        if (taken(body.labels)) return fail(409, 'category_label_taken');
        const created = { id: body.id, labels: body.labels, position: categories.length + 1, active: true, cases: 0 }; categories.push(created);
        return [201, structuredClone(created)];
      }
      if (path === '/api/admin/category-order' && method === 'POST') {
        const ids = body.categoryIds; const current = sorted().map(c => c.id);
        if (new Set(ids).size !== ids.length) return fail(400, 'validation_error', [{ name: 'categoryIds', code: 'invalid_value' }]);
        if (ids.length !== current.length || ids.some(id => !current.includes(id)) || ids.join() === current.join()) return fail(409, 'category_state_conflict');
        ids.forEach((id, i) => { categories.find(c => c.id === id).position = i + 1; });
        return [200, listOf()];
      }
      const cat = /^\/api\/admin\/categories\/([a-z][a-z0-9-]*)(\/activate|\/deactivate)?$/.exec(path);
      if (cat && method === 'POST') {
        const c = categories.find(x => x.id === cat[1]); if (!c) return fail(404, 'category_not_found');
        if (flags.categoryConflict) { delete flags.categoryConflict; return fail(409, 'category_state_conflict'); }
        if (cat[2] === '/deactivate') {
          if (flags.lastActive) { delete flags.lastActive; return fail(409, 'category_last_active'); }
          if (!c.active) return fail(409, 'category_state_conflict');
          if (categories.filter(x => x.active).length === 1) return fail(409, 'category_last_active');
          c.active = false; return [200, structuredClone(c)];
        }
        if (cat[2] === '/activate') { if (c.active) return fail(409, 'category_state_conflict'); c.active = true; return [200, structuredClone(c)]; }
        if (body.labels.en === c.labels.en && body.labels.fr === c.labels.fr) return fail(409, 'category_state_conflict');
        if (taken(body.labels, c.id)) return fail(409, 'category_label_taken');
        c.labels = body.labels; return [200, structuredClone(c)];
      }
      if (path === '/api/admin/audit/search' && method === 'POST') return search(body);
      const ev = /^\/api\/admin\/audit\/events\/(\d+)$/.exec(path);
      if (ev && method === 'GET') {
        detailReads.push(Number(ev[1]));
        const e = events.find(x => x.id === Number(ev[1]));
        if (!e || flags.goneEvent) { delete flags.goneEvent; return fail(404, 'audit_event_not_found'); }
        const fromSystem = e.actor.kind === 'system';
        return [200, { ...structuredClone(e), clientAddress: fromSystem ? null : '192.0.2.' + e.id, requestId: fromSystem ? null : 'req-fict-' + String(e.id).padStart(4, '0') }];
      }
      if (path === '/api/admin/contact-messages' && method === 'GET') return messagePage(query);
      const msg = /^\/api\/admin\/contact-messages\/([A-Za-z0-9_]+)\/(answered|delete)$/.exec(path);
      if (msg && method === 'POST') {
        const m = messages.find(x => x.id === msg[1]);
        if (!m || (msg[2] === 'delete' && flags.messageGone)) { delete flags.messageGone; return fail(404, 'contact_message_not_found'); }
        if (msg[2] === 'delete') { messages.splice(messages.indexOf(m), 1); return [204, null]; }
        if (flags.messageConflict || !!m.answeredAt === body.answered) { delete flags.messageConflict; return fail(409, 'contact_message_state_conflict'); }
        Object.assign(m, body.answered ? { answeredAt: stamp(Date.now()), answeredBy: account.displayName } : { answeredAt: null, answeredBy: null });
        return [200, structuredClone(m)];
      }
      return fail(404, 'not_found');
    } };
}

async function open(browser, { locale, theme, width, api }) {
  const context = await browser.newContext({ viewport: { width, height: 900 }, locale: locale === 'fr' ? 'fr-FR' : 'en-US', timezoneId: 'Africa/Niamey' });
  const page = await context.newPage(); const calls = []; const violations = []; const drop = new Set();
  await page.exposeFunction('apvTestCspViolation', d => { violations.push(d); });
  await page.addInitScript(({ locale, theme }) => { localStorage.setItem('apv-locale', locale); localStorage.setItem('apv-theme', theme); document.addEventListener('securitypolicyviolation', e => window.apvTestCspViolation(e.violatedDirective)); }, { locale, theme });
  page.on('pageerror', e => errors.push('pageerror ' + e.message));
  page.on('request', r => { if (!r.url().startsWith(origin + '/')) errors.push('unexpected origin ' + r.url()); });
  await page.route('**/api/**', async route => {
    const req = route.request(); const url = new URL(req.url()); const body = req.postData() ? JSON.parse(req.postData()) : null;
    calls.push({ path: url.pathname, search: url.search, method: req.method(), body, type: req.headers()['content-type'] ?? null, lang: req.headers()['accept-language'] ?? null });
    if (req.method() === 'POST' && req.headers()['x-csrf-token'] !== token) return route.fulfill({ status: 403, contentType: 'application/json', body: JSON.stringify({ error: { code: 'csrf_invalid', message: 'x' } }) });
    const [status, value, headers] = await api.handle(url.pathname, req.method(), url.searchParams, body);
    // A lost answer: the change is made, the answer never arrives.
    if (req.method() === 'POST' && drop.has(url.pathname)) { drop.delete(url.pathname); return route.abort('connectionreset'); }
    return route.fulfill({ status, headers: { 'Cache-Control': 'no-store', 'Content-Type': 'application/json', ...(headers ?? {}) }, body: value === null ? '' : JSON.stringify(value) });
  });
  async function go(path, ready) {
    const response = await page.goto(origin + path, { waitUntil: 'domcontentloaded' }); loads++;
    assert.equal(response.headers()['content-security-policy'], contentSecurityPolicy);
    await page.waitForFunction(l => document.documentElement.lang === l, locale);
    if (ready) await page.locator(ready).first().waitFor();
  }
  /** No overflow at this width; every id once; every field labelled (test 6.7). */
  async function checks() {
    assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth + 1), `horizontal overflow at ${page.url()}`);
    const found = await page.evaluate(() => { const ids = [...document.querySelectorAll('[id]')].map(e => e.id);
      return { repeated: ids.filter((id, i) => ids.indexOf(id) !== i), unlabelled: [...document.querySelectorAll('input, select, textarea')].filter(e => e.type !== 'hidden' && e.labels.length === 0 && !e.getAttribute('aria-label')).map(e => e.name || e.id) }; });
    assert.deepEqual(found, { repeated: [], unlabelled: [] }, page.url());
    await insideCards();
  }
  /** F7: every field, hint, label and button inside its card's content box, so nothing is clipped. */
  async function insideCards() {
    const outside = await page.evaluate(() => [...document.querySelectorAll('main :is(input:not([type=hidden]), select, textarea, small, label, button)')]
      .filter(e => e.closest('.staff-card, .donation-action, .contact-form') && !e.closest('.contact-website') && e.getClientRects().length > 0)
      .flatMap(e => {
        const card = e.closest('.staff-card, .donation-action, .contact-form'); const c = card.getBoundingClientRect(); const cs = getComputedStyle(card);
        const left = c.left + parseFloat(cs.borderLeftWidth) + parseFloat(cs.paddingLeft) - 1; const right = c.right - parseFloat(cs.borderRightWidth) - parseFloat(cs.paddingRight) + 1;
        const r = e.getBoundingClientRect();
        return r.left < left || r.right > right ? [`${e.tagName.toLowerCase()} ${e.id || e.getAttribute('for') || e.name || e.textContent.slice(0, 30)}: ${Math.round(r.left)} to ${Math.round(r.right)}, card ${Math.round(left)} to ${Math.round(right)}`] : [];
      }));
    assert.deepEqual(outside, [], `outside its card at ${page.viewportSize().width} px, ${page.url()}`);
  }
  const focused = async (test, what) => { await page.waitForFunction(test, null, { timeout: 5000 }).catch(async () => { throw new Error(`focus is not on ${what} but on ${await page.evaluate(() => document.activeElement?.outerHTML.slice(0, 160))}`); }); };
  return { context, page, calls, violations, drop, go, checks, insideCards, focused,
    posts: p => calls.filter(c => c.method === 'POST' && c.path === p), gets: p => calls.filter(c => c.method === 'GET' && c.path === p), close: () => context.close() };
}
const t = (locale, en, fr) => locale === 'fr' ? fr : en;

/** Dashboard (5.5) and categories (2.2, 2.6, 2.7, 2.8, 2.14, 6.1). */
async function categoryScreens(browser, locale, theme, width) {
  const api = backend(); const s = await open(browser, { locale, theme, width, api }); const { page } = s;
  try {
    await s.go('/admin', 'h1');
    for (const href of ['/admin/categories', '/admin/audit', '/admin/messages']) assert.equal(await page.locator(`a[href="${href}"]`).count(), 1, href);
    const messagesCard = page.locator('.staff-card', { has: page.locator('a[href="/admin/messages"]') });
    await messagesCard.locator('.staff-count').waitFor();
    assert.match(await messagesCard.locator('.staff-count').innerText(), t(locale, /^5 open messages$/, /^5 messages ouverts$/));
    assert.equal(s.gets('/api/admin/contact-messages')[0].search, '?state=open');
    await s.checks(); await shot(page, `dashboard-${locale}-${theme}-${width}`);

    await s.go('/admin/categories', 'ol.sa-categories > li');
    const names = () => page.locator('ol.sa-categories > li h3').allInnerTexts();
    assert.deepEqual(await names(), t(locale, ['Education', 'Medical', 'Housing', 'Family', 'Emergency', 'Other'], ['Éducation', 'Santé', 'Logement', 'Famille', 'Urgence', 'Autre']));
    const card = id => page.locator('ol.sa-categories > li', { has: page.locator('#category-' + id) });
    const facts = await card('housing').locator('dl').innerText();
    for (const part of [/Housing/, /Logement/, /\bhousing\b/, /\b2\b/]) assert.match(facts, part);
    await s.checks(); await shot(page, `categories-${locale}-${theme}-${width}`);

    // Test 2.2 and 6.1: the screen's checks, before anything is sent.
    const add = page.locator('section[aria-labelledby=category-add-title]');
    await page.locator('#category-add').click(); await s.focused(() => document.activeElement?.id === 'category-new-id', 'the identifier');
    await page.locator('#category-new-id').fill('Food'); await page.locator('#category-new-en').fill('Fo\u202eod'); await page.locator('#category-new-fr').fill('4111 1111 1111 1111');
    await add.locator('button[type=submit]').click();
    for (const id of ['category-new-id', 'category-new-en', 'category-new-fr']) { await page.locator(`#${id}-error`).waitFor(); assert.equal(await page.locator('#' + id).getAttribute('aria-invalid'), 'true', id); }
    await s.focused(() => document.activeElement?.id === 'category-new-id', 'the first refused field');
    await page.locator('#category-new-id').fill('food'); await page.locator('#category-new-fr').fill('Alimentation');
    for (const bad of ['Fo\u200bod', 'Fo\u00adod', 'Fo\tod', 'Fo\u2028od', 'Fo\u0085od', t(locale, 'medical', 'MEDICAL')]) {
      await page.locator('#category-new-en').fill(bad); await add.locator('button[type=submit]').click();
      await page.locator('#category-new-en-error').waitFor(); assert.equal(await page.locator('#category-new-id').getAttribute('aria-invalid'), null);
    }
    assert.equal(s.posts('/api/admin/categories').length, 0, 'a refused category was sent');
    await page.locator('#category-new-en').fill('Food'); await add.locator('button[type=submit]').click();
    await add.locator('.donation-ok[role=status]').waitFor(); await s.focused(() => document.activeElement?.matches('.donation-ok[role=status]'), 'what happened');
    assert.deepEqual(s.posts('/api/admin/categories')[0].body, { id: 'food', labels: { en: 'Food', fr: 'Alimentation' } });
    await card('food').waitFor(); assert.equal((await names()).at(-1), t(locale, 'Food', 'Alimentation'));

    // Test 2.6: new names; the same names are refused on the screen; a 409 in words, and the list read again.
    const food = card('food');
    await page.locator('#category-food-rename').click(); await s.focused(() => document.activeElement?.id === 'category-food-name-en', 'the first name');
    await food.locator('form button[type=submit]').click(); await page.locator('#category-food-name-en-error').waitFor();
    assert.equal(s.posts('/api/admin/categories/food').length, 0, 'the same names were sent');
    await page.locator('#category-food-name-en').fill('Food and water'); await page.locator('#category-food-name-fr').fill('Nourriture et eau');
    await food.locator('form button[type=submit]').click(); await food.locator('.donation-ok[role=status]').waitFor();
    await s.focused(() => document.activeElement?.matches('.donation-ok[role=status]'), 'what happened');
    assert.deepEqual(s.posts('/api/admin/categories/food')[0].body, { labels: { en: 'Food and water', fr: 'Nourriture et eau' } });
    assert.equal(await page.locator('#category-food').innerText(), t(locale, 'Food and water', 'Nourriture et eau'));
    const reads = s.gets('/api/admin/categories').length; api.flags.categoryConflict = true;
    await page.locator('#category-food-rename').click(); await page.locator('#category-food-name-en').fill('Food, water');
    await food.locator('form button[type=submit]').click(); await food.locator('.identity-error[role=alert]').waitFor();
    assert.match(await food.locator('.identity-error[role=alert]').innerText(), t(locale, /changed meanwhile/, /changé entre-temps/));
    await s.focused(() => document.activeElement?.matches('.identity-error[role=alert]'), 'the refusal');
    await page.waitForFunction(() => true); assert.ok(s.gets('/api/admin/categories').length > reads, 'the list was not read again after a 409');
    await food.locator('button', { hasText: t(locale, 'Cancel', 'Annuler') }).click();
    await s.focused(() => document.activeElement?.id === 'category-food-rename', 'the button that opened the form');

    // Test 2.7: move up, by keyboard after the first press; focus stays on the moved category's button.
    await page.locator('#category-food-up').click();
    await page.waitForFunction(() => document.querySelectorAll('ol.sa-categories > li')[5]?.querySelector('#category-food'));
    await s.focused(() => document.activeElement?.id === 'category-food-up', 'the moved category');
    assert.deepEqual(s.posts('/api/admin/category-order')[0].body, { categoryIds: ['education', 'medical', 'housing', 'family', 'emergency', 'food', 'other'] });
    for (let n = 5; n >= 1; n--) {
      await page.keyboard.press('Enter');
      await page.waitForFunction(n => document.querySelectorAll('ol.sa-categories > li')[n - 1]?.querySelector('#category-food'), n);
    }
    await s.focused(() => document.activeElement?.id === 'category-food-down', 'the moved category, at the top');
    assert.deepEqual(s.posts('/api/admin/category-order').at(-1).body.categoryIds, ['food', 'education', 'medical', 'housing', 'family', 'emergency', 'other']);
    assert.match(await page.locator('main p.screen-reader-only[role=status]').innerText(), t(locale, /number 1 of 7/, /numéro 1 sur 7/));

    // Test 2.8: deactivate a category two cases use; no body is sent; the cases keep it.
    await card('housing').locator('button', { hasText: t(locale, 'Deactivate', 'Désactiver') }).click();
    await card('housing').locator('.donation-ok[role=status]').waitFor();
    assert.match(await card('housing').locator('.donation-ok').innerText(), t(locale, /The 2 cases that have it keep it/, /Les 2 cas qui l’ont la gardent/));
    const off = s.posts('/api/admin/categories/housing/deactivate')[0]; assert.deepEqual({ body: off.body, type: off.type }, { body: null, type: null });
    assert.match(await card('housing').locator('dl').innerText(), t(locale, /inactive/, /inactive/));
    await s.focused(() => document.activeElement?.matches('.donation-ok[role=status]'), 'what happened');
    // The last category offered (409 category_last_active), in words with its name.
    api.flags.lastActive = true;
    await card('education').locator('button', { hasText: t(locale, 'Deactivate', 'Désactiver') }).click();
    await card('education').locator('.identity-error[role=alert]').waitFor();
    assert.match(await card('education').locator('.identity-error').innerText(), t(locale, /Education is the last category offered/, /Éducation est la dernière catégorie proposée/));
    await card('housing').locator('button', { hasText: t(locale, 'Activate', 'Activer') }).click(); await card('housing').locator('.donation-ok').waitFor();

    // Test 2.14: a lost answer on a creation: the list is read again and shows it; then an identifier
    // created meanwhile elsewhere: 409 category_exists, on the field, and the list read again.
    s.drop.add('/api/admin/categories');
    await page.locator('#category-add').click(); await page.locator('#category-new-id').fill('water');
    await page.locator('#category-new-en').fill('Water'); await page.locator('#category-new-fr').fill('Eau'); await add.locator('button[type=submit]').click();
    await add.locator('.identity-error[role=alert]').waitFor(); assert.match(await add.locator('.identity-error').innerText(), t(locale, /answer was lost/, /réponse a été perdue/));
    await card('water').waitFor();
    api.hide('transport', 'Transport', 'Transports');
    await page.locator('#category-new-id').fill('transport'); await page.locator('#category-new-en').fill('Transport'); await page.locator('#category-new-fr').fill('Transports');
    await add.locator('button[type=submit]').click(); await page.locator('#category-new-id-error').waitFor();
    assert.match(await add.locator('.identity-error[role=alert]').innerText(), t(locale, /already has this identifier/, /a déjà cet identifiant/));
    await card('transport').waitFor();
    assert.equal(s.posts('/api/admin/categories').length, 3);
    await s.checks(); await shot(page, `categories-after-${locale}-${theme}-${width}`);
    assert.deepEqual(s.violations, [], 'CSP violations');
  } finally { await s.close(); }
}

/** The audit log (3.7, 3.11). */
async function auditScreens(browser, locale, theme, width) {
  const api = backend(); const s = await open(browser, { locale, theme, width, api }); const { page } = s;
  try {
    await s.go('/admin/audit', 'ol.audit-list > li');
    assert.deepEqual(api.searches[0], {}, 'the first search has no filters');
    const lines = page.locator('ol.audit-list > li');
    assert.equal(await lines.count(), 5);
    const line = id => page.locator('ol.audit-list > li', { has: page.locator(`#audit-${id}-open`) });
    const first = await line(12).innerText();
    for (const part of [t(locale, 'Sign-in', 'Connexion'), 'Browser Helper', 'helper@example.invalid', t(locale, 'Succeeded', 'Réussi')]) assert.ok(first.includes(part), part);
    assert.equal(await line(9).locator('strong code').innerText(), 'sample.future_event', 'an unknown type is shown as recorded');
    assert.match(await line(9).innerText(), t(locale, /A deleted account/, /Un compte supprimé/));
    assert.match(await line(8).innerText(), t(locale, /The system: contact-message-expiry/, /Le système\s?: contact-message-expiry/));
    assert.match(await line(11).innerText(), t(locale, /Password and code re-check refused/, /Nouvelle vérification/));
    assert.match(await page.locator('.audit-results [role=status]').first().innerText(), /Africa\/Niamey/);
    await s.checks(); await shot(page, `audit-${locale}-${theme}-${width}`);

    // "Older": the same (no) filters with before = next; focus on the first new line.
    await page.locator('.audit-results button', { hasText: t(locale, 'Older events', 'Événements plus anciens') }).click();
    await page.locator('#audit-7-open').waitFor(); assert.equal(await lines.count(), 10);
    assert.deepEqual(Object.keys(api.searches.at(-1)), ['before']);
    await s.focused(() => document.activeElement?.id === 'audit-7-open', 'the first older event');
    await page.locator('#audit-4-open').waitFor(); assert.match(await line(4).innerText(), /apv-ops/);
    // A cursor the server refuses (400 on before): the search starts again, from the newest.
    api.flags.badCursor = true;
    await page.locator('.audit-results button', { hasText: t(locale, 'Older events', 'Événements plus anciens') }).click();
    await page.waitForFunction(() => document.querySelectorAll('ol.audit-list > li').length === 5);
    assert.equal(api.searches.at(-1).before, undefined); assert.equal(api.searches.length, 4);
    assert.match(await page.locator('.audit-results [role=status]').first().innerText(), t(locale, /started again/, /a repris/));

    // The filters: checked on the screen, sent in the body, never in the page's address.
    await page.locator('#audit-from').fill('2026-12-07'); await page.locator('#audit-to').fill('2026-12-04'); await page.locator('#audit-person').fill('not-an-address');
    await page.locator('form.audit-filters button[type=submit]').click();
    for (const id of ['audit-from', 'audit-person']) { await page.locator(`#${id}-error`).waitFor(); assert.equal(await page.locator('#' + id).getAttribute('aria-invalid'), 'true'); }
    await s.focused(() => document.activeElement?.id === 'audit-from', 'the first refused filter');
    assert.equal(api.searches.length, 4, 'refused filters were sent');
    await page.locator('#audit-from').fill('2026-12-04'); await page.locator('#audit-to').fill('2026-12-07'); await page.locator('#audit-person').fill('helper@example.invalid');
    await page.locator('#audit-kind').selectOption('access');
    await page.locator('form.audit-filters button[type=submit]').click();
    await page.waitForFunction(() => document.querySelectorAll('ol.audit-list > li').length === 4);
    assert.deepEqual(api.searches.at(-1), { from: '2026-12-04', to: '2026-12-07', kind: 'access', person: 'helper@example.invalid' });
    await s.focused(() => document.activeElement?.matches('.audit-results [role=status]'), 'what was found');
    assert.equal(new URL(page.url()).search, ''); assert.ok(!page.url().includes('@'), 'an address in the page address');
    await page.locator('#audit-kind').selectOption('');
    await page.locator('form.audit-filters button[type=submit]').click();
    await page.waitForFunction(() => document.querySelectorAll('ol.audit-list > li').length === 5);
    await page.locator('.audit-results button', { hasText: t(locale, 'Older events', 'Événements plus anciens') }).click();
    await page.waitForFunction(() => document.querySelectorAll('ol.audit-list > li').length === 6);
    const older = api.searches.at(-1); assert.deepEqual({ ...older, before: typeof older.before }, { from: '2026-12-04', to: '2026-12-07', person: 'helper@example.invalid', before: 'string' });
    assert.equal(new URL(page.url()).search, '');

    // Test 3.7: opening an event reads it once and shows its client address and request identifier.
    await page.locator('#audit-12-open').focus(); await page.keyboard.press('Enter');
    await page.locator('#audit-12-details dl').waitFor();
    const detail = await page.locator('#audit-12-details').innerText();
    for (const part of ['192.0.2.12', 'req-fict-0012', 'session.sign_in']) assert.ok(detail.includes(part), part);
    assert.equal(await page.locator('#audit-12-open').getAttribute('aria-expanded'), 'true');
    await s.focused(() => document.activeElement?.id === 'audit-12-open', 'the button that opened the event');
    await page.keyboard.press('Enter'); assert.equal(await page.locator('#audit-12-details').isHidden(), true);
    await page.keyboard.press('Enter'); await page.locator('#audit-12-details dl').waitFor();
    assert.deepEqual(api.detailReads, [12], 'an event read twice');
    api.flags.goneEvent = true;
    await page.locator('#audit-11-open').click(); await page.locator('#audit-11-details [role=alert]').waitFor();
    assert.match(await page.locator('#audit-11-details').innerText(), t(locale, /could not be found/, /introuvable/));
    await s.checks(); await shot(page, `audit-open-${locale}-${theme}-${width}`);
    assert.deepEqual(s.violations, [], 'CSP violations');
  } finally { await s.close(); }
}

/** Contact messages (5.1, 5.2, 5.3). */
async function messageScreens(browser, locale, theme, width) {
  const api = backend(); const s = await open(browser, { locale, theme, width, api }); const { page } = s;
  try {
    await s.go('/admin/messages', 'ol.sa-messages > li');
    assert.equal(s.gets('/api/admin/contact-messages')[0].search, '?state=open');
    const counts = () => page.locator('main .staff-count').innerText();
    assert.equal(await counts(), t(locale, '5 open, 1 answered.', '5 ouverts, 1 répondus.'));
    const item = n => page.locator('ol.sa-messages > li', { has: page.locator(`a[href="mailto:sender${n}@example.invalid"]`) });
    assert.equal(await page.locator('ol.sa-messages > li').count(), 3);
    const one = await item(1).innerText();
    for (const part of ['Fictional Sender 1', 'ABCD-2345', t(locale, 'French', 'français'), 'Fictional Donor', 'donor@example.invalid', t(locale, 'A gift', 'Un don')]) assert.ok(one.includes(part), part);
    // The message with its line breaks (WebKit's innerText reports a space where pre-line breaks the line).
    assert.deepEqual(await item(1).locator('.sa-message').evaluate(e => [e.textContent, getComputedStyle(e).whiteSpace]), ['Line one of message 1.\nLine two.', 'pre-line']);
    assert.match(await item(2).innerText(), t(locale, /A deleted account/, /Un compte supprimé/));
    await s.checks(); await shot(page, `messages-${locale}-${theme}-${width}`);

    // Test 5.2: answered; it leaves the open list and the counts follow; focus on what happened.
    await item(1).locator('button', { hasText: t(locale, 'Mark answered', 'Marquer comme répondu') }).click();
    await page.locator('.donation-ok[role=status]:not(.sa-messages *)').waitFor();
    await s.focused(() => document.activeElement?.matches('.donation-ok[role=status]:not(.sa-messages *)'), 'what happened');
    assert.deepEqual(s.posts('/api/admin/contact-messages/cm_Fict000000000000000001/answered')[0].body, { answered: true });
    assert.equal(await item(1).count(), 0); assert.equal(await counts(), t(locale, '4 open, 2 answered.', '4 ouverts, 2 répondus.'));
    const reads = s.gets('/api/admin/contact-messages').length; api.flags.messageConflict = true;
    await item(2).locator('button', { hasText: t(locale, 'Mark answered', 'Marquer comme répondu') }).click();
    // The page is read again, so the line goes at the top (F6), where it stays and takes focus.
    const topError = page.locator('.identity-error[role=alert]:not(.sa-messages *)');
    await topError.waitFor(); assert.match(await topError.innerText(), t(locale, /already as asked/, /déjà comme demandé/));
    await s.focused(() => document.activeElement?.matches('.identity-error[role=alert]:not(.sa-messages *)'), 'the refusal');
    await sleep(200); assert.ok(s.gets('/api/admin/contact-messages').length > reads, 'not read again after a 409');
    assert.equal(await page.locator('.sa-messages .identity-error').count(), 0, 'a line left in the card');
    await page.locator('main [role=group] button', { hasText: t(locale, 'Answered', 'Répondus') }).click();
    await item(1).waitFor(); assert.equal(s.gets('/api/admin/contact-messages').at(-1).search, '?state=answered');
    assert.equal(await page.locator('main [role=group] button[aria-pressed=true]').innerText(), t(locale, 'Answered (2)', 'Répondus (2)'));
    await item(1).locator('button', { hasText: t(locale, 'Mark open', 'Marquer comme ouvert') }).click();
    await page.locator('.donation-ok[role=status]:not(.sa-messages *)').waitFor(); assert.equal(await item(1).count(), 0);
    assert.deepEqual(s.posts('/api/admin/contact-messages/cm_Fict000000000000000001/answered')[1].body, { answered: false });

    // Test 5.3: delete, with the confirmation; "Keep it" goes back; 404 in words and the list read again.
    await page.locator('main [role=group] button', { hasText: t(locale, 'All', 'Tous') }).click();
    await item(3).waitFor();
    await item(3).locator('button', { hasText: t(locale, 'Delete', 'Supprimer') }).click();
    await s.focused(() => document.activeElement?.closest('.donation-summary') !== null, 'the confirmation');
    await item(3).locator('button', { hasText: t(locale, 'Keep it', 'Le garder') }).click();
    await s.focused(() => document.activeElement?.id === 'message-cm_Fict000000000000000003-delete', 'the delete button');
    await page.keyboard.press('Enter'); await item(3).locator('.donation-summary').waitFor();
    await item(3).locator('button', { hasText: t(locale, 'Delete the message', 'Supprimer le message') }).click();
    await page.locator('.donation-ok[role=status]:not(.sa-messages *)').waitFor(); assert.equal(await item(3).count(), 0);
    const removed = s.posts('/api/admin/contact-messages/cm_Fict000000000000000003/delete')[0]; assert.deepEqual({ body: removed.body, type: removed.type }, { body: null, type: null });
    await s.focused(() => document.activeElement?.matches('.donation-ok[role=status]:not(.sa-messages *)'), 'what happened');
    // "Older": the next page, focus on its first message.
    await page.getByRole('button', { name: t(locale, 'Older messages', 'Messages plus anciens') }).click();
    await item(5).waitFor(); assert.match(s.gets('/api/admin/contact-messages').at(-1).search, /^\?state=all&before=n%3A/);
    await s.focused(() => /^message-cm_Fict0+[456]$/.test(document.activeElement?.id ?? ''), 'the first older message');
    api.flags.messageGone = true; const before = s.gets('/api/admin/contact-messages').length;
    await item(4).locator('button', { hasText: t(locale, 'Delete', 'Supprimer') }).click();
    await item(4).locator('button', { hasText: t(locale, 'Delete the message', 'Supprimer le message') }).click();
    await page.locator('.identity-error[role=alert]:not(.sa-messages *)').waitFor();
    assert.match(await page.locator('.identity-error[role=alert]:not(.sa-messages *)').innerText(), t(locale, /no longer exists/, /n’existe plus/));
    await sleep(200); assert.ok(s.gets('/api/admin/contact-messages').length > before, 'not read again after a 404');
    await s.checks();
    assert.deepEqual(s.violations, [], 'CSP violations');
  } finally { await s.close(); }
}

/** The contact form (4.1 to 4.4b, 4.7, 4.9, 6.1, 6.7). */
async function contactScreens(browser, locale, theme, width) {
  const api = backend(); api.session = null; const s = await open(browser, { locale, theme, width, api }); const { page } = s;
  const send = page.locator('.contact-form button[type=submit]');
  const fill = async values => { for (const [id, value] of Object.entries(values)) {
    if (id === 'contact-topic') await page.locator('#' + id).selectOption(value); else await page.locator('#' + id).fill(value); } };
  const fieldSays = id => page.locator(`#${id}-error`).innerText();
  const advice = t(locale, 'If it is not a card number, put a dot or a slash between groups of digits, or give only the last four.',
    'Si ce n’est pas un numéro de carte, mettez un point ou une barre oblique entre les groupes de chiffres, ou n’en donnez que les quatre derniers.');
  try {
    await s.go('/contact', '#contact-name');
    // The form above the address and advice already there.
    assert.ok(await page.evaluate(() => !!(document.querySelector('.contact-form').compareDocumentPosition(document.querySelector('.contact-card')) & Node.DOCUMENT_POSITION_FOLLOWING)));
    await page.locator('a.contact-address').waitFor();
    // The hidden field: out of sight, out of the keyboard's order and of the accessibility tree (4.4, 6.7).
    const hidden = await page.evaluate(() => { const i = document.getElementById('contact-website'); const r = i.getBoundingClientRect();
      return { ariaHidden: i.closest('[aria-hidden=true]') !== null, inert: i.closest('[inert]') !== null, tab: i.tabIndex, auto: i.getAttribute('autocomplete'), seen: r.right > 0 && r.width > 1 && r.height > 1 }; });
    assert.deepEqual(hidden, { ariaHidden: true, inert: true, tab: -1, auto: 'off', seen: false });
    assert.ok(!/Website|Site web/.test(await page.locator('main').ariaSnapshot()), 'the hidden field is offered to screen readers');
    await page.locator('#contact-name').focus(); const order = ['contact-name'];
    for (let i = 0; i < 8; i++) { await page.keyboard.press('Tab'); order.push(await page.evaluate(() => document.activeElement?.id || document.activeElement?.tagName)); }
    assert.ok(!order.includes('contact-website'), 'the hidden field took the focus');
    if (engine !== 'webkit') assert.deepEqual(order.slice(0, 6), ['contact-name', 'contact-email', 'contact-topic', 'contact-reference', 'contact-message', 'BUTTON']);
    await s.checks(); await shot(page, `contact-${locale}-${theme}-${width}`);

    // Test 4.4 and 6.1: each field out of its rule is refused on the screen, on its field; nothing sent.
    await fill({ 'contact-name': 'Fictional\u202eSender', 'contact-email': 'a@b.c', 'contact-reference': 'ABCD-2345-6789', 'contact-message': 'Too short' });
    await send.click();
    await s.focused(() => document.activeElement?.matches('.contact-form .identity-error[role=alert]'), 'the summary');
    for (const id of ['contact-name', 'contact-email', 'contact-topic', 'contact-reference', 'contact-message']) assert.equal(await page.locator('#' + id).getAttribute('aria-invalid'), 'true', id);
    assert.match(await fieldSays('contact-name'), t(locale, /direction of text/, /sens du texte/));
    assert.match(await fieldSays('contact-message'), t(locale, /at least 10/, /au moins 10/));
    await fill({ 'contact-name': 'Fictional Sender', 'contact-email': 'sender@example.invalid', 'contact-topic': 'gift', 'contact-reference': 'ABCD-2345-EFGH-6789-JKMN' });
    for (const [message, expected] of [
      ['x'.repeat(2001), t(locale, /at most 2,000/, /2 000 caractères au plus/)],
      ['A message\twith a tab in it.', t(locale, /tabs/, /tabulations/)],
      ['A message\u2028with a line separator.', t(locale, /tabs/, /tabulations/)],
      ['My card is 4111 1111 1111 1111 12/27, thank you.', null],
      ['I paid with 4111-1111-1111-1111 yesterday.', null],
      ['My code is abcd 2345 efgh 6789 jkmn, please check.', null],
    ]) {
      await page.locator('#contact-message').fill(message); await send.click(); await page.locator('#contact-message-error').waitFor();
      const said = await fieldSays('contact-message');
      if (expected) assert.match(said, expected); else assert.ok(said.endsWith(advice), `no advice for ${message}: ${said}`);
    }
    assert.match(await fieldSays('contact-reference'), t(locale, /whole tracking code/, /code de suivi complet/));
    assert.equal(s.posts('/api/contact').length, 0, 'a refused message was sent');
    // Contract 0.13.1 (I&S 2.1): a dot last before the "@" is refused on the field, every other field right; nothing sent.
    await fill({ 'contact-email': 'sample.@example.org', 'contact-reference': 'abcd-2345', 'contact-message': 'Hello,\nI write about my gift.' });
    await send.click(); await page.locator('#contact-message-error').waitFor({ state: 'detached' }); await page.locator('#contact-email-error').waitFor();
    assert.equal(await fieldSays('contact-email'), t(locale, 'Write an email address, such as name@example.org.', '\u00c9crivez une adresse e-mail, comme nom@exemple.org.'));
    assert.equal(await page.locator('#contact-email').getAttribute('aria-invalid'), 'true');
    assert.equal(await page.locator('#contact-message').getAttribute('aria-invalid'), null);
    assert.equal(s.posts('/api/contact').length, 0, 'a refused address was sent');
    await fill({ 'contact-email': 'sender@example.invalid' });

    // Test 4.1: a gift with its reference (typed in lower case), in the page's language; 202 confirms and empties the form.
    await fill({ 'contact-reference': 'abcd-2345', 'contact-message': 'Hello,\nI write about my gift.' });
    await send.click(); await page.locator('.contact-form .donation-ok[role=status]').waitFor();
    await s.focused(() => document.activeElement?.matches('.contact-form .donation-ok[role=status]'), 'the confirmation');
    const sent = s.posts('/api/contact')[0];
    assert.deepEqual(sent.body, { name: 'Fictional Sender', email: 'sender@example.invalid', topic: 'gift', giftReference: 'ABCD-2345', message: 'Hello,\nI write about my gift.' });
    // Playwright's Firefox and WebKit put the context's locale (en-US, fr-FR) over every request's Accept-Language.
    if (engine !== 'chromium') assert.ok(sent.lang.startsWith(locale), sent.lang); else assert.equal(sent.lang, locale);
    for (const id of ['contact-name', 'contact-email', 'contact-topic', 'contact-reference', 'contact-message']) assert.equal(await page.locator('#' + id).inputValue(), '', id);
    // Test 4.4b: what is accepted.
    await fill({ 'contact-name': 'Fictional Sender', 'contact-email': 'sender@example.invalid', 'contact-topic': 'other',
      'contact-message': 'Call 0612345678. Gift ABCD-2345. Number 1234.5678.9012.3456.7890. Hash ' + 'deadbeef'.repeat(8) + '.' });
    await send.click(); await page.waitForFunction(() => document.querySelector('#contact-message').value === '');
    assert.equal(s.posts('/api/contact').length, 2);

    // R1: a code right before or after a letter or digit outside the BMP does not stand alone (SI 4.1), so
    // the screen sends it, in every engine (WebKit's lookbehind read one UTF-16 unit there). The stand-in
    // answers 202 as the backend's fix does, then 400 as 7035aa9 did, shown on the field with the advice.
    const astral = { 'contact-name': 'Fictional Sender', 'contact-email': 'sender@example.invalid', 'contact-topic': 'gift' };
    for (const mark of ['\u{1D400}', '\u{10437}', '\u{1D7CE}']) {
      const message = `Sample ${mark}ABCD-2345-EFGH-6789-JKMN, and ABCD-2345-EFGH-6789-JKMN${mark}.`; const before = s.posts('/api/contact').length;
      await fill({ ...astral, 'contact-message': message }); await send.click();
      await page.waitForFunction(() => document.querySelector('#contact-message').value === '');
      assert.equal(s.posts('/api/contact').length, before + 1, 'not sent: ' + mark.codePointAt(0).toString(16));
      assert.equal(s.posts('/api/contact').at(-1).body.message, message);
      assert.equal(await page.locator('#contact-message-error').count(), 0);
    }
    api.flags.contact = [400, { error: { code: 'validation_error', message: 'x', fields: [{ name: 'message', code: 'tracking_code' }] } }];
    const sentBefore = s.posts('/api/contact').length;
    await fill({ ...astral, 'contact-message': 'Sample \u{1D400}ABCD-2345-EFGH-6789-JKMN.' }); await send.click(); await page.locator('#contact-message-error').waitFor();
    assert.equal(s.posts('/api/contact').length, sentBefore + 1, 'the refusal came from the screen, not the server');
    assert.ok((await fieldSays('contact-message')).endsWith(advice));
    // A code standing alone, next to an astral symbol that is neither a letter nor a digit, is still refused on the screen.
    // (From another refusal first, so the advice that follows is this message's.)
    await page.locator('#contact-message').fill('Too short'); await send.click();
    await page.waitForFunction(() => !document.querySelector('#contact-message-error')?.textContent.includes('ABCD') && /10/.test(document.querySelector('#contact-message-error')?.textContent ?? ''));
    await page.locator('#contact-message').fill('Sample \u{1F30D}ABCD-2345-EFGH-6789-JKMN\u{1F30D}.'); await send.click();
    await page.waitForFunction(advice => document.querySelector('#contact-message-error')?.textContent.endsWith(advice), advice);
    await sleep(300); assert.equal(s.posts('/api/contact').length, sentBefore + 1, 'a code standing alone was sent');

    // A field the server refuses (400) shows on its field, with the advice; 429 and 503 say SI 4.2's texts.
    const ready = { 'contact-name': 'Fictional Sender', 'contact-email': 'sender@example.invalid', 'contact-topic': 'case', 'contact-message': 'A fictional message about a case.' };
    api.flags.contact = [400, { error: { code: 'validation_error', message: 'x', fields: [{ name: 'message', code: 'tracking_code' }] } }];
    await fill(ready); await send.click(); await page.locator('#contact-message-error').waitFor();
    assert.ok((await fieldSays('contact-message')).endsWith(advice)); assert.equal(await page.locator('#contact-message').inputValue(), ready['contact-message']);
    api.flags.contact = [429, { error: { code: 'rate_limited', message: 'x' } }, { 'Retry-After': '3600' }];
    await send.click(); await page.waitForFunction(text => document.querySelector('.contact-form [role=alert]')?.textContent.includes(text), t(locale, 'You have sent several messages', 'Vous avez déjà envoyé'));
    assert.match((await page.locator('.contact-form [role=alert]').innerText()).trim(), t(locale, /^You have sent several messages already\. Try again later, or write to info@apv\.life\.$/, /info@apv\.life/));
    api.flags.contact = [503, { error: { code: 'contact_paused', message: 'x' } }];
    await send.click(); await page.waitForFunction(text => document.querySelector('.contact-form [role=alert]')?.textContent.includes(text), t(locale, 'The form is closed', 'Le formulaire est fermé'));
    assert.match((await page.locator('.contact-form [role=alert]').innerText()).trim(), t(locale, /^The form is closed for the moment\. Write to info@apv\.life\.$/, /info@apv\.life/));
    await s.focused(() => document.activeElement?.matches('.contact-form .identity-error[role=alert]'), 'the refusal');
    await s.checks();

    // Test 4.3: "Other" on the giving page opens the form with "giving another way" chosen.
    await s.go('/give', '.donation-other a');
    assert.equal(await page.locator('.donation-other a').getAttribute('href'), '/contact?topic=giving');
    await page.locator('.donation-other a').click(); await page.waitForURL('**/contact?topic=giving');
    await page.locator('#contact-topic').waitFor(); assert.equal(await page.locator('#contact-topic').inputValue(), 'giving');

    // Test 4.2: signed in, the name and address are filled in; the person may change them.
    api.session = donor;
    await s.go('/contact', '#contact-name');
    await page.waitForFunction(() => document.querySelector('#contact-name').value === 'Fictional Donor' && document.querySelector('#contact-email').value === 'donor@example.invalid');
    await fill({ 'contact-topic': 'case', 'contact-message': 'A fictional question about a case.' });
    await send.click(); await page.locator('.contact-form .donation-ok[role=status]').waitFor();
    assert.deepEqual(s.posts('/api/contact').at(-1).body, { name: 'Fictional Donor', email: 'donor@example.invalid', topic: 'case', message: 'A fictional question about a case.' });
    assert.equal(s.posts('/api/contact').filter(c => 'website' in (c.body ?? {})).length, 0, 'the hidden field was sent empty');
    await s.checks();
    assert.deepEqual(s.violations, [], 'CSP violations');
  } finally { await s.close(); }
}

/**
 * F6: "Mark answered" or "Mark open" refused with a 409 or a 404, or whose answer was lost after the
 * change applied: the page is read again and the message leaves the view. The refusal is said at the
 * top, in words, and takes focus (never BODY).
 */
async function messageRefusals(browser, locale, theme, width) {
  const api = backend(); const s = await open(browser, { locale, theme, width, api }); const { page } = s;
  const item = n => page.locator('ol.sa-messages > li', { has: page.locator(`a[href="mailto:sender${n}@example.invalid"]`) });
  const top = page.locator('.identity-error[role=alert]:not(.sa-messages *)');
  async function refused(n, button, words, what) {
    const reads = s.gets('/api/admin/contact-messages').length;
    await item(n).locator('button', { hasText: button }).click();
    await item(n).waitFor({ state: 'detached' });
    await top.waitFor(); assert.match(await top.innerText(), words, what);
    await s.focused(() => document.activeElement?.matches('.identity-error[role=alert]:not(.sa-messages *)'), `the refusal (${what})`);
    assert.ok(s.gets('/api/admin/contact-messages').length > reads, 'not read again: ' + what);
    assert.equal(await page.evaluate(() => document.activeElement?.tagName), 'P');
  }
  const answer = t(locale, 'Mark answered', 'Marquer comme répondu');
  try {
    await s.go('/admin/messages', 'ol.sa-messages > li');
    api.elsewhere(1, 'answered');
    await refused(1, answer, t(locale, /already as asked/, /déjà comme demandé/), '409, answered meanwhile');
    api.elsewhere(2, 'deleted');
    await refused(2, answer, t(locale, /no longer exists/, /n’existe plus/), '404, deleted meanwhile');
    s.drop.add('/api/admin/contact-messages/cm_Fict000000000000000003/answered');
    await refused(3, answer, t(locale, /answer was lost/, /réponse a été perdue/), 'a lost answer after the change applied');
    assert.equal(await page.locator('main .staff-count').innerText(), t(locale, '2 open, 3 answered.', '2 ouverts, 3 répondus.'));
    await page.locator('main [role=group] button', { hasText: t(locale, 'Answered', 'Répondus') }).click();
    await item(6).waitFor(); api.elsewhere(6, 'open');
    await refused(6, t(locale, 'Mark open', 'Marquer comme ouvert'), t(locale, /already as asked/, /déjà comme demandé/), '409 on Mark open, reopened meanwhile');
    await s.checks();
    assert.deepEqual(s.violations, [], 'CSP violations');
  } finally { await s.close(); }
}

/** F7: the audit filters inside their card at phone widths, with the hints and with refusals shown. */
async function auditWidths(browser, locale) {
  for (const width of [360, 375, 390]) {
    const api = backend(); const s = await open(browser, { locale, theme: width === 375 ? 'dark' : 'light', width, api }); const { page } = s;
    try {
      await s.go('/admin/audit', 'ol.audit-list > li');
      await s.checks();
      const filters = await page.locator('form.audit-filters').evaluate(f => { const c = f.getBoundingClientRect();
        return [...f.querySelectorAll('input, select, small')].map(e => e.getBoundingClientRect().right <= c.right - parseFloat(getComputedStyle(f).paddingRight) + 1); });
      assert.ok(filters.length >= 7 && filters.every(Boolean), `audit filters at ${width} px`);
      await page.locator('#audit-from').fill('2026-12-07'); await page.locator('#audit-to').fill('2026-12-04'); await page.locator('#audit-person').fill('not-an-address');
      await page.locator('form.audit-filters button[type=submit]').click(); await page.locator('#audit-person-error').waitFor();
      await s.insideCards(); await shot(page, `audit-filters-${locale}-${width}`);
      // N1: an event whose first read failed is read again only when its line is opened again, never on closing.
      api.flags.goneEvent = true;
      await page.locator('#audit-12-open').click(); await page.locator('#audit-12-details [role=alert]').waitFor();
      await page.locator('#audit-12-open').click(); assert.equal(await page.locator('#audit-12-details').isHidden(), true);
      await sleep(300); assert.deepEqual(api.detailReads, [12], 'closing the line read the event');
      await page.locator('#audit-12-open').click(); await page.locator('#audit-12-details dl').waitFor();
      assert.deepEqual(api.detailReads, [12, 12]);
      assert.deepEqual(s.violations, [], 'CSP violations');
    } finally { await s.close(); }
  }
}

/**
 * F1: a draft whose category is inactive and left out of GET /site keeps it. The list adds it, chosen
 * and marked as no longer offered, named from GET /admin/categories for a super administrator and by
 * its identifier for an administrator. Saving without touching the list sends it; any other choice is
 * among the active categories only.
 */
async function caseCategory(browser, locale, theme, width) {
  const retired = t(locale, 'no longer offered', 'n’est plus proposée');
  for (const session of [caseOwner, caseWriter]) {
    const api = backend(); api.session = session;
    api.categories.push({ id: 'retired', labels: { en: 'Former sample', fr: 'Ancien exemple' }, position: 7, active: false, cases: 2 }); api.offSite.add('retired');
    api.categories.find(c => c.id === 'housing').active = false; // inactive, but a public case keeps it on GET /site
    api.draft('HELP-902', 'retired'); api.draft('HELP-903', 'housing');
    const s = await open(browser, { locale, theme, width, api }); const { page } = s;
    const super_ = session === caseOwner;
    const options = () => page.locator('#case-category option').evaluateAll(o => o.map(x => [x.value, x.textContent]));
    const chosen = () => page.locator('#case-category').evaluate(e => [e.value, e.selectedOptions[0]?.textContent]);
    // Saved once the answer to this POST has come back (the line may still say an earlier "Saved.").
    const save = async code => {
      await Promise.all([page.waitForResponse(r => r.request().method() === 'POST' && new URL(r.url()).pathname === '/api/admin/cases/' + code), page.locator('form:has(#case-category) button[type=submit]').click()]);
      await page.locator('form:has(#case-category) .donation-ok', { hasText: t(locale, 'Saved.', 'Enregistré.') }).waitFor(); };
    try {
      await s.go('/admin/cases/HELP-902', '#case-category'); await page.locator('#case-category option[value=retired]').waitFor({ state: 'attached' });
      const name = super_ ? t(locale, 'Former sample', 'Ancien exemple') : 'retired';
      await page.waitForFunction(text => document.querySelector('#case-category')?.selectedOptions[0]?.textContent === text, `${name} (${retired})`);
      assert.deepEqual(await chosen(), ['retired', `${name} (${retired})`]);
      const active = t(locale, ['Education', 'Medical', 'Family', 'Emergency', 'Other'], ['Éducation', 'Santé', 'Famille', 'Urgence', 'Autre']);
      assert.deepEqual(await options(), [['retired', `${name} (${retired})`], ...['education', 'medical', 'family', 'emergency', 'other'].map((id, i) => [id, active[i]])]);
      assert.equal(s.gets('/api/admin/categories').length, super_ ? 1 : 0, 'the administrators\' list read only with categories.manage');
      await s.checks(); await shot(page, `case-category-${super_ ? 'super' : 'admin'}-${locale}-${theme}-${width}`);
      // Only the public name changes: the case's own category is sent.
      await page.locator('[name=publicName]').fill('Fictional Name');
      await save('HELP-902');
      const kept = s.posts('/api/admin/cases/HELP-902').at(-1).body; assert.deepEqual([kept.category, kept.publicName], ['retired', 'Fictional Name']);
      assert.equal(api.cases.get('HELP-902').category, 'retired');
      if (super_) {
        // Another choice: an active one only; once saved, the inactive category is no longer offered.
        await page.locator('#case-category').selectOption('medical'); await save('HELP-902');
        assert.equal(s.posts('/api/admin/cases/HELP-902').at(-1).body.category, 'medical');
        await page.waitForFunction(() => !document.querySelector('#case-category option[value=retired]'));
        assert.deepEqual(await chosen(), ['medical', t(locale, 'Medical', 'Santé')]);
      }
      // An inactive category still on GET /site (a public case keeps it): chosen and marked, named from GET /site.
      await s.go('/admin/cases/HELP-903', '#case-category'); await page.locator('#case-category option[value=housing]').waitFor({ state: 'attached' });
      assert.deepEqual(await chosen(), ['housing', `${t(locale, 'Housing', 'Logement')} (${retired})`]);
      assert.equal((await options()).filter(([id]) => id === 'housing').length, 1);
      await save('HELP-903'); assert.equal(s.posts('/api/admin/cases/HELP-903').at(-1).body.category, 'housing');
      assert.deepEqual(s.violations, [], 'CSP violations');
    } finally { await s.close(); }
  }
}

/** Test 5.5: an administrator without the permissions sees neither the cards nor the screens. */
async function permissions(browser, locale) {
  const api = backend(); api.session = helperSession; const s = await open(browser, { locale, theme: 'light', width: 1024, api }); const { page } = s;
  try {
    await s.go('/admin', 'h1'); await page.locator('.staff-card').first().waitFor();
    assert.equal(await page.locator('a[href="/admin/categories"], a[href="/admin/audit"], a[href="/admin/messages"]').count(), 0);
    for (const path of ['/admin/categories', '/admin/audit', '/admin/messages']) await s.go(path, 'main [role=alert]');
    assert.equal(s.calls.filter(c => c.path.startsWith('/api/admin/categor') || c.path.startsWith('/api/admin/audit') || c.path.startsWith('/api/admin/contact-messages')).length, 0);
  } finally { await s.close(); }
}

let browser;
try {
  for (let i = 0; i < 100; i++) { try { if ((await fetch(origin)).ok) break; } catch {} if (i === 99) throw new Error('preview did not start'); await sleep(100); }
  browser = process.env.APV_TEST_BROWSER_WS ? await engines[engine].connect(process.env.APV_TEST_BROWSER_WS) : await engines[engine].launch({ headless: true });
  for (const locale of ['en', 'fr']) {
    for (const [theme, width] of [['light', 360], ['dark', 1440]]) {
      await categoryScreens(browser, locale, theme, width); console.log(`PASS intercepted dashboard and categories: ${locale} ${theme} ${width}`);
      await auditScreens(browser, locale, theme, width); console.log(`PASS intercepted audit log: ${locale} ${theme} ${width}`);
      await messageScreens(browser, locale, theme, width); console.log(`PASS intercepted messages: ${locale} ${theme} ${width}`);
      await messageRefusals(browser, locale, theme, width); console.log(`PASS intercepted message refusals said at the top (F6): ${locale} ${theme} ${width}`);
      await caseCategory(browser, locale, theme, width); console.log(`PASS intercepted case editor keeps a category no longer offered (F1): ${locale} ${theme} ${width}`);
      await contactScreens(browser, locale, theme, width); console.log(`PASS intercepted contact form: ${locale} ${theme} ${width}`);
    }
    await auditWidths(browser, locale); console.log(`PASS intercepted audit filters inside the card at 360, 375 and 390 px (F7, N1): ${locale}`);
    await permissions(browser, locale); console.log(`PASS intercepted permissions: ${locale}`);
  }
  assert.deepEqual(errors, []); console.log(`PASS site administration screens (${engine}, ${loads} page loads); intercepted responses only`);
} finally { await browser?.close(); if (server.exitCode === null) { server.kill(); await once(server, 'exit'); } }
