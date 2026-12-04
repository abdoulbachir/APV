# Super administration acceptance tests

The tests the milestone 7B implementation must pass. The rules are in `../super-administration.md` ("SA"); the decisions in `../M7A-review.md`. Same conventions as `money-acceptance.md`: **API** over HTTP against real PostgreSQL; **B** a real browser against the real backend; **M** the local mail catcher. "The owner" is a fully signed-in super administrator with an authenticator; "a second owner" another one; "an administrator" a fully signed-in administrator. "With the re-check" means the owner's password and a fresh authenticator code; "a used code" is one already accepted. Every name, address, handle and amount is fictional.

## 1. The re-check

| # | Test | Expected | B |
|---|---|---|---|
| 1.1 | Each change of SA 3 and 4 without `reauth`; with a recovery code as `code` | 400 at step 7, nothing changed; 400 (`code` is six digits) | |
| 1.2 | A change with a wrong password and a right code | 401 `invalid_credentials`; nothing changed; the session still signed in (`GET /me` 200); the code still usable for the next request | B |
| 1.3 | A change with the right password and a wrong code; with a used code | 401 `mfa_code_invalid` each time; nothing changed; still signed in | B |
| 1.4 | Two changes in a row with the same code | The first applies; the second 401 `mfa_code_invalid`; with the next code it applies | B |
| 1.5 | Two different changes sent at the same instant with the same code | Exactly one applies; the other is 401 `mfa_code_invalid` | |
| 1.6 | A change refused for another reason (an unknown method, 404; a stale `replaces`, 409; a field too long, 400) with a wrong password | That refusal, not 401; no failed attempt counted | |
| 1.7 | A change refused with 409 sent with a right code, then the corrected change with the same code within its 30 seconds | The corrected change applies (the 409 used no code) | |
| 1.8 | 20 wrong passwords in one hour on changes; 10 wrong codes in one hour | 429 with `Retry-After` at most 15 minutes, before any secret is checked; the counters are those of `POST /auth/mfa/recovery-codes` | |
| 1.9 | The logs at every level, the audit, every email, after tests 1.1 to 1.8 | No password, code, session identifier or link anywhere; `reauth.refused` records name the operation and which secret failed | |
| 1.10 | Every read of SA 3.1 and 4.2 | No re-check asked | |

## 2. Permissions and order of checks

| # | Test | Expected | B |
|---|---|---|---|
| 2.1 | An administrator; an administrator with `can_disburse`; a donor; signed out; a pending second factor; on every operation of SA 6 | 403; 403; 403; 401; 401 `mfa_required`. The method or account named is never looked at | |
| 2.2 | `GET /me` of the owner; of an administrator | `payment_methods.manage` and `staff.manage` listed; neither listed | |
| 2.3 | Each change without the CSRF token; from another origin | 403 `csrf_invalid`; 403 `forbidden` | |
| 2.4 | A `GET` on a change's path; a `DELETE` on `/admin/payment-methods/zelle` | 405 with `Allow` | |
| 2.5 | Each answer of SA 3 and 4, errors included | `Cache-Control: no-store` | |

## 3. Payment methods

| # | Test | Expected | B |
|---|---|---|---|
| 3.1 | The owner reads the list | Every method, active or not, by position; `currency` always present; `currencyChangeable` false for a method a gift names; no `history` | B |
| 3.2 | Creates `wave_money`, "Wave" / "Wave", in FCFA, with the re-check | 201; inactive; last position; no details; `GET /giving/methods` unchanged | B |
| 3.3 | Creates `zelle` again; creates the identifier of a deactivated method; `Wave` (capital); a name of 41 characters; a name with a trailing space | 409 `payment_method_exists`; 409; 400; 400; 400 | |
| 3.4 | Renames `wave_money` "Wave Mobile" / "Wave Mobile" | 200; the public list, once active, shows the new names; a gift reported earlier with it shows the new names in review | B |
| 3.5 | Sets the order to every method reversed | 200; positions 1, 2, 3…; `GET /giving/methods` in that order | B |
| 3.6 | The order with one method missing; with one named twice; with an unknown one | 409 `payment_method_state_conflict`; 400; 409 | |
| 3.7 | Sets the currency of `wave_money` to EUR; of `zelle`, which a gift names; of `wave_money` to EUR again | 200; 409 `payment_method_currency_fixed`; 409 `payment_method_state_conflict` | B |
| 3.8 | Publishes details for `wave_money` with `replaces: null`: instructions, one `text` field | 201; revision 1; `current` and `history` show it; `publishedBy` the owner's name | B |
| 3.9 | Publishes again with `replaces` the revision 1 id | 201; revision 2 current; revision 1 has `supersededAt` equal to revision 2's `publishedAt` | B |
| 3.10 | The second owner publishes with `replaces` the revision 1 id after 3.9 | 409 `payment_details_stale`; nothing published; the screen shows revision 2 and lets them start again | B |
| 3.11 | Two publications with the same `replaces` at the same instant, by both owners | Exactly one 201; the other 409 `payment_details_stale` (or 401 for a reused code, never two versions) | |
| 3.12 | Details with seven fields; none; a `link` that is `http://…`; `https://user:pw@…`; 201 characters; instructions of 2,001 characters; a label with a control character | 400 each, the field named; nothing published | |
| 3.13 | Activates `wave_money` in the `dev` profile without an attestation; deactivates it; activates it on a server outside `dev` and `test` without one; with one dated tomorrow; with a valid one | 200; 200; 400 `attestation` `required`; 400; 200 with the attestation stored | |
| 3.14 | Activates a method without details; an active one; deactivates an inactive one | 409 `payment_details_missing`; 409 `payment_method_state_conflict`; 409 | |
| 3.15 | A donor reports a gift with `wave_money`'s revision 1 within 24 hours of 3.9; after 24 hours | Accepted, marked "details superseded"; 409 `payment_details_changed` (DL 2.4 unchanged) | |
| 3.16 | The operator commands after these tests: `payment-method-list`, publish, activate, deactivate | Work as before; see the browser's changes; their own changes appear in the screens | |
| 3.17 | An unknown method on each operation | 404 `payment_method_not_found` | |

## 4. Administrators

| # | Test | Expected | B |
|---|---|---|---|
| 4.1 | The owner reads the staff list | Every staff account, super administrators first; no donor; no secret, counter, session or client address; `pendingLink` without the link | B |
| 4.2 | Adds "Sample Helper", `helper@…`, `canDisburse` true, French, with the re-check | 201 with a link `…/auth/set-password#…` valid 60 minutes; the list shows them `not_activated` with `pendingLink` activation; no email to the helper's address (M) | B M |
| 4.3 | The helper opens the link, chooses a password, signs in, enrolls within 60 minutes | Signed in as an administrator with `disbursements.record`; the list shows `active` | B |
| 4.4 | Adds the address of a donor account; of a staff account; in other capitals | 409 `account_exists` each time | |
| 4.5 | A new activation link for a never-activated administrator; for the activated helper | 200, the earlier link no longer works (400 `credential_invalid`); 409 `staff_state_conflict` | |
| 4.6 | A reset for the helper with an identity check | 200, link valid 30 minutes; the second factor kept; with the link the helper sets a password, all their sessions ended, then signs in with the authenticator | B |
| 4.7 | A recovery for the helper | 200, link valid 60 minutes; in one transaction their authenticator and recovery codes removed, password invalid, sessions ended, earlier links cancelled; with the link they set a password and enroll again | B |
| 4.8 | A reset or recovery with an empty identity check; with 201 characters | 400 | |
| 4.9 | `canDisburse` false for the helper; again false | 200, their sessions ended, `disbursements.record` gone at their next sign-in; 409 `staff_state_conflict` | |
| 4.10 | Disables the helper; disables again; enables | 200, sessions ended, links stopped, sign-in refused; 409; 200 | B |
| 4.11 | Any change naming a super administrator, the owner's own account included | 409 `staff_operator_only`; nothing changed | |
| 4.12 | Any change naming a donor's account identifier; an unknown one | 404 `staff_not_found` both, the same answer | |
| 4.13 | The links of 4.2, 4.5, 4.6, 4.7: in the staff list, the audit, the logs, the emails, browser storage | Nowhere; only the one answer that issued each | |
| 4.14 | `list-staff` and the other operator commands after these tests | Work as before and see the browser's changes | |

## 5. Emails

| # | Test | Expected | M |
|---|---|---|---|
| 5.1 | Each change of SA 3, by the owner | One email to each usable super administrator, the owner included, in their language; none to administrators or donors | M |
| 5.2 | Details published (3.9) | The new fields in full beside the previous ones; who and when; what to do if unexpected | M |
| 5.3 | Activation (3.13) | Who checked, when and what | M |
| 5.4 | A change made with an operator command | Emailed the same way, naming the operator command | M |
| 5.5 | 4.2, 4.3, 4.5 to 4.10 | One email to each super administrator per change, the activation of 4.3 included; reset and recovery quote the identity check | M |
| 5.6 | The helper's own address after 4.6, 4.7, 4.9 and the enabling of 4.10 | One security notice each; none for the disabling | M |
| 5.7 | Every email of this section | No password, code, credential or link to `set-password` | M |
| 5.8 | Every email of this section, in French and English | FCFA written as CU 1 where a currency appears; the wording of SA 9 | M |

## 6. Audit

| # | Test | Expected | B |
|---|---|---|---|
| 6.1 | After sections 3 and 4 | One record per change, the owner as actor, with the fields of SA 7; operator changes with the operator as actor | |
| 6.2 | After section 1 | One `reauth.refused` per refused re-check, naming the operation and `password`, `code` or `throttled` | |

## 7. Screens

| # | Test | Expected | B |
|---|---|---|---|
| 7.1 | The dashboard of the owner; of an administrator | "Payment methods" and "Staff" cards; neither | B |
| 7.2 | Publishing details on the screen | New beside current, then as donors will see them, then the identifier typed again, then the re-check; sent once | B |
| 7.3 | The re-check form after `mfa_code_invalid` | Asks for a new code; the password field kept only until the answer; nothing stored in the browser | B |
| 7.4 | The link panel after adding an administrator; leaving the page and coming back | The link with a copy button and its expiry; gone, the list shows `pendingLink` only | B |
| 7.5 | A lost answer on a change (the network drops after sending) | The screen reloads the list and shows what is now true; sending again is refused, never applied twice | B |
| 7.6 | Super administrators in the staff list | Shown without actions, with the line saying the operator manages them | B |
| 7.7 | Every screen of this milestone in English and French, light and dark, at phone and desktop widths, by keyboard and with a screen reader | Labels, focus after each step, errors announced; no text that only colour carries | B |
