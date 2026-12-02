# Case administration acceptance tests

The tests the milestone 4B implementation must pass before it is accepted. Each is an observable behaviour, so the backend implements it against real PostgreSQL and the browser suite repeats the marked ones end to end. It mirrors `team-acceptance.md`; the rules are in `../case-administration.md` ("CA"). Nothing here is implemented yet.

Where they run:

- **API**: the whole application over HTTP against real PostgreSQL (Testcontainers), with a cookie jar per simulated browser.
- **Browser**: a real browser driving the real frontend against the real backend. Marked **B**.
- **Mail**: a local mail catcher with STARTTLS, as in `email-acceptance.md`. Marked **M**.

"An administrator" is a fully signed-in account with the role `admin`; "the owner" a fully signed-in super administrator; "a donor" a fully signed-in donor. "Same answer" means the same status and body apart from `requestId`. Every name, picture and text is fictional and generated. These tests rest on the decisions of `../M4A-review.md`, approved on 2026-12-01.

## 1. Drafts and codes

| # | Test | Expected | B |
|---|---|---|---|
| 1.1 | An administrator creates a draft with an English title and story only | 201, code `HELP-NNN`, status `draft`; not in `GET /cases`; `GET /cases/{code}` 404 | B |
| 1.2 | Create with a property `code`, `status`, `publishedAt`, `featuredRank` or `consent` | 400 `unknown_field`; nothing created | |
| 1.3 | Two creates sent at the same moment | Two drafts with two different codes | |
| 1.4 | The highest code is `HELP-999`; create | `HELP-1000` (decision 3) | |
| 1.5 | Delete a draft, create another | The deleted number is not reused | |
| 1.6 | Create a draft with neither language's title | 400, `title` `required` (decision 7) | |
| 1.7 | Title of 3 and 91, summary of 19 and 201, story of 49 and 6,001 characters | 400 `too_short` / `too_long` on the field (decision 6) | |
| 1.8 | A story with `\r`, with two blank lines in a row, with U+202E; a title with a line break | 400 `invalid_format` on the field | |
| 1.9 | Delete a draft | 200; it, its pictures and private record are gone; the audit has the code, no text | B |
| 1.10 | Delete a published case; a case in review | 409 `case_state_conflict` | |
| 1.11 | A donor and a signed-out visitor call `POST /admin/cases` | 403 `forbidden`; 401 | |

## 2. Review, publication and consent

| # | Test | Expected | B |
|---|---|---|---|
| 2.1 | The author submits a draft with English only | `in_review`; not public; one "waiting for review" email to each super administrator | B |
| 2.2 | The author edits a case in review; another administrator edits the author's draft; another administrator edits a case in review; another administrator sends a malformed body for the author's draft | 403 `forbidden`; 403; 403; 400 (step 7 before step 8) | |
| 2.2b | A case in review: `GET /cases/{code}`, a gift report naming it, its pictures' addresses, the directory and its count, the category list, recent donors | 404 `case_not_found`; 400 on `caseCode`, the same answer as for an unknown code (DL 3.3); 404; absent; not counted; not counted; absent | |
| 2.2c | The author withdraws the submission; the owner sends back a case | Both `draft` again (the schema allows `in_review` → `draft`); a published case can never return to `draft` or `in_review` | |
| 2.3 | An administrator calls `/approve` or `/send-back` | 403 `forbidden` (decision 1) | |
| 2.4 | The owner sends it back with a comment | `draft`; the comment shown to the author; "sent back" email with the comment; the comment in no public answer and no audit detail | B |
| 2.5 | The owner adds the French texts to a case in review and approves without a consent record | 409 `case_consent_missing` | |
| 2.6 | Approve a case missing the French summary and a picture description | 409 `case_incomplete`, both fields named; still in review | |
| 2.7 | Consent with `story` only; approve with a non-empty public name | 409 `case_consent_missing`, field `publicName` | |
| 2.8 | Consent `story`, `name`, `pictures`; approve | 200, `active`; in `GET /cases`; pictures served; `publishedAt` set; "approved and published" email to the author; new-case email queued | B |
| 2.9 | The same with consent without `pictures` | Published; no picture has a public address; `photoUrl` null | |
| 2.10 | Consent with `picturesInEmails` but not `pictures`; `consentGivenOn` tomorrow; a body naming the attesting account | 400; 400; 400 `unknown_field` | |
| 2.11 | Two approvals at the same moment | One 200, one 409; one new-case email, one author email | |
| 2.12 | The owner submits and approves their own case | Published; no staff email to the owner about it | |
| 2.13 | An administrator edits the story of a published case; widens its consent; narrows it | 403; 403; 200 | |
| 2.14 | Narrow consent on a published case: remove `pictures` | Every picture of the case and its updates 404 from the next request; tokens retired | B |
| 2.15 | The owner widens it again | Pictures public again at new addresses | |
| 2.16 | Remove `name` while the public name is shown | 409 until the public name is cleared | |
| 2.16b | An attestation with `story: false` on a published case; on a draft | 409 `case_state_conflict`; 200, and approval is refused until it changes | |
| 2.17 | Every attestation is kept | The history lists each with its scopes, day, actor, instant | |
| 2.18 | The consent form | Five statements in full, each with its own unticked box, every time it opens | B |
| 2.19 | Public answers of a published case | No real name, contact, note, consent field or review comment anywhere; valid against the closed public schemas | |

## 3. After publication

| # | Test | Expected | B |
|---|---|---|---|
| 3.1 | Edit the story of a published case | Public from the next request; audit has the field name, not the text | |
| 3.2 | Edit removing the French title of a published case | 409 `case_incomplete` | |
| 3.3 | Lower the goal to `received` | `funded`; raise it above, `active` (FT 9) | |
| 3.4 | Set a deadline in the past | 400 | |
| 3.5 | Pause, then a report for the case; resume | 409 on the report (DL); after resume, accepted; no email either way | |
| 3.6 | End the collection on a funded case | `acceptingDonations` false for good; `collectionEndedAt` set; goal-reached email queued | B |
| 3.7 | The deadline cutoff passes on an active case | `acceptingDonations` false from the cutoff; within 5 minutes the sweep records `collectionEndedAt`, clears the featured rank and queues the "ended" email | M |
| 3.8 | Mark delivered without ending first | `delivered`; collection ended; no "collection ended" email; "help delivered" queued | |
| 3.9 | Mark delivered with a handover text, picture and its descriptions | One update posted with both; the picture public (consent with `pictures`); email queued. `useHandoverPhoto: true` without `handoverPhotoAlt`, or with `handoverText: null`: 400 | B |
| 3.10 | `delivered` cents after marking delivered | Unchanged (decision 2) | |
| 3.11 | Close a delivered case; close an active case that received nothing and whose collection ended | Both `closed`; no email | |
| 3.12 | Reopen a closed case with `reopenCollection: true` and a future deadline | `active` or `funded`; accepting gifts; no email | |
| 3.13 | End the collection again after reopening | No second "collection ended" email to anyone who had one | M |
| 3.14 | Withdraw a published case with updates and pictures | Neutral notice in both languages; totals and ledger unchanged; every picture 404; update texts replaced; private record erased, consent history kept; queued case emails abandoned; leaves the featured list | B |
| 3.14b | After withdrawal: search the directory for the old title and the old public name; a donor's gift list; recent donors; a gift email that was waiting | No result; the notice as the title; the notice; abandoned and queued again with the notice as the case title | |
| 3.15 | Edit, submit, approve or delete a withdrawn case | 409 `case_state_conflict` | |
| 3.16 | An administrator withdraws a published case | 200: taking content down does not wait for review | |

## 4. Pictures

| # | Test | Expected | B |
|---|---|---|---|
| 4.1 | Upload a cover 399 pixels on the short side; 6 MiB; a GIF; a PDF named `.jpg` | 400 `case_photo_invalid`; 413; 415; 400 | |
| 4.2 | Upload a JPEG with GPS metadata and an orientation | Stored re-encoded, oriented, no metadata; display fits 1600, thumbnail 480 | |
| 4.3 | A ninth gallery picture | 409 `case_photo_limit` | |
| 4.4 | Replace a public gallery picture | Old address 404, new one served; order and description kept | |
| 4.5 | Upload a new gallery picture to a published case whose consent has `pictures` | 200; stored, not public (`public: false`); public from the next request after both descriptions are set; a replacement of a described picture is public at once | |
| 4.6 | Set the gallery order with a duplicate; with a stale list | 400; 409 `case_state_conflict` | |
| 4.7 | The staff route for a draft's picture | Served with the headers of TM 6.5 to `cases.manage`; 403 to a donor | |
| 4.8 | Three uploads at the same moment with the decoder busy | 503 with `Retry-After` for those over the brake | |
| 4.9 | Narrow `pictures` away, then widen it again | Every token retired and recorded; new tokens issued, never an old one again | |
| 4.10 | Upload a handover picture, delete it; upload one and leave it 25 hours | Removed; discarded by the housekeeping, never public | |
| 4.12 | Another administrator sets the French description of an update picture three days after posting | 200 (any holder of `cases.manage`) | |
| 4.13 | The server stops between removing a picture and deleting its file | The file is deleted after restart (the discard list) | |
| 4.11 | An imported case from before 0.9.0 | Imported attestation (`attestedBy: null`), null author; its pictures still public | |

## 5. Updates

| # | Test | Expected | B |
|---|---|---|---|
| 5.1 | An administrator posts an update in French only | Public at once; `textLanguage: fr` for an English reader | B |
| 5.2 | The author edits it after 23 hours, then after 25 | 200; 409 `case_update_locked` | |
| 5.3 | Another administrator adds the English text after 3 days | 200; both languages public; the author's language unchanged | B |
| 5.4 | Another administrator edits the author's text (not a translation) | 403 | |
| 5.5 | Remove an update with a picture | Gone from public reads; picture 404; audit without the text | |
| 5.6 | The author's picture | Shown only when their account allows it (DA 6) | |
| 5.7 | Post on a draft; on a withdrawn case | 409 `case_state_conflict` | |

## 6. Featured and the fund

| # | Test | Expected | B |
|---|---|---|---|
| 6.1 | Set four featured cases | Ranks 1 to 4; every other case's rank null; the home page shows them in order | B |
| 6.2 | Five codes; a draft; a paused case | 400; 409; 409 | |
| 6.3 | Pause the second featured case | It leaves the list; the others move up | |
| 6.4 | An administrator calls `/admin/fund` | 403 (decision 10) | |
| 6.5 | The owner edits the fund's French story | Public at once; no picture, goal or status field accepted | B |

## 7. Emails

| # | Test | Expected | M |
|---|---|---|---|
| 7.1 | A new account finishing sign-up without ticking the box; one ticking it | `newCaseEmails: false`; `true` (decision 13, opt-in) | B |
| 7.2 | Approve a case; 30 minutes later | One new-case email to each proved, enabled account that turned the switch on; none to an account that did not; none to a guest address | M |
| 7.3 | Withdraw within the 30 minutes | Nothing sent | M |
| 7.4 | The new-case email | Sender, `Reply-To`, inline logo, no remote image, `List-Unsubscribe` `{origin}/account`; category, code, title, summary, goal, deadline; no amount received, no story, no payment detail; the safety line | M |
| 7.5 | Consent with `picturesInEmails` | The cover attached inline with its description; without the scope, no picture | M |
| 7.6 | Narrow the consent after the email is queued | The queued email with a picture is abandoned | M |
| 7.7 | End a collection with the goal reached; donors: two accounts (one with gift emails off), a guest with `updatesEmail`, a suppressed guest, a guest without address, a wholly refunded gift | Email to the account with gift emails on and to the first guest only; "goal reached" version; own amounts right | M |
| 7.8 | A person who gave three times, once as a guest with the same address | One email, the account's, with the sum of the standing gifts | M |
| 7.9 | Mark delivered with a handover picture and `picturesInEmails` | Help-delivered email with the update's text and the picture inline; without the scope, no picture | M |
| 7.10 | A burst of 500 new-case emails with sign-ups and a reset waiting | The reset goes first; classes 3 and 4 together never take more than half of the hour | |
| 7.11 | `apv.email.max-per-day` 20 with 30 emails of every class due | At most 20 handed over in 24 hours; at most 10 of classes 3 and 4; security and gift first | |
| 7.12 | Staff review emails | Sent whatever the staff member's switches; no story, private record or consent detail; class 2 | M |
| 7.13 | Logs and audit while sending case emails | No address, no story, no private detail; audit has kind and recipient count | |
| 7.14 | The account page | The switch "Email me when a new case is published", off unless turned on; a change applies to the next new-case email | B |
| 7.15 | An account with gift emails off, and a guest gift given with the same address | Nothing to that address | M |
| 7.16 | A collection-ended email abandoned because the collection reopened within the hold; then the collection ends again | The person gets one "collection ended" email: only an accepted send counts | M |
| 7.17 | A donor changes their account address between the two donor emails | Still "once per case and person": one of each kind | M |
| 7.18 | `apv.email.max-per-hour` 8: an announcement to 50 subscribers, then a sign-up | The sign-up email goes out within the hour; class 4 never takes more than 2 in an hour (H5) | |
| 7.19 | A new-case email waiting 4 days because of the pace | Still sent; only after 14 days is a class 4 row abandoned | |
| 7.20 | Approve a case, then withdraw it after the hold ended but before every row was sent | Rows not yet handed over are abandoned | M |
| 7.21 | End a collection; after the hold, while its rows wait in the pace, reopen it, then end it again | No "collection ended" email goes out while the collection is open; each donor gets exactly one | M |
| 7.22 | A new-case backlog and a "help delivered" email waiting | The donor email goes first within class 4; `email-status` warns when the backlog exceeds 14 days at the limits | |
| 7.24 | Submit, send back, submit again | Two "waiting for review" emails and one "sent back"; a second send-back sends a second "sent back" | M |
| 7.25 | A collection ends, reopens and ends again with a different outcome while the first email waits | The first row is abandoned; donors get one email, the latest ending's version and amounts | M |
| 7.26 | An administrator sets in one `/pictures/alt` request an update picture's description and a published case's cover description | 403; nothing changes | |
| 7.23 | Withdraw a case with a gift email waiting | Found by its case; queued again with the notice title, subject to the per-address gift limit | M |

## 8. Permissions, order of checks and privacy

| # | Test | Expected | B |
|---|---|---|---|
| 8.1 | Every `/admin/cases` operation without a session; as a donor; in a pending staff state | 401; 403; 401 with the state's code, before the code is looked at | |
| 8.2 | An unknown code as an administrator | 404 `case_not_found` | |
| 8.3 | Every `POST` without the CSRF token | 403 `csrf_invalid` | |
| 8.4 | Every answer | `Cache-Control: no-store`, no `ETag` | |
| 8.5 | An administrator demoted while publishing | The publish committed before, or refused | |
| 8.6 | `GET /me` of an administrator, of the owner | Includes `cases.manage` and `case_updates.post`; `cases.review` and `fund.manage` for the owner only | |
| 8.7 | Logs at TRACE during the whole journey | No private record field, no consent detail beyond the audit, no story text | |
| 8.8 | Screens in English and French, both themes, phone width, keyboard only | No overflow, contrast at least 4.5:1, focus visible, errors tied to their fields | B |
