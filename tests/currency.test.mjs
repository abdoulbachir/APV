import assert from 'node:assert/strict';
import { test } from 'node:test';
import {
  correctionXof, defaultCurrency, formatExact, formatRate, formatWhole, fromXof, parseAmount, rateChange, rateInBounds, rateMovesBeyond, symbolOf, oneUnit,
  rateUnits, sameRate, shortestRate, toXof, typedAmount,
} from '../src/money/currency.ts';

// The examples of contract/currencies.md and contract/tests/currency-acceptance.md.

test('rates are exact decimals, compared as numbers (CU 3.1)', () => {
  assert.equal(rateUnits('655.957'), 6559570n);
  assert.equal(rateUnits('600'), 6000000n);
  for (const bad of ['', '0', '600.12345', '655,957', '-600', '1e3', ' 600', '12345678']) assert.equal(rateUnits(bad), null, bad);
  assert.ok(sameRate('600', '600.0000'));
  assert.ok(!sameRate('600', '600.0001'));
  assert.ok(rateInBounds('100') && rateInBounds('10000') && rateInBounds('655.957'));
  assert.ok(!rateInBounds('99.9999') && !rateInBounds('10000.0001'));
  assert.equal(rateChange('600', '810'), 35);
  assert.equal(rateChange('600', '540'), -10);
  // The warning is decided exactly: 10.33 % warns though it reads "10 %"; exactly 10 % does not.
  assert.equal(rateChange('600', '662'), 10); assert.equal(rateMovesBeyond('600', '662', 10), true);
  assert.equal(rateMovesBeyond('600', '660', 10), false); assert.equal(rateMovesBeyond('600', '660.0001', 10), true);
  assert.equal(rateMovesBeyond('600', '540', 10), false); assert.equal(rateMovesBeyond('600', '539.9999', 10), true);
  assert.equal(rateMovesBeyond('655.957', '721.5527', 10), false); assert.equal(rateMovesBeyond('655.957', '721.5528', 10), true);
  assert.equal(shortestRate('810.0'), '810'); assert.equal(shortestRate('0655.9570'), '655.957'); assert.equal(shortestRate('600.0001'), '600.0001');
  assert.equal(shortestRate('655,957'), null); assert.equal(shortestRate('0'), null);
});

test('a gift is counted to the nearest franc, halves up (CU 4.3, tests 3.1, 3.5, 3.8)', () => {
  assert.equal(toXof(8246, 'USD', '600'), 49476);
  assert.equal(toXof(10000, 'EUR', '655.957'), 65596);
  assert.equal(toXof(1, 'USD', '600'), 6);
  assert.equal(toXof(1, 'EUR', '655.957'), 7);
  assert.equal(toXof(1, 'USD', '650'), 7);
  assert.equal(toXof(50000, 'XOF', null), 50000);
  assert.equal(toXof(1, 'USD', null), null);
});

test('corrections are rounded on the running total (CU 4.4, tests 4.3, 4.6)', () => {
  assert.deepEqual([0, 1, 2].map(before => correctionXof(before, 1, 'EUR', '655.957')), [7, 6, 7]);
  for (const [cents, counted] of [[20, 131], [16, 105]]) {
    let total = 0;
    for (let k = 0; k < cents; k++) {
      const step = correctionXof(k, 1, 'EUR', '655.957');
      assert.ok(step >= 1, `step ${k}`);
      total += step;
    }
    assert.equal(total, counted);
    assert.equal(toXof(cents, 'EUR', '655.957'), counted);
  }
  assert.equal(correctionXof(0, 2000, 'USD', '600'), 12000);
  assert.equal(correctionXof(2000, 6246, 'USD', '600'), 37476);
});

test('case money is converted to whole units, halves up (CU 6.2, tests 5.5, 5.7)', () => {
  assert.equal(fromXof(50000, '606.35'), 82);
  assert.equal(fromXof(50000, '606.0606'), 83);
  assert.equal(fromXof(50000, '603.8647'), 83);
  assert.equal(fromXof(200, '600'), 0);
  assert.equal(fromXof(300, '600'), 1);
  assert.equal(fromXof(300000, '600'), 500);
  assert.equal(fromXof(-300, '600'), -1);
  assert.equal(fromXof(1e15, '100'), 1e13);
  assert.equal(fromXof(100, null), null);
});

test('typed amounts: whole francs, or a dot or a comma before at most two decimals', () => {
  assert.equal(parseAmount('60000', 'XOF'), 60000);
  assert.equal(parseAmount('60 000', 'XOF'), 60000);
  for (const bad of ['60.000', '60,000', '600,5', '0', '', 'abc', '10000000001']) assert.equal(parseAmount(bad, 'XOF'), null, bad);
  assert.equal(parseAmount('82.46', 'USD'), 8246);
  assert.equal(parseAmount('82,46', 'EUR'), 8246);
  assert.equal(parseAmount('250,5', 'USD'), 25050);
  assert.equal(parseAmount('100', 'USD'), 10000);
  for (const bad of ['1,200', '1.200,50', '0', '0.00', '$5', '5.123']) assert.equal(parseAmount(bad, 'USD'), null, bad);
  assert.equal(typedAmount(25050, 'USD', 'fr'), '250,50');
  assert.equal(typedAmount(10000, 'EUR', 'en'), '100');
  assert.equal(typedAmount(60000, 'XOF', 'fr'), '60000');
});

test('formats per language, with the platform formatter', () => {
  assert.equal(formatExact(8246, 'USD', 'en'), '$82.46');
  assert.equal(formatExact(10000, 'USD', 'en'), '$100');
  // FCFA: one word, after the number, in both languages (CU 1, 0.11.1).
  assert.equal(formatExact(60000, 'XOF', 'en'), '60,000\u00a0FCFA');
  assert.match(formatExact(60000, 'XOF', 'fr'), /^60[\u202f\u00a0]000\u00a0FCFA$/);
  assert.equal(formatWhole(-1500, 'XOF', 'en'), '-1,500\u00a0FCFA'); assert.equal(symbolOf('XOF', 'fr'), 'FCFA');
  assert.match(formatExact(8246, 'USD', 'fr'), /^82,46\s\$US$/);
  assert.equal(formatWhole(83, 'USD', 'en'), '$83');
  assert.equal(formatRate('655.957', 'fr'), '655,957');
  // A rate starts with one unit that never breaks after "1" (re-check R1).
  assert.equal(oneUnit('USD', 'en'), '1\u00a0$'); assert.equal(oneUnit('USD', 'fr'), '1\u00a0$US'); assert.equal(oneUnit('EUR', 'fr'), '1\u00a0€');
  assert.equal(formatRate('1000', 'en'), '1,000');
});

test("the visitor's default currency comes from the browser's settings (CU 6.1, tests 5.1 to 5.3)", () => {
  assert.equal(defaultCurrency('Africa/Niamey', ['fr-FR']), 'XOF');
  assert.equal(defaultCurrency('Europe/Paris', ['en-US']), 'EUR');
  assert.equal(defaultCurrency('America/Chicago', ['en-US']), 'USD');
  assert.equal(defaultCurrency('UTC', ['fr-SN', 'en-US']), 'XOF');
  assert.equal(defaultCurrency('UTC', ['de-DE']), 'EUR');
  assert.equal(defaultCurrency('UTC', ['fr', 'en-US']), 'USD');
  assert.equal(defaultCurrency('UTC', ['fr']), 'USD');
  assert.equal(defaultCurrency(undefined, []), 'USD');
});
