# Case administration contract review (milestone 4A)

The contract for case administration: creating, publishing and looking after cases, their pictures, private details and consent, updates, featured cases, the general fund's text, and three emails about cases. Contract and decisions only; no runtime code.

- Baseline: `main` at `079b6ab` (email milestone merged).
- Branch: `contract/m4-cases`.
- Contract version: 0.9.0 (minor bump; additive: 42 new operations, optional properties on `Case`, `EmailPreferences` and `ConfirmSignUpRequest`).
- Status: **accepted.** On 2026-12-01 the owner approved every recommendation below except decisions 1 and 13, which they answered differently, answered decisions 3, 7 and 15 in their own words, and added a separate consent for pictures in emails and emails to staff about review. The rules are in `case-administration.md`.

Deliverables in this pull request:

| File | What |
|---|---|
| `case-administration.md` | The rules |
| `tests/case-acceptance.md` | The acceptance scenarios |
| `M4A-review.md` | This file |
| `openapi.yaml`, `tests/negative-*.json`, `tools/`, generated types | 0.9.0: 42 operations, their schemas and responses, 8 error codes, 4 permissions; 25 wrong requests and responses and 2 damaged contracts the checks reject; the tag Case administration and a `CaseAdminOperations` interface |
| `identity-and-security.md`, `media-and-privacy.md`, `email.md`, `financial-terms.md`, `README.md` | The additions listed in `case-administration.md` 19 |

## What is already decided, and is not asked again

- **Permissions** (I&S 1.2): `cases.manage` (create and edit cases) and `case_updates.post` belong to administrators and the super administrator.
- **Lifecycle** (financial-terms 9, owner decision 11 of M2A): `active` ⇄ `funded` follows the money and the goal automatically; an administrator marks a case `delivered`, closes it, or reopens it; a correction on a delivered or closed case flags it for review.
- **Drafts** (financial-terms 7): no money moves on a draft; a published case never becomes a draft again and, once it has a ledger entry, is never deleted; withdrawing consent replaces the texts and pictures with a neutral notice and keeps the numbers.
- **Languages** (2026-11-24): English and French title and story are both required to publish.
- **Pictures** (M&P 7): one cover and up to eight gallery pictures, each with a description; a beneficiary's picture is published only with a recorded attestation of consent (date, scope, who attests, whether a guardian consented).
- **Categories are data** managed by the super administrator.

## Scope of M4

In:

1. Cases: list (drafts included), create a draft, edit, publish, pause and resume gifts, mark delivered, close, reopen, withdraw from view (consent withdrawn), delete a draft.
2. Pictures: cover and gallery (upload, replace, describe, reorder, remove), each tied to a consent attestation.
3. Private case details, visible to staff only: the beneficiary's real name, contact, notes, and the consent record.
4. Case updates: post, edit, remove; optional photo; the author's picture beside it when the author allows it (donor-accounts 6).
5. Featured cases on the home page.
6. The general fund's text.
7. The admin screens for all of this.

Out (milestone 5, financial and super administration): disbursements and transfers, payment-method screens, staff invitations and permissions, the contact form, reading the audit log. See decision 2 for disbursements.

## Decisions

**Accepted 2026-12-01.** Each heading is marked; the question, options and recommendation are kept for the record.

### 1. Who publishes a case

*Accepted 2026-12-01 in the owner's words, against the recommendation: "admin submit a case and then super admin review the case. That was the whole premise of this app." Administrators write drafts and submit them; only the super administrator approves (publishes) or sends back with a comment; after publication administrators post updates, pause, end the collection and mark delivered, and only the super administrator changes what the public sees about the beneficiary. A new permission, `cases.review`. Recommendation A, which followed the permission matrix rather than the purpose of the site, was wrong.*

- **A (recommended). Administrators and the super administrator, as the matrix says, with every action audited.** The matrix is already approved; the owner knows every administrator personally (design doc).
- B. Administrators prepare drafts; only the super administrator publishes, withdraws and deletes. One accountable person puts a beneficiary on the public site, as for team members.

### 2. Disbursements: M4 or M5

*Accepted 2026-12-01: option A.*

The design checkpoint of the administration milestone was "receive a gift, record a disbursement, see `delivered` rise". The matrix puts `disbursements.record` (admin with `can_disburse`, super admin) under financial administration.

- **A (recommended). M5, with transfers.** M4 stays about content and consent; all money movements other than gifts come together in one milestone with its own review. Until then, `delivered` cents stay at zero and "mark delivered" is a status only.
- B. M4. Recording a disbursement (amount, date, optional private proof) and its reversal come now, with `can_disburse` granted by the operator command until M5 has screens.

### 3. The case code

*Accepted 2026-12-01: option A, after the owner asked whether codes run out after 999 (they do not).*

Codes look like `HELP-014` (`^[A-Z]{2,8}(-[0-9]{1,6})?$`), never change, and are public.

- **A (recommended). The server assigns the next `HELP-NNN` when the draft is created.** No typing mistakes, no clash, no meaning leaked by a chosen code. The number is written with at least three digits and grows as needed: `HELP-999` is followed by `HELP-1000`, up to `HELP-999999` (the approved format allows six digits), so the codes do not run out. *(Owner question of 2026-12-01: "Aren't we going to run out after 999 cases?" — no.)* A deleted draft's number is never reused.
- B. The administrator types the code when publishing; the server checks the format and that it is free.

### 4. What can change after publication

*Accepted 2026-12-01: option A.*

- **A (recommended).** Title, story, public name, category, pictures and their descriptions, goal, deadline and featured rank can change, each change audited with the old and new value (text changes recorded as "changed", not copied). The code and the kind never change. Lowering the goal to or below `received` makes the case `funded`, as the lifecycle says. A deadline can be moved, removed or set; its zone is the organisation's at the moment it is set.
- B. As A, but the goal and the deadline are fixed once a gift has been confirmed, so donors are never shown a different target than the one they gave to.

### 5. Private case details and consent

*Accepted 2026-12-01: option A.*

- **A (recommended).** Each case has a private record, readable only with `cases.manage`: the beneficiary's full name, a contact (free text, at most 200 characters), private notes (at most 2,000), and the consent attestation: date, what it covers (story, name, pictures, each yes or no), whether a guardian consented, and the administrator who attested. Publishing requires an attestation that covers what is shown: no picture is shown without "pictures: yes", no public name without "name: yes". Never in a public response, never in a log, never in email. Kept while the case exists; erased by "withdraw from view".
- B. As A without contact and notes: the site keeps only the consent record, and everything else about the beneficiary stays off the site.

### 6. Limits

*Accepted 2026-12-01: option A.*

- **A (recommended).**

  | What | Limit |
  |---|---|
  | Title, each language | 4 to 90 characters |
  | Story, each language | 50 to 6,000 characters, paragraphs separated by a blank line |
  | Public name | 2 to 60 characters |
  | Picture description, each language | 2 to 160 characters |
  | Pictures | One cover and at most 8 gallery pictures (approved) |
  | Picture as sent | JPEG or PNG, at most 5 MiB and 40 million pixels (as payment evidence and team photos), at least 400 pixels on the shorter side |
  | Picture as stored | Display size fitting 1600 × 1600 and a thumbnail fitting 480 × 480, proportions kept, never enlarged or cropped |
  | Goal | 1 to 100,000,000 cents (database already allows up to 10 billion) |
  | Update text, each language | 10 to 2,000 characters |
  | Cases, drafts included | No limit |

- B. Other numbers: none of them changes the design.

### 7. Languages of a draft and of an update

*Accepted 2026-12-01: option A as revised to the owner's answer.*

*Owner answer of 2026-12-01: at least one language is required; the owner fills in the other during review.*

- **A (revised to the answer).** A draft needs at least one language for its title and story; publishing is refused until both languages are there (already approved), so the owner adds the second when reviewing the draft. The same for picture descriptions. An update is posted with at least one language and is public at once, the other language falling back as `CaseUpdate.textLanguage` already allows; any holder of `cases.manage` can add or correct the second language of any update at any time (audited), so translating is never blocked by the 24-hour edit window of decision 8.

### 8. Editing and removing updates

*Accepted 2026-12-01: option A.*

- **A (recommended).** The author can edit their own update for 24 hours; any holder of `cases.manage` can remove an update at any time (it disappears from the public page; the audit keeps who and when). An update's date never changes.
- B. Updates are never edited, only removed and posted again.

### 9. Featured cases

*Accepted 2026-12-01: option A.*

The home page shows one featured case and up to three more (approved design).

- **A (recommended).** Any holder of `cases.manage` sets the order of up to four featured cases among the public ones that accept gifts, in one request; a case that stops accepting gifts leaves the featured list automatically.
- B. Only the super administrator chooses featured cases.

### 10. The general fund's text

*Accepted 2026-12-01: option A.*

Its title and story are today the text of a migration.

- **A (recommended). Only the super administrator edits it**, with the same limits and both languages. The fund has no pictures, goal, deadline or status changes.
- B. Any holder of `cases.manage`.

### 11. Deleting

*Accepted 2026-12-01: option A.*

- **A (recommended).** A draft can be deleted (with its pictures and private record) by any holder of `cases.manage`. A published case is never deleted (approved); "withdraw from view" is the only way to take its content down, and it is final.
- B. As A, but deleting a draft needs the super administrator.

### 12. Categories

*Accepted 2026-12-01: option A.*

- **A (recommended). Not in M4.** Administrators pick from the existing categories; managing them (add, relabel, reorder, deactivate) moves to M5 with the other super-administration screens.
- B. In M4: the super administrator manages categories here, since the case form uses them.

## Email notifications (asked by the owner on 2026-12-01)

The owner asked for two emails: one when a new case is added, one to donors when a case they gave to is closed. They reuse the email milestone's frame (email.md 2.5: logo, footer, plain-text part, no remote images, List-Unsubscribe), its outbox and its hourly pace.

### 13. Who receives the "new case" email

*Accepted 2026-12-01: first option B, on by default; then revised by the owner the same day to **opt-in**, after reading the mail provider's terms (Proton forbids bulk email to people who have not specifically agreed, and a spam block stops all sending for up to 48 hours). An unticked box when finishing sign-up and the same switch on the account page.*


- **A (recommended). Accounts that turned it on.** A new switch on the account's email settings, "Email me when a new case is published", **off by default**: it is an announcement, not a reply to something the person did, so it needs their choice. Guests are not included: the address a guest gives with a gift was given for that gift only (email.md 6.1).
- B. Every account with a proved address, on by default, with the switch to turn it off.
- C. As A, plus a public "Get new cases by email" form for people without an account (address proof by link, then the same switch). More reach; a third kind of subscriber to manage.

### 14. When the "new case" email is sent

*Accepted 2026-12-01: option A.*

- **A (recommended).** When a case is published for the first time, after a hold of 30 minutes, so a case published by mistake and withdrawn or edited at once is not announced, and the email shows the text as it is when sent. Never again for the same case (reopening is not publishing). No picture of the beneficiary in the email: a picture sent by email cannot be taken back if consent is withdrawn; the case page shows it.
- B. As A, but one daily summary of the cases published that day instead of one email per case.

### 15. Who receives the "case closed" email, and when

*Accepted 2026-12-01: revised option A, two emails, with the handover picture in "help delivered" (owner's answer).*

*Update after the owner's samples of 2026-12-01: the sample says "has reached its fundraising goal … the collection is now closed. Our team will coordinate the distribution". In the approved lifecycle that moment is when the case **stops accepting gifts** (goal reached and gifts paused, or deadline passed), not `closed`, which comes after the help is handed over. Revised proposal:*

- **A (revised, recommended). Two emails to the same people.** (1) "Collection ended" when the case stops accepting gifts, in two versions: goal reached, or deadline passed short of the goal. (2) "Help delivered" when the case is marked delivered, with the case's latest update. Each sent once per case and per person.
- B. Only the "collection ended" email, as in the owner's sample.
- C. Only an email at `closed`, as first proposed below.

Original proposal, kept for the record:

A case with gifts is always `delivered` before it is `closed` (financial-terms 9), so the email can say the help was handed over.

- **A (recommended).** Sent when the case is closed, once per case and per person, even if it is reopened and closed again. To every account with a confirmed gift to that case (not entirely reversed or refunded) and gift emails on, and to every guest address given for a gift to that case (`updatesEmail`) that has not opted out. One email per person, whatever the number of their gifts. A case withdrawn from view sends nothing.
- B. Sent when the case is marked **delivered** instead, the moment the help reaches the family, which donors may care about most; closing then sends nothing.

### 16. The pace for these emails

*Accepted 2026-12-01: option A.*

They can be many at once (every subscriber, every donor of a case).

- **A (recommended).** A fourth, lowest priority class, "announcements", after sign-up emails, with the same rule as sign-ups: at most half of the hour. A reset link, a security notice or a gift email is never delayed by them. At the default of 200 an hour, 500 subscribers receive a new-case email within about five hours.
- B. Same class as gift emails.

### Revised visual samples

Canvas: https://claude.ai/artifact/B3mzWyzhjhuBgmNUwuTX8X (new case and collection ended, English and French). Changes from the owner's samples: no beneficiary photo (see 14; an optional "pictures in emails" consent can bring it back), a short summary field instead of a cut story, goal and deadline instead of "0 raised, 0%", a line that the email never asks for a payment, one currency throughout, "gifts received" (not contributors, which cannot be counted for guests), "What happens next" matching the lifecycle, and footers that say exactly why the email came with a one-click stop link.

### Sample wording: new case published

Revised to the owner's sample and answers (opt-in, the owner's heading, a summary instead of a cut story).

| Part | English | French |
|---|---|---|
| Subject | A new family needs our support · {case title} | Une nouvelle famille a besoin de notre soutien · {case title} |
| Preview text | {summary} | {summary} |
| Status mark | Heart (pale yellow circle) | |
| Heading | A new family needs our support | Une nouvelle famille a besoin de notre soutien |
| Message | Hello {name}, a new case has just been published on APV-GAKASINAY. Together, we can help another family move forward. | Bonjour {name}, un nouveau cas vient d'être publié sur APV-GAKASINAY. Ensemble, nous pouvons aider une autre famille à aller de l'avant. |
| Card | Category, code, title, summary; Goal (if any); Open until (if a deadline); the cover only with `picturesInEmails` | Catégorie, code, titre, résumé ; Objectif ; Ouvert jusqu'au |
| Primary action | Read the story → `{origin}/cases/{code}` | Lire son histoire |
| Secondary action | See all current cases → `{origin}/cases` | Voir tous les cas en cours |
| Closing line | Every act of solidarity matters. Whether you give or share this case with someone, you make a difference. | Chaque geste de solidarité compte. Que vous donniez ou que vous partagiez ce cas, vous faites la différence. |
| Safety line | This email never asks for a payment and contains no payment details. To give, open the case on apv.life. | Ce message ne demande jamais de paiement et ne contient aucune coordonnée de paiement. Pour donner, ouvrez le cas sur apv.life. |
| Footer | You receive this email because you asked to hear about new cases. Stop new-case emails · Manage email preferences (both `{origin}/account`; `List-Unsubscribe` the same) | Vous recevez ce message car vous avez demandé à être informé des nouveaux cas. Ne plus recevoir les nouveaux cas · Gérer mes préférences de notification |

### Sample wording: collection ended and help delivered

Visual samples (English and French): https://claude.ai/artifact/B3mzWyzhjhuBgmNUwuTX8X. Final wording goes through the translation review (E 16).

| Part | Collection ended, goal reached | Collection ended, short of the goal | Help delivered |
|---|---|---|---|
| Subject | Thank you: {case title} reached its goal | Thank you: the collection for {case title} has ended | The help has reached the family · {case title} |
| Heading | Together, we made it happen | The collection has ended | The help has been delivered |
| Message | Thank you, {name}. Thanks to your generosity and to our community, a case you supported has reached its goal and no longer needs gifts. | Thank you, {name}. The collection for a case you supported has ended. Together, donors raised {received}{ of the {goal} goal}. | Thank you, {name}. The help for a case you supported has been handed over to the family. |
| Panel | Code, title, {received} raised of a {goal} goal, progress, {n} gifts received, your gifts {own} | Code, title, {received} raised, progress if a goal, {n} gifts received, your gifts {own} | Code, title, {received} raised, your gifts {own}; the handover update's text; its picture only with `picturesInEmails` |
| What happens next | Gifts are no longer accepted for this case. Our team now hands the help over to the family and will post updates on the case page. We will write to you once more when the help has been delivered. | Same | — |
| Actions | Follow the case; Track your donations (account) or Track this donation (guest) | Same | See the case and its updates; the same tracking link |
| Footer | Why the email came; Manage email preferences (account) or Stop gift emails to this address (guest) | Same | Same |

French: "Ensemble, nous avons réussi", "La collecte est terminée", "L'aide a été remise", "dons reçus", "vos dons", "Et maintenant ?", "Suivre le cas", "Suivre mes dons".

## Points the coordinator added, for the owner to confirm in review

None changes a decision; each fills a gap the decisions left. Say so in review if one is wrong.

1. **A short summary on every case** (20 to 200 characters, both languages to publish): the owner's sample shows one line under the title, and cases had none. It is an optional property of the public `Case`, present on every case published from 0.9.0, so existing clients and fixtures stay valid.
2. **"End the collection"** as a staff action (6.3): a funded case keeps accepting gifts by an earlier decision, so the "goal reached" email needs a moment the staff choose. A pause stays temporary and sends nothing.
3. **Staff emails about review are always sent**, with no switch: they are about the staff member's own work.
4. **The two donor emails follow `giftEmails`**, the switch donors already have for emails about their gifts; there is no third switch.
5. **Sign-up and announcement emails share one half of the hour** (12.7). Decision 16 said "the same rule as sign-ups"; two separate halves would again let low-priority emails fill the whole hour and delay a reset link, which is finding R1 of the email review.
6. **A handover picture is uploaded before the delivery is recorded** and kept private until then (9.4), so marking delivered stays one request.

## The mail provider's limits

The site sends through Proton (owner's Family plan). Proton publishes limits for its free plan only (50 messages an hour, 150 a day); a paid plan's limits depend on the sending address's reputation and are not published, and a new address can start lower. Old published figures for a paid plan were 300 an hour and 1,000 a day; a message to several recipients counts once per recipient (the site sends one recipient per message). Beyond the limits, a spam detection can stop all sending for up to 48 hours.

Therefore (owner decisions of 2026-12-01): new-case emails are opt-in (decision 13); a daily limit is added beside the hourly one (`apv.email.max-per-day`, default 1,000); and **before launch the owner asks Proton support for the hourly and daily limits of the exact sending address**, and both settings are set below them.

## Backend review of `f7176a1`, and what changed

The backend agent reviewed the first complete version (vault, "Contract 0.9.0 Backend Review (f7176a1)"): five high, five medium and six low findings, none changing an owner decision. All are taken, in `case-administration.md`:

| Finding | Change |
|---|---|
| H1 `in_review` public under "not a draft" filters | 16: every public rule and the ledger trigger mean "published"; test 2.2b |
| H2 send-back and one-language submission refused by the schema | 16: the guard and completeness rules apply to published statuses only; test 2.2c |
| H3 pictures could not be added to a published case | 8.3: a new picture is private until described; constraints relaxed (16); test 4.5 |
| H4 case emails did not fit the outbox | 12.9: a case email job, rows written when the hold ends, `case_id` and picture on outbox rows, 14 days for class 4 |
| H5 announcements could close sign-up for a day | 12.7: class 4 at most a quarter of the hour and of the day; test 7.18 |
| M1 order of checks within step 8 | 13: the order and a table of operation × state × who |
| M2 withdrawal left the text elsewhere | 6.6: texts overwritten, search cleared; waiting gift emails abandoned and queued again with the notice as the title (the donor is still told about their gift) |
| M3 no retired-token registry | 16: `case_picture_token`; test 4.9 |
| M4 "once per case and person" | 12.9: recorded when the mail server accepts; account by identifier, guest by address hash; an account's choice covers its own address (12.4.1); tests 7.15 to 7.17 |
| M5 `story: false` on a published case | 7.3: 409, the screen points to withdrawal; test 2.16b |
| L1 pause flag and the deadline sweep | 6.2, 6.3, 10 |
| L2 imported cases without author or consent | 16: an imported attestation and a null author; `author` and `attestedBy` nullable |
| L3 update author | 9.1: followed live; stored name when the account is gone |
| L4 closing from active | 6.5 and FT 9 aligned |
| L5 class 2 and resets in the daily limit | 12.7 note; the launch figures below |
| L6 nits | `{pictureId}`, `publishedAt`, test numbering, a delete route for the handover picture, ranks cleared first |

The backend's re-check of `7a1c73b` confirmed all sixteen and found nine more (vault, "Contract 0.9.0 Backend Re-check (7a1c73b)"), also taken: the delivery request carries the handover picture's descriptions (N1, 6.4); a waiting "collection ended" email is dropped if the collection reopened, and a person already recorded or already waiting is skipped (N2, 12.9); description rules as constraint triggers (N3); gift-email rows carry their case (N4); donor emails before new-case emails within class 4, a backlog warning, the small-pace note (N5); picture removal in review is the super administrator's (N6); `/pictures/alt` covers update pictures, any holder, at most 20 (N7); a durable discard list for files (N8); both the migration and the importer write the imported attestation (N9).

The third re-check, of `c5464b4` (vault, "Contract 0.9.0 Backend Re-check (c5464b4)"), confirmed N1 to N9 and found one low problem and four wording points, all taken: the "once per case and person" rules apply to the three case emails only, never to staff review emails; a newer collection ending replaces a waiting email; a handover picture needs handover text (400); a mixed `/pictures/alt` request is refused whole (403) if any item is not the account's to change; an imported attestation is dated the day it is written.

`format` stays `jpeg` in the staff schemas, as in the team photo schemas; the stored files keep their `jpg` names.

## Independent review of 4b8df99, contract wording

The independent review (vault, "M4 Independent Acceptance Report (4b8df99)") found no contract defect; four wording points follow from it (case-administration.md): submit and approve take no body (note 1); approval needs every picture described or removed, kept strict by the owner (note 2); re-filing consent with the same scopes is open to any administrator, only widening needs the super administrator, as decided by the owner (note 3); a consent day in the future is a body error at step 7 (F5).

## Advice: the handover picture

The owner plans a picture of the money in the person's hand, taken with their consent. Pictures of cash in the hands of a named, vulnerable person, on a public page and in emails, can tell others that this household has just received money. The contract allows it (consent decides), and the recommendation is to prefer pictures that show the help rather than the cash (school supplies, a paid receipt, the person with what was bought), or to keep the face out when cash is shown. It is the owner's call; nothing in the contract depends on it. The owner's answer (2026-12-01): the face will be kept out.
