import assert from 'node:assert/strict';
import { existsSync } from 'node:fs';
import path from 'node:path';
import { caseDetail, caseDonors, recentDonors, caseLedger, caseUpdates, financials, forbiddenMarkers, listCases, loadContract, newAjv, projectPublic, readJson, root, sameValue, site, stats, validateIntegrity } from './lib.mjs';

const fixture = readJson('fixtures/dataset.json');
const projection = readJson('fixtures/dataset.public.json');
const golden = readJson('fixtures/golden/acceptance.json');
const ajv = newAjv();
for (const [file, value] of [['fixture.schema.json', fixture], ['fixture.public.schema.json', projection]]) {
  const validate = ajv.compile(readJson('fixtures/' + file));
  assert.ok(validate(value), JSON.stringify(validate.errors));
}
assert.deepEqual(validateIntegrity(fixture), []);
// The fund has sufficient available funds; rejection must be for the movement kind, not overspending.
const forbiddenFundDelivery = structuredClone(fixture);
forbiddenFundDelivery.ledger.push({id:'NEG-FUND-DELIVERY',caseCode:'FUND',kind:'disbursement',amount:100,date:'2026-11-24T12:00:00Z',corrects:null,pairId:null});
const fundErrors = validateIntegrity(forbiddenFundDelivery);
assert.ok(fundErrors.some(e=>e.code==='fund-disbursement'), 'direct fund delivery must be rejected');
assert.ok(!fundErrors.some(e=>e.code==='overspend'), 'fund test must have sufficient available money');

assert.ok(sameValue(projection, projectPublic(fixture)), 'public projection drift');
assert.deepEqual(stats(projection), stats(fixture));
const markers = forbiddenMarkers(fixture);
const noLeaks = value => {
  const json = JSON.stringify(value);
  for (const marker of markers) assert.ok(!json.includes(marker), 'private marker leaked: ' + marker);
};
noLeaks(projection);
const files = new Set();
for (const c of projection.cases) {
  if (c.cover) files.add(c.cover.file);
  for (const photo of c.photos) files.add(photo.file);
}
for (const e of projection.ledger) if (e.donor?.avatarFile) files.add(e.donor.avatarFile);
for (const u of projection.updates) {
  if (u.authorAvatarFile) files.add(u.authorAvatarFile);
  if (u.photo) files.add(u.photo.file);
}
for (const file of files) assert.ok(existsSync(path.join(root, 'fixtures', file)), 'missing fixture asset: ' + file);
const { checkNamed } = loadContract();
let count = 0;
const check = (schema, value) => {
  assert.deepEqual(checkNamed(schema, value), [], schema);
  noLeaks(value);
  count++;
};
check('Site', site(fixture));
check('Stats', stats(fixture));
for (const locale of ['en','fr']) {
  for (const status of ['active','completed']) for (const sort of ['newest','deadline','closest','least','featured']) {
    const first = listCases(fixture, { locale,status,sort });
    for (let page = 1; page <= first.totalPages; page++) check('CasePage', listCases(fixture, { locale,status,sort,page }));
  }
  for (const c of fixture.cases) {
    const detail = caseDetail(fixture, c.code, locale);
    if (c.status === 'draft') { assert.equal(detail,null); continue; }
    check('CaseDetail',detail);
    check('CaseUpdatePage',caseUpdates(fixture,c.code,locale));
    check('PublicDonorPage',caseDonors(fixture,c.code));
    check('LedgerEntryPage',caseLedger(fixture,c.code,locale));
  }
}
// GET /donors/recent is the union of the case donor lists, read page by page as a client would,
// newest first: the same identifiers, names and dates, and nothing the case lists do not show.
for (const locale of ['en','fr']) {
  const union = [];
  for (const c of fixture.cases.filter(c => c.status !== 'draft')) {
    const title = caseDetail(fixture, c.code, locale).case.title;
    for (let page = 1, pages = 1; page <= pages; page++) {
      const donors = caseDonors(fixture, c.code, page, 48);
      pages = donors.totalPages;
      for (const d of donors.items) union.push({ id: d.id, name: d.name, caseCode: c.code, caseTitle: title, date: d.date });
    }
  }
  union.sort((a, b) => (a.date < b.date ? 1 : a.date > b.date ? -1 : a.id < b.id ? 1 : a.id > b.id ? -1 : 0));
  for (const limit of [1, 12, 20]) {
    const recent = recentDonors(fixture, locale, limit);
    check('RecentDonorList', recent);
    assert.deepEqual(recent.items, union.slice(0, limit));
  }
}
for (const {query,codes,itemCount,totalItems,totalPages} of golden.directory) {
  for (const locale of ['en','fr']) {
    const result = listCases(fixture,{...query,locale});
    if (codes) assert.deepEqual(result.items.map(c=>c.code),codes);
    if (itemCount !== undefined) assert.equal(result.items.length,itemCount);
    if (totalItems !== undefined) assert.equal(result.totalItems,totalItems);
    if (totalPages !== undefined) assert.equal(result.totalPages,totalPages);
  }
}
for (const [code, expected] of Object.entries(golden.cases)) {
  const detail = caseDetail(fixture, code);
  assert.deepEqual({received:detail.case.received,delivered:detail.case.delivered,available:detail.financials.available},expected);
}
for (const code of golden.missing) assert.equal(caseDetail(fixture,code),null);
const balances = [...financials(fixture).values()];
assert.equal(balances.reduce((s,b)=>s+b.allocated,0),stats(fixture).received);
assert.equal(balances.reduce((s,b)=>s+b.delivered,0),stats(fixture).delivered);
assert.equal(balances.reduce((s,b)=>s+b.transfersIn-b.transfersOut,0),0);
console.log('full dataset: ok (' + fixture.cases.length + ' cases, ' + count + ' schema-valid responses, golden assertions and media checks)');
