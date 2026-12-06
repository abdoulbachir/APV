# Site administration contract review (milestone 8A)

The contract for the rest of super administration: categories, the audit log and the contact form, with the three rules carried over from milestone 7. Contract and decisions only; no runtime code.

- Baseline: `main` at `be2c272` (milestone 7 merged).
- Branch: `contract/m8-site-admin`.
- Contract version: 0.13.0 (minor bump). Twelve operations (four reads, one public form, seven changes) and one permission are added. One input rule narrows: display names, identity checks and payment-method names refuse invisible and direction characters (D16).
- Status: **proposed.** The owner's decisions of 2026-12-05 are in force. The owner accepted D1 to D17 on 2026-12-05. The backend agent reviews c73d7d2.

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
| Abuse | 3 an hour and 10 a day per client address; 100 a day for the site; a hidden field; no CAPTCHA | F4 |
| Keeping messages | Deleted after 12 months; a super administrator can delete one sooner, audited without its text | F5 |
| Recipient values | Keep refusing card-shaped numbers; SA 3.5 says so and states NFC | O1 |
| Invisible and direction characters | DL 3.3's list for staff display names, identity checks, method names, category labels and the contact name; stored values unchanged | O2 |
| Field errors | Recipient fields, instructions and the attestation show their own error | O3 |

Also decided that day: messages of support and recurring giving are dropped for now; search stays as built.

## Design choices to review

| # | Choice | Where | Why |
|---|---|---|---|
| D1 | Two categories cannot have the same label in one language (compared after NFC, ignoring case): 409 `category_label_taken`. | 2.2, 2.3 | Two categories with one name could not be told apart in the filter or the case form. |
| D2 | The last active category cannot be deactivated: 409 `category_last_active`. | 2.5 | A new case must always have a category to pick. |
| D3 | Every category change locks every category's row, in identifier order, before reading anything. | 8.1 | There are few; the label, order and last-active checks need them all. Two changes then run one after the other. |
| D4 | A new category is created active, last in the order; at most 100 categories (409 `category_limit_reached`). | 2.2 | It can be given to a case at once; it shows in the public filter with no case until then. The limit bounds the list, the order request and the public filter. |
| D5 | The list gives each category's number of cases, drafts included. | 2.1 | To decide whether to deactivate one. |
| D6 | Event types are grouped into ten kinds by a fixed table (`access`, `staff`, `cases`, `money`, `payment_methods`, `team`, `categories`, `contact`, `audit`, `other`); a later contract places its own types. | 3.2 | The filter needs a stable mapping; staff changes are told apart from other account events. |
| D7 | The search is `POST /admin/audit/search`, with the filters in the body; "Older" pages by the last event's `id`; `from` and `to` are calendar days in the organization's time zone; a deleted account shows as `deleted`. | 3.1 | No email address goes in a URL (a rule of `tools/check-openapi.mjs`), and a search writes an event; stable pages while new events arrive; the screen speaks in local days. |
| D8 | Only the first page of a search is recorded (`audit.searched`), with the filters; the person filter is recorded as the account it matched, never as the text typed. | 3.4 | One record per search, as decided, and no typed address in the log. |
| D9 | The hidden field is `website`; a request that fills it is answered 202 and dropped, and still counts toward the per-address limits. | 4.4 | A robot learns nothing, and keeps paying the limits. |
| D10 | A whole tracking code is refused in `giftReference` (`tracking_code`). | 4.1 | It is the secret that shows a gift's status; the organisers need the reference only. |
| D11 | A message is refused when it *contains* a card number or a whole tracking code, not only when it *is* one. | 4.1 | A message is free text: the rule of DL 3.3 is applied to what is inside it. |
| D12 | The per-address counters are taken before the body is read; the site counter counts stored messages only; over it, 503 `contact_paused`. | 4.3 | Every attempt costs a robot; robots caught by the hidden field cannot close the form for everyone. |
| D13 | The organisers' copy goes to `apv.contact.to-address` (default `apv.email.reply-to`), with Reply-To the sender, in the site's default language, in class 3 of EM 2.3 with the sign-up share. With email off, the message is stored only. | 4.5 | Anyone can trigger it, so it must never delay a reset link, a security notice or a gift email. |
| D14 | `contact_messages.read` also covers marking a message answered or open, and deleting it. | 5 | All three are the super administrator's; a second permission would change nothing. |
| D15 | A daily task deletes messages after 365 days (configuration); one audit record per run that deletes any. | 5.4 | F5, without one record per message. |
| D16 | The name rule of DL 3.3 applies to **every** display name, donors' included (sign-up and later changes), not only staff's. | 6.1 | I&S 2.1 is one rule for every account; a donor's name is shown to staff beside others. Stored values are not changed. |
| D17 | A message sent while signed in records the account, shown on the messages screen. | 4.1, 5.1 | Tells the organisers who wrote without asking them to search. |

## Compatibility

Additions, and one narrowing. `Permission` gains `categories.manage`; `audit.read` and `contact_messages.read` are now returned in `Account.permissions`. `ErrorCode` gains ten codes and the field code `tracking_code` (clients treat an unknown code as a generic failure for its status). The narrowing (6.1): display names (sign-up included), identity checks and payment-method names that hold a direction or invisible character are now 400 `invalid_format`; values already stored are kept. The operator commands refuse such values with a message.

## For the backend build

A category write path with locks (8.1) and the audit events of section 9; the audit read with its kinds table (3.2), page by `id`, and `audit.searched`; a `contact_message` table (identifier `cmsg_…`, the fields of 5.1, `account_id` nullable, `answered_at`, `answered_by_account_id`), its counters, brake and daily expiry; the organisers' email kind in class 3; the name rule of 6.1 wherever a display name, identity check or method name is accepted. To confirm in the backend review: that no event's details hold a gift's private details (a payer's name or note, DL 4 and 14), which would then be shown on the audit screen after the gift's own copy is erased.
