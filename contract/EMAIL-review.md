# Email review (contract 0.8.0)

The contract for email: address proof at donor sign-up, password reset by email, gift emails to donors, and changing the email address. Contract and decisions only; no runtime code.

- Baseline: `main` at `a60a976`.
- Branch: `contract/email`.
- Contract version: 0.8.0 (minor bump; see 1.4 for what changes in existing documents and schemas, and the one change of behaviour).
- Status: **approved.** The scope is the owner's decision of 2026-11-30. On 2026-11-30 the owner accepted the recommendation of questions 1 and 3 to 10, answered question 2 with designed HTML emails following the owner's design brief, accepted the masked address and the gift reference (points 10 and 12 of section 3), and set the public origin to `https://www.apv.life`. The coordinator's review asked for four fixes, made in the same commit (section 2A). The summary is in `../docs/decisions.md`. Nothing is implemented before this contract is merged.

Deliverables in this pull request:

| File | What |
|---|---|
| `openapi.yaml` | 0.8.0: 9 new operations under the new tag Email, 1 permission, 1 error code, 7 new schemas; optional additions to `AuthOptions`, `DonationReportRequest` and `DonationRejectRequest`; new text for sign-up and set-password |
| `email.md` | The rules, in the style of `donor-accounts.md`, with the threat table (section 15) |
| `tests/email-acceptance.md` | The acceptance scenarios the implementation must pass |
| `tests/negative-*.json` | 7 wrong responses, 14 wrong requests and 8 damaged contracts that the checks must reject |
| `tools/check-openapi.mjs`, `tools/generate-public-types.mjs` | The tag Email; five new rules (1.3); a separate `EmailOperations` interface |
| `identity-and-security.md`, `donation-lifecycle.md`, `donor-accounts.md` | The additions listed in 1.4, marked **[0.8.0]** |
| `src/api/generated/*.ts` | Regenerated |
| `backend/…/ExampleFixtureIT.java` | The one assertion that tracks the contract version, 0.7.0 to 0.8.0, as in 0.7.0 |
| `EMAIL-review.md` | This file |

"E" is `email.md`. "I&S" is `identity-and-security.md`. "DL" is `donation-lifecycle.md`. "DA" is `donor-accounts.md`.

## 1. What the contract adds

### 1.1 Operations

All under the tag Email.

| Method | Path | Who | Purpose |
|---|---|---|---|
| POST | `/auth/verify-email` | Not signed in | Finish a sign-up: the link's token and the password chosen at sign-up |
| POST | `/auth/verify-email/resend` | Not signed in | Send the sign-up link again |
| POST | `/auth/password-reset` | Not signed in | "Forgot your password": email a reset link |
| POST | `/auth/email-change/confirm` | Anyone holding the link | Confirm a new address, or prove the current one |
| POST | `/me/email/change` | Signed in, `account.change_email` | Ask to change the address, with the current password |
| POST | `/me/email/verify` | Signed in, `account.change_email` | Prove the current address (accounts made before 0.8.0) |
| GET, POST | `/me/email-preferences` | Signed in, `donations.read_own` | Gift emails on or off |
| POST | `/email/opt-out` | Anyone holding the link | Stop gift emails, from the link in one |

Changed: `POST /auth/register` (no account until the link is used, E 4); `POST /auth/set-password` (also takes an emailed reset link's token, E 5.2). Added fields: `emailAvailable` on `GET /auth/options`, `updatesEmail` on `POST /donations`, `notifyDonor` on a rejection.

Every change is a `POST`, needs the CSRF token and passes the origin check (I&S 9.1, 9.2), the opt-out included. Every answer is `no-store`. No token, address or code is ever in a URL path or query: the link's token is in the fragment, and the page sends it in a body.

### 1.2 How it stays inside the accepted design

- **No enumeration.** Sign-up, resend and reset answer the same 202 for every address, after the same work; nothing is sent to an unknown address; the real owner is told by email instead (E 4.2, 5.1). `npm run validate` refuses a 404, or a 2xx other than one 202 with only `status: accepted`, on any operation that may send email.
- **Pre-claiming ends.** The account is created only when the link is used with the password chosen at sign-up (question 4).
- **Order of checks unchanged.** `email_unavailable` is a step-6 refusal like `registration_closed`; tokens and passwords are step-8 secrets, checked after their counters.
- **Secrets.** Tokens are 256 bits, in the fragment, stored as HMAC under their own key label `apv/email-link/v1`; the outbox holds addresses and bodies encrypted and erases them once sent. No address, link, token or body in any log at any level, and the SMTP library's debug output is refused at start-up.
- **The tracking code never leaves the site** by email (E 6.2).
- **Payments.** Nothing here processes or asks for one.

### 1.3 Tooling

`check-openapi.mjs`: the tag Email joins the non-public family. Five new rules, each proved by a damaged contract: an operation that may send email answers only one 202 with only `status: accepted` and never 404; `ConfirmSignUpRequest` requires both the token and the password; no path or query parameter carries a token, a tracking code, a credential, a password or an email address; `updatesEmail` exists and is optional; `notifyDonor` is an optional boolean. `generate-public-types.mjs`: the nine operations are emitted as a separate `EmailOperations` interface with `emailPaths`, so `IdentityOperations`, `AccountOperations` and `DonationOperations` keep their operations and the frontend's exhaustive maps of them still type-check. Fixtures and their tools are unchanged.

`npm run validate` passes on Node 24: Redocly lint clean; 9 public and 55 non-public operations; 134 examples; 1109 references; 97 closed object schemas; 156 wrong requests and responses and 74 damaged contracts rejected; fixtures (8 documented examples reproduced, 53 broken fixtures rejected), the full dataset (1812 responses), golden results and frontend mock parity (1838 responses) pass; generated types match.

### 1.4 What changes in existing documents and schemas

| Where | Change |
|---|---|
| I&S, top | A dated note listing every place marked **[0.8.0]** |
| I&S 2.2, 2.3 | Address proof exists; the start-up rule becomes "sign-up open needs email configured"; `emailVerified` becomes meaningful |
| I&S 6.2, 7.1, 7.2, 10.1, 12, 13 | Reset by link and a change of address end every session; the new counters; the new audit events; two threat rows; email no longer out of scope |
| DL 3.3, 5, 6.4, 14.1 | `updatesEmail`, gift emails, `notifyDonor`, retention of `updatesEmail` |
| DA 13 | Pointer to E |
| `POST /auth/register` | **Behaviour change**: it creates no account; the account is created by `POST /auth/verify-email`. Request and answer schemas unchanged. |
| `AuthOptions` | `emailAvailable`, optional: absent means false, so the backend's current answer stays valid |
| `DonationReportRequest`, `DonationRejectRequest` | `updatesEmail`, `notifyDonor`, optional |
| `Account.emailVerified` | Description only |
| `Permission`, `ErrorCode` | `account.change_email`, `email_unavailable` |

Consequences for the other side:

- **Frontend.** The generated types gain `EmailOperations` and the new schemas and enum values; nothing else in its types changes, and `tsc` passes as before. The sign-up screen's text after 202 changes in the B phase ("check your email"); until then the frontend works against a backend of 0.7.0 behaviour.
- **Backend.** One test assertion tracks the contract version (0.8.0). Until the B phase the backend ignores the new part of the contract: its answers stay valid because every new field is optional.
- **Tests that sign up and then sign in** (backend integration tests, the browser acceptance harness) must, in the B phase, read the link from the mail catcher and confirm before signing in. The development Compose file gains a mail catcher.

## 2. Questions for the owner

**Answered 2026-11-30.** Each heading is marked with the answer; the options are kept for the record.

### Question 1 — Email off, and opening sign-up (E 2.4)

*Accepted 2026-11-30: option A.*

- **A recommended.** `emailAvailable` on `GET /auth/options`. With email off, the operations that only send email answer 403 `email_unavailable`, sign-up is closed, gift emails are not queued. In production the application refuses to start with sign-up open unless every email setting is present and the public origin is HTTPS. Start-up never tests the connection (a provider outage must not stop the site); the operator command `email-test` does, and opening sign-up is the owner's act after it worked.
- B. As A, and start-up also tests the SMTP connection: the site does not start while Proton is unreachable.
- C. Keep sign-up and email independent: sign-up open without email creates accounts at once, unverified, as in 0.7.0. Reopens pre-claiming (I&S 2.2).

### Question 2 — What an email looks like (E 2.5)

*Answered 2026-11-30: designed HTML emails with a plain-text alternative (`multipart/alternative`, the same words), following the owner's design brief.* Its visual rules and its approved wording are in E 2.5 and 6.5; the rest of the brief is for the B phase. Kept from option A: nothing loaded from outside the message, no tracking, one language per email, nothing typed by an unproved requester. Section 2A lists what the owner settled where the brief and the contract differed.

- **A recommended.** Plain text only, no HTML, no images, no tracking. In the recipient's language only (account locale, the language of a guest's report, the locale sent at sign-up). Never text typed by someone who has not proved the address (a display name, a payer name), so nobody can use the site to deliver their own words to a stranger.
- B. HTML with a plain-text alternative, still without remote content. Looks better; more to get right and to test, and more like phishing to filters.
- C. Both languages in every email.

### Question 3 — Link lifetimes (E 3)

*Accepted 2026-11-30: option A.*

- **A recommended.** Sign-up 24 hours, reset 30 minutes (as the operator's reset credential), change of address 24 hours. Single use; only the newest link of a kind works; a password change, a change of address, a deletion or disabling ends the others.
- B. Shorter: sign-up 1 hour, reset 15 minutes, change 1 hour. Less time for a leaked link; more "the link expired".
- C. Other numbers.

### Question 4 — Sign-up (E 4)

*Accepted 2026-11-30: option A.*

The heart of the milestone.

- **A recommended. No account until the link is used, with the password chosen at sign-up.** Sign-up records a pending sign-up (at most three per address, gone after 24 hours) and emails a link; the account is created when the link is used *and* the password is typed again on that page, and the person is then signed in. An unconfirmed sign-up cannot sign in and holds nothing. An address that already has an account gets an email telling its owner so (with the sign-in and reset links); the answer is the same 202 either way.
  Why the password: the link goes to the address, not to the person who typed it. Without the password, a stranger who signed up with your address and their own password would get an account at your address the moment you clicked their "confirm" email.
- B. The account is created at sign-up, unverified, and cannot sign in until the link is used; the link alone verifies it. Simpler page; but the stranger case above becomes possible, and a second sign-up for the same address must either be refused (enumeration) or overwrite the first (lets anyone cancel someone's sign-up).
- C. As B, but an unverified account can sign in and do everything except receive gift emails. Pre-claiming stays possible.

### Question 5 — Password reset for staff (E 5.1)

*Accepted 2026-11-30: option A.*

- **A recommended. Staff keep the operator's reset only.** A staff address asking for a reset receives an email saying to contact the owner, not a link. Staff are few, each has a second factor, and the mailbox does not become a way to a staff password.
- B. Staff may reset by email too. The second factor still protects the sign-in, and a reset never removes it; the owner would no longer need the server for a forgotten staff password.

### Question 6 — Gift emails: who and when (E 6)

*Accepted 2026-11-30: option A.*

- **A recommended.**
  - A signed-in donor's gifts: to the account's address once it is proved, on by default, with a switch on the account screen and a one-click link in every email.
  - A guest: only if they fill a new, optional "Email me about this gift" field (`updatesEmail`), separate from `contact`. `contact` keeps its rule "the site sends nothing to it", which donors already agreed to.
  - Events: confirmed (and a re-entry), rejected, refunded, reversed. Not reported, reopened, listing changes. Each email waits 10 minutes and is dropped if the gift changed again, so a mistake put right at once never reaches the donor, and a reversal followed by its re-entry sends one email.
  - A rejection email can be suppressed by the super administrator (`notifyDonor: false`), for reports made up to annoy a stranger.
  - Content: the reference, amounts, the case title, the date, where to follow the gift. Never the tracking code, a name, a payment reference, a contact, a note, a staff name.
- B. As A, but use `contact` when it looks like an email address instead of a new field. Fewer fields; but it changes what donors agreed to when they typed it.
- C. As A, but a guest must first confirm `updatesEmail` with a link sent at report time. Stronger against typing a stranger's address; one more email per report, sent at the moment a stranger could cause the most of them.
- D. No rejection emails to guests at all.

### Question 7 — A guest's opt-out (E 6.3)

*Accepted 2026-11-30: option A.*

- **A recommended. For the address, for good.** One click stops every gift email to that address, for every gift, now and later, including future reports that give it. The site keeps a keyed hash of the address, never the address. An account with that address is not affected; its own switch governs.
- B. For that gift only. A stranger whose address someone keeps typing must click once per report.

### Question 8 — Changing the address (E 7)

*Accepted 2026-11-30: option A.*

- **A recommended.** Every role, by a new permission `account.change_email`. The current password is required; a link goes to the new address; nothing changes until it is used. Nothing is sent when the new address already has an account (the answer is the same). On confirmation every session of the account ends and a notice goes to the old address, with the new one masked and no "undo" link (an undo link would hand the account to whoever holds the old mailbox, which is what a change is meant to end; the organisers restore an address after the check of I&S 8.4).
- B. As A, but the session that asked continues; the others end.
- C. As A, but staff addresses are changed by the operator only.
- D. As A, with an "undo" link to the old address, valid 7 days.

### Question 9 — Security notices (E 8)

*Accepted 2026-11-30: option A.*

- **A recommended.** A notice, without opt-out, when the password is changed, when it is reset, when the address is changed (to the old one), and when a donor account is deleted (to the address it had; the queued copy keeps the address, encrypted, until sent, at most 72 hours, which is the one exception to "erased at deletion" of DA 5).
- B. Only the notice to the old address on a change of address, which the scope requires.

### Question 10 — Limits (E 9)

*Accepted 2026-11-30: option A.*

- **A recommended.** Reset and resend: 5 an hour per client address. Unsolicited emails per recipient address (sign-up, "already registered", reset, resend): 3 an hour, 6 a day; beyond, nothing is sent or recorded and the answer does not change. Address changes: 3 an hour, 10 a day per account. Gift emails to one guest address: 5 a day. Link uses: 10 an hour per client address, shared with set-password. Site-wide: 200 messages an hour handed to the mail server; beyond, they wait. All configuration.
- B. Other numbers. They change rows of E 9 only.

## 2A. Settled on 2026-11-30, between the brief and the contract

The owner's decisions:

| # | Point | Decision | Where |
|---|---|---|---|
| 1 | Guest opt-out | Covers the whole address (question 7), not one gift. Guest footer link "Stop gift emails to this address" / "Ne plus recevoir d'e-mails sur les dons"; account footer link "Manage email preferences" / "Gérer mes préférences de notification", to the account page | E 6.3, 6.5 |
| 2 | French word for a case | "Cas" in the panel, "Voir le cas" on the button, as the site and glossary; not "Dossier" | E 6.5 |
| 3 | Logo | A PNG inside the message, referenced by `Content-ID`; nothing loaded from `apv.life` or elsewhere, no `data:` URL; white background for dark mode; supplied by the coordinator for the B phase | E 2.5 |
| 4 | Currency | The gift's own amount and currency, formatted per locale as the site does, none hard-coded. The financial contract stays USD-only until the payment-screens milestone, which is expected to add other currencies, starting with XOF | E 2.5; `../docs/decisions.md` |
| 5 | Guest tracking link | `{origin}/track`, where the guest enters the code from the receipt; the code is never in an email, a link or a header | E 6.2, 6.5 |
| 6 | Colours | The logo's (`#0f6e99`, `#f8a80f`, `#55a52a`, navy `#042747`) and the site's green `#087f5b` | E 2.5 |
| 7 | Wording | Only the confirmed-gift email's is approved; the others are written in the same frame and marked for the owner's translation review | E 6.5, 16 |
| — | Language | The language the person used on the site: an account's locale, updated to the language of its last signed-in use; a guest gift's report page; a sign-up's page. One language per email | E 2.5 |
| — | Confirmation, not receipt | The not-tax-deductible notice of the brief; no PDF, no attachment to open; the tracking page is the lasting proof | E 2.5, 6.5 |
| — | Public origin | `https://www.apv.life`, from configuration | E 2.1 |

The coordinator's review, fixed:

| # | Finding | Fix | Where |
|---|---|---|---|
| 1 | The rejection email sent the reporter-typed amount to an unproved guest address | No email to an unproved address carries an amount the reporter typed; every rejection email shows the reference, the case or the fund, and the reason, never the reported amount | E 2.5, 6.2, 16.1 |
| 2 | Gifts to the general fund have no case | The brief's general-fund wording for the confirmation; a "Fund: General fund" row and a link to `/fund` in the rejected, refunded and reversed emails; no case, family or goal in any fund email | E 6.2, 6.5, 16.1 |
| 3 | The outbox key | Its own environment secret, shared with no other use; email on without it refuses to start, in every profile; rotation through a previous-keys setting over 72 hours; rows under a removed key are abandoned | E 2.1, 2.2 |
| 4 | Sign-up is closed whenever email is off | The `dev` and `test` profiles send to the local mail catcher by default; the acceptance harness reads the mail through the catcher's HTTP API | E 2.1, 2.4 |

## 2B. Version 0.8.1: the owner's sign-up redesign (owner decisions of 2026-11-30)

After 0.8.0 was merged (PR #33), the owner redesigned sign-up and settled the open points of the backend round. All approved on 2026-11-30.

| # | Decision | Where |
|---|---|---|
| 1 | `POST /auth/register` takes only `{ email, locale }`: the same 202 for every address, the same work, the same limits. The pending sign-up holds the address, the language and the expiry only; no name, no password. The link still lives 24 hours. | E 4.1 |
| 2 | New `POST /auth/verify-email/check { token }`: 200 `{ email }`, the address as typed, or 400 `credential_invalid` as for every link. It does not use the link up, changes no session, counts toward the per-client-address link-use limit, and has the session states of verify-email. The finishing page calls it when it opens, to show the address as verified or say the link expired. | E 4.4 |
| 3 | `POST /auth/verify-email` takes `{ token, displayName, password, staySignedIn? }`, with the existing rules for both (I&S 2, 3, the blocked-password check and field errors). On success the account is created with `emailVerified` true and the person signed in, as before. | E 4.4 |
| 4 | The rule that the link needed the password chosen at sign-up, and its counter (five wrong passwords per pending sign-up), are dropped: whoever holds the link chooses the password, so an address still cannot be pre-claimed. The residual risk is a forwarded link, as for reset links. | E 4.1, 15 |
| 5 | An address that already has an account: unchanged (an email to the owner, the same answer). | E 4.2 |
| 6 | The sign-up email: the owner's English wording, approved ("Complete your APV registration", "Welcome to APV"…), in the same frame, without an opt-out link. The French is written and waits for the owner's review. | E 16.2 |
| 7 | `DonationDetail` gains `updatesEmail`, optional, present only when set: the review screen may show it, as 6.1 already said, so the reviewer knows a rejection would be emailed. Chosen over removing the sentence. | E 6.1 |
| — | No health endpoint (no Actuator): the sentence is removed from E 2.3; `email-status` and the state-change log line cover it. | E 2.3 |
| — | Dates in emails are in `America/Chicago`, the default of `Site.timezone`. | E 2.5 |

Owner decision of 2026-12-01:

| # | Decision | Where |
|---|---|---|
| 8 | The sign-up email ("Complete your APV registration") shows an envelope instead of the check mark, to match the owner's design: ✉ (U+2709) with U+FE0E, text presentation, in the site's green inside the same pale-green circle. Checked in the previews at desktop width and 375 px, where it draws as a green glyph, not an emoji, so the fallback (an inline envelope PNG by Content-ID, `alt=""`) is not used. Other emails keep their marks. Not yet seen in real mail clients: some draw this character as a coloured emoji whatever the selector; the PNG remains the agreed fallback. | E 16.2 |

What changes in the schemas: `RegisterRequest` loses `password` and `displayName` and requires `locale`; `ConfirmSignUpRequest` gains a required `displayName`, and its `password` follows the new-password rules; one operation and one schema (`SignUpLinkCheck`) are added; `confirmSignUp` no longer answers 401. Breaking for those two requests, which nothing implements yet. `npm run validate`: 9 public and 56 non-public operations, 136 examples, 1122 references, 98 closed object schemas, 163 wrong requests and responses and 77 damaged contracts rejected, three new rules (the sign-up request holds the address and the language only; finishing requires the name; a link check answers the address only).

## 3. Points to know, and what I am unsure about

Not questions, but choices the owner or the reviewers may want to see, and things to check.

1. **Proton's sending limits.** I do not know the daily or hourly limit of SMTP submission on the owner's plan. The site-wide pace (question 10) is configuration so it can be set below it; the owner should look it up before opening sign-up.
2. **The production domain.** *Settled 2026-11-30:* links point to `https://www.apv.life`, from configuration. Mail comes from `info@apv.life`; both are the same organisation's domain.
3. **The SMTP token is per address in Proton**, so `from-address` and `username` must both be `info@apv.life`. Sending "on behalf of" another address will be refused by Proton.
4. **STARTTLS in tests.** The plan is a Mailpit container with a test certificate and STARTTLS required, so tests run the production code path. I have not checked the exact Mailpit options for the version we will pin; if it cannot require STARTTLS, the fallback is a test-only setting that allows plain SMTP to loopback, and a separate unit test of the "STARTTLS required" rule.
5. **The behaviour of sign-up changes.** The request and the answer are the same, but no account exists after 202. Any test or script that signs up and then signs in must confirm through the catcher first. This touches the backend's identity tests and the frontend's acceptance harness in the B phase; the coordinator's harness needs the catcher too.
6. **Accounts made before 0.8.0** (production staff, development donors) keep `emailVerified: false`. Nothing depends on it for staff. A development database recreated after the B phase has none.
7. **`List-Unsubscribe` with a fragment URL.** Some mail clients may drop the fragment when they follow the header; the link in the footer is the dependable way. Account emails carry `{origin}/account` there instead. RFC 8058 one-click (a cross-site `POST` with no CSRF token) is deliberately not offered.
8. **Delivery is at least once.** A crash between the mail server accepting a message and the row being marked sent sends it twice. Messages are harmless twice and carry a stable `Message-ID`.
9. **Bounces are not processed.** They arrive in the `info@apv.life` mailbox for the organisers to read. A guest address that bounces is abandoned per message, not suppressed.
10. *Accepted 2026-11-30.* **The reference in gift emails** (the first two groups of the tracking code) is not the secret and is what donors quote. If the owner prefers emails without it, the case, amount and date still identify the gift.
11. **A compromised mailbox can reset a donor's password.** That is what a reset by email means; every session ends and the owner of the address is told. It is the reason staff are excluded in question 5 A.
12. *Accepted 2026-11-30.* **The masked address in the change notice** (`n•••@e•••.org`) shows the first letter of the local part and of the domain. The owner may prefer no hint at all.

## 4. Review status

| Check | Result |
|---|---|
| Redocly lint | Pass |
| References, examples, closed schemas, audiences | Pass: 1109 references, 134 examples, 97 closed object schemas |
| Operations | 9 public, 55 non-public (9 new) |
| Wrong responses and requests rejected | 156 (21 new) |
| Damaged contracts rejected | 74 (8 new) |
| Fixtures, full dataset, golden results | Pass, unchanged |
| Frontend mock parity | Pass: 1838 responses |
| Generated types match the contract | Pass |
| Frontend type check (`tsc -b`) | Unchanged: the one error on `main` in this checkout (`qrcode-generator` not installed locally) remains, nothing new |
| Owner decisions | Approved 2026-11-30 (section 2, 2A) |
| Accepted behaviour changed | `POST /auth/register` creates no account until the link is used (question 4), as the scope asks; nothing else |
