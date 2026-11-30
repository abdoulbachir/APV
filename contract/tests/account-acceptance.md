# Donor accounts acceptance tests

The tests the milestone 3 implementation must pass before it is accepted. Each is an observable behaviour, so the backend implements it against real PostgreSQL and the browser suite repeats the marked ones end to end. It mirrors `team-acceptance.md`; the rules are in `../donor-accounts.md` ("DA"). Nothing here is implemented yet.

Where they run:

- **API**: the whole application over HTTP against real PostgreSQL (Testcontainers), with a cookie jar per simulated browser.
- **Browser**: a real browser driving the real frontend against the real backend. Marked **B**.

"Same answer" means the same status and the same body apart from `requestId`. "A donor" is a fully signed-in account with the role `donor`; "another donor" is a second one in a second cookie jar. "The owner" is a fully signed-in super administrator. Every name in a test is fictional.

These tests rest on the owner's answers to `../M3A-review.md`, approved on 2026-11-30: the owner accepted every recommendation. Where a scenario rests on one of those answers, its row names the question.

## 1. My gifts

| # | Test | Expected | B |
|---|---|---|---|
| 1.1 | A donor reports two gifts while signed in, a guest reports a third | `GET /me/donations` lists the two, newest first, `linkedBy: report`, valid against `MyDonationPage` | B |
| 1.2 | Another donor reads `GET /me/donations` | Their own list only; none of the first donor's gifts | |
| 1.3 | A gift in each state, one with a refund and one reversed and re-entered | `state`, `decidedAt`, `confirmedAmount`, `confirmedCaseCode`, `netAmount`, `corrections` (kind, amount, instant), `rejectionReason` as the status page shows them; the re-entry is listed with `reentryOf` | |
| 1.4 | A gift reported named "Sample Payer", payer name "Sample Payer", a contact and a payment reference | None of them, and no tracking code, note, staff identity or screenshot, appears anywhere in the answer (question 2) | |
| 1.5 | A confirmed named gift, then "show less" to anonymous (DL 8.4) | `listing` goes from `named` to `anonymous` | |
| 1.6 | `Accept-Language: fr`, then `en` | `caseTitle` and `confirmedCaseTitle` in that language, the fund's title for `FUND`; `Content-Language` and `Vary` set | |
| 1.7 | `pageSize` 0, 49, `abc`; `page` 0 | 400 `validation_error`, `out_of_range` or `invalid_type` on the parameter; `no-store` | |
| 1.8 | Anonymous, pending and lost sessions | 401 with the state's code; never a list | |
| 1.9 | Every answer, at every status | `Cache-Control: no-store`, no `ETag` | |

## 2. Claiming a guest gift

| # | Test | Expected | B |
|---|---|---|---|
| 2.1 | A guest reports a gift, then signs in and claims it with the code from the receipt | 200, the gift with `linkedBy: claim`; it is now in `GET /me/donations` | B |
| 2.2 | The same claim again | Same answer; nothing changes; one audit record of the claim, not two | |
| 2.3 | Another donor claims the same code | 409 `donation_already_linked`; the body names no account; the gift stays linked to the first | |
| 2.4 | A gift reported by a donor while signed in, claimed by another donor with its code | 409 `donation_already_linked` | |
| 2.5 | A wrong code, a malformed code, the code of an unknown reference | 404 `donation_not_found` each, the same answer as `POST /donations/status` gives them | |
| 2.6 | A guest gift whose payer name, public name and contact equal the donor's account name and email | Not in `GET /me/donations` until claimed with its code | |
| 2.7 | Two donors claim the same guest gift at the same instant | Exactly one 200 and one 409 | |
| 2.8 | A reversed gift re-entered for another case, claimed with the original code | Both records linked; both listed | |
| 2.9 | After a claim, `POST /donations/status` with the code | The same answer as before the claim | |
| 2.10 | Eleven claims with wrong codes on one reference, mixed with status lookups | The eleventh lookup or claim is 429 for that reference, whatever the code; status lookups and claims share the counters | |
| 2.11 | Ten status lookups then a claim from one client address within 15 minutes | 429 at step 5 | |
| 2.12 | Eleven wrong claims from one account in an hour, on different references and addresses | 429 for that account | |
| 2.13 | A claim from a pending session, with a stale token, from another origin | 401 with the state's code; 403 `csrf_invalid`; 403 `forbidden`; nothing linked | |
| 2.14 | The audit log and the whole log after 2.1 to 2.12, at TRACE | Claims and refused claims recorded; no tracking code, session identifier or body anywhere | |

## 3. Stay signed in

| # | Test | Expected | B |
|---|---|---|---|
| 3.1 | A donor signs in with `staySignedIn: true` | The cookie has `Max-Age` equal to the seconds left until `session.absoluteExpiresAt`, which is 30 days ahead; `idleExpiresAt` 7 days ahead (question 3) | B |
| 3.2 | A donor signs in without it, and with `false` | A session cookie with no `Max-Age`; 2 hours and 24 hours, as today | |
| 3.3 | An administrator and the owner sign in with `staySignedIn: true` | Exactly the answer and cookie without it: no `Max-Age`, 30 minutes and 12 hours; the pending second factor still 10 minutes | |
| 3.4 | The browser is closed and opened again (B), or the cookie jar drops session cookies (API) | The stay-signed-in session continues; `GET /auth/csrf` returns its token and creates no new session | B |
| 3.5 | Activity on day 6, then nothing for 7 days | The idle deadline moved on day 6; the session is gone 7 days later | |
| 3.6 | Activity every day for 31 days | The session ends at its absolute deadline, 30 days after sign-in | |
| 3.7 | The donor changes their password in the stay-signed-in browser | Every other session ends; this one continues under a new identifier with the same absolute deadline and a cookie whose `Max-Age` is what remains | |
| 3.8 | The donor changes their password in another browser | The stay-signed-in session ends: `GET /me` there is 401 `unauthenticated` | |
| 3.9 | The donor signs out in one of two stay-signed-in browsers | That one ends and its cookie is cleared; the other continues | |
| 3.10 | The account is disabled by the operator, or its role changed | Every stay-signed-in session ends | |
| 3.11 | `staySignedIn: "yes"` | 400 on `staySignedIn`, `invalid_type` | |

## 4. Deleting a donor account

| # | Test | Expected | B |
|---|---|---|---|
| 4.1 | A donor with two linked gifts (one named, one anonymous), a shown picture and two sessions deletes the account with the right password and `hideNameOnGifts: false` | 204; the cookie cleared; both sessions gone; `GET /me` 401 | B |
| 4.2 | After 4.1 | Every total, ledger and donor list is the same as before; the named gift is still listed by name, without a picture; both gifts are unlinked | |
| 4.3 | The same with `hideNameOnGifts: true` | The named gift is listed without the name from then on; the anonymous one unchanged; no total changes (question 4) | |
| 4.4 | After 4.1, the database | The account row holds no email, normalized email, display name or locale; no password row; no picture row or file; the public picture address answers 404 | |
| 4.5 | After 4.1, sign-up with the same email | 202; a new account with a new identifier; no gift linked; its old gifts can be claimed with their codes | |
| 4.6 | A wrong password | 401 `invalid_credentials`; nothing changed; still signed in; the account's password counter advanced | |
| 4.7 | An administrator and the owner call `POST /me/delete` | 403 `forbidden`, before the body is read; nothing changed | |
| 4.8 | No `hideNameOnGifts`; an `accountId` in the body | 400 `required`; 400 `unknown_field` | |
| 4.9 | Too many wrong passwords | 429, from the counters shared with change-password | |
| 4.10 | A claim, an upload and a deletion of the same account at the same instant | Each write either committed before the deletion (and is undone by it) or is refused after it | |
| 4.11 | The audit log after 4.1 and 4.6 | One deletion record with the counts of DA 9; one refusal; no email, display name or password anywhere | |

## 5. Profile pictures

| # | Test | Expected | B |
|---|---|---|---|
| 5.1 | A donor uploads a 1200 by 900 JPEG with location data | 200; stored 256 by 192, re-encoded, no metadata; `shown: false`, `description: null`, `url: null` (question 5c) | B |
| 5.2 | A PNG of 100 by 300 pixels; a GIF declared as `image/png`; 6 MiB; `image/gif` | 400 `picture_invalid`; 400 `picture_invalid`; 413; 415 | |
| 5.3 | Settings `shown: true` with no description | 400 on `description`, `required` | |
| 5.4 | Settings with a description holding U+200B, U+202E, a card number | 400 on `description.text`: `invalid_format`, `invalid_format`, `card_number` | |
| 5.5 | Settings `shown: true` with a description in French | 200; `url` is a `/media/public/` address that serves the stored copy | |
| 5.6 | A confirmed gift of that donor listed by name | `avatarUrl`, `avatarAlt`, `avatarAltLanguage: fr` in `GET /cases/{code}/donors` and in the case detail | B |
| 5.7 | The same donor's anonymous gift, hidden gift, and a guest gift by name | No picture: `avatarUrl` null, no `avatarAlt` | |
| 5.8 | `GET /donors/recent` | No picture fields (question 5a) | |
| 5.9 | A new picture uploaded while one is shown | The old address answers 404 from the next request; the new picture is not shown and has no description | |
| 5.10 | Settings `shown: false`, then `true` again | The address answers 404 at once; the new address is different | |
| 5.11 | `POST /me/picture/delete` | 204; the address answers 404; `GET /me/picture` 404 `picture_not_found` | |
| 5.12 | `GET /me/picture/file` | The stored copy with `no-store`, `nosniff`, `inline` and `default-src 'none'; sandbox` | |
| 5.13 | An administrator uploads and shows a picture | Allowed; it appears beside no gift unless one of theirs is linked and named | |
| 5.14 | Eleven uploads in an hour | 429 | |
| 5.15 | The owner removes the picture shown beside a gift, with a reason (question 5b) | 204; the address answers 404; audited with the actor, the gift and the reason; no account identifier in the answer | |
| 5.16 | The same for a guest gift, and for a gift whose account has no picture | 404 `picture_not_found`, the same answer for both | |
| 5.17 | An administrator calls the removal | 403 `forbidden` | |

## 6. Everything

| # | Test | Expected | B |
|---|---|---|---|
| 6.1 | Every new `POST` without a token, with a stale token, from another origin | 403 `csrf_invalid`, `csrf_invalid`, `forbidden`; nothing changed | |
| 6.2 | Every new operation with another method | 405 with `Allow` | |
| 6.3 | A body naming a key twice, on each new operation with a body | 400 `validation_error`, `invalid_value` on the key; nothing changed | |
| 6.4 | Each scenario above with the logs at TRACE | No session identifier, CSRF token, tracking code, password, email, display name or picture description in any line | |
| 6.5 | Each new screen | English and French, both colour themes, phone width, keyboard alone, errors announced and tied to their fields | B |
