import assert from 'node:assert/strict';
import { test } from 'node:test';
import { readFileSync } from 'node:fs';
import { addressAsTyped, breaksNameRule, containsCardNumber, containsTrackingCode, CONTROL_BUT_LINE_BREAK, EMAIL_ADDRESS, GIFT_REFERENCE, isEmailAddress } from '../src/forms/text-rules.ts';

// The examples of contract/site-administration.md 4.1 and 6.1 and contract/tests/site-admin-acceptance.md.
test('the name rule refuses direction and invisible characters, keeps ZWNJ and ZWJ (SI 6.1, test 6.1)', () => {
  for (const bad of ['Ab\u202ecd', 'Ab\u200bcd', 'Ab\u00adcd', 'Ab\u200ecd', 'Ab\u2066cd', 'Ab\ufeffcd', 'Ab\u3164cd', 'Ab\u0085cd', 'Ab\tcd', 'Ab\u2028cd'])
    assert.equal(breaksNameRule(bad), true, JSON.stringify(bad));
  for (const good of ['Aïcha Moussa', 'می\u200cخواهم', 'क्\u200dष', 'Zoë 😀\ufe0f', 'Food and water'])
    assert.equal(breaksNameRule(good), false, JSON.stringify(good));
});

test('a card number anywhere in a message (test 4.4b)', () => {
  assert.equal(containsCardNumber('I paid with 4111 1111 1111 1111 12/27 yesterday.'), true);
  assert.equal(containsCardNumber('Card 4111-1111-1111-1111.'), true);
  assert.equal(containsCardNumber('My card is 4111111111111111, please help.'), true);
  assert.equal(containsCardNumber('Call me on 0612345678.'), false, 'a 10-digit phone number');
  assert.equal(containsCardNumber('Account 1234.5678.9012.3456.7890 at the bank.'), false, '20 digits with dots between groups of four');
  assert.equal(containsCardNumber('Hash 3f9a0c1e7b2d4a6f8e0c1a3b5d7f9e1c3a5b7d9f1e3c5a7b9d1f3e5c7a9b1d3f.'), false, 'a 64-character hexadecimal string');
  assert.equal(containsCardNumber('Ref ABCD-2345, sent 12 Dec.'), false);
  // Errs toward refusing: a valid check digit inside a longer run counts.
  assert.equal(containsCardNumber('x 9 4111111111111111 9 x'), true);
  assert.equal(containsCardNumber('4111  1111 1111 1111'), false, 'two spaces end a run');
});

test('a whole tracking code in a message (test 4.4b)', () => {
  assert.equal(containsTrackingCode('My code is abcd 2345 efgh 6789 jkmn, is it right?'), true, 'lower case with spaces');
  assert.equal(containsTrackingCode('ABCD-2345-EFGH-6789-JKMN'), true);
  assert.equal(containsTrackingCode('ABCD2345EFGH6789JKMN.'), true, 'no separators');
  assert.equal(containsTrackingCode('About my gift ABCD-2345.'), false, 'a reference alone');
  assert.equal(containsTrackingCode('X ABCD-2345-EFGH-6789-JKMNP'), false, 'followed by a letter');
  assert.equal(containsTrackingCode('ABCD-2345-EFGH-6789-JKMI'), false, 'I is not in the alphabet');
  assert.equal(containsTrackingCode('3f9a0c1e7b2d4a6f8e0c1a3b5d7f9e1c3a5b7d9f1e3c5a7b9d1f3e5c7a9b1d3f'), false, 'a longer token');
});

test('a tracking code stands alone against letters and digits of any script, as the server checks (N4)', () => {
  const code = 'ABCD-2345-EFGH-6789-JKMN';
  // Next to a letter or a digit of another script, it is part of a longer word: not a code.
  for (const [before, after, what] of [['\u00e9', '', 'e acute before'], ['', '\u00e9', 'e acute after'], ['\u03bb', '', 'Greek letter'],
    ['', '\u0663', 'Arabic-Indic digit'], ['\u6f22', '', 'CJK ideograph'], ['', '\u0915', 'Devanagari letter'], ['\u00bd', '', 'vulgar fraction (No)']])
    assert.equal(containsTrackingCode(before + code + after), false, what);
  // Next to punctuation, a space or a symbol, it stands alone.
  for (const [before, after, what] of [['\u00ab\u00a0', '\u00a0\u00bb', 'French quotes'], ['\u00e9 ', '', 'a word, then a space'], ['(', ')', 'brackets'], ['\u2014', '!', 'dash and !']])
    assert.equal(containsTrackingCode(before + code + after), true, what);
  // Only the code's own letters count, in either case: not the Kelvin sign or the long s that a case-insensitive Unicode match would take.
  assert.equal(containsTrackingCode('ABCD-2345-EFGH-6789-J\u212aMN'), false, 'Kelvin sign');
  assert.equal(containsTrackingCode('ABCD-2345-EFGH-6789-JK\u017fN'), false, 'long s');
  assert.equal(containsTrackingCode('abcd-2345-efgh-6789-jkmn'), true, 'lower case');
});

test('letters and digits outside the BMP count as whole code points, in every engine (R1)', () => {
  const code = 'ABCD-2345-EFGH-6789-JKMN';
  // An astral letter or digit right before or right after: the code does not stand alone, so it is not one.
  for (const [mark, what] of [['\u{1D400}', 'mathematical bold capital A'], ['\u{10437}', 'Deseret small letter yee'], ['\u{1D7CE}', 'mathematical bold digit zero']]) {
    assert.equal(containsTrackingCode(mark + code), false, what + ' before');
    assert.equal(containsTrackingCode(code + mark + '.'), false, what + ' after');
    assert.equal(containsTrackingCode('Sample ' + mark + code + '.'), false, what + ' before, in a sentence');
  }
  // A lone surrogate is neither a letter nor a digit: the code stands alone.
  for (const [lone, what] of [['\uDC00', 'lone low surrogate'], ['\uD835', 'lone high surrogate']]) {
    assert.equal(containsTrackingCode(lone + code), true, what + ' before');
    assert.equal(containsTrackingCode(code + lone), true, what + ' after');
  }
  // An astral symbol that is neither (an emoji): the code stands alone.
  assert.equal(containsTrackingCode('\u{1F30D}' + code), true, 'emoji before');
  assert.equal(containsTrackingCode(code + '\u{1F30D}'), true, 'emoji after');
  // A candidate that does not stand alone never hides a code found later, even one that starts inside it.
  assert.equal(containsTrackingCode('\u{1D400}' + code + ', then ' + code + '.'), true, 'a refused candidate, then a code');
  assert.equal(containsTrackingCode('QABCD 2345 EFGH 6789 JKMN 2345'), true, 'a code starting inside a refused candidate');
  assert.equal(containsTrackingCode('ZABCD2345EFGH6789JKMN'), false, 'one run of 21: no start stands alone');
});

test('a gift reference and the message line rule', () => {
  assert.ok(GIFT_REFERENCE.test('ABCD-2345'));
  for (const bad of ['ABCD-234', 'ABCD-2345-EFGH', 'abcd-2345', 'ABCI-2345']) assert.ok(!GIFT_REFERENCE.test(bad), bad);
  assert.equal(CONTROL_BUT_LINE_BREAK.test('Line one\nline two'), false);
  for (const bad of ['a\tb', 'a\rb', 'a\u2028b', 'a\u2029b', 'a\u0085b']) assert.equal(CONTROL_BUT_LINE_BREAK.test(bad), true, JSON.stringify(bad));
});

// Contract 0.13.1 (I&S 2.1): the one list of addresses to accept and refuse, read from the contract, not copied.
test('every form\'s address rule takes the accepted addresses of contract/tests/email-addresses.json and refuses the others', () => {
  const list = JSON.parse(readFileSync(new URL('../contract/tests/email-addresses.json', import.meta.url), 'utf8'));
  assert.ok(list.accepted.length > 0 && list.refused.length > 0);
  for (const { address, why } of list.accepted) assert.equal(isEmailAddress(address), true, `${JSON.stringify(address)}: ${why}`);
  for (const { address, why } of list.refused) assert.equal(isEmailAddress(address), false, `${JSON.stringify(address)}: ${why}`);
});

test('EMAIL_ADDRESS is openapi.yaml EmailAddress\'s pattern, with its length bounds', () => {
  const yaml = readFileSync(new URL('../contract/openapi.yaml', import.meta.url), 'utf8');
  const schema = /\n    EmailAddress:\n[\s\S]*?\n      minLength: (\d+)\n      maxLength: (\d+)\n      pattern: '((?:[^']|'')*)'\n/.exec(yaml);
  assert.ok(schema, 'EmailAddress not found in openapi.yaml');
  assert.equal(EMAIL_ADDRESS.source, new RegExp(schema[3].replaceAll("''", "'")).source);
  assert.deepEqual([Number(schema[1]), Number(schema[2])], [6, 254]);
  assert.equal(isEmailAddress('a@b.co'), true); assert.equal(isEmailAddress('a@b.c'), false, 'five characters');
});

test('every screen reads an address with trim() only: the list\'s "screens" entries are trimmed and then accepted (F1)', () => {
  const list = JSON.parse(readFileSync(new URL('../contract/tests/email-addresses.json', import.meta.url), 'utf8'));
  const trimmed = list.refused.filter(entry => entry.trimmedBy?.includes('screens'));
  assert.ok(trimmed.length >= 3);
  for (const { address } of trimmed) {
    assert.equal(addressAsTyped(address), address.trim(), JSON.stringify(address));
    assert.equal(isEmailAddress(addressAsTyped(address)), true, JSON.stringify(address));
  }
  // Every other refused entry stays refused once read as typed.
  for (const { address, trimmedBy } of list.refused) if (!trimmedBy?.includes('screens')) assert.equal(isEmailAddress(addressAsTyped(address)), false, JSON.stringify(address));
});

test('white space at either end is trimmed as String.prototype.trim() does, Unicode spaces included (F2)', () => {
  const address = 'sample.donor@example.org';
  for (const space of [' ', '\t', '\n', '\r\n', '\u000b', '\f', '\u00a0', '\u202f', '\u3000', '\u2028', '\u2029', '\ufeff', '\u1680', '\u2000']) {
    assert.equal(addressAsTyped(space + address), address, JSON.stringify(space) + ' first');
    assert.equal(addressAsTyped(address + space), address, JSON.stringify(space) + ' last');
  }
  // What trim() leaves (NEL, the Mongolian vowel separator, a zero-width space) stays, and the rule refuses it.
  for (const other of ['\u0085', '\u180e', '\u200b']) {
    assert.equal(addressAsTyped(address + other), address + other); assert.equal(isEmailAddress(addressAsTyped(address + other)), false);
  }
});

test('an address is never normalized or rewritten, so what is outside ASCII is refused (F3, F5)', () => {
  for (const address of ['\u212Aelvin@example.org', 'o\u1FEFbrien@example.org', 'donor@b\u00fccher.example', 'a@ex\u00e4mple.org', 'd\u00e9sir\u00e9@example.org']) {
    assert.equal(addressAsTyped(address), address, JSON.stringify(address));
    assert.equal(isEmailAddress(addressAsTyped(address)), false, JSON.stringify(address));
  }
  // NFC would make these ASCII ("Kelvin@example.org", "o`brien@example.org"), which the rule would take.
  assert.equal(isEmailAddress('\u212Aelvin@example.org'.normalize('NFC')), true);
  assert.equal(isEmailAddress('o\u1FEFbrien@example.org'.normalize('NFC')), true);
  // No line-ending change inside, and nothing but a string is an address.
  assert.equal(addressAsTyped(' a\r\nb '), 'a\r\nb');
  assert.equal(addressAsTyped(null), ''); assert.equal(addressAsTyped(undefined), ''); assert.equal(addressAsTyped(new File([], 'a@b.co')), '');
});

test('an address over 254 characters is refused, not cut (F6)', () => {
  const long = 'a'.repeat(64) + '@' + 'b'.repeat(63) + '.' + 'c'.repeat(63) + '.' + 'd'.repeat(59) + '.org';
  assert.equal(long.length, 256);
  assert.equal(isEmailAddress(addressAsTyped(long)), false);
  assert.equal(isEmailAddress(long.slice(0, 250) + '.org'), true, 'the same address at 254 characters');
});
