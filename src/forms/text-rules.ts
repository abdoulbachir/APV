// The text rules the screens check before sending (contract/site-administration.md 4.1 and 6.1), so a
// refused value gets its field's own error at once. The server stays the authority and checks again.

/** Control characters (C0, DEL, C1), U+2028 and U+2029: refused in every one-line text (0.12.1). */
export const CONTROL = /[\u0000-\u001f\u007f-\u009f\u2028\u2029]/;
/** The same, with the line break U+000A allowed: instructions, notes, a contact message. */
export const CONTROL_BUT_LINE_BREAK = /[\u0000-\u0009\u000b-\u001f\u007f-\u009f\u2028\u2029]/;
/**
 * The name rule of DL 3.3, SI 6.1: no character that changes the direction of text, and none that
 * shows as nothing. ZWNJ (U+200C), ZWJ (U+200D) and the variation selectors stay allowed.
 */
export const DIRECTION_OR_INVISIBLE = /[\u061c\u200e\u200f\u202a-\u202e\u2066-\u2069\u200b\ufeff\u00ad\u2060-\u2064\u180e\u034f\u115f\u1160\u3164\uffa0]/;

/** A one-line name of SI 6.1: no control character, no direction or invisible character. */
export const breaksNameRule = (text: string) => CONTROL.test(text) || DIRECTION_OR_INVISIBLE.test(text);

function luhn(digits: string): boolean {
  let sum = 0;
  for (let i = 0; i < digits.length; i++) {
    let d = digits.charCodeAt(digits.length - 1 - i) - 48;
    if (i % 2 === 1) { d *= 2; if (d > 9) d -= 9; }
    sum += d;
  }
  return sum % 10 === 0;
}

/**
 * SI 4.1, D11: a payment card number anywhere in a text. Any 13 to 19 digits in a row, a single space
 * or dash between two digits ignored, with a valid check digit, looked for from every starting digit
 * and at every length. Errs toward refusing, as the server does.
 */
export function containsCardNumber(text: string): boolean {
  // Runs of digits joined by single spaces or dashes; each run is searched on its own.
  for (const run of text.match(/\d(?:[ -]?\d)*/g) ?? []) {
    const digits = run.replace(/[ -]/g, '');
    for (let start = 0; start + 13 <= digits.length; start++)
      for (let size = 13; size <= 19 && start + size <= digits.length; size++)
        if (luhn(digits.slice(start, start + size))) return true;
  }
  return false;
}

/** The tracking code's alphabet (DL 5): digits and capitals without I, L, O and U. */
const CODE = '[0-9A-HJKMNP-TV-Z]';
/** The same in either case, spelled out: a case-insensitive Unicode pattern would also take the Kelvin sign and the long s. */
const EITHER_CASE = '[0-9A-HJKMNP-TV-Za-hjkmnp-tv-z]';
/** As the server writes it: "standing alone" means next to no letter and no digit of any script. */
const WHOLE_CODE = new RegExp(`(?<![\\p{L}\\p{N}])${EITHER_CASE}{4}(?:[- ]?${EITHER_CASE}{4}){4}(?![\\p{L}\\p{N}])`, 'u');

/**
 * SI 4.1, D11: a whole tracking code in a text. Five groups of four characters of the code's
 * alphabet, case ignored, separated by a dash, a space or nothing, standing alone: not preceded or
 * followed by a letter or a digit of any script (\p{L}, \p{N}), as the server checks (N4).
 */
export function containsTrackingCode(text: string): boolean {
  // One separator kind between groups is not required by the rule: each gap may be a dash, a space or nothing.
  return WHOLE_CODE.test(text);
}

/** A gift's reference, the first two groups of its tracking code (DonationReference). */
export const GIFT_REFERENCE = new RegExp(`^${CODE}{4}-${CODE}{4}$`);

/** Length in characters as the server counts them (code points). */
export const length = (text: string) => [...text].length;

/** The address rule of I&S 2.1 as the screens check it (6 to 254 characters is checked apart). */
export const EMAIL_ADDRESS = /^[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?(\.[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?)+$/;
