# Email acceptance tests

The tests the email implementation must pass before it is accepted. Each is an observable behaviour, so the backend implements it against real PostgreSQL and a real mail catcher, and the browser suite repeats the marked ones end to end. It mirrors `account-acceptance.md`; the rules are in `../email.md` ("E"). Nothing here is implemented yet.

Where they run:

- **API**: the whole application over HTTP against real PostgreSQL and a local mail catcher (Mailpit or similar), both in disposable containers (Testcontainers), with a cookie jar per simulated browser. The catcher offers STARTTLS with a certificate the test trusts. Tests read what was sent through the catcher's API, and drive the outbox worker and the clock directly.
- **Browser**: a real browser driving the real frontend against the real backend and the same catcher. Marked **B**.

"Same answer" means the same status and the same body apart from `requestId`. "The catcher" is the mail catcher. "A donor" is a fully signed-in account with the role `donor` and a proved address. Every name and address in a test is fictional (`example.org`).

These tests rest on the owner's answers to `../EMAIL-review.md`, approved on 2026-11-30: the recommendations of questions 1 and 3 to 10, and designed HTML emails for question 2 (E 2.5, 6.5). Where a scenario rests on one of those answers, its row names the question.

## 1. Sending

| # | Test | Expected | B |
|---|---|---|---|
| 1.1 | Any operation that sends email, with the catcher stopped | The request answers as usual; the outbox row waits; when the catcher starts again the message arrives, once | |
| 1.2 | A change rolled back after the outbox row was written (forced failure in the same transaction) | No outbox row, nothing in the catcher | |
| 1.3 | The catcher refuses STARTTLS, or presents a certificate for another host | Nothing is sent in plain text; the attempt is a temporary failure and is retried | |
| 1.4 | A temporary failure (4xx), then success | Retried on the schedule of E 2.3; sent once | |
| 1.5 | A permanent refusal (5xx) | Abandoned at once; recipient and body erased from the row | |
| 1.6 | A reset link whose 30 minutes pass while the catcher is down | Abandoned, never sent after expiry | |
| 1.7 | Two workers on one queue | Each row sent exactly once (`skip locked`) | |
| 1.8 | A sent row | Recipient and body null; kind, instants and attempts kept | |
| 1.9 | Every message | `From: APV-GAKASINAY <info@apv.life>` (from configuration), `Reply-To`, `Message-ID` on the domain, `Auto-Submitted: auto-generated`, `Content-Language`, a subject in the message's language; `multipart/related` holding `multipart/alternative` (plain text, then HTML, UTF-8) and the logo PNG by `Content-ID`; no other attachment; every link starts with the configured public origin (`https://www.apv.life` in production), also when the request carried another `Host` or `X-Forwarded-Host` | |
| 1.10 | More than the site-wide hourly pace queued | The rest wait; none dropped | |
| 1.11 | Production profile, sign-up open, any email setting missing or the origin not HTTPS | The application refuses to start, naming the setting, never its value | |
| 1.12 | `mail.debug` switched on in any profile | The application refuses to start | |
| 1.13 | Email off | `GET /auth/options`: `emailAvailable` false (or absent), `registrationOpen` false; reset, resend, address change and proof answer 403 `email_unavailable` at step 6; sign-up 403 `registration_closed`; a confirmed gift queues nothing | |
| 1.14 | `email-test` and `email-status` operator commands | One message to the typed address; counts by kind and state; the token printed nowhere | |
| 1.15 | Health endpoint with the oldest unsent row older than 15 minutes | Email reported degraded, with no address or count of addresses | |
| 1.16 | Email on with the outbox key missing or malformed, in production and in any profile | The application refuses to start, naming the setting, never a value | |
| 1.17 | Rotation: rows queued under key A; restart with B current and A previous; then restart with A removed | All queued rows sent after the first restart; a row still under A after the second is abandoned and counted, never sent | |
| 1.18 | The `dev` and `test` profiles with no email setting changed | Email on, sending to the local catcher; sign-up open | |
| 1.19 | The acceptance harness | Finds each link through the catcher's HTTP API by test address and the configured origin; never reads the database or a log for a token | B |

## 1A. Design and wording (E 2.5, 6.5)

| # | Test | Expected | B |
|---|---|---|---|
| 1A.1 | The confirmed email in its eight combinations (case or fund, account or guest, English or French), from synthetic data | The approved wording of E 6.5, word for word, in the HTML and in the plain text; one template with conditional parts | |
| 1A.2 | A general-fund email | "Fund: General fund" row; link to `/fund`; no case row, title, code, family or goal | |
| 1A.3 | A guest email; an account email | Guest: `/track` and the opt-out footer link, no account link. Account: `/account/gifts` and `/account`, no opt-out token | |
| 1A.4 | French emails | "Cas" and "Voir le cas", never "Dossier"; accents and French spacing correct | |
| 1A.5 | Amount formatting | As the site: `$50` and `50 $US`, cents when there are any; the currency taken from the gift, none written in the template; the confirmed amount, never the reported one | |
| 1A.6 | Dates | Calendar day in the message's language, in `Site.timezone` | |
| 1A.7 | A case title of 200 characters with `<b>`, `&` and quotes | Escaped in HTML, unchanged in plain text; the layout does not widen at 320 px | |
| 1A.8 | The HTML | Logo by `cid:` only; no `http(s)` image, no `data:` URL, no remote font or stylesheet, no script; the status mark is text; the button stays a link with styles dropped | |
| 1A.9 | Colours | The logo's blue, gold and green in the divider, navy `#042747` headings, green `#087f5b` amount and button | |
| 1A.10 | Rejected, refunded, reversed, sign-up, reset, address and security emails | Built in the same frame with the wording of E 16 (marked for review) | |
| 1A.11 | Preview pages | Every combination rendered locally from synthetic data, for the owner's review; desktop and phone widths | |

## 2. Links and tokens

| # | Test | Expected | B |
|---|---|---|---|
| 2.1 | Every link sent | `{origin}{path}#{43 base64url characters}`; nothing after `?`; the token is not in the database (only its HMAC under label `apv/email-link/v1`) | |
| 2.2 | Each link operation with: a wrong token, a malformed one, an empty one, 129 characters, a used one, an expired one, an invalidated one, one of another purpose | Same answer: 400 `credential_invalid`, after the same work | |
| 2.3 | The same token sent twice at the same instant | One success; the other `credential_invalid` | |
| 2.4 | Lifetimes, with the clock moved | Sign-up 24 h, reset 30 min, change 24 h, proof 24 h: one second before works, one second after does not (question 3) | |
| 2.5 | A newer link of the same purpose for the same subject | Only the newest works | |
| 2.6 | A reset link and a change link outstanding, then the password changed | Both dead | |
| 2.7 | Links outstanding, then the account deleted; then disabled (separately) | All dead; queued emails abandoned except the deletion notice | |
| 2.8 | Two pending sign-ups for one address, one confirmed | The other's link is dead | |
| 2.9 | Each link page loaded with its fragment | The fragment is gone from the address bar and history before any request; the token travels in a `POST` body only; nothing in storage | B |

## 3. Sign-up

Version 0.8.1: sign-up takes the address and the language; the name and the password are chosen with the link (E 4).

| # | Test | Expected | B |
|---|---|---|---|
| 3.1 | Sign up with a new address and a language | 202 `{status: accepted}`; no account row; one pending sign-up holding the address, the language and an expiry, and no name or password; one email, "Complete your APV registration", with a link | B |
| 3.1a | Sign up sending a password or a display name; without a language | 400 `unknown_field`; 400 `required` | |
| 3.2 | Sign in with that address before finishing | 401 `invalid_credentials`, as for an unknown address | |
| 3.3 | `POST /auth/verify-email/check` with the token, twice | 200 `{email}`, the address as typed, both times; the link still works; no session changes; nothing recorded but the counter | B |
| 3.3a | The check with a wrong, expired, used or invalidated token, or one of another purpose | 400 `credential_invalid`, all alike | |
| 3.3b | Eleven checks from one client address in an hour | The eleventh is 429 (shared with every link use) | |
| 3.4 | `POST /auth/verify-email` with the token, a display name and a password | 200 `SignedIn`, `emailVerified: true`, the name; new session identifier; the pending sign-up gone; the link used (a check now answers 400) | B |
| 3.5 | The same with a password that is too short, blocked, or built from the address or the name; a name of 81 characters | 400 `validation_error` on the field; the link still works | |
| 3.5b | **[0.12.1]** The same with a display name holding a NUL, a line break, a tab or U+2028, or starting or ending with a space | 400 `validation_error`, `displayName` `invalid_format`, never a 500; no account; the link still works | |
| 3.6 | Someone signs up with another person's address; the address owner follows the link and chooses their own name and password | The account is the owner's; the one who typed the address received nothing and can sign in to nothing | |
| 3.7 | Sign up with an address that has an account | Same answer as 3.1, same work (one outbox row); the account unchanged; the email says an account exists and names nothing typed in the attempt | |
| 3.8 | Same as 3.7 for a staff address and a disabled account | Same answer; nothing changes | |
| 3.9 | Three sign-ups with one address, then a fourth | Four sign-up emails; the first pending sign-up is replaced; any of the last three links finishes the sign-up, and the others die with it | |
| 3.10 | A pending sign-up 24 hours old | Deleted by the scheduled task; its link `credential_invalid` | |
| 3.11 | Resend for an address with a pending sign-up, with none, with an account | Same 202 each time; only the first sends, and the earlier link of that sign-up stops working | |
| 3.12 | Finishing while an account was created meanwhile for the address | 400 `credential_invalid`; no second account | |
| 3.12a | The same link used twice at the same instant | One 200, one 400 `credential_invalid`; one account | |
| 3.13 | Check or finish from a fully signed-in session; from a pending second-factor session | 409 `already_signed_in`; the check leaves the pending sign-in as it is, finishing discards it and proceeds | |
| 3.14 | `staySignedIn: true` when finishing | The cookie carries `Max-Age` as on sign-in | |
| 3.15 | The sign-up email in English and in French | The approved English wording of E 16.2 word for word; the French for review; no opt-out link; the link expires in 24 hours | |

## 4. Password reset

| # | Test | Expected | B |
|---|---|---|---|
| 4.1 | Reset for a donor, an unknown address, a pending sign-up, a disabled account, a staff account | Same 202, same work; email: link, nothing, nothing, nothing, "ask the operator" (question 5) | |
| 4.2 | The link's token as `credential` on `POST /auth/set-password` with a new password | 204; every session of the account ends, stay-signed-in included; `emailVerified` true; a notice to the address | B |
| 4.3 | A new password that is too short, or on the blocked list, or built from the address | 400 as I&S 3; the link still works | |
| 4.4 | Two resets asked in a row | Only the second link works | |
| 4.5 | Reset asked from a fully signed-in session | 409 `already_signed_in` | |
| 4.6 | A staff account's second factor after any reset | Untouched | |

## 5. Gift emails

| # | Test | Expected | B |
|---|---|---|---|
| 5.1 | A guest report with `updatesEmail`, confirmed | One email after the 10-minute hold: E 6.5, guest variant: confirmed amount, reference, case title and code, date, a link to the case and to `/track` | B |
| 5.2 | The same email | Never the tracking code or its secret part, the payer name, the public name, the payment reference, the contact, a note, a staff name | |
| 5.3 | Rejected; rejected with `notifyDonor: false`; refunded; reversed | An email; none; an email; an email (question 6) | |
| 5.3a | A rejection email, guest and account, after a report of 9,999 | Reference and case (or fund) and reason; the reported amount appears nowhere | |
| 5.3b | Each gift email for a gift to the fund | Fund variant, no case content | |
| 5.4 | Reversed, then re-entered within 10 minutes | One email, about the re-entry | |
| 5.5 | Rejected, then reopened within 10 minutes | No email | |
| 5.6 | A report without `updatesEmail`; a staff entry | No email | |
| 5.7 | A signed-in report carrying `updatesEmail` | 400 `invalid_value` | |
| 5.8 | A donor's gift confirmed; the donor has gift emails off; the donor's address not proved | Email to the account's address; none; none | |
| 5.9 | A guest gift with `updatesEmail`, claimed, then confirmed | Email to the account (if proved and on), not to the guest address; the guest address erased at the claim | |
| 5.10 | The opt-out link of a guest email, used twice | 204 twice; no gift email to that address afterwards, for any gift, including a new report giving it (question 7) | B |
| 5.11 | An account's gift email | Its footer links to `/account`; it carries no opt-out token; `List-Unsubscribe` is `/account` | |
| 5.11a | The opt-out page loaded without pressing its button (a link scanner) | Nothing changes; no request with the token is sent | B |
| 5.12 | Six gift events for one guest address in a day | Five sent; the sixth waits for the window (E 9) | |
| 5.13 | Report in French, confirm | The email is in French; `Content-Language: fr` | |
| 5.13a | An account signed in last in French, then confirmed gift | The email is in French; `GET /me` shows `locale: fr` | |
| 5.14 | Private details erased (DL 14.1), then a refund | No email; the opt-out link `credential_invalid` | |

## 6. Changing the address

| # | Test | Expected | B |
|---|---|---|---|
| 6.1 | `POST /me/email/change` with the password and a free address | 202; one email to the new address, none to the old; nothing changed yet | B |
| 6.2 | Wrong password | 401 `invalid_credentials`; the session stays signed in; counted | |
| 6.3 | The current address | 400 `same_as_current` on `newEmail` | |
| 6.4 | The address of another account | Same 202; nothing sent to anyone | |
| 6.5 | The link used in another browser, not signed in | 204; the address replaced, `emailVerified` true; every session of the account ends (question 8); a notice to the old address with the new one masked | B |
| 6.6 | The link used after the new address was taken by another account | 400 `credential_invalid`; nothing changes | |
| 6.7 | Sign in with the old address, then the new | 401; 200 | |
| 6.8 | `POST /me/email/verify` on an account made before 0.8.0; then on a proved one | A link to the current address, which sets `emailVerified` and ends no session; nothing sent | |
| 6.9 | A staff account changes its address | Allowed (question 8); the second factor is still required at the next sign-in | |

## 7. Security notices

| # | Test | Expected | B |
|---|---|---|---|
| 7.1 | Password changed; password reset; address changed; account deleted | One notice each, to the address the account had, without opt-out (question 9) | |
| 7.2 | A notice | Names no device, place or client address | |

## 8. Limits and abuse

| # | Test | Expected | B |
|---|---|---|---|
| 8.1 | Seven reset requests for one donor address from seven client addresses within an hour | Seven 202; three emails in the first hour; nothing recorded for the held ones | |
| 8.2 | The same over 24 hours | Six emails at most | |
| 8.3 | Six reset or resend requests from one client address within an hour | The sixth is 429 with `Retry-After` | |
| 8.4 | Four address changes in an hour by one account | The fourth is 429 | |
| 8.5 | Eleven link uses from one client address in an hour | The eleventh is 429 | |
| 8.6 | A sign-up whose display name is a link or a message | Not in any email | |
| 8.7 | Counters | Hold keyed hashes, never an address | |

## 9. Order of checks, headers, permissions

| # | Test | Expected | B |
|---|---|---|---|
| 9.1 | Every new `POST` without a token, with a stale one, from another origin | 403 `csrf_invalid`, `csrf_invalid`, `forbidden`; nothing sent or recorded | |
| 9.2 | Every new path with `PUT` | 405 with `Allow` | |
| 9.3 | A key named twice in each new body | 400 naming the key, `invalid_value` | |
| 9.4 | An unknown field in each new body | 400 `unknown_field` | |
| 9.5 | Every answer of every new operation, at every status | `Cache-Control: no-store`, no `ETag` | |
| 9.6 | `/me/email/*` and `/me/email-preferences` anonymous, pending | 401 with the state's code | |
| 9.7 | `GET /me` of each role | `account.change_email` listed for every role (question 8) | |
| 9.8 | Every answer | Valid against the contract's schema | |

## 10. Audit

| # | Test | Expected | B |
|---|---|---|---|
| 10.1 | Every event of E 10 | One record with its allowlisted details; no address, link, token or body in any record | |

## 11. Data

| # | Test | Expected | B |
|---|---|---|---|
| 11.1 | A database copy after each scenario | No token in plain text; no address or body in a sent outbox row; outbox addresses and bodies of unsent rows encrypted | |

## 12. Nothing private in any log

| # | Test | Expected | B |
|---|---|---|---|
| 12.1 | Every scenario above run with the application, Spring, the SMTP library, Tomcat and the JDBC driver at `TRACE` | No address, token, link, message body, password or SMTP token in the captured output; the capture is shown to be working | |
| 12.2 | A permanent refusal whose reply text quotes the address | The reply text is not logged | |
