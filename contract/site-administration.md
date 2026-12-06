# Site administration: categories, the audit log and the contact form

Rules behind contract 0.13.0 (milestone 8): the category screen, the audit log screen, the public contact form and the screen where its messages are read, and three rules carried over from milestone 7. Tags: **[Approved]** is an owner decision (the M8A answers of 2026-12-05, `docs/decisions.md`); **[M8 design]** is a design choice of `M8A-review.md` (D1 to D17), accepted by the owner on 2026-12-05. Untagged rules carry over from the contracts they cite.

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
- **[M8 design, D1]** A label equal to another category's label in the same language, compared after NFC and ignoring case, is 409 `category_label_taken`: two categories with one name could not be told apart in the filter.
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
| `before` | **[M8 design, D7]** For "Older": the `id` of the last event of the previous page, with the same filters. The answer's `next` is that value when more events match, otherwise null. |

Each event in the list:

| Field | Content |
|---|---|
| `id` | The event's number, increasing with time |
| `occurredAt` | The instant |
| `type` | The event type as recorded, such as `payment_method.details_published` |
| `kind` | Its kind (3.2) |
| `outcome` | `success`, `failure` or `refused` |
| `actor` | Who acted: an account (`accountId`, `displayName`, `email`), the operator (`operator`: the operating-system user of the command), or nobody (`system`: a scheduled task, or a visitor who is not signed in). **[M8 design, D7]** An account deleted since then is shown as `deleted`, with no name or address. |
| `target` | The account acted on, in the same form, or null |
| `details` | The event's details as recorded: a list of `name` and `value` texts, by name, with a fixed set of names per event type (I&S 10.1). Never a password, code, link, token or session identifier; none is ever recorded. A keyed hash of an address (`email_hash`, I&S 7) is shown as recorded: it cannot be turned back into the address. |

The screen shows each type in words, in English and French; a type it does not know is shown as recorded. Reading needs `audit.read` only: no re-check, **[Approved, M8A A1]** no export.

### 3.2 Kinds

**[M8 design, D6]** Every event type belongs to one kind, by this table. A type added by a later contract is placed by that contract; until then it is `other`.

| `kind` | Shown as | Event types |
|---|---|---|
| `access` | Sign-ins and accounts | `session.*`, `mfa.*`, `email.*`, `credential.redeem`, and every `account.*` not listed under `staff` |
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

`GET /admin/audit/events/{eventId}` answers one event: the fields of 3.1, and also `clientAddress` (the client address recorded, or null) and `requestId`. **[Approved, M8A A2]** The client address is shown only here, when one event is opened: never in the list and never as a filter. An unknown identifier is 404 `audit_event_not_found`.

### 3.4 Reading the log is recorded

**[Approved, M8A A3]** **[M8 design, D8]** Each search is an event of its own, `audit.searched`: a search without `before` (its first page) writes one, with the filters used. The `person` filter is recorded as the account it matched, or as "no account", never as the text typed. "Older" pages and opening one event (3.3) write nothing.

### 3.5 Kept for good

**[Approved, M8A A4]** Unchanged: events are append-only and kept for good, with their client addresses. To revisit before launch, with the nonprofit's privacy policy.

## 4. The contact form

**[Approved, M8A F1]** Anyone can write to the organisers from the contact page, signed in or not. The address info@apv.life stays on the page beside the form, with its advice (never send a card number, a bank password, a code or a whole tracking code).

### 4.1 The message

`POST /contact`, in any session state, with the CSRF token as every `POST` (I&S 9). The body is JSON, at most 16 KiB; an unknown property is 400 `unknown_field`.

| Field | Rule |
|---|---|
| `name` | 1 to 80 characters, the name rule of 6.1 |
| `email` | The address to answer to: 6 to 254 characters, the address rule of I&S 2.1 (as `POST /admin/staff`) |
| `topic` | `gift` (a gift), `case` (a case), `giving` (giving another way), `other` (something else) |
| `giftReference` | Optional. A gift's reference, the first two groups of its tracking code (`DonationReference`, such as `ABCD-2345`). **[M8 design, D10]** A whole tracking code is 400 with field code `tracking_code`: it is the secret that shows a gift's status (DL 5), and the organisers never need it. |
| `message` | 10 to 2,000 characters. The text rule of DL 3.3, except that line breaks are allowed. **[M8 design, D11]** A message that contains a payment card number (13 to 19 digits once spaces and dashes are removed, with a valid check digit) is 400 `card_number`, and one that contains a whole tracking code is 400 `tracking_code`; neither is stored or logged. |
| `website` | **[M8 design, D9]** The hidden field of 4.4. People leave it empty or leave it out. |

Accepted: 202, with no body. The message is stored with the instant, the language of the page (`Accept-Language`, `en` or `fr`) and, **[M8 design, D17]** when the session is fully signed in, the account. No other request of this contract creates a message.

A signed-in person finds their display name and their account's address filled in; they may change both. The giving page's "Other" (DL 2.3) opens the form with `giving` chosen.

### 4.2 What the page says

- **202:** the message was sent; the organisers answer by email at the address given; the form is emptied.
- **400:** each refused field shows its own error, as every form.
- **429** (4.3): "You have sent several messages already. Try again later, or write to info@apv.life."
- **503 `contact_paused`** (4.3): "The form is closed for the moment. Write to info@apv.life." The address is always on the page.

### 4.3 Limits

**[Approved, M8A F4]** Counters use the mechanism of DL 12.2 (keyed hashes, counted before the work is done). The values are configuration, never below one.

| Counter | Limit | When exceeded |
|---|---|---|
| Messages per client address | 3 in 1 hour, and 10 in 1 day | 429 with `Retry-After` until the window ends, at most 60 minutes (DL 12.2) |
| Messages stored, whole site | 100 in 1 day | 503 `contact_paused` with `Retry-After`, at most 60 minutes. One audit record each time it starts to hold, as the brakes of DL 12.3. |

**[M8 design, D12]** The per-address counters are taken at step 5, before the body is read, so every attempt counts, a refused one included. The site counter counts stored messages only, so robots caught by the hidden field (4.4) cannot close the form for everyone. No CAPTCHA (**[Approved, M8A F4]**: a third-party service that tracks visitors).

### 4.4 The hidden field

**[Approved, M8A F4]** **[M8 design, D9]** The form has a field named `website` that people do not see and is not offered to screen readers or the keyboard. A request where it holds anything is answered 202 like a real one, and nothing is stored, emailed or audited. It still counts toward the per-address counters.

### 4.5 The organisers' copy

**[Approved, M8A F2]** **[M8 design, D13]** Each stored message is also emailed, in the transaction that stores it, to the organisers' address `apv.contact.to-address` (configuration; by default the site's `apv.email.reply-to`, info@apv.life in production). It is sent:

- from the site's address, as every email (EM 2.1), with **`Reply-To` set to the sender's address**, so the organisers answer from their own mailbox;
- in the site's default language (`en`);
- in class 3 of EM 2.3, with the sign-up emails and within their share: anyone can trigger it, so it must never delay a reset link, a security notice or a gift email;
- with every value escaped in the HTML part (EM 2.5), and the sender's name stripped of control characters in the subject.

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
| `expiresAt` | When it will be deleted (5.4) |

The answer also carries `counts`: how many messages are open and how many answered. Reading is not recorded in the audit log, as no other staff read is.

### 5.2 Answered

`POST /admin/contact-messages/{messageId}/answered` with `answered` (true or false): marks the message answered, or open again. The value it already has is 409 `contact_message_state_conflict`. The site does not send the answer: the organisers answer by email (4.5).

### 5.3 Deleting

`POST /admin/contact-messages/{messageId}/delete`, with no body: deletes the message at once, for example when its sender asks, and answers 204. Audited without the message: its identifier, topic and arrival only. An unknown or already deleted message is 404 `contact_message_not_found`.

### 5.4 After 12 months

**[Approved, M8A F5]** **[M8 design, D15]** A daily task deletes every message received more than 365 days before. Each run that deletes any writes one audit record with the count. The number of days is configuration, never below one.

## 6. Text rules

### 6.1 Names: invisible and direction characters

**[Approved, M8A O2]** The name rule of DL 3.3 (no character that changes the direction of text, U+061C, U+200E, U+200F, U+202A to U+202E, U+2066 to U+2069; no character that shows as nothing, U+200B, U+FEFF, U+00AD, U+2060 to U+2064, U+180E, U+034F, U+115F, U+1160, U+3164, U+FFA0; ZWNJ, ZWJ and the variation selectors allowed) now also applies to:

- **[M8 design, D16]** every account's display name (I&S 2.1): staff, set in `POST /admin/staff` and the operator commands, and donors, at sign-up and when they change it, since I&S 2.1 is one rule;
- an identity check (SA 4.6, 4.7);
- a payment method's names (SA 3.2, 3.3) and the operator commands and definition file that set them;
- a category's labels (2.2, 2.3);
- the contact form's `name` (4.1).

Such a value is 400 `invalid_format` on the field, never stripped or repaired; the operator commands refuse it with a message and change nothing. Values already stored are not changed.

### 6.2 Recipient values

**[Approved, M8A O1]** Unchanged, and now written down in SA 3.5: every recipient value, label and instruction is in Unicode NFC, and a recipient value that is a payment card number is refused with `card_number`, on the screen, over HTTP and in the operator's definition file. A bank account number of that shape is refused too: bank details are not shown in this version (design doc, section 8).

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
| `POST /admin/audit/search` | Signed in | `audit.read` | The body: `from`, `to`, `kind`, `person`, `outcome`, `before` | Read counter (a search counts as a read) |
| `GET /admin/audit/events/{eventId}` | Signed in | `audit.read` | The path | Read counter; the event (404 `audit_event_not_found`) |
| `POST /contact` | Any | None | The body (4.1) | Step 5: the per-address counters (429). Step 8: the hidden field (4.4: 202, nothing more); the site counter (503 `contact_paused`) |
| `GET /admin/contact-messages` | Signed in | `contact_messages.read` | `state`, `before` | Read counter |
| `POST /admin/contact-messages/{messageId}/answered` | Signed in | `contact_messages.read` | The path; `answered` | Write counter; the message (404 `contact_message_not_found`); its state (409 `contact_message_state_conflict`) |
| `POST /admin/contact-messages/{messageId}/delete` | Signed in | `contact_messages.read` | The path | Write counter; the message (404) |

The permission is checked at step 6, before the path's identifier is looked at (I&S 1.4).

### 8.1 Locks

**[M8 design, D3]** A category change takes every category's row, in identifier order, before it reads anything: there are few, and the label (D1), order and last-active (D2) checks need them all. So two category changes run one after the other, and the checks of step 8 are made under the locks. A contact message's change takes its row.

## 9. Audit

| Event | Recorded |
|---|---|
| `category.created` | Category, labels, position, actor |
| `category.renamed` | Category, previous and new labels, actor |
| `category.order_set` | Previous and new order, actor |
| `category.activated`, `category.deactivated` | Category, actor |
| `audit.searched` | The filters (3.4), actor |
| `contact.paused` | The site counter started to hold (4.3) |
| `contact_message.answered`, `contact_message.reopened` | Message identifier, actor |
| `contact_message.deleted` | Message identifier, topic, when it arrived, actor (5.3) |
| `contact_message.expired` | How many were deleted (5.4) |

A stored contact message is not itself an audit event: it is its own record (section 5). No audit record holds a message's text, its sender's name or address.

## 10. Screens

- **Dashboard:** "Categories", "Audit log" and "Messages" cards, shown only with their permission. The Messages card shows how many are open.
- **`/admin/categories`:** the list of 2.1 (names in both languages, identifier, active, how many cases); "Add a category"; per category, change the names, move up or down, deactivate or activate. A category's identifier is shown as it will appear in addresses and is never offered for change.
- **`/admin/audit`:** the filters of 3.1 (kept in the page, never in its address), the list (time in the organization's time zone, the event in words, who, on whom, the outcome) and "Older"; opening a line shows its details and its client address (3.3).
- **`/admin/messages`:** open messages by default, answered or all on request; each with its topic, name, address (as a `mailto:` link), gift reference, language, signed-in account, the message, and "Mark answered" / "Mark open", "Delete" (with a confirmation).
- **`/contact`:** the form above the address and advice already there (4.1, 4.2). "Other" on the giving page links to `/contact?topic=giving`.

Both languages, both themes, phone and desktop widths, keyboard use and screen-reader labels, as every page.

## 11. Wording of the organisers' copy

In the site's default language (4.5). `{topic}` is "a gift", "a case", "giving another way" or "something else" / « un don », « un cas », « donner autrement », « autre chose ».

| | English | French |
|---|---|---|
| Subject | Contact form: {topic}, from {name} | Formulaire de contact : {topic}, de {name} |
| Body | {name} ({email}) wrote through the contact form about {topic}{, gift reference {giftReference}}{, while signed in as {account}}, in {language}: {message}. Reply to this email to answer them. The message is also on the site: {link to /admin/messages}. | {name} ({email}) a écrit par le formulaire de contact au sujet de {topic}{, référence du don {giftReference}}{, connecté en tant que {account}}, en {language} : {message}. Répondez à cet e-mail pour lui répondre. Le message est aussi sur le site : {link to /admin/messages}. |

The form's own texts are the frontend's. Every text goes to the final wording review.

## 12. Development data

Unchanged: the six categories of the first migration, and no contact message. A joint run adds a category through the screen and sends messages through the form.

## 13. Not in this milestone

- Messages of support and recurring giving: dropped for now (owner, 2026-12-05).
- Exporting the audit log; erasing its client addresses (A4, to revisit before launch).
- Answering a message from the site: the organisers answer from their mailbox (4.5).
- Passkeys (ADR 0002); card or gateway payments (never).
