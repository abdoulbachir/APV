# Site administration: categories, the audit log and the contact form

Rules behind contract 0.13.0 (milestone 8): the category screen, the audit log screen, the public contact form and the screen where its messages are read, and three rules carried over from milestone 7. Tags: **[Approved]** is an owner decision (the M8A answers of 2026-12-05, `docs/decisions.md`); **[M8 design]** is a design choice of `M8A-review.md` (D1 to D17), accepted by the owner on 2026-12-05 and refined after the backend review of c73d7d2 and its re-check of 87e6d74 (the refinements confirmed by the owner the same day); **[Approved, M8A B1]** to **B5** are the owner's answers of 2026-12-05 to the questions of those reviews. Untagged rules carry over from the contracts they cite.

Abbreviations: DL `donation-lifecycle.md`, I&S `identity-and-security.md`, EM `email.md`, SA `super-administration.md`, CA `case-administration.md`, TM `team-members.md`.

## 1. What this adds

| Area | Until now | From 0.13.0 |
|---|---|---|
| Categories | Six, written by the first migration; no screen, no command | The screen of section 2, for the super administrator (`categories.manage`, new) |
| The audit log | Read in the database only | The screen of section 3, for the super administrator (`audit.read`) |
| Contact | A page with the address info@apv.life (DL 2.3) | Also a form on that page (section 4), and a screen where its messages are read (section 5, `contact_messages.read`) |
| Text rules | As 0.12.1 | Section 6: invisible and direction characters, recipient values, field errors |

**[Approved, M8A decision 0]** One milestone. Nothing here moves money or changes who can sign in, so **[Approved, M8A C1]** none of it needs the re-check of SA 2: the session and the permission are enough. All three permissions are the super administrator's alone (I&S 1.2) and are returned in `Account.permissions` from 0.13.0.

**Email off** (EM 2.4) changes nothing in this document except the organisers' copy of a contact message (4.5): every screen and the form keep working.

## 2. Categories

Each case has one category (CA 2). The public pages show its name on the case card, and the list of cases can be filtered by it (`GET /cases?category=`). Unchanged: a category's identifier is never changed and never reused; a category is never deleted; a case keeps an inactive category until it is changed; `GET /site` lists every active category, plus every inactive one that a public case still uses, by `position` then `id`.

### 2.1 Reading

`GET /admin/categories` answers every category, active or not, by `position` then `id`. Needs `categories.manage`; never cached.

| Field | Content |
|---|---|
| `id`, `labels`, `position`, `active` | As `GET /site` |
| `cases` | **[M8 design, D5]** How many cases have this category, whatever their status, drafts included. Helps decide whether to deactivate it. |

### 2.2 Creating

**[Approved, M8A C2]** `POST /admin/categories` with `id` and `labels`.

- `id`: 2 to 32 lower-case letters, digits or hyphens, starting with a letter (`CategoryId`). An identifier that exists, active or not, is 409 `category_exists`.
- `labels`: English and French, 1 to 40 characters each, with the name rule of section 6.1. Otherwise 400 `invalid_format` (or `card_number`), never repaired.
- **[M8 design, D1]** A label equal to another category's label in the same language, compared after NFC and ignoring case, is 409 `category_label_taken`: two categories with one name could not be told apart in the filter. The comparison is made by the application under the locks of 8.1, with Unicode lower case and no locale rules, not by a database index, whose collation may fold ASCII only.
- **[M8 design, D4]** The category is created **active**, last in the order. It shows in the public filter at once, with no case until one is given it. At most 100 categories, active or not: the 101st is 409 `category_limit_reached`.

### 2.3 Names

`POST /admin/categories/{categoryId}` with `labels`. The current labels are 409 `category_state_conflict`; a label taken by another category is 409 `category_label_taken` (D1). Cases, cards and the filter show the new names at once. Audited with the previous and the new names.

### 2.4 Order

`POST /admin/category-order` with `categoryIds`: every category exactly once, active or not, in the order wanted. Positions become 1, 2, 3… An identifier given twice is 400. A list that is not exactly the current categories (one was created meanwhile), or that is the current order, is 409 `category_state_conflict` and changes nothing: read the list again. The route is not under `/admin/categories/` because `order` is a valid category identifier. The order is the filter's order on the public pages and the order of the case form's list.

### 2.5 Activating and deactivating

- `POST /admin/categories/{categoryId}/deactivate`. Cases that have the category keep it and still show its name: `GET /site` keeps listing it, inactive, while a public case uses it, and it still works as a filter value. The public filter list no longer offers it, and new cases, and cases whose category is changed, can no longer pick it (`Category.active`, CA 2). Already inactive is 409 `category_state_conflict`. **[M8 design, D2]** The last active category is 409 `category_last_active`: a new case must always have one to pick.
- `POST /admin/categories/{categoryId}/activate`. Already active is 409 `category_state_conflict`.

### 2.6 Answers

Activating and deactivating take no body. Every change answers the category as 2.1 gives it, 201 for a creation and 200 otherwise. The order answers the whole list. After a lost answer the screen reads the list again; a change sent again after it succeeded answers 409 (`category_exists`, `category_state_conflict`), never a second change.

### 2.7 Where a new category shows

`GET /site` is revalidated on every page load (`no-cache` with an `ETag`), so a change shows on the next page a visitor opens. A case card's illustration is chosen by category; a new category's cases use the illustration of `other`, and the six first categories keep theirs.

## 3. The audit log

**[Approved, M8A A1]** The super administrator reads every event of the audit log (I&S 10.1, and the events of every later contract): sign-ins, account changes, staff changes, cases, gifts, money out, payment methods, rates, the team, and from 0.13.0 categories and contact messages. Other records that are not audit events (a gift's history, DL 15; the email outbox, EM 2.2) are not part of it: they have screens of their own.

### 3.1 Reading

`POST /admin/audit/search` answers events newest first, 50 at a time. **[M8 design, D7]** It is a `POST`, with the filters in its body, because the person filter is an email address and no address travels in a URL in this contract (a rule of `tools/check-openapi.mjs`), where browsers and servers keep it, and because a search writes an audit event (3.4). Every filter is optional:

| Parameter | Meaning |
|---|---|
| `from`, `to` | Calendar days (`YYYY-MM-DD`) in the organization's time zone, both included. `from` after `to` is 400. |
| `kind` | One kind of section 3.2 |
| `person` | An email address: events where the account that now has this address acted or was acted on. An address that has no account finds nothing. |
| `outcome` | `success`, `failure` or `refused` |
| `before` | **[M8 design, D7]** For "Older": the previous answer's `next`, with the same filters. `next` is an opaque value the server issues for a recorded search: it carries the number of the search's `audit.searched` record and of the last event shown, and a signature over those two numbers, the account that searched and the filters (as checked, the address lower-cased); never the filters themselves. The key is the site's hash key with a label of its own, as the tracking code and the upload token use (DL 3.6): no new secret. A `before` that is not such a value, that another account uses, or that does not match the filters sent, is 400 on field `before`, code `invalid_value`. `next` is null when no older event matches. So "Older" always follows a recorded first page (3.4). |

Each event in the list:

| Field | Content |
|---|---|
| `id` | The event's number, increasing with time |
| `occurredAt` | The instant |
| `type` | The event type as recorded, such as `payment_method.details_published` |
| `kind` | Its kind (3.2) |
| `outcome` | `success`, `failure` or `refused` |
| `actor` | Who acted: the account (`accountId`, `displayName`, `email`) when the request proves to be its holder, by a session signed in as it (fully, or past its password while a second factor is owed) or, in the request itself, by its right password or one of its valid links; `operator`, with the operating-system user, for an operator command; or `system` otherwise: a request that proves no account, and a scheduled task, whose name is then the `task` detail. **[M8 design, D7]** An account deleted since then is shown as `deleted`, with no name or address. |
| `target` | The account the event is about, in the same form, when it is known and is not the actor; otherwise null. A wrong password with someone's address has `system` as actor and that account as target; a successful sign-in has the account as actor and no target. |
| `details` | The event's details as recorded: a list of `name` and `value` texts, by name, with a fixed set of names per event type (I&S 10.1). Never a password, code, link, token or session identifier; none is ever recorded. A keyed hash of an address (`email_hash`, I&S 7) is shown as recorded: it cannot be turned back into the address. |

**[Approved, M8A B2]** What is recorded changes from 0.13.0 to match these fields (I&S 10.1), by what each request proved, not by event type:

- **No actor**, the account as target when it is known: a wrong password (`session.sign_in`, failure); a sign-in refused by its counters before the password is checked (`session.throttled` at sign-in, which has no target, the counters running before the account is looked up); a refused link (`credential.redeem`, `account.email_confirmation`); a request that only names an address (`account.reset_requested`); a session the server ended because the account changed (`session.revoked`).
- **The account as actor**, no target: everything its holder did with a session past its password or with a valid link, such as a successful sign-in, the second factor (`session.second_factor`), enrollment (`mfa.enroll`, `mfa.enroll_confirm`), a redeemed link, a sign-up confirmed (`account.sign_up_confirmed`, `session.signed_in_by_sign_up`), `account.enrollment_window_closed`, `session.state_conflict`, and a counter that refuses a signed-in request (`session.throttled` on a password change, an account deletion, new recovery codes or a second-factor code).
- **`system`, named in a `task` detail**: every scheduled task: the retention task; the evidence, profile-picture, team-photo and case sweeps; the case email jobs; the email outbox worker; the contact expiry of 5.4. A sweep started by its operator command is recorded as that command (`operator`).

There is no production data yet; events written before 0.13.0 are shown as recorded.

The screen shows each type in words, in English and French; a type it does not know is shown as recorded. Reading needs `audit.read` only: no re-check, **[Approved, M8A A1]** no export.

### 3.2 Kinds

**[M8 design, D6]** Every event type belongs to one kind, by this table. A type added by a later contract is placed by that contract; until then it is `other`.

| `kind` | Shown as | Event types |
|---|---|---|
| `access` | Sign-ins and accounts | `session.*`, `mfa.*`, `credential.redeem`, and every `account.*` not listed under `staff` |
| `email` | Email | `email.*`: a message the outbox gave up, a gift-email opt-out, the operator's email commands |
| `staff` | Staff | `account.created`, `account.enabled`, `account.disabled`, `account.can_disburse_changed`, `account.staff_recovery`, `account.last_super_administrator_refused`, `credential.issued`, `reauth.*`, `staff.*`, `site.bootstrapped` |
| `cases` | Cases | `case.*`, `fund.*` |
| `money` | Gifts and money | `donation.*`, `money.*` |
| `payment_methods` | Payment methods and rates | `payment_method.*`, `exchange_rate.*` |
| `team` | Team | `team.*` |
| `categories` | Categories | `category.*` |
| `contact` | Contact messages | `contact.*`, `contact_message.*` |
| `audit` | Reading the audit log | `audit.*` |
| `other` | Other | Any other type |

### 3.3 One event

`GET /admin/audit/events/{eventId}` answers one event: the fields of 3.1, and also `clientAddress` (the client address recorded, or null) and `requestId`. **[Approved, M8A A2]** The client address is shown only here, when one event is opened: never in the list and never as a filter. An unknown identifier is 404 `audit_event_not_found`. **[Approved, M8A B4]** Opening an event is recorded: `audit.event_opened`, with the event's number and its kind, never the address shown. **[Approved, M8A B5]** Its target is the account the opened event was about (that event's target, or else its actor), so a search for that person shows who opened their events and saw their address.

### 3.4 Reading the log is recorded

**[Approved, M8A A3]** **[M8 design, D8]** Each search is an event of its own, `audit.searched`: a search without `before` (its first page) writes one, with the filters used. The `person` filter is recorded as the event's target, the account it matched, so a later search for that person shows who searched for them; an address that matched no account is recorded as "no account", never as the text typed. The search reads first and records after, in one transaction: its own record is not on its first page. "Older" pages write nothing; they can only follow a recorded first page (3.1). Opening one event writes `audit.event_opened` (3.3, B4).

### 3.5 Kept for good

**[Approved, M8A A4]** Unchanged: events are append-only and kept for good, with their client addresses. To revisit before launch, with the nonprofit's privacy policy.

## 4. The contact form

**[Approved, M8A F1]** Anyone can write to the organisers from the contact page, signed in or not. The address info@apv.life stays on the page beside the form, with its advice (never send a card number, a bank password, a code or a whole tracking code).

### 4.1 The message

`POST /contact`, in any session state, with the CSRF token as every `POST` (I&S 9). The body is JSON, at most 16 KiB; an unknown property is 400 `unknown_field`.

| Field | Rule |
|---|---|
| `name` | 1 to 80 characters, in Unicode NFC, the text rule of DL 3.3 and the name rule of 6.1; a name that is a payment card number is `card_number` |
| `email` | The address to answer to: 6 to 254 characters, the address rule of I&S 2.1 (as `POST /admin/staff`) |
| `topic` | `gift` (a gift), `case` (a case), `giving` (giving another way), `other` (something else) |
| `giftReference` | Optional. A gift's reference, the first two groups of its tracking code (`DonationReference`, such as `ABCD-2345`). **[M8 design, D10]** A whole tracking code is 400 with field code `tracking_code`: it is the secret that shows a gift's status (DL 5), and the organisers never need it. |
| `message` | 10 to 2,000 characters, in Unicode NFC. The text rule of DL 3.3, except that line breaks are allowed: U+000A only; a carriage return, U+2028 and U+2029 are `invalid_format`, never converted. **[M8 design, D11]** A message that contains a payment card number is 400 `card_number`, and one that contains a whole tracking code is 400 `tracking_code`; neither is stored or logged. The rules, which err toward refusing (the page says why): **a card number** is any 13 to 19 digits in a row, single spaces or dashes between digits ignored, with a valid check digit, looked for from every starting digit and at every length; **a tracking code** is five groups of four characters of the code's alphabet (DL 5), case ignored, separated by a dash, a space or nothing, standing alone: not preceded or followed by a letter or a digit, so a longer number or token is not one. **[As built, written down after the M8 re-check R1]** A letter or a digit is any character of Unicode's letter or number categories (L, N), in any script, ½ included, read as one whole character: one outside the Basic Multilingual Plane (U+1D400, U+10437, U+1D7CE) counts like any other. A symbol, an emoji or a lone surrogate is neither. |
| `website` | **[M8 design, D9]** The hidden field of 4.4. People leave it empty or leave it out. Any text is accepted there, of any length within the body's 16 KiB. |

Accepted: 202, with no body. The message is stored with the instant, the language of the page (`Accept-Language`, `en` or `fr`) and, **[M8 design, D17]** when the session is fully signed in, the account. No other request of this contract creates a message.

A signed-in person finds their display name and their account's address filled in; they may change both. The giving page's "Other" (DL 2.3) opens the form with `giving` chosen.

### 4.2 What the page says

- **202:** the message was sent; the organisers answer by email at the address given; the form is emptied.
- **400:** each refused field shows its own error, as every form. On the message, `card_number` and `tracking_code` also say what to do: "If it is not a card number, put a dot or a slash between groups of digits, or give only the last four." / « Si ce n'est pas un numéro de carte, mettez un point ou une barre oblique entre les groupes de chiffres, ou n'en donnez que les quatre derniers. » The card rule errs toward refusing: about half of all 15-digit numbers, and most longer runs, are taken for one.
- **429** (4.3): "You have sent several messages already. Try again later, or write to info@apv.life."
- **503 `contact_paused`** (4.3): "The form is closed for the moment. Write to info@apv.life." The address is always on the page.

### 4.3 Limits

**[Approved, M8A F4]** Counters use the mechanism of DL 12.2 (keyed hashes, counted before the work is done). The values are configuration, never below one.

| Counter | Limit | When exceeded |
|---|---|---|
| Messages per client address | 3 in 1 hour | 429 with `Retry-After` until the hour's window ends, at most 60 minutes (DL 12.2) |
| Messages per client address | **[Approved, M8A B1]** 10 in 1 day: the UTC day, a fixed window of the counters | 429 until the day ends, with `Retry-After` still at most 60 minutes, so the page says to try later or write to info@apv.life. The one counter that refuses for longer than DL 12.2's 60 minutes, by the owner's choice; it concerns one client address only. |
| Messages stored, whole site | **[Approved, M8A B1]** 20 in the last 60 minutes | 503 `contact_paused` with `Retry-After` until the oldest of them is 60 minutes old. One audit record per hour while it holds, as the brakes of DL 12.3. |

**[M8 design, D12]** The per-address counters are taken at step 5, before the body is read, so every attempt counts, a refused one included. Their rows are kept at least 25 hours, not 2 hours as the other counters of DL 12.2: a keyed hash of a client address, never the address, is then kept for a day. The site bound counts the stored messages themselves, in the transaction that would store one, under a lock, as the report brake of DL 12.3 does: robots caught by the hidden field (4.4) cannot close the form, and the form closes for at most an hour. No CAPTCHA (**[Approved, M8A F4]**: a third-party service that tracks visitors).

### 4.4 The hidden field

**[Approved, M8A F4]** **[M8 design, D9]** The form has a field named `website` that people do not see and is not offered to screen readers or the keyboard. A request where it holds anything, of any length, is answered 202 like a real one, and nothing is stored, emailed or audited. It still counts toward the per-address counters.

### 4.5 The organisers' copy

**[Approved, M8A F2]** **[M8 design, D13]** Each stored message is also emailed, in the transaction that stores it, to the organisers' address `apv.contact.to-address` (configuration; by default the value of `apv.email.reply-to`, info@apv.life in production). It is sent:

- from the site's address, as every email (EM 2.1), with **`Reply-To` set to the sender's address**, so the organisers answer from their own mailbox. The outbox row carries its own `Reply-To`, encrypted with the recipient and the content (EM 2.2); every other email keeps `apv.email.reply-to`;
- in the site's default language (`en`);
- as an outbox kind of its own, placed in class 3 of EM 2.3 for the pace only, with the sign-up emails and within their share: anyone can trigger it, so it must never delay a reset link, a security notice or a gift email;
- outside EM 9's per-recipient limit on emails asked for by someone else: the organisers' address receives up to the site bound of 4.3, and neither these copies nor a sign-up email to that address is held back by the other;
- with every value escaped in the HTML part (EM 2.5), and the sender's name stripped of control characters in the subject;
- with a footer that has no contact line (EM 2.5), the mission line only: a reply goes to the sender.

Its text is in section 11. With email off, nothing is sent: the message is stored and read on the screen of section 5. The copy in the organisers' mailbox is outside the site: the deletion of 5.3 and 5.4 does not reach it.

### 4.6 Nothing goes to the sender

**[Approved, M8A F3]** The site never emails the address typed in the form, not even a copy: it could be anyone's, and the form would become a way to send mail to strangers. The page's confirmation is the only acknowledgement.

## 5. Contact messages

**[Approved, M8A F2]** The super administrator reads the messages on `/admin/messages`. **[M8 design, D14]** `contact_messages.read` (I&S 1.2) covers reading them, marking them answered and deleting them: all three are the super administrator's.

### 5.1 Reading

`GET /admin/contact-messages` answers messages newest first, 50 at a time. `state` is `open` (the default), `answered` or `all`; for "Older", `before` is the previous answer's `next`, an opaque value (the messages' identifiers are random, so it cannot be one). Never cached.

| Field | Content |
|---|---|
| `id`, `receivedAt` | The message's identifier (`cmsg_…`) and when it arrived |
| `name`, `email`, `topic`, `giftReference`, `message`, `locale` | As sent (4.1) |
| `account` | The account that was signed in when it was sent (`accountId`, `displayName`, `email`), `deleted` if it no longer exists, or null |
| `answeredAt`, `answeredBy` | When it was marked answered and by whom (display name), or null |
| `expiresAt` | From when it is deleted: the first daily run after it deletes it (5.4) |

The answer also carries `counts`: how many messages are open and how many answered. Reading is not recorded in the audit log, as no other staff list is.

### 5.2 Answered

`POST /admin/contact-messages/{messageId}/answered` with `answered` (true or false): marks the message answered, or open again. The value it already has is 409 `contact_message_state_conflict`. The site does not send the answer: the organisers answer by email (4.5).

### 5.3 Deleting

`POST /admin/contact-messages/{messageId}/delete`, with no body: deletes the message at once, for example when its sender asks, and answers 204. Audited without the message: its identifier, topic and arrival only. A deleted message no longer counts toward the site bound of 4.3, so after removing a flood the super administrator reopens the form. An unknown or already deleted message is 404 `contact_message_not_found`.

### 5.4 After 12 months

**[Approved, M8A F5]** **[M8 design, D15]** A daily task deletes every message received more than 365 days before. Each run that deletes any writes one audit record with the count (actor `system`, the task named, 3.1). `receivedAt` comes from the application's clock, so tests can move it. The number of days is configuration, never below one.

## 6. Text rules

### 6.1 Names: invisible and direction characters

**[Approved, M8A O2]** The name rule of DL 3.3 (no character that changes the direction of text, U+061C, U+200E, U+200F, U+202A to U+202E, U+2066 to U+2069; no character that shows as nothing, U+200B, U+FEFF, U+00AD, U+2060 to U+2064, U+180E, U+034F, U+115F, U+1160, U+3164, U+FFA0; ZWNJ, ZWJ and the variation selectors allowed) now also applies to:

- **[M8 design, D16]** every account's display name (I&S 2.1), wherever it is set: sign-up (`POST /auth/verify-email`), `POST /admin/staff`, `create-admin` and `create-super-admin`, and any later operation that sets it; I&S 2.1 is one rule for staff and donors;
- an identity check (SA 4.6, 4.7), on the screens and in `issue-password-reset` and `recover-staff-access`;
- a payment method's names (SA 3.2, 3.3) and `payment-method-create`;
- **[Approved, M8A B3]** a payment method's recipient labels and values (SA 3.5), on the screen, over HTTP and in the definition file of `payment-method-publish-details`: a direction mark can make a number read differently from what must be typed. Details already published stay as they are until replaced;
- a category's labels (2.2, 2.3);
- the contact form's `name` (4.1).

Such a value is 400 `invalid_format` on the field, never stripped or repaired; the operator commands refuse it with a message and change nothing. Values already stored are not changed.

Each field's whole rule, so nothing is left to guess:

| Field | Unicode NFC | No white space at either end; no control character, U+2028 or U+2029 | The list above | A payment card number refused |
|---|---|---|---|---|
| Display name, identity check | Not required (0.12.1) | Yes | Yes | No (0.12.1) |
| Payment method names | Yes | Yes | Yes | Yes |
| Recipient labels and values | Yes | Yes | Yes | Yes (6.2) |
| Category labels | Yes | Yes | Yes | Yes |
| Contact name | Yes | Yes | Yes | Yes |
| Contact message | Yes | Yes, line breaks (U+000A) allowed | No | Anywhere inside it (4.1) |

### 6.2 Recipient values

**[Approved, M8A O1]** Unchanged, and now written down in SA 3.5: every recipient value, label and instruction is in Unicode NFC, and a recipient value, a recipient label or the instructions in either language that is a payment card number is refused with `card_number`, on the screen, over HTTP and in the operator's definition file. **[As built since 0.12.0, written down after M8]** 0.13.0 named the values only; the server has always refused all three. A bank account number of that shape is refused too: bank details are not shown in this version (design doc, section 8).

### 6.3 Where errors show

**[Approved, M8A O3]** On the payment-method screens, a recipient label or value, the instructions and the attestation's fields each show their own error and are marked invalid (`aria-invalid`), as names and identity checks already are, instead of the form's general message. Frontend only.

## 7. Permissions

| Permission | Who | Since |
|---|---|---|
| `categories.manage` | Super administrator | **[Approved, M8A C1]** New in 0.13.0 |
| `audit.read` | Super administrator | I&S 1.2; returned in `Account.permissions` from 0.13.0 |
| `contact_messages.read` | Super administrator | I&S 1.2; returned from 0.13.0; covers 5.2 and 5.3 (D14) |

## 8. Order of checks

The steps of I&S 4.3 apply unchanged. Staff reads and writes use the account's counters of DL 12.2 (shared with every staff screen) at step 8.

| Operation | Session | Permission | Step 7 (400) | Step 8, in this order |
|---|---|---|---|---|
| `GET /admin/categories` | Signed in | `categories.manage` | | Read counter (429) |
| `POST /admin/categories` | Signed in | `categories.manage` | `id`, `labels` | Write counter; the locks of 8.1; `category_exists`; `category_label_taken`; `category_limit_reached` |
| `POST /admin/categories/{categoryId}` | Signed in | `categories.manage` | The path; `labels` | Write counter; locks; the category (404 `category_not_found`); the current labels (409 `category_state_conflict`); `category_label_taken` |
| `POST /admin/category-order` | Signed in | `categories.manage` | `categoryIds` (no repeat) | Write counter; locks; the list is the current categories and not the current order (409 `category_state_conflict`) |
| `POST /admin/categories/{categoryId}/activate`, `/deactivate` | Signed in | `categories.manage` | The path | Write counter; locks; the category (404); its state (409 `category_state_conflict`); the last active one (409 `category_last_active`) |
| `POST /admin/audit/search` | Signed in | `audit.read` | The body: `from`, `to`, `kind`, `person`, `outcome`, `before` (a cursor of this search with these filters, 3.1) | Read counter (a search counts as a read); the search; without `before`, `audit.searched` |
| `GET /admin/audit/events/{eventId}` | Signed in | `audit.read` | The path | Read counter; the event (404 `audit_event_not_found`); `audit.event_opened` |
| `POST /contact` | Any | None | The body (4.1) | Step 5: the per-address counters (429). Step 8: the hidden field (4.4: 202, nothing more); in the storing transaction, the site bound (503 `contact_paused`) |
| `GET /admin/contact-messages` | Signed in | `contact_messages.read` | `state`, `before` | Read counter |
| `POST /admin/contact-messages/{messageId}/answered` | Signed in | `contact_messages.read` | The path; `answered` | Write counter; the message (404 `contact_message_not_found`); its state (409 `contact_message_state_conflict`) |
| `POST /admin/contact-messages/{messageId}/delete` | Signed in | `contact_messages.read` | The path | Write counter; the message (404) |

The permission is checked at step 6, before the path's identifier is looked at (I&S 1.4).

### 8.1 Locks

**[M8 design, D3]** A category change takes every category's row `FOR NO KEY UPDATE`, in identifier order, before it reads anything: there are few, and the label (D1), order and last-active (D2) checks need them all. So two category changes run one after the other, and the checks of step 8 are made under the locks. `FOR NO KEY UPDATE`, not `FOR UPDATE`, so that a case write's foreign-key lock (`KEY SHARE`) never waits for it. A case write that checks that its category is active (CA 2) takes that row `FOR SHARE`, so a case cannot take a category while it is being deactivated. A contact message's change takes its row.

## 9. Audit

| Event | Recorded |
|---|---|
| `category.created` | Category, labels, position, actor |
| `category.renamed` | Category, previous and new labels, actor |
| `category.order_set` | Previous and new order, actor |
| `category.activated`, `category.deactivated` | Category, actor |
| `audit.searched` | The filters (3.4), actor; the account the person filter matched as target |
| `audit.event_opened` | The event's number and kind, actor; the opened event's account as target (B5); never its client address (3.3) |
| `contact.paused` | The site counter started to hold (4.3) |
| `contact_message.answered`, `contact_message.reopened` | Message identifier, actor |
| `contact_message.deleted` | Message identifier, topic, when it arrived, actor (5.3) |
| `contact_message.expired` | How many were deleted, actor `system`, the task named (5.4) |

From 0.13.0 the actor and target of every event, earlier contracts' included, are recorded as 3.1 says (B2). A stored contact message is not itself an audit event: it is its own record (section 5). No audit record holds a message's text, its sender's name or address.

## 10. Screens

- **Dashboard:** "Categories", "Audit log" and "Messages" cards, shown only with their permission. The Messages card shows how many are open.
- **`/admin/categories`:** the list of 2.1 (names in both languages, identifier, active, how many cases); "Add a category"; per category, change the names, move up or down, deactivate or activate. A category's identifier is shown as it will appear in addresses and is never offered for change.
- **`/admin/audit`:** the filters of 3.1 (kept in the page, never in its address), the list (time in the organization's time zone, the event in words, who, on whom, the outcome) and "Older"; opening a line shows its details and its client address (3.3).
- **`/admin/messages`:** open messages by default, answered or all on request; each with its topic, name, address (as a `mailto:` link), gift reference, language, signed-in account, the message, and "Mark answered" / "Mark open", "Delete" (with a confirmation).
- **`/contact`:** the form above the address and advice already there (4.1, 4.2). "Other" on the giving page links to `/contact?topic=giving`.

Both languages, both themes, phone and desktop widths, keyboard use and screen-reader labels, as every page.

## 11. Wording of the organisers' copy

In the site's default language (4.5). `{topic}` is "a gift", "a case", "giving another way" or "something else" / « un don », « un cas », « donner autrement », « autre chose ». `{language}` is the page's language: "English" or "French" / « anglais » ou « français ». The message is its own block, after the opening sentence, with its line breaks. The footer has the slogan, the name and the mission line, and no contact line (4.5).

| | English | French |
|---|---|---|
| Subject | Contact form: {topic}, from {name} | Formulaire de contact : {topic}, de {name} |
| Opening | {name} ({email}) wrote through the contact form about {topic}{, gift reference {giftReference}}{, while signed in as {account}}, in {language}: | {name} ({email}) a écrit par le formulaire de contact au sujet de {topic}{, référence du don {giftReference}}{, connecté en tant que {account}}, en {language} : |
| Then | {message}, as its own block | {message}, en bloc séparé |
| Closing | Reply to this email to answer them. The message is also on the site: {link to /admin/messages}. | Répondez à cet e-mail pour lui répondre. Le message est aussi sur le site : {link to /admin/messages}. |

The form's own texts are the frontend's. Every text goes to the final wording review.

## 12. Development data

Unchanged: the six categories of the first migration, and no contact message. A joint run adds a category through the screen and sends messages through the form.

## 13. Not in this milestone

- Messages of support and recurring giving: dropped for now (owner, 2026-12-05).
- Exporting the audit log; erasing its client addresses (A4, to revisit before launch).
- Answering a message from the site: the organisers answer from their mailbox (4.5).
- Passkeys (ADR 0002); card or gateway payments (never).
