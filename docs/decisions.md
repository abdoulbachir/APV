# Approved project decisions

Decisions made by the project owner, recorded here so they are not re-opened by accident.
The review history of milestone 0A stays in `contract/M0A-review.md`, unchanged; where that file lists a decision as pending, this file is the current answer.

## Approved on 2026-11-24, with the authorization of milestone 0B

| Topic | Decision | Where it is applied |
|---|---|---|
| Current cases | Status `active` and `funded` | `GET /api/cases?status=active` |
| Completed cases | Status `delivered` and `closed` | `GET /api/cases?status=completed` |
| Partial funding | Does not prevent a case from being completed | No rule ties `delivered` to the goal |
| General fund | Money is allocated to an individual case before it reaches a beneficiary. The fund does not disburse directly. | `contract/financial-terms.md` section 11 |
| Deployment | Frontend, API and public pictures on one origin | `docs/adr/0001-backend-architecture.md` |
| Languages | English and French titles and stories are both required to publish a case | Database constraint `aid_case_published_is_complete` |
| Funded cases | Keep accepting gifts until paused or past their deadline, with a disclosure about where overflow goes | `Case.acceptingDonations`; the disclosure text is frontend work |
| Event times | Shown in each visitor's own timezone | API returns UTC instants |
| Deadlines | Organization timezone, configurable, default `America/Chicago` | `organization_settings`, stored per case |
| Categories | Managed as data, seeded with the six initial ones | `category` table, `GET /api/site` |
| Backend | Spring Boot and PostgreSQL, Java 21 | `docs/adr/0001-backend-architecture.md` |
| Repository | One repository with `backend/` at the root | This repository |
| Hosting and domain | Deferred | Nothing depends on them yet |

## Settled requirements for later milestones

Not implemented in milestone 0B. Recorded so the later contract and schema work starts from them.

Payment methods:

- Zelle, PayPal, Cash App and Apple Cash. Apple Cash means person-to-person transfers, not Apple Pay: no merchant processing, no Apple software kit, no payment gateway.
- "Other" sends the donor to the contact form and does not create a donation report.
- Payment methods are records the super administrator manages, like categories. Adding one that uses the same pay-outside-then-report flow needs no code change, migration or redeployment.
- Recipient details are versioned. A donation keeps a reference to the method and to the details that were shown when it was reported.
- Every change to payment configuration is restricted to super administrators and written to the audit log.
- Before a method is enabled in production, the provider's eligibility rules, geographic limits and terms are checked. A personal account is not assumed to be permitted for collecting donations.

Donations:

- No account is required to give or to report a gift.
- A payment screenshot is optional. When given, it is stored privately and is supporting evidence, not proof of receipt.
- The super administrator must verify that the money was actually received before confirming.
- A reported donation never changes a public total until it is confirmed.
- The reported amount and the confirmed amount are stored separately.
- The site never processes payments and never collects card numbers, bank credentials, payment passwords, one-time codes or Apple account credentials.

Corrections:

- The future correction write API must tell the repair of an erroneous record (`donation_reversal`, no money moved) apart from money that really went back (`refund`), and must never record a genuinely new external payment as a correction.

Still open, to be decided in their own milestones: how long screenshots are kept, guest donation tracking, and email infrastructure (including future automated verification and recovery). Manual recovery for M1 is settled below.

## Approved on 2026-11-25 — milestone 1A

The project owner explicitly approved all seven M1A security policy decisions and adopted the operational recovery advice, and authorized merging PR #8 after verification of a documentation-only closure revision and its final CI. The independently accepted technical checkpoint is `b5ea149fb3e33380dd622ad734117a15051b4bfd` (contract v0.3.0). See [PR #8](https://github.com/abdoulbachir/APV/pull/8) and `contract/M1A-review.md`. This accepts the design, not an implemented authentication system.

| # | Topic | Approved decision |
|---|---|---|
| 1 | Public registration | Closed in production until email address verification is available; retain registration contract and dev/test coverage. Donating and reporting a gift remain account-optional. |
| 2 | Session lifetimes | Donor: 2 hours idle, 24 hours absolute. Staff: 30 minutes idle, 12 hours absolute. |
| 3 | Staff MFA | Mandatory for administrators and super administrators; authenticator application (TOTP) and ten single-use recovery codes. |
| 4 | Staff management | Server-side operator commands for provisioning and recovery until the milestone 5 administration interface. |
| 5 | Manual recovery | Verify identity through a previously established independent contact channel; refuse when verification is not possible. Never rely on facts supplied by the requester. |
| 6 | Passwords | Minimum 15 Unicode code points after NFC normalization, local blocklist, no composition rules; retain the reviewed contract's maximum length and other safeguards. |
| 7 | Email addresses | ASCII-only initially; revisit if needed. |

Operational advice (adopted, not an application invariant): maintain at least two usable trusted super administrators when practical, and keep recovery codes securely offline. With only one usable super administrator who loses all access, the server-side recovery path in the identity contract applies.

The reviewed identity design is the M1B implementation baseline, subject to the four compatibility probes in ADR 0002 and subsequent runtime acceptance. Generated-comment cleanup and explicit disposable-database enforcement remain implementation tasks. Generated fictional dataset cleanup is a separate post-M1A task before parallel M1B implementation. No runtime authentication, real-data deployment, or production readiness is accepted by this decision.

## Approved on 2026-11-25 — milestone 1B corrective follow-up

The owner explicitly approved the following two policies after reviewing the backend corrective delivery at `81df9dd8a6ee104c47df9520a40828ed1cfee7e5`:

- Protected password operations: a shared client-address budget of 30 requests in 15 minutes for password change and recovery-code regeneration, independent of the sign-in client-address budget, in addition to existing account password/second-factor limits. Refusal is 429 with bounded Retry-After until the window ends. The address budget is checked at step 5.
- Production requires a comprehensive local breached-password blocklist. Refuse startup outside dev/test if the configured list is missing, unreadable or unsuitable; the small bundled starter list alone is not sufficient. Keep dev/test usable with the starter list. Do not send passwords or hashes to another service. Record the selected list, provenance, format, integrity, sizing and update procedure before deployment.

The owner also directed that the existing prohibition on logging session identifiers be enforced, including expired and rotated identifiers at DEBUG/TRACE. No exception for retired identifiers. This is a correction to implementation, not a change to the accepted confidentiality rule.

These decisions do not authorize merging PR #10 or #11, accepting M1B, or deploying to a real host. Remaining questions: precise wording of body-keyed rate-limit precedence and pending-session discard timing; used/expired credential retention remains a later deployment decision. Preserve existing API schemas, error codes and financial behavior. Joint integration and independent security acceptance remain required.

## Approved on 2026-11-26 — milestone 2A (donation lifecycle contract)

The owner approved all fifteen decisions of `contract/M2A-review.md`, each as the recommended option (A), at contract version 0.4.0 on branch `feature/m2a-donation-contract`. This accepts the design, not an implemented donation system; the write side is milestone 2B. The rules are in `contract/donation-lifecycle.md`; the acceptance scenarios in `contract/tests/donation-acceptance.md`.

| # | Topic | Approved decision |
|---|---|---|
| 1 | Guest tracking | A one-time tracking code shown once on the receipt; looked up by `POST /donations/status`; the status shows an amount, a case and a state, never a personal detail. |
| 2 | What the donor is told, with no email | Only on pages, in both languages (wording written and approved in 2B). Nothing is emailed; the initiative is not called a charity. |
| 3 | Optional contact field | Include an optional private `contact` field. The site never sends anything to it. |
| 4 | Provider eligibility | Recorded as an attestation at method activation (who checked, when, what); production refuses activation without it. |
| 5 | Methods at launch | Start with the one or two the owner already uses and can publish; the handles are supplied privately as server configuration, never committed. |
| 6 | Managing methods until M5 | The operator command on the server, like staff accounts; no network route in M2. |
| 7 | General fund on a real database | A one-time migration inserts it, empty. Name and description approved exactly as written in `contract/donation-lifecycle.md` section 10 (EN/FR), shipped in the migration unchanged. |
| 8 | Who reviews in M2 | Only the super administrator (`donations.confirm`), now returned by `GET /me`. |
| 9 | Guest public name | The donor's choice at report time is the consent; the reviewer may show less but never add a name; a name is never edited; it can be withdrawn later. |
| 10 | Confirm for a different case | Allowed, with a required note. The report keeps the donor's case; the confirmation records the real one. |
| 11 | Lifecycle transitions | `financial-terms.md` section 9 is confirmed (no longer a working proposal). |
| 12 | Screenshot limits | JPEG and PNG only, ≤ 5 MiB, ≤ 40 Mpx, one per gift, re-encoded and scaled to ≤ 2,400 px. No antivirus engine in M2. |
| 13 | "Other" until the contact form exists | A static page with the organisers' contact (wording written in 2B). |
| 14 | Rate-limit and brake numbers | The starting values in `donation-lifecycle.md` section 12, tunable, revisited after first use. |
| 15 | Retention | Screenshots: 30 days after a decision. Payer name, contact, payment reference, notes: 90 days after a rejection, 24 months after a confirmation. Amounts, cases, dates, ledger and audit: for ever. |

Keep the contract additive: no change to accepted M0/M1 behaviour, schemas or the identity order of checks. The site never processes payments. Four implementation notes for 2B are recorded in `contract/donation-lifecycle.md` (a lost evidence 204 spends the token; duplicate hints cannot match an erased payer name; a `reentryOf` staff entry carries the original's tracking code; the per-reference status limit keys on the reference, backstopped by the per-address limit).

## Approved on 2026-11-28 — milestone 2B (questions raised by the backend implementation)

| Topic | Approved decision |
|---|---|
| Private note on a correction | Required on both a reversal and a refund, as `contract/donation-lifecycle.md` 8.1 says. The request schemas say so since contract version 0.4.1; a request without it answers 400, field `note`, `required`. |
| Provider reference on a manual entry | A manual entry takes an optional `providerReference`, as `contract/donation-lifecycle.md` section 7 says; the request schema has it since contract version 0.4.2. It takes part in the rule of 6.3: one reference is recorded once per payment method among confirmed gifts, whether a gift was reported or entered. |
| "Other" way of giving | Shown on the giving page after the listed methods, and also when no method is active, now that the contact page exists (no form yet); it leads to the contact page, as `contract/donation-lifecycle.md` 2.3 says. No report and no request is involved. (Revised the same day: the first decision was not to show it until the contact form exists.) |
| Payment card numbers | The refusal (`card_number`) stays on every text field, reference fields included, although an all-numeric reference of 13 to 19 digits is refused about one time in ten. |

Accepted as implemented, with no change: the contract defines fifteen donation operations (four for giving, eleven for review); a re-entry is listed as the less visible of the original's listing and the one requested, under the name the donor agreed to show; a malformed tracking code answers 404 like a wrong one; migration V7; and the points the contract left open (`refundedOn` has the range of `receivedOn`, a staff entry is listed with the instant it was entered, a repeated staff request is answered with the gift as it is now, a brake writes one audit record an hour while it holds).

## Approved on 2026-11-28 — the team of the About page (contract 0.5.0)

The members shown on the About page come from the database and are managed in the browser by the super administrator. A member is a record of its own, not a user account; nothing links the two. Rules: `contract/team-members.md`. Review document with the options: `contract/TEAM-review.md`. Contract only so far; nothing is implemented.

| # | Topic | Approved decision |
|---|---|---|
| 1 | Who manages the team | A new permission, `team.manage`, held by the super administrator only. |
| 2 | Limits | At most 24 members. Name 2 to 80 characters; title 2 to 60 and short text 2 to 400 in each language; photo description 2 to 160 in each language. Photo as sent: JPEG or PNG, at most 5 MiB and 40 million pixels (the limits of payment evidence), at least 200 pixels on the shorter side. Stored re-encoded, scaled down to fit 800 by 800 pixels, never cropped, never as sent. |
| 3 | Languages | Both, from the moment a member is saved: the title in English and French; the short text and the photo's description in both languages or not at all. |
| 4 | Delete | A hard delete of the record and its photo. The audit log keeps the identifier, who deleted it and when, and the name it was published under if it ever was. |
| 5 | No members | `GET /team` answers 200 with an empty list; the page shows no team section. |
| 6 | Rate limits | The two existing staff counters (300 reads and 60 writes a minute per account, shared with donation review), 20 photo uploads an hour per account, at most two pictures decoded at once on the whole site. No limit of its own on the public read. |
| 7 | Changing a published member | Texts may be corrected while published, and a photo may be removed at any time. The photo of a published member is replaced in one request, without unpublishing: the upload carries the attestation for the new photo (header `X-Photo-Consent-Attested: true`; who attests and when are recorded by the server). Without it the upload is refused and nothing changes. With it, in one transaction, the new photo is stored, the old one is retired (its address answers 404 at once and is never reused), the new attestation replaces the old one, and the change is audited. No hidden or pending photo. An upload to a member that is not published needs no attestation. This is the owner's own choice, not the option recommended. |
| 8 | Minors | Members are adults; the attestation says so. No guardian's consent is recorded. |

A member is published only with a recorded attestation that the person agreed to appear, and with a separate one for the photo. Unpublishing or deleting removes the member and its photo from public reach at once, within the limits `contract/media-and-privacy.md` section 4 states for every public picture.

## Approved on 2026-11-29: text and JSON body rules

| Topic | Approved decision |
|---|---|
| Invisible characters in team member texts | Refused in the name, the title, the short text and the photo description: U+200B, U+FEFF, U+00AD, U+2060 to U+2064, U+180E, U+034F, U+115F, U+1160, U+3164, U+FFA0. Answered like the other characters of `contract/team-members.md` 1.3: 400, the field named, `invalid_format`, nothing repaired. ZWNJ, ZWJ and the variation selectors stay allowed. |
| A JSON body naming a key twice | Refused on every operation with a body (identity, donations, team): 400 `validation_error`, the key named, `invalid_value`; nothing is recorded and no idempotency key is used. Decided at step 7 of the order of checks, where the body is read; the steps and their order are unchanged. The "Request bodies" convention of `contract/openapi.yaml` says so. |
| Direction and invisible characters in a donor's names | `payerName` and `display.publicName` of a report refuse the same characters as the team's names (one list in the code, `shared/NameCharacters`): 400 `invalid_format` on the field as written, never repaired; a card number is still `card_number`. Other text fields of a report are unchanged, and names already stored stay as they are. `contract/donation-lifecycle.md` 3.3; scenario 2.10a. The contract version stays 0.5.0: no schema, field code or answer changes. |

## Approved on 2026-11-29: recent donors of all cases

| Topic | Approved decision |
|---|---|
| Recent donors on the home page | `GET /donors/recent`, a ninth public read (contract 0.6.0, `contract/media-and-privacy.md` 6.1): the union of the case donor lists over every case that is not a draft and the fund, newest confirmation first, `limit` 1 to 20 (default 12). Each item: the listing `id`, `name` (null when anonymous), `caseCode`, `caseTitle` in the response's language, `date`. No amount and no picture, the owner's default. One listing rule in the code for both reads (`LedgerRepository.LISTED`); a test compares this read with the union of the case lists after every kind of change. Minor version raised for a new operation; no existing schema, answer or order of checks changes. |


## Approved on 2026-11-30: milestone 3, donor accounts (scope)

The owner approved the scope of milestone 3 and asked for the contract first: no implementation until the contract is merged. Contract 0.7.0 on branch `contract/m3-donor-accounts`; rules in `contract/donor-accounts.md`; the questions, each with its recommendation, in `contract/M3A-review.md`. On 2026-11-30 the owner accepted every recommendation unchanged; the second table records them.

| Topic | Approved decision |
|---|---|
| My gifts | A signed-in donor reads the gifts linked to their account (`donations.read_own`), newest first, paginated, with state, amount, case, date, reference, corrections and what still stands. Never another account's gifts; never staff-private fields. |
| Claiming a guest gift | A signed-in donor links a guest gift by entering its tracking code. The code is the only proof: never a match by email or name (`contract/donation-lifecycle.md` 3.1). Only guest gifts; a gift already linked is refused without saying to whom; the same throttle family as tracking; an audit record; the tracking code keeps working afterwards. |
| Stay signed in | Donors only, an opt-in box at sign-in, with the lifetimes below. Staff sessions stay as today: a session cookie, no remember-me. Replaces "There is no remember me" in `contract/identity-and-security.md` 4.4 and changes the cookie table of 4.2. |
| Deleting an account | Donors only; staff cannot delete themselves. Needs the current password. Gifts stay counted in every public total and ledger, unlinked from any account; name, email and picture removed; what remains for audit is stated; the email can register again. |
| Profile pictures | For donors and staff: upload with the safe picture handling of payment screenshots and team photos (re-encoded, no metadata), a description for screen readers, and a consent to show it separate from being named (`contract/media-and-privacy.md` 6). Shown beside a named gift in a case's donor list; a staff member's beside case updates in milestone 4. |
| Kept | Same origin, CSRF on every `POST`, the `Accept-Language` rules, no session identifier in any log at any level, no password or hash sent to another service. |
| Completed cases | Already in the contract (`GET /cases?status=completed`); no change. The frontend builds that page now. |

Answers to the questions of `contract/M3A-review.md`, approved on 2026-11-30, each the recommended option:

| # | Topic | Approved decision |
|---|---|---|
| 1 | Sign-up in production | Stays closed until the site can prove who owns an email address (`contract/identity-and-security.md` 2.2). Milestone 3 is built and tested with sign-up open in development and test. |
| 2 | What a donor sees of their own gift | Only what the tracking page shows, plus the corrections and how the gift is listed (`contract/donor-accounts.md` 2). Never the payer name, contact, payment reference, public name, notes, staff identity or tracking code. |
| 3 | Stay signed in | 7 days idle, 30 days absolute, donors only. |
| 4 | Names on gifts when an account is deleted | `hideNameOnGifts` is a required yes/no chosen by the donor, with no default. |
| 5a | Pictures on the home page | No pictures on `GET /donors/recent` in this milestone. |
| 5b | Removing a donor's picture | The super administrator can remove one by naming the gift it is shown beside, with an audited reason: `POST /admin/donations/{donationId}/picture/delete`. |
| 5c | Picture limits | JPEG or PNG, at most 5 MiB and 40 million pixels, at least 128 pixels on the shorter side; stored scaled to fit 256 by 256, not cropped, without metadata; 10 uploads an hour per account. |
| Residual risk | A stolen tracking code | Someone holding another person's tracking code can claim a named gift and show their own picture beside it. Accepted; removal under 5b is the remedy. |


## Approved on 2026-11-30: email (scope)

The owner set the scope of the email milestone and asked for the contract first: no implementation until the contract is merged. Contract 0.8.0 on branch `contract/email`; rules in `contract/email.md`; the questions, each with its recommendation, in `contract/EMAIL-review.md`. On 2026-11-30 the owner answered them; the second and third tables record the answers, and the last section the currency plan they rest on.

| Topic | Scope |
|---|---|
| Sign-up | The email address is verified at donor sign-up; sign-up opens in production once email works. |
| Password reset | "Forgot your password" on sign-in sends a reset link. |
| Gift emails | To donors: confirmed, rejected, refunded or reversed. |
| Change of address | A person can change their email address. |
| Provider | Plain SMTP with STARTTLS on port 587, any provider; first Proton Mail (`smtp.protonmail.ch`, a token per custom-domain address). Host, port, username, token, From and Reply-To are configuration. The token is a production secret created by the owner at the production step: never in Git, logs or test output. Tests and the acceptance harness use a local mail catcher in a disposable container. |
| Sender | `info@apv.life`, Reply-To `info@apv.life`, display name the site name; SPF, DKIM and DMARC managed in Proton Mail. Domain and addresses in configuration. Links point to the configured public origin, never a host from the request. |
| Kept | No email address, link, token or body in any log at any level; the tracking code never in an email or a link; no account enumeration. |

Answers to the questions of `contract/EMAIL-review.md`, approved on 2026-11-30:

| # | Topic | Approved decision |
|---|---|---|
| 1 | Email off, opening sign-up | `emailAvailable` on the sign-in options; operations that only send email answer `email_unavailable`; sign-up is closed whenever email is off, in every profile; production refuses to start with sign-up open unless email is fully configured; start-up never tests the connection, the operator command `email-test` does. The `dev` and `test` profiles send to a local mail catcher by default. |
| 2 | What an email looks like | Designed HTML emails with a plain-text alternative carrying the same words, following the owner's design brief (below). Nothing loaded from outside the message; no tracking; one language per email. |
| 3 | Link lifetimes | Sign-up 24 hours, reset 30 minutes, change of address 24 hours; single use; only the newest works. |
| 4 | Sign-up | No account until the emailed link is used with the password chosen at sign-up; an address that has an account gets an email telling its owner; the same answer either way. |
| 5 | Staff password reset | Operator only; a staff address asking gets an email saying to contact the owner. |
| 6 | Gift emails | Account gifts once the address is proved, on by default; guests through a separate optional `updatesEmail`; confirmed, rejected, refunded, reversed; a 10-minute hold; `notifyDonor` on a rejection. Never the tracking code. |
| 7 | Guest opt-out | Stops every gift email to that address, for every gift, for good (keyed hash kept, never the address). |
| 8 | Changing the address | Every role, permission `account.change_email`, current password, link to the new address, every session ends, notice to the old address with the new one masked (`n•••@e•••.org`), no undo link. |
| 9 | Security notices | Password changed, password reset, address changed, account deleted. |
| 10 | Limits | As `contract/email.md` 9. |
| — | Gift reference in emails | Accepted: the reference (not the tracking code) is in gift emails. |
| — | Public origin | `https://www.apv.life` (configuration; every link uses it). |

Email design (owner's design brief, with the owner's decisions where it differed from the contract):

| Topic | Approved decision |
|---|---|
| Frame | One shared layout: off-white page, white container at most 600 px, the logo centred, a three-segment divider (blue, gold, green), optional status mark, navy heading, message, grey information panel, green button, secondary link, discreet notice, footer with the slogan SOLIDARITÉ · ENTRAIDE · IMPACT, the mission line and the contact line. Table layout, inline styles, readable at 320 px and with images blocked. |
| Colours | The logo's own (`#0f6e99`, `#f8a80f`, `#55a52a`, navy `#042747`) and the site's green `#087f5b`, over the brief's suggested values. |
| Logo | A PNG with a white background, attached inside the message and referenced by `Content-ID`; nothing loaded from `apv.life` or elsewhere, no `data:` URL. Supplied by the coordinator for the B phase. |
| Confirmed-gift email | The brief's wording, approved, in eight combinations (case or general fund, account or guest, English or French) from one template (`contract/email.md` 6.5). A confirmation, not a receipt: the not-tax-deductible notice; no PDF, no attachment to open; the tracking page is the lasting proof. |
| French | "Cas" and "Voir le cas", as the site and glossary; not "Dossier". |
| Footer links | Guest: "Stop gift emails to this address" / "Ne plus recevoir d'e-mails sur les dons" (the whole address, question 7). Account: "Manage email preferences" / "Gérer mes préférences de notification", to the account page. |
| Guest tracking | "Track this donation" goes to `/track`, where the guest enters the code from the receipt. |
| Language | The language the person used on the site: an account's locale, updated to the language of its last signed-in use; a guest gift's report page; a sign-up's page. |
| Amounts | The gift's own amount and currency, formatted per locale as the site formats money; no currency hard-coded. |
| Other emails | Rejected, refunded, reversed, sign-up, reset, address change and security notices are written in the same frame and marked for the owner's translation review (`contract/email.md` 16). |
| General fund | No case, family or goal in any fund email: the brief's general-fund wording for the confirmation, a "Fund: General fund" row and a link to the fund page in the others. |

## Planned: other currencies (owner decision of 2026-11-30)

Replaced by the decisions of 2026-12-03 below (milestone 6, contract 0.11.0).

| Topic | Decision |
|---|---|
| When | With the payment-screens milestone. Until then the financial contract stays USD-only (`contract/financial-terms.md`), unchanged. |
| Which | Other currencies, starting with XOF, and mobile money for donors in Niger. |
| What a gift keeps | The amount and the currency actually paid. |
| What it counts for | The super administrator records what the gift counts for in the case's goal currency, at a rate shown on the public record. |
| Emails | Already format the gift's own amount and currency per locale, with no currency hard-coded, so they need no rework then (`contract/email.md` 2.5). |

## Approved on 2026-11-30: sign-up redesign (contract 0.8.1)

After contract 0.8.0 was merged (PR #33), the owner redesigned sign-up. Contract 0.8.1 on branch `contract/email-signup`; the rules in `contract/email.md` 4, the list in `contract/EMAIL-review.md` 2B.

| Topic | Approved decision |
|---|---|
| Sign-up | `POST /auth/register` takes only the address and the language. Same answer, work and limits for every address. The pending sign-up holds no name and no password. |
| Checking the link | `POST /auth/verify-email/check` returns the address the link was sent to, or `credential_invalid`; it does not use the link, changes no session, and counts toward the link-use limit. The finishing page shows the address as verified, or says the link expired. |
| Finishing | `POST /auth/verify-email` with the token, a display name and a password (existing rules, blocked-password check included). The account is created verified and the person is signed in. |
| Dropped | The password chosen at sign-up and its five-attempt counter. Whoever holds the link chooses the password; pre-claiming stays impossible. Residual risk: a forwarded link, as for reset links. |
| Sign-up email | English approved: "Complete your APV registration" / "Welcome to APV", same frame, no opt-out link. French written, for review. |
| Review screen | `DonationDetail.updatesEmail`, optional, present only when set. |
| Health endpoint | None (no Actuator). `email-status` and the state-change log line cover it. |
| Dates in emails | `America/Chicago`. |

## Approved on 2026-12-01: the sign-up email's status mark

| Topic | Approved decision |
|---|---|
| Sign-up email mark | An envelope instead of the check mark, to match the owner's design: ✉ (U+2709) with U+FE0E (text presentation), in the site's green inside the same pale-green circle (`contract/email.md` 16.2). If a mail client draws it as a coloured emoji, the accepted fallback is a small inline envelope PNG by Content-ID with `alt=""`. Other emails keep their marks. |

## Approved on 2026-12-01: milestone 4, case administration (contract 0.9.0)

The owner's decisions on `contract/M4A-review.md`; the rules in `contract/case-administration.md`.

| Topic | Approved decision |
|---|---|
| Review | Administrators write and submit cases; only the super administrator approves (publishes) or sends back with a comment (`cases.review`). After publication, administrators post updates, pause, end the collection and mark delivered; only the super administrator changes what the public sees about the beneficiary. |
| Codes | Assigned by the server: `HELP-001` onward, growing past 999 to `HELP-999999`, never reused. |
| Languages | A draft needs one language; publishing needs both. Updates are public in one language; any administrator adds the other at any time. |
| Consent | Five scopes recorded with each attestation: story, name, pictures, pictures in emails, guardian. Narrowing takes effect at once; withdrawal is final. |
| Emails | New case (opt-in, off by default, offered when finishing sign-up); collection ended and help delivered to the case's donors; three staff review emails. Announcements at most a quarter of each hour and day; a daily limit beside the hourly one. |
| Handover picture | Taken only with the person's consent; in the "help delivered" email only with the pictures-in-emails consent. The owner keeps faces out when cash is shown. |
| Later | Disbursements, transfers and category management in milestone 5. Before launch, the owner asks Proton for the sending address's hourly and daily limits. |

## Approved on 2026-12-02: milestone 5, money out (contract 0.10.0)

The owner's decisions on `contract/M5A-review.md`; the rules in `contract/money-out.md`.

| Topic | Approved decision |
|---|---|
| Order of the remaining work | M5 money out; M6 payment-method screens and other currencies; M7 super administration (staff in the browser, categories, audit log, contact form). |
| Disbursements | Take effect when recorded, by the super administrator or an administrator with `can_disburse` (granted by the operator command until M7); the super administrators are emailed about an administrator's disbursement. |
| Confirmation | Nothing about money is recorded on the first press: a summary in words, a warning about a possible duplicate, then "Yes, record it"; an idempotency key records each action once. |
| Corrections | Only the super administrator corrects a disbursement; corrections stay visible in the public ledger. |
| Proof | Optional, private, handled like payment evidence; never public. |
| Transfers | The super administrator's, with a public reason; surplus above a goal is shown and never moved automatically. |
| Emails | "Help delivered" shows the amount handed over; no new donor email. |
| French wording | Reviewed once, for everything, as the last step before production (owner, 2026-12-02). |

## Approved on 2026-12-03: milestone 6, currencies (contract 0.11.0)

The owner's decisions of 2026-12-03; the rules in `contract/currencies.md`, the design choices D1 to D16, accepted with the merge, in `contract/M6A-review.md`.

| Topic | Approved decision |
|---|---|
| Order of the remaining work | M6 currencies; M7 super administration, now with the payment-method screens. |
| Kept currency | Case money is kept in F CFA; administrators always enter case amounts in F CFA. |
| Donors | Pay in USD, F CFA or EUR. A gift keeps the amount and currency paid, and what it counted for in F CFA at the rate of its confirmation. |
| Rates | Set by the super administrator; the euro's is in practice fixed (655.957). |
| Visitors | See case amounts in their own currency, defaulted from the browser's settings, switchable next to the language; no lookup of the visitor's address. |
| Rounding | Converted amounts to the nearest whole unit (82.46 → 82, 82.50 → 83). What a donor paid is shown exactly. |
| When | Before launch. |
| Recipient details (M7) | Changing them asks for the password and an authenticator code again, emails every super administrator, is audited and takes effect at once. |
| Money out | Recorded in F CFA: the amount handed over in local money. |
| Case goals | 1 to 100,000,000 F CFA (about $167,000), kept by the owner. |

## Approved on 2026-12-03: FCFA and "Your gifts" (contract 0.11.1)

The owner's decisions after the independent review of milestone 6 (finding F3); the rules in `contract/currencies.md` 1 and 8.

| Topic | Approved decision |
|---|---|
| Spelling | The currency is written FCFA, in one word, after the number, in every language: `49,476 FCFA`, `49 476 FCFA`. |
| "Your gifts" in case emails | What the recipient paid that still stands, in each currency they paid in, then the FCFA it counts for in brackets: "$62.46 (37,476 FCFA)". |

## Approved on 2026-12-04: milestone 7, super administration (contract 0.12.0)

The owner's answers to the M7A questions (all recommendations), with M6A question 3 of 2026-12-03; the rules in `contract/super-administration.md`, the design choices in `contract/M7A-review.md`.

| Topic | Approved decision |
|---|---|
| Split | M7: payment methods and staff in the browser. M8: categories, the audit log, the contact form. |
| Protection | Every change to payment methods or staff re-checks the password and a fresh authenticator code, once per change, no time window; deactivating and disabling included; reading needs none. Each change is emailed to every super administrator, audited, and takes effect at once. |
| A new administrator | The super administrator enters the address; the activation link is shown once on their screen and passed on in person or by a known phone number, never emailed. |
| Lost password or authenticator | In the browser the same way: the identity check recorded, the link shown once, never emailed. |
| Super administrators | Stay with the operator commands; the browser manages administrators only. |
| Email off | The browser changes are refused (403 `email_unavailable`) while the server does not send email, since their emails are how an unexpected change is noticed; reading still works and the operator commands stay the fallback (design choice D16, accepted with D1 to D15). |

## Approved on 2026-12-04: one text rule for display names and identity checks (contract 0.12.1)

After the milestone 7 review (F1: a NUL in either field answered 500; N1: the API accepted control characters that the screens refuse, and a line break split lines in the plain-text emails).

| Topic | Approved decision |
|---|---|
| Display name and identity check | No white space at either end and no control character, a line break and a tab included, nor the line and paragraph separators U+2028 and U+2029; otherwise 400 `invalid_format` on the field, never repaired. Wherever they are accepted: sign-up, adding an administrator, a reset, a recovery and the operator commands. |
| The operator commands (backend review R1) | Like the screens, they trim the spaces at either end of what is typed; a value that still breaks the rule is refused with a message and nothing changes. |
| Payment-method names | The contract now states the checks built since 0.12.0: Unicode NFC, and a name that is a payment card number refused with `card_number` (DL 3.3). |
| The operator's definition file | A recipient label or value with a line break or another control character is refused, as through the screens. |

## Approved on 2026-12-05: site administration (milestone 8, contract 0.13.0)

The owner accepted every recommendation of the M8A questions. Messages of support and recurring giving are dropped for now; search stays as built. The owner also accepted the design choices D1 to D17 of `contract/M8A-review.md` the same day.

| Topic | Approved decision |
|---|---|
| Scope | One milestone: categories, the audit log, the contact form, and the milestone 7 open items. |
| Categories | A new permission, `categories.manage`, for the super administrator only; no re-check; every change audited; no email. Add (identifier typed once), change the names, reorder, deactivate and reactivate; never delete. |
| The audit log | `/admin/audit`: every event, newest first, 50 a page, filters by time, kind, person and outcome; reading needs the permission only; no export. Client addresses only when one event is opened. Each search is itself recorded (the filters, not the results). Events kept for good, to revisit before launch. |
| The contact form | Anyone, on the contact page beside the address: name, an address to answer to, topic, optional gift reference, message; no attachment; card numbers refused; "Other" opens it. Stored and read on `/admin/messages`; also emailed to info@apv.life with the sender as Reply-To; nothing ever emailed to the sender. 3 an hour and 10 a day per client address, 100 a day for the site (replaced below), a hidden field, no CAPTCHA. Deleted after 12 months, sooner by a super administrator, audited without the text. |
| Milestone 7 open items | Recipient values keep refusing card numbers, now written down with NFC. Staff display names, identity checks, payment-method names, category labels and the contact name refuse invisible and direction characters, as payer and public names do; stored values unchanged. Recipient fields, instructions and the attestation show their own error. |

After the backend review of the contract (same day), the owner chose:

| Topic | Approved decision |
|---|---|
| Contact form limits | Per client address 3 an hour and 10 a day (the UTC day); for the whole site 20 messages in the last 60 minutes, so the form closes for at most an hour (replaces 100 a day). |
| Who acted, in the audit log | Recorded correctly from contract 0.13.0: a visitor who is not signed in and a scheduled task are shown as the system, and the account an attempt concerns is its target. |
| Recipient labels and values | Also refuse invisible and direction characters, on the screen and in the operator's definition file. |
| Opening one audit event | Recorded, without the client address it shows. |
| Whose event was opened | Recording the opening of one audit event also names the account that event was about, so a search for that person shows who saw their address. |

The owner also confirmed the design choices refined by the backend review and its re-check (who acted is defined by what each request proved; a signed audit cursor tied to the account; the contact message rules for long numbers and tracking codes).

## Decided on 2026-12-06: after the milestone 8 review

| Topic | Decision |
|---|---|
| Card numbers and tracking codes in the contact form (F2) | Kept as written: found with a single space or dash between digits (card numbers) or groups (tracking codes); no-break spaces, double spaces and " - " do not join them. |
| White space at either end (F4) | Every Unicode white space is refused at either end of a text, the no-break spaces U+00A0, U+2007 and U+202F included; values already stored are not changed. Labels differing only by ZWNJ or ZWJ stay possible. |

## Decided on 2026-12-07: email addresses (contract 0.13.1)

| Topic | Decision |
|---|---|
| Address rule (P1 of the M8 cleanup check) | Tightened: only an address mail can be sent to. Before the "@" a dot-atom of at most 64 characters (no dot first, last or two in a row); after it a domain name whose last label is not all digits; no quoted part, address literal or display name. Wherever an address is accepted, the two operator commands that create an account included; otherwise 400 `invalid_format` on the field (`too_short` or `too_long` for the length, as before). One list of addresses to accept and refuse (`contract/tests/email-addresses.json`) is tested by the contract, the backend and the frontend, and every accepted address must be one the mail library can send to, or use as a Reply-To. Addresses already stored are not changed. |

## Decided on 2026-12-07: the email address check (contract 0.13.2)

| Topic | Decision |
|---|---|
| Reviewer's check of 0.13.1 | The rule held at every place. Its findings F1 to F7 (the screens and one server length count) are fixed before the PRs. |
| A domain outside ASCII on the screens (F3) | Refused. The screens read the address exactly as typed, so a browser that turns "bücher" into "xn--bcher-kva" no longer sends it. Nor do Unicode normalization or a length limit that cuts a paste change it. The browser's own address check is off, so every refusal is the site's. |
| Length (F7) | Counted in Unicode code points at every place, as JSON Schema's `minLength` and `maxLength` do. |
| An empty address | `required` where the address is required; `too_short` where it is optional (a gift's address for updates, the audit log's person filter). |
