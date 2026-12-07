# Site administration contract review (milestone 8A)

The contract for the rest of super administration: categories, the audit log and the contact form, with the three rules carried over from milestone 7. Contract and decisions only; no runtime code.

- Baseline: `main` at `be2c272` (milestone 7 merged).
- Branch: `contract/m8-site-admin`.
- Contract version: 0.13.0 (minor bump). Twelve operations (four reads, one public form, seven changes) and one permission are added. One input rule narrows: display names, identity checks and payment-method names refuse invisible and direction characters (D16).
- Status: **proposed.** The owner's decisions of 2026-12-05 are in force. The owner accepted D1 to D17 on 2026-12-05. The backend agent reviewed c73d7d2 ("Contract 0.13.0 Backend Review (c73d7d2)"); the owner answered its four questions (B1 to B4) the same day; its findings are taken below. The backend agent re-checked 87e6d74 ("Contract 0.13.0 Backend Re-check (87e6d74)"); its findings are taken below, with the owner's answer B5. The owner confirmed the refined D6, D7, D8, D9, D11, D12, D13 and D16, and the re-check fixes, on 2026-12-05.

| File | What |
|---|---|
| `site-administration.md` | The rules |
| `tests/site-admin-acceptance.md` | The acceptance scenarios |
| `M8A-review.md` | This file |
| `openapi.yaml`, `tools/check-openapi.mjs`, `tools/generate-public-types.mjs`, generated types | 0.13.0 |
| `identity-and-security.md`, `super-administration.md`, `donation-lifecycle.md`, `email.md`, `case-administration.md`, `README.md`, `../docs/decisions.md` | Pointers to the new rules |

## What the owner decided

All on 2026-12-05 (vault "M8A Categories, Audit Log and Contact Form Decisions", every recommendation accepted).

| Topic | Decision | Question |
|---|---|---|
| Scope | One milestone: categories, the audit log, the contact form, and the M7 open items | Decision 0 |
| Category protection | `categories.manage`, super administrator only; no re-check; every change audited; no email | C1 |
| Category changes | Add (identifier typed once), change the names, reorder, deactivate and reactivate; never delete | C2 |
| The audit log screen | Every event, newest first, 50 a page; filters by time, kind, person and outcome; reading needs the permission only; no export | A1 |
| Client addresses | Shown only when one event is opened | A2 |
| Reading is recorded | Each search is an event (the filters, not the results) | A3 |
| Keeping events | Kept for good, append-only; revisit before launch | A4 |
| The contact form | Anyone; name, an address to answer to, topic, optional gift reference, message; no attachment; card numbers refused; "Other" opens it | F1 |
| Where a message goes | Stored and read on `/admin/messages`; also emailed to info@apv.life with the sender as Reply-To | F2 |
| The sender | Never emailed | F3 |
| Abuse | 3 an hour and 10 a day per client address; 100 a day for the site (replaced by B1); a hidden field; no CAPTCHA | F4 |
| Keeping messages | Deleted after 12 months; a super administrator can delete one sooner, audited without its text | F5 |
| Recipient values | Keep refusing card-shaped numbers; SA 3.5 says so and states NFC | O1 |
| Invisible and direction characters | DL 3.3's list for staff display names, identity checks, method names, category labels and the contact name; stored values unchanged | O2 |
| Field errors | Recipient fields, instructions and the attestation show their own error | O3 |

| Contact limits, after the backend review | Per client address 3 an hour and 10 a UTC day (counters kept 25 hours); the site 20 stored messages in the last 60 minutes, replacing 100 a day | B1 (M1, L5) |
| Who acted, in the audit log | Recorded correctly from 0.13.0: a visitor not signed in and a scheduled task are `system` (the task named), the account concerned is the target | B2 (M3) |
| Recipient labels and values | Also follow the name rule (invisible and direction characters), on the screen and in the definition file | B3 (L2) |
| Opening one audit event | Recorded (`audit.event_opened`), never the address shown; replaces "opening one event is not recorded" of A3 | B4 (N6) |
| Whose event was opened | `audit.event_opened` names the opened event's account as target | B5 (re-check Nc) |
| The refinements | D6, D7, D8, D9, D11, D12, D13 and D16 as refined, and the re-check fixes, confirmed | After the re-check |

Also decided that day: messages of support and recurring giving are dropped for now; search stays as built.

## Design choices to review

| # | Choice | Where | Why |
|---|---|---|---|
| D1 | Two categories cannot have the same label in one language (compared after NFC, ignoring case): 409 `category_label_taken`. | 2.2, 2.3 | Two categories with one name could not be told apart in the filter or the case form. |
| D2 | The last active category cannot be deactivated: 409 `category_last_active`. | 2.5 | A new case must always have a category to pick. |
| D3 | Every category change locks every category's row, in identifier order, before reading anything. | 8.1 | There are few; the label, order and last-active checks need them all. Two changes then run one after the other. |
| D4 | A new category is created active, last in the order; at most 100 categories (409 `category_limit_reached`). | 2.2 | It can be given to a case at once; it shows in the public filter with no case until then. The limit bounds the list, the order request and the public filter. |
| D5 | The list gives each category's number of cases, drafts included. | 2.1 | To decide whether to deactivate one. |
| D6 | Event types are grouped into eleven kinds by a fixed table (`access`, `email`, `staff`, `cases`, `money`, `payment_methods`, `team`, `categories`, `contact`, `audit`, `other`); a later contract places its own types. **Refined (N1):** `email.*` has its own kind. | 3.2 | The filter needs a stable mapping; staff changes are told apart from other account events. |
| D7 | The search is `POST /admin/audit/search`, with the filters in the body; **refined (M2):** "Older" pages by an opaque cursor the server signs for a recorded search and its filters; `from` and `to` are calendar days in the organization's time zone; a deleted account shows as `deleted`. | 3.1 | No email address goes in a URL (a rule of `tools/check-openapi.mjs`), and a search writes an event; stable pages while new events arrive; the screen speaks in local days. |
| D8 | Only the first page of a search is recorded (`audit.searched`), with the filters; the person filter is recorded as the account it matched, never as the text typed. **Refined (M2, N2):** that account is the record's target; the record is written after the read, so it is not on its own first page; "Older" can only follow a recorded first page. | 3.4 | One record per search, as decided, that cannot be skipped, and no typed address in the log. |
| D9 | The hidden field is `website`; a request that fills it is answered 202 and dropped, and still counts toward the per-address limits. **Refined (N7):** any length within the body's 16 KiB. | 4.4 | A robot learns nothing, and keeps paying the limits. |
| D10 | A whole tracking code is refused in `giftReference` (`tracking_code`). | 4.1 | It is the secret that shows a gift's status; the organisers need the reference only. |
| D11 | A message is refused when it *contains* a card number or a whole tracking code, not only when it *is* one. **Refined (L4):** the matching rules are stated (they err toward refusing); line breaks are U+000A only. | 4.1 | A message is free text: the rule of DL 3.3 is applied to what is inside it. |
| D12 | The per-address counters are taken before the body is read; the site counter counts stored messages only; over it, 503 `contact_paused`. **Refined (M1, B1):** the daily per-address rows are kept 25 hours; the site bound counts stored messages in the storing transaction, under a lock. | 4.3 | Every attempt costs a robot; robots caught by the hidden field cannot close the form for everyone. |
| D13 | The organisers' copy goes to `apv.contact.to-address` (default `apv.email.reply-to`), with Reply-To the sender, in the site's default language, in class 3 of EM 2.3 with the sign-up share. With email off, the message is stored only. **Refined (L3):** its own outbox kind, `Reply-To` stored per row, no contact line in the footer, outside EM 9's per-recipient limit, one default. | 4.5 | Anyone can trigger it, so it must never delay a reset link, a security notice or a gift email. |
| D14 | `contact_messages.read` also covers marking a message answered or open, and deleting it. | 5 | All three are the super administrator's; a second permission would change nothing. |
| D15 | A daily task deletes messages after 365 days (configuration); one audit record per run that deletes any. | 5.4 | F5, without one record per message. |
| D16 | The name rule of DL 3.3 applies to **every** display name, donors' included, wherever it is set (sign-up, staff creation, the operator commands), not only staff's. **Refined (L1):** no operation changes a donor's name today; the words that implied one are gone. | 6.1 | I&S 2.1 is one rule for every account; a donor's name is shown to staff beside others. Stored values are not changed. |
| D17 | A message sent while signed in records the account, shown on the messages screen. | 4.1, 5.1 | Tells the organisers who wrote without asking them to search. |

## Compatibility

Additions, and two narrowings. `Permission` gains `categories.manage`; `audit.read` and `contact_messages.read` are now returned in `Account.permissions`. `ErrorCode` gains ten codes and the field code `tracking_code` (clients treat an unknown code as a generic failure for its status). The narrowing (6.1): display names (sign-up included), identity checks and payment-method names that hold a direction or invisible character are now 400 `invalid_format`; values already stored are kept. The operator commands refuse such values with a message. Recipient labels and values follow the same list (B3); published details stay until replaced. Also, from 0.13.0, who is recorded as acting changes for attempts before sign-in and for scheduled tasks (B2); nothing reads those columns before this milestone.

## Backend review of c73d7d2

"Contract 0.13.0 Backend Review (c73d7d2)", 2026-12-05: buildable; no audit event holds a gift's private details; the kinds table covers every type written today; the paths and their 405 answers hold. Each finding as taken:

| # | Finding | Taken |
|---|---|---|
| M1 | Daily counters do not fit the counter mechanism (rows kept 2 hours, DL 12.2's 60 minutes) | Owner answer B1: the per-address day is the UTC day, its rows kept 25 hours, a refusal until the day ends; the site bound is 20 stored messages in the last 60 minutes (SI 4.3, D12) |
| M2 | A plain `before` lets a search skip its record | A signed cursor of a recorded search (SI 3.1, 3.4, D7, D8); `AuditCursor` in the API |
| M3 | Recorded actors do not match SI 3.1 | Owner answer B2: recorded correctly from 0.13.0 (SI 3.1, I&S 10.1) |
| L1 | No operation changes a donor's name | Wording (SI 6.1, D16, I&S 2.1, test 6.1) |
| L2 | The definition file holds no method name | Wording (SI 6.1, SA 3.2, test 6.3); owner answer B3: the name rule also for recipient labels and values |
| L3 | The organisers' copy: per-row Reply-To, footer, EM 9, two defaults | SI 4.5 and 11, EM 2.3, EM 9 and the configuration table (D13) |
| L4 | The "contains" rules | Stated in SI 4.1 (D11); tests 4.4b |
| L5 | Ten addresses could close the form for a day | Owner answer B1 (hourly site bound) |
| L6 | Test error codes | Tests 1.5, 2.5, 4.4 |
| N1 | `email.*` under `access` | A kind of its own (D6) |
| N2 | `audit.searched`'s target; its own record on the first page | SI 3.4, 9 (D8) |
| N3 | Lock modes; a case taking a category being deactivated | SI 8.1; test 2.15 |
| N4 | Case folding for D1 | SI 2.2 |
| N5 | "No other staff read" | SI 5.1 |
| N6 | Opening one event | Owner answer B4: recorded (SI 3.3, 9) |
| N7 | `website` length | Any length within the body (D9) |
| N8 | Time in the tests | Tests 3.4, 5.4; `expiresAt` is "from" |
| N9 | Each field's whole rule | The table of SI 6.1 |
| N10 | Wording: `{language}`, the message block, `DisplayName` | SI 11; the `DisplayName` description |

## Backend re-check of 87e6d74

"Contract 0.13.0 Backend Re-check (87e6d74)", 2026-12-05: every finding of c73d7d2 taken and buildable. New findings as taken:

| # | Finding | Taken |
|---|---|---|
| R1 | The B2 actor rule went by event type; `session.sign_in` and `session.throttled` are also written after the password | The actor is defined by what the request proved (its session, its right password or a valid link); the three lists in SI 3.1; I&S 10.1, `AuditActor`; test 3.5b |
| R2 | Tasks missing; sweeps run by their command | Every scheduled task is `system` with a `task` detail, the list completed; a sweep run by its command is `operator` (SI 3.1) |
| R3 | The cursor not tied to the account; it carried a hash of the filters | Signed over the search, the last event, the account and the filters, which it does not carry; the site's hash key with its own label; 400 field `before`, `invalid_value`; test 3.2b |
| R4 | The contains rules refuse most long numbers | A tracking code must stand alone; the 400 says how to write a long number (SI 4.2); test 4.4b |
| Na | EM 2.5's footer row | Excepts the organisers' copy |
| Nb | Test 2.15 wording | A new case, or one changing to `housing` |
| Nc | `audit.event_opened`'s target; deletion frees places | Owner answer B5; SI 5.3 |

## After the independent review: wording as built

The independent review (vault, "M8 Independent Acceptance Report (c74fbf9)") and its re-checks found no contract defect beyond F2 and F4, which the owner decided. Three points are written down as built and decided; no operation, schema or version changes.

| Point | Where |
|---|---|
| White space is every character with Unicode's White_Space property, the no-break spaces included (owner decision of 2026-12-06 on F4) | DL 3.3; test 6.6b |
| A recipient label and the instructions that are a payment card number are refused like a value, as the server has done since 0.12.0 | SI 6.1, 6.2; SA 3.5; test 6.5 |
| The letter or digit beside a tracking code is a whole character of Unicode's L or N categories, in any script (re-check R1) | SI 4.1; test 4.4c |

The owner kept F2 as written: card numbers and tracking codes are found with a single space or dash between digits (card numbers) or groups (tracking codes) (SI 4.1, D11).

The backend agent reviewed dc27013 (vault, "Contract M8 Wording Backend Review (dc27013)"): OK to merge. Taken: L1, what the operator commands trim (DL 3.3); N2 and N3, this section's wording; "no surrounding white space" added to DL 3.3's scope. N1 (a card number with white space at an end is refused as `card_number` or `invalid_format` depending on the character) needs no change: both refuse, nothing is stored.

## For the backend build

A category write path with locks (8.1) and the audit events of section 9; the audit read with its kinds table (3.2), page by `id`, and `audit.searched`; a `contact_message` table (identifier `cmsg_…`, the fields of 5.1, `account_id` nullable, `answered_at`, `answered_by_account_id`), its counters, brake and daily expiry; the organisers' email kind in class 3; the name rule of 6.1 wherever a display name, identity check, method name or recipient label or value is accepted. From the review: an index on `audit_event.actor_account_id` for the person filter; the `email_outbox` category check widened for the organisers' copy, with a per-row `Reply-To`; `Permissions.operational` returning the three permissions; the actor recording of 3.1 (B2, R1, R2), which changes `AuditEvent.account()` and the identity, task and sweep writers, and the integration tests that read the actor and target columns; the signed cursor of 3.1 (R3), with the audit insert returning the record's number; a scope-aware maintenance delete (or a table of their own) so the daily contact rows are kept 25 hours.
