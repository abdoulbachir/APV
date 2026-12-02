# Case administration contract

Rules behind the case administration endpoints of `openapi.yaml` (version 0.9.0): how staff create, publish and look after cases, their pictures, their private details and consent, their updates, the featured cases and the general fund's text, and the three emails about cases. The frontend and the backend each implement against this document in milestone 4B. Nothing here is implemented yet.

Status: **accepted.** The owner approved the scope and the sixteen decisions of `M4A-review.md` on 2026-12-01: every recommendation, with answers of their own on four (decision 1: administrators submit cases and the super administrator reviews them, the premise of the site; decision 7: a draft needs at least one language and the owner adds the other when reviewing it; decision 13: new-case emails are opt-in, because the mail provider allows bulk email only to people who agreed; decision 15: two emails, "collection ended" and "help delivered", the second carrying the handover picture) and two additions (a separate consent for pictures in emails; emails to staff about their submitted cases).

Rule labels:

- **[Approved]** decided by the owner, or a rule of an accepted contract (`financial-terms.md`, `media-and-privacy.md`, `identity-and-security.md`, `donation-lifecycle.md`, `email.md`, `docs/decisions.md`). Restated here, not changed.
- **[Approved, decision N]** owner decision N of `M4A-review.md`, approved on 2026-12-01.
- **[M4 design]** technical design accepted with this contract, to be implemented and verified in milestone 4B.

"FT" is `financial-terms.md`. "I&S" is `identity-and-security.md`. "DL" is `donation-lifecycle.md`. "M&P" is `media-and-privacy.md`. "TM" is `team-members.md`. "E" is `email.md`. "DA" is `donor-accounts.md`.

Additive: the public `Case` gains an optional short summary, the email preferences an optional switch, and sign-up's finishing request an optional box. No accepted answer changes meaning.

## 1. What this adds

| Area | What | Section |
|---|---|---|
| Cases | List (drafts included), create a draft, edit, submit for review, approve (publish) or send back, pause and resume gifts, end the collection, mark delivered, close, reopen, withdraw from view, delete a draft | 3 to 6 |
| Consent and private details | The beneficiary's private record and the consent attestation, with its five scopes | 7 |
| Pictures | Cover, gallery and update pictures: upload, replace, describe, order, remove | 8 |
| Updates | Post, edit, add the other language, remove; the handover picture | 9 |
| Featured cases | The ordered list on the home page | 10 |
| General fund | Its title, summary and story | 11 |
| Emails | New case (opt-in), collection ended, help delivered; three emails to staff about review; a daily sending limit | 12 |

**Not in this version** (milestone 5): disbursements and transfers and their reversals, so `delivered` cents stay what the ledger already says **[Approved, decision 2]**; category management **[Approved, decision 12]**; staff invitations and permissions; the contact form; reading the audit log; other currencies.

## 2. A case's fields

### 2.1 Fields and limits

**[Approved, decision 6]** limits; **[Approved, decision 7]** languages.

| Field | Rule | Needed to publish |
|---|---|---|
| Code | Assigned by the server (section 3). Never changes. | Always present |
| Category | An active category of `GET /site`. A case keeps an inactive one it already has until it is changed. | Yes |
| Title | English and French, 4 to 90 characters each | Both languages |
| Summary **[new]** | English and French, 20 to 200 characters each, one paragraph. What a card and an email show. | Both languages |
| Story | English and French, 50 to 6,000 characters each; paragraphs separated by one blank line | Both languages |
| Public name | 2 to 60 characters, never translated, or empty | Allowed only with the name consent (7.2); empty otherwise |
| Goal | 1 to 100,000,000 cents, or none | No |
| Deadline | A calendar day, or none. Its zone is the organisation's at the moment it is set (FT 10). Not in the past when set. | No |
| Cover picture | One, with its description in both languages | No; shown only with the picture consent |
| Gallery | At most 8 pictures, each with its description in both languages | No; shown only with the picture consent |
| Private record | Section 7 | The consent attestation, with the story scope |

**A draft needs one language.** Creating or editing a draft needs a title and a story in at least one of the two languages; each field may be missing in the other. Publishing is refused, 409 `case_incomplete` naming each missing field, until title, summary and story are complete in both, and every picture shown has its description in both. The owner fills the second language when reviewing the draft. **[Approved, decision 7]**

**A published case** stays complete: an edit that would leave a field of a published case in one language only is refused, 409 `case_incomplete`.

### 2.2 Text rules

**[M4 design]** The text rules of TM 1.3, unchanged, for the title, summary, public name and picture descriptions: Unicode NFC, no leading or trailing white space, no payment card number (DL 3.3), no control character, no character that changes direction or shows as nothing. The story and an update's text follow the same rules except that they may contain line breaks: `\n` only, at most one blank line in a row; `\r` is refused. Markup is stored as typed and always shown as text (section 17).

## 3. The case code

**[Approved, decision 3]** The server assigns the code when the draft is created: `HELP-` and a number written with at least three digits, `HELP-001`, …, `HELP-999`, `HELP-1000`, up to `HELP-999999`, the approved format (`^[A-Z]{2,8}(-[0-9]{1,6})?$`). The number is one more than the highest ever assigned, including codes of deleted drafts and the codes already in the database. A number is never reused. `FUND` is never assigned.

- A code is never typed and cannot be sent: a body naming one is refused (`unknown_field`).
- Two drafts created at once get two numbers. A number may be skipped (a creation that rolled back); nothing depends on there being no gap.
- The code is public only once the case is published. A draft is reached by its code in the staff routes only.

## 4. Drafts

### 4.1 Create, edit

- `POST /admin/cases` with the case's texts, category, public name, goal and deadline. 201 with the draft and its code; the session's account is its **author**. **[M4 design]**
- A draft is edited by its author, or by the super administrator. Another administrator reads it but does not change it (403).
- `POST /admin/cases/{code}` replaces the same fields. It changes no picture, no consent, no state.
- No `Idempotency-Key`: a create sent twice makes two drafts, visible to staff only; one is deleted.
- Nothing about a draft is public: no route, no picture address, no total, no email.

### 4.2 Delete

**[Approved, decision 11]** `POST /admin/cases/{code}/delete` removes a draft with its pictures, private record and consent: its author, or the super administrator. Not while it is in review (409). A case that was ever published cannot be deleted: 409 `case_state_conflict` (FT 7). The audit keeps that the draft existed, its code, who deleted it and when; no text of it.

## 5. Review and publication

### 5.1 Who

**[Approved, decision 1 as answered by the owner]** Administrators write and submit cases; **only the super administrator publishes**, after reviewing. This is the premise of the site. A new permission, `cases.review`, is held by the super administrator only. Every step is audited (section 15).

### 5.2 The review states

| State | Who changes it | To |
|---|---|---|
| `draft` | The author: `POST /admin/cases/{code}/submit` | `in_review` |
| `in_review` | The super administrator: `/approve` | `active` (published) |
| `in_review` | The super administrator: `/send-back` with a comment | `draft`, with the comment shown to the author |
| `in_review` | The author: `/withdraw-submission` | `draft` |

`in_review` is a staff-only state, like `draft`: no public route, picture address, total or email exists for it. The super administrator may edit a case in review (this is where the second language is added, decision 7); the author may not until it comes back. The super administrator may also create, submit and approve a case of their own.

### 5.3 Submitting

`POST /admin/cases/{code}/submit`, body `{}`, by the author. It needs nothing complete: the review is where gaps are filled. A case already in review, or published: 409 `case_state_conflict`. The "case waiting for review" email is queued to the super administrators (12.8).

### 5.4 Sending back

`POST /admin/cases/{code}/send-back` with `{ "comment" }`, 10 to 2,000 characters, the text rules of 2.2. The case returns to `draft`; the comment is kept with it (the latest one shown in the staff screens, all of them in its history) and is in the "sent back" email to the author (12.8). The comment is staff-only: never public.

### 5.5 Approving

`POST /admin/cases/{code}/approve`, body `{}`, by the super administrator, on a case `in_review`. In one transaction:

1. checks the case is complete (2.1) and its consent record covers what will be shown (7.3): otherwise 409 `case_incomplete` or `case_consent_missing`, with every missing item named in `fields`;
2. sets the status `active`, `publishedAt` to now, `acceptingDonations` from the rules of FT 9;
3. gives each picture that the consent covers a public token (M&P 1);
4. queues the new-case email (12.2) and the "approved and published" email to the author (12.8);
5. writes the audit record.

From the next request the case is in `GET /cases`, its page and its pictures answer. Two approvals at once: one succeeds, the other 409.

### 5.6 What the screen says first

Before approving, the screen shows, in full, what publishing cannot undo (M&P 4): copies of the page and the pictures that others saved stay where they are; a new-case email, once sent, cannot be recalled.

## 6. After publication

### 6.1 Editing

**[Approved, decisions 1 and 4]** Title, summary, story, public name, category, pictures and their descriptions, goal and deadline of a published case are changed **by the super administrator only** (`cases.review`); administrators ask them for it. The featured place follows section 10. Each change is audited with the field names, and for the goal and deadline the old and new values (texts are recorded as "changed", never copied). The code and the kind never change.

- **Goal.** Raising it above `received` makes a `funded` case `active`; lowering it to `received` or below makes an `active` case `funded` (FT 9). Removing it makes a `funded` case `active`.
- **Deadline.** Set, moved or removed; set or moved only to today or later in the organisation's zone. A new deadline takes the organisation's zone at that moment (FT 10). Moving it to the future on a case whose collection ended because the deadline passed does not reopen gifts by itself: see 6.3.
- **Public name.** Changing it needs the name consent (7.2).

### 6.2 Pausing and resuming gifts

`POST /admin/cases/{code}/pause` and `/resume`. A pause stops new reports for the case at once (`acceptingDonations: false`), for a reason of the staff's own; it sends no email and is meant to be temporary. Reports already made stay as they are and can be confirmed. **[Approved]** (FT 9: the administrator can pause gifts.)

### 6.3 The collection ends

**[Approved, decision 15]** The collection of a case ends, for good, the first time one of these happens:

| Event | How |
|---|---|
| The deadline's cutoff passes (FT 10) | By itself, at `deadlineEndsAt` |
| Staff end the collection | `POST /admin/cases/{code}/end-collection`. The usual way when the goal is reached: a funded case otherwise keeps accepting gifts (docs/decisions.md). |
| The case is marked delivered | 6.4, without a "collection ended" email (12.3) |

From then `acceptingDonations` is false and stays false. The case records `collectionEndedAt` and whether the goal was reached at that instant. A pause in force at that moment no longer matters. The "collection ended" email is queued (12.3).

**Reopening a collection** is part of reopening the case (6.5) and needs its deadline, if any, to be in the future. It sends no email; a later end sends no second "collection ended" email to a person who already had one for this case.

### 6.4 Marked delivered

**[Approved]** (FT 9) `POST /admin/cases/{code}/deliver` moves an `active` or `funded` case to `delivered`. Reaching the goal is not required. **[Approved, decision 15]** The request may carry the handover update (9.4): its text and, separately uploaded, its picture. In one transaction the status changes, the collection ends if it had not, the handover update is posted, and the "help delivered" email is queued (12.4).

`delivered` cents are not changed: they move only with disbursements, which come in milestone 5. **[Approved, decision 2]**

### 6.5 Close and reopen

**[Approved]** (FT 9)

- `POST /admin/cases/{code}/close`: `delivered` becomes `closed`. A case whose collection ended with nothing received can be closed directly from `active`. No email.
- `POST /admin/cases/{code}/reopen`: `delivered` or `closed` returns to `active` or `funded` depending on the goal. The collection opens again only when the request says so (`reopenCollection: true`) and the deadline, if any, is in the future. History is kept. No email.
- A correction on a `delivered` or `closed` case flags it for review; the flag is shown in the staff list and cleared by `POST /admin/cases/{code}/review-flag/clear`.

### 6.6 Withdrawn from view

**[Approved]** (FT 7, M&P 4) When a beneficiary withdraws consent, `POST /admin/cases/{code}/withdraw` with `{ "confirm": true }`, in one transaction:

1. the title, summary, story and public name of the public answer are replaced by a neutral notice in both languages (FT 7), the category stays;
2. every picture of the case, its updates included, stops being served and its token is retired;
3. every update's text is replaced by the same notice;
4. the private record is erased except the consent history (7.4); the stored pictures are deleted;
5. the collection ends without email; every case email still queued is abandoned;
6. the case leaves the featured list.

The code, status, totals and ledger stay public. **[Approved, decision 11]** Withdrawal is final: the case cannot be edited, published again or deleted afterwards. Any holder of `cases.manage`: taking content down protects the person and must not wait for a review.

## 7. Consent and private details

### 7.1 The private record

**[Approved, decision 5]** Each case has one private record, readable and changeable only with `cases.manage`:

| Field | Rule |
|---|---|
| Full name | 2 to 120 characters, or empty on a draft |
| Contact | Free text, at most 200 characters: how the team reaches the person |
| Notes | Free text, at most 2,000 characters |
| Consent | 7.2 |

Never in a public response, an email, a log or an audit detail. Exported nowhere. Kept while the case exists; erased by withdrawal (6.6) and with a deleted draft.

### 7.2 The consent attestation

**[Approved]** (M&P 7) a beneficiary's picture is published only after consent is recorded: date, scope, the administrator who attests it, and whether a guardian consented. **[Approved, decision 5 and the owner's addition]** the scopes:

| Scope | The statement | Needed for |
|---|---|---|
| `story` | "The person agreed that their situation is told on the public site, with the title, summary and story shown." | Publishing at all |
| `name` | "The person agreed that the public name shown is used." | A non-empty public name |
| `pictures` | "The person agreed that the pictures of this case are shown on the public site." | Any cover, gallery or update picture being public |
| `picturesInEmails` | "The person agreed that pictures of this case are sent in emails to subscribers and donors, knowing an email cannot be recalled." | A picture in a case email (12.5). Only with `pictures`. |
| `guardian` | "The person is a minor, or cannot consent alone, and a parent or guardian consented for them." | Recorded, yes or no |

`POST /admin/cases/{code}/consent` carries the five, each `true` or `false`, and `consentGivenOn`, the day the person (or guardian) agreed, not in the future. The server records the session's account and the instant; neither can be sent. On a draft, the author or the super administrator records it (the author usually meets the person). On a published case, any holder of `cases.manage` may **narrow** it (taking content down never waits), and only the super administrator may **widen** it. The screen shows each statement in full with its own unticked box (section 17).

### 7.3 Consent governs what is public, at every moment

- A picture is public only while the current attestation has `pictures`; a picture is in an email only if, at the moment of sending, it has `picturesInEmails` too.
- A public name is shown only with `name`; without it the public name must be empty (409 `case_consent_missing` on publish or edit).
- **Narrowing takes effect at once.** A new attestation with fewer scopes, in one transaction, retires the tokens of every picture it no longer covers (M&P 4), blanks the public name if `name` is gone (409 refused instead if the case is published and the name is non-empty: the screen first clears it), and abandons queued case emails that carry a picture it no longer covers. Removing `story` is not narrowing: it is withdrawal (6.6).
- **Widening** a published case's consent makes the newly covered pictures public from the next request.

### 7.4 History

Each attestation is kept, never edited: a new one supersedes the previous. The history (scopes, day, who attested, when) survives withdrawal, so the team can show later what had been agreed. It holds no picture and no text of the case.

## 8. Pictures

### 8.1 Kinds

**[Approved]** (M&P 2 and 7) Three public kinds already exist: case cover, case gallery, update picture. **[Approved, decision 6]** one cover and at most 8 gallery pictures per case; an update has at most one picture.

### 8.2 What is accepted and stored

**[Approved, decision 6]** The decoder and its limits are those of payment evidence and team photos (DL 4.1, 4.3; TM 6.2, 6.4): JPEG or PNG judged by content, at most 5 MiB and 40 million pixels as sent, **at least 400 pixels on the shorter side**. Re-encoded by the server, metadata dropped, orientation applied, never enlarged or cropped. Two sizes are stored: display, fitting 1600 × 1600, and thumbnail, fitting 480 × 480.

### 8.3 Operations

| Operation | What it does |
|---|---|
| `POST /admin/cases/{code}/cover` | Upload or replace the cover (the file as the body, as TM 6.3) |
| `POST /admin/cases/{code}/cover/delete` | Remove it |
| `POST /admin/cases/{code}/photos` | Add a gallery picture, last; 409 `case_photo_limit` at 8 |
| `POST /admin/cases/{code}/photos/{photoId}/replace` | Replace one, keeping its place and description |
| `POST /admin/cases/{code}/photos/{photoId}/delete` | Remove one; the others move up |
| `POST /admin/cases/{code}/photos/order` | Set the order of every gallery picture, as TM 3.3 |
| `POST /admin/cases/{code}/pictures/alt` | Set the descriptions of the cover and of each gallery picture |
| `GET /admin/cases/{code}/pictures/{pictureId}` | The stored picture, for the staff screen (headers of TM 6.5) |

- **Who.** On a draft: its author or the super administrator. In review and once published: the super administrator; any holder of `cases.manage` may still remove a picture (taking content down).
- **No attestation header.** Unlike a team member, consent is the case's attestation (7.2), recorded once and narrowed or widened on its own. An upload to a published case whose consent has `pictures` is public from the next request; its description must be complete first (409 `case_incomplete`).
- **Replacement** retires the old token in the same transaction and deletes the old file after (TM 5.4, the steps without the attestation).
- **Removal** retires the token at once (M&P 4).

### 8.4 Served

Public: `/media/public/<token>/display.<format>` and `/thumb.<format>`, `Cache-Control: public, max-age=300`, only while the case is published, not withdrawn, and the consent covers pictures (M&P 2). Staff: the route of 8.3, `no-store`.

## 9. Updates

### 9.1 Posting

**[Approved]** `case_updates.post`: administrators and the super administrator. `POST /admin/cases/{code}/updates` on a published case not withdrawn. **[Approved, decision 7]** text in at least one language, 10 to 2,000 characters each; the other language falls back (`CaseUpdate.textLanguage`). Public from the next request, in `GET /cases/{code}/updates` and the case page. The author is the session's account: its display name, and its picture only when the account allows it to be shown (DA 6). **[Approved]** (DA, milestone 4 note.)

### 9.2 Its picture

One optional picture: `POST /admin/cases/{code}/updates/{updateId}/photo` (and `/photo/delete`), with its description in both languages before it is public. Public only with the case's `pictures` consent, as every picture of the case.

### 9.3 Editing, translating, removing

**[Approved, decisions 7 and 8]**

- **The author** may edit the text of their own update for 24 hours after posting. After that, 409 `case_update_locked`.
- **Adding or correcting the other language** is open to any holder of `cases.manage` at any time: `POST /admin/cases/{code}/updates/{updateId}/translation` with `{ "locale", "text" }`. It never changes the language the author wrote in.
- **Removing**: any holder of `cases.manage`, at any time, `POST /admin/cases/{code}/updates/{updateId}/remove`. It disappears from public reads and its picture's token is retired. The audit keeps who removed which update and when; the text is not copied there.
- An update's date never changes.

### 9.4 The handover update

**[Approved, decision 15]** Marking a case delivered (6.4) may post an update at the same time: its text, as 9.1, and its picture, uploaded first to the case as a pending handover picture (`POST /admin/cases/{code}/handover-photo`, kept private until the delivery is recorded, discarded after 24 hours if never used). It is an ordinary update afterwards. Its picture is public only with `pictures`, and is in the "help delivered" email only with `picturesInEmails` (12.5).

The person handing the help over takes the picture only with the person's consent (owner, 2026-12-01). The screen reminds the staff member of it when the picture is chosen.

## 10. Featured cases

**[Approved, decision 9]** The home page shows up to four featured cases. `POST /admin/featured` with the ordered list of up to four codes sets `featuredRank` 1 to 4 on them and clears it on every other case, in one transaction. Any holder of `cases.manage`.

- Each must be published, not withdrawn, and accepting gifts: otherwise 409 `case_state_conflict` naming it.
- A case that stops accepting gifts (pause, end of collection, delivered, withdrawn) leaves the list at once; the cases after it move up.
- `GET /admin/featured` returns the current list.

## 11. The general fund's text

**[Approved, decision 10]** Only the super administrator, new permission `fund.manage`. `GET /admin/fund` and `POST /admin/fund` read and replace the fund's title, summary and story, in both languages, with the limits of 2.1. The fund has no pictures, goal, deadline, consent, status change or email. Audited as a case edit.

## 12. Emails about cases

Three new kinds in the frame of E 2.5: logo, footer, plain-text part, `List-Unsubscribe`, outbox, retries and links as E 2 to 3. Wording: section 12.6. **[Approved, decisions 13 to 16]**

### 12.1 The new preference

**[Approved, decision 13 as revised by the owner]** `GET` and `POST /me/email-preferences` gain `newCaseEmails`, a boolean, **false by default**: an opt-in. The finishing page of sign-up (E 4.4) shows an unticked box "Email me when a new case is published", sent as the optional `newCaseEmails` of `POST /auth/verify-email`; the account page shows the same switch. Why opt-in: the mail provider's terms allow bulk email only to people who specifically agreed to receive it, and a provider's spam block would stop every email of the site for up to 48 hours, password resets and gift emails included. It is about new cases only; `giftEmails` keeps governing the gift emails and the two donor emails below. Permission and counters as E 6.1.

### 12.2 New case

| | |
|---|---|
| When | A case is published for the first time. Never again for that case. |
| Hold | 30 minutes. At sending, the case is read again: withdrawn → abandoned; otherwise the email shows the case as it is then. **[Approved, decision 14]** |
| To | Every account with a proved address, not disabled, that turned `newCaseEmails` on. Never a guest address. |
| Shows | Category, code, title, summary, goal (if any), deadline (if any), "Read the story" to `{origin}/cases/{code}`, "See all current cases" to `{origin}/cases`, the line that the email never asks for a payment, the footer "You receive this email because you asked to hear about new cases" with "Stop new-case emails" and "Manage email preferences" (both `{origin}/account`). The cover picture only with `picturesInEmails` (12.5). |
| Never | Received amounts or progress (always zero at publication), the story, the public name, payment details. |

### 12.3 Collection ended

| | |
|---|---|
| When | The collection ends (6.3), except when it ends by marking the case delivered. Once per case and person. |
| Hold | 30 minutes; at sending the case is read again (withdrawn → abandoned; reopened collection → abandoned). |
| To | The donors of the case (12.4.1). |
| Versions | **Goal reached** (a goal was set and `received` ≥ goal at the end) or **ended** (no goal, or short of it). |
| Shows | Code, title, the amount received, the goal and progress (if a goal), the number of confirmed gifts to the case, the person's own confirmed amount to the case, "What happens next", "Follow the case" and, for an account, "Track your donations" (`{origin}/account/gifts`) or, for a guest, "Track this donation" (`{origin}/track`). It says the team will write once more when the help is delivered. |

### 12.4 Help delivered

| | |
|---|---|
| When | The case is marked delivered (6.4). Once per case and person, even if reopened and delivered again. |
| Hold | 30 minutes, as above. |
| To | The donors of the case (12.4.1). |
| Shows | Code, title, the amount received, the person's own confirmed amount, the text of the handover update if one was posted, its picture only with `picturesInEmails` (12.5), "See the case and its updates", the tracking link. Never an amount delivered: there are no disbursements before milestone 5. |

#### 12.4.1 The donors of a case

At sending: every account with a proved address, not disabled, with `giftEmails` true, holding a confirmed gift to the case that is not wholly reversed or refunded; and every guest `updatesEmail` of such a gift that is not suppressed (E 6.3). One email per address: an account and a guest address that are the same address get one, the account's. A person's own amount is the sum of their standing confirmed gifts to the case (their account's, or those given with that guest address).

### 12.5 Pictures in emails

**[Approved, owner's addition]** A case picture (the cover in a new-case email, the handover picture in a help-delivered email) is in an email only when, at the moment of sending, the case's consent has `pictures` and `picturesInEmails` and the picture is public. It is attached to the message and referenced inline, like the logo (E 2.5); it is never a link to the site, so no remote image is loaded. It is the thumbnail size, with its description as `alt`. Without the consent, the email has no picture and nothing says one is missing.

### 12.6 Wording

**[Approved]** structure and samples of the owner, revised on 2026-12-01 (`M4A-review.md`, "Samples"); the final English and French wording goes through the translation review of E 16 before milestone 4B ships. The owner's approved points: the heading "A new family needs our support" / "Une nouvelle famille a besoin de notre soutien"; "Together, we made it happen" / "Ensemble, nous avons réussi" for a goal reached; "gifts received", never "contributors"; the safety line "This email never asks for a payment and contains no payment details." / "Ce message ne demande jamais de paiement et ne contient aucune coordonnée de paiement."

### 12.7 Pace

**[Approved, decision 16]** A fourth, lowest class, **announcements**, holds the three kinds. Classes 3 (sign-up) and 4 (announcements) together use at most half of `apv.email.max-per-hour` in any hour (E 2.3, 0.8.4, extended): sign-ups first within that half. Account security and gift emails are never delayed by either. Inside class 4, oldest first.

**A daily limit.** **[Approved, owner, 2026-12-01]** Beside the hourly one, `apv.email.max-per-day` (configuration, default 1,000, never below one) bounds the messages handed to the mail server in any 24 hours, with the same classes and the same share: classes 3 and 4 together use at most half of the day. Both limits are set from the provider's real figures for the sending address before launch (`M4A-review.md`, "The mail provider's limits").

### 12.8 Emails to staff about review

**[Approved, owner's addition]** Three short emails, in the staff member's language, class 2 (with gift emails), always sent (they are about the staff member's own work; no switch):

| Email | To | When | Shows |
|---|---|---|---|
| A case is waiting for your review | Every super administrator | A case is submitted (5.3) | Code, title in the language it was written, the author's display name, "Review the case" → `{origin}/admin/cases/{code}` |
| Your case is approved and published | The author | Approval (5.5) | Code, title, "See the case" → `{origin}/cases/{code}` |
| Your case was sent back | The author | Send back (5.4) | Code, title, the reviewer's comment, "Open the draft" → `{origin}/admin/cases/{code}` |

No story, no private record, no consent detail in any of them. Not sent to the super administrator about their own action (approving their own case sends nothing to themselves).

## 13. Permissions, session states and the order of checks

| Operation | Session state | Permission |
|---|---|---|
| Every operation under `/admin/cases` and `/admin/featured`, except those below | `authenticated` | `cases.manage`, with the author rules of 4 to 8 |
| Approve, send back, edit a case in review or published, widen consent | `authenticated` | `cases.review` (super administrator only, new) |
| Posting an update and its picture; editing one's own update | `authenticated` | `case_updates.post` |
| `/admin/fund` | `authenticated` | `fund.manage` (super administrator only, new) |
| `/me/email-preferences` | as E 6.1 | as E 6.1 |

**[Approved]** `cases.manage` and `case_updates.post` belong to administrators and the super administrator (I&S 1.2) and become operational with this version. **[Approved, decision 1]** `cases.review` and `fund.manage` belong to the super administrator only. A rule that depends on authorship ("its author") is checked at step 8, after the permission: another administrator gets 403 `forbidden` there. **[M4 design]** The order of checks is I&S 4.3 as TM 7.2 applies it, with "member" read as "case", "update" or "picture", and the upload limits of 8.2. Each operation reads the account again inside its transaction (I&S 6.3). Every answer is `Cache-Control: no-store` (I&S 9.4).

**Staff read drafts.** The staff list and detail include drafts, withdrawn and every status. No public route ever does.

## 14. Limits

| What | Limit | Exceeded |
|---|---|---|
| Staff reads and writes, per account | The counters of DL 12.2, shared with every staff screen | 429 |
| Picture uploads, per account | 60 in 1 hour | 429 |
| Pictures decoded at once, whole site | 2, the brake of DL 12.3 | 503 with `Retry-After` |
| Draft creations, per account | 30 in 1 hour | 429 |
| Updates posted, per account | 30 in 1 hour | 429 |
| Featured | 4 | 400 |

## 15. Audit

Written in the transaction of the change (I&S 10.1). No text of a case, update or private record in any detail; the code, field names and the values named below only.

| Event | Recorded |
|---|---|
| Draft created, edited, deleted | Code, actor, field names changed |
| Submitted, submission withdrawn | Code, actor |
| Sent back | Code, actor; never the comment |
| Approved (published) | Code, actor, the author, the consent scopes in force |
| Edited after publication | Code, actor, field names; goal and deadline old and new values |
| Paused, resumed, collection ended, delivered, closed, reopened, review flag cleared | Code, actor, from and to status; for an end, how and whether the goal was reached |
| Withdrawn | Code, actor |
| Consent attested | Code, actor, the five scopes, the day given |
| Private record changed | Code, actor, field names only |
| Picture uploaded, replaced, removed, refused, descriptions set, order set | Code, actor, picture identifier, kind; format, dimensions, size and SHA-256 of a stored file |
| Update posted, edited, translated, removed | Code, actor, update identifier, languages present |
| Featured list set | Actor, the codes in order |
| Fund text changed | Actor, field names |
| Case email queued, abandoned | Code, kind, number of recipients; never an address |
| Refused for lack of permission | As DL 13 |

## 16. Data design

Proposed; no migration is written yet. The tables of milestone 0 stay and gain columns.

| Table | Change |
|---|---|
| `aid_case` | status gains `in_review` (staff-only, like `draft`); `author_account_id`; `summary_en`, `summary_fr`; `paused`; `collection_ended_at`, `collection_goal_reached`; `withdrawn_at`; `review_flag`; draft deletion removes the row (no ledger can exist); constraint: published needs both summaries |
| `case_code_counter` | The highest number ever assigned, one row, updated in the creating transaction |
| `case_private` | Exists. `real_name` limits; erased on withdrawal |
| `case_review_comment` | Case, comment, reviewer, instant: every send-back |
| `case_consent` | One row per attestation: case, five booleans, day given, actor, instant. The newest is in force. Kept on withdrawal |
| `case_update` | `author_account_id`, `edited_at`, `removed_at`, `removed_by`, the language written in |
| `case_photo`, `media_asset` | As today; `media_asset.published` follows consent and state; tokens retired as M&P 4 |
| `case_email_sent` | Case, kind, keyed hash of the address: the "once per case and person" rule |
| `account` | `new_case_emails boolean not null default false` |

Public reads keep naming their columns one by one; a withdrawn case's public answer is built from the notice, never from its stored texts (which are erased).

## 17. Browser rules

They extend I&S 11 and TM 11, unchanged.

- Every text is placed as text, with its direction isolated and `lang` set; a story keeps its paragraphs by splitting on blank lines, never through HTML.
- The staff screens are private screens: cleared on sign-out, never stored.
- **Consent.** The five statements of 7.2 in full, each with its own box, unticked each time the form opens. Narrowing shows what will stop being public before it is sent.
- **Publishing and withdrawing** show what cannot be undone (5.3, 6.6) and need a second, explicit confirmation.
- A draft shows which fields are missing in which language before publish is offered.
- The handover picture field reminds the staff member that the picture is taken only with the person's consent.
- The finishing page of sign-up shows the box "Email me when a new case is published", unticked; the account page shows the same switch, off unless the person turned it on.
- The staff list shows, for an administrator, their drafts and what is in review; for the super administrator, a "Waiting for review" list first. A draft sent back shows the latest comment at the top.
- No fallback to mock data in real-API mode. Never resend by itself after `csrf_invalid`.
- Tested in English and French, both themes, phone width, keyboard only, errors tied to their fields.

## 18. Threats

| Threat | Answer |
|---|---|
| A beneficiary shown without consent, or after withdrawing it | Publish needs the attestation; pictures follow the consent at every request; withdrawal is one transaction that retires every token (6.6, 7.3) |
| A picture leaks by email after consent is narrowed | Pictures in emails need their own scope, checked at sending; queued emails with an uncovered picture are abandoned (7.3, 12.5) |
| An administrator publishes a case nobody reviewed | Only `cases.review` (the super administrator) approves; the review states are checked in one conditional update (5.2) |
| The mail provider blocks the site for bulk email to people who did not agree | New-case emails are opt-in; one recipient per message; daily and hourly limits from the provider's figures (12.1, 12.7) |
| A staff member changes a published case's goal or text silently | Audited with old and new goal and deadline, field names for texts (15) |
| A case code is guessed to see a draft | Drafts have no public route; staff routes check the permission before the code (13) |
| A private detail reaches the public | Separate table no public query reads; closed public schemas; validated by the contract checks (7.1) |
| A wave of case emails delays a reset link | Lowest class, shared half with sign-ups (12.7) |
| Someone receives emails about a case they did not give to | Donors are computed from confirmed gifts at sending; guests only through their own `updatesEmail`, suppressed by opt-out (12.4.1) |
| Picture metadata reveals where a family lives | Re-encoded, metadata dropped (8.2) |
| A handover picture shows cash in a person's hand | Consent is asked before the picture is taken; the picture is public only with `pictures`. See `M4A-review.md`, "Advice". |

## 19. Changes to accepted documents

| Document | Change |
|---|---|
| `openapi.yaml` | 0.9.0: the operations above; `Case` gains `summary` and `summaryLanguage` (localized like `title`; optional in the schema so that data and clients from before 0.9.0 stay valid, and always present on a case published from 0.9.0 and on the fund); `EmailPreferences` gains `newCaseEmails`; `POST /auth/verify-email` gains the optional `newCaseEmails`; the staff case status gains `in_review`; new error codes; permissions `cases.manage`, `case_updates.post`, `cases.review`, `fund.manage` |
| I&S 1.2 | `cases.manage` and `case_updates.post` operational in 0.9.0; rows `cases.review` and `fund.manage` (super administrator) |
| M&P 7 | The consent record gains its scopes, including pictures in emails |
| E 2.3 | Class 4, announcements; classes 3 and 4 share the half of the hour; the daily limit `apv.email.max-per-day` |
| E 6.1, 4.4 | `newCaseEmails` beside `giftEmails`, off by default; the opt-in box when finishing sign-up |
| FT 9 | "End of collection" named as the event that ends gifts for good; nothing else changes |
| Fixtures | Every case gains a summary in both languages; the generator, golden results and the frontend's parity check follow |
