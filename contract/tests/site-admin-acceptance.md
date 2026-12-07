# Site administration acceptance tests

The tests the milestone 8B implementation must pass. The rules are in `../site-administration.md` ("SI"); the decisions in `../M8A-review.md`. Same conventions as `money-acceptance.md`: **API** over HTTP against real PostgreSQL; **B** a real browser against the real backend; every email read from the local mail catcher; fictional accounts and data only.

## 1. Permissions and order of checks

| # | Test | Expected | B |
|---|---|---|---|
| 1.1 | An administrator; an administrator with `can_disburse`; a donor; signed out; a pending second factor; on every operation of SI 8 except `POST /contact` | 403; 403; 403; 401; 401 `mfa_required`. The category, event or message named is never looked at | |
| 1.2 | `GET /me` of the owner; of an administrator | `categories.manage`, `audit.read` and `contact_messages.read` listed; none listed | |
| 1.3 | Each change of SI 2 and 5, and `POST /contact`, without the CSRF token; from another origin | 403 `csrf_invalid`; 403 `forbidden` | |
| 1.4 | Every operation of SI 8 with the server's email off | Each works as with email on; only the organisers' copy (SI 4.5) is not queued | |
| 1.5 | No operation of this contract asks for the re-check; activate, deactivate and delete sent with a body | A change without `reauth` applies; `reauth` in a body is 400 with field code `unknown_field`; a non-empty body where none is defined is 400 `validation_error` (I&S 9.3) | |
| 1.6 | 61 category changes in one minute by one account | The 61st is 429 (the staff write counter, shared with every staff screen) | |

## 2. Categories

| # | Test | Expected | B |
|---|---|---|---|
| 2.1 | `GET /admin/categories` on the development data | The six categories by position, each active, with its number of cases; `no-store` | |
| 2.2 | Create `food` ("Food" / « Alimentation ») on the screen | 201; active, last; in `GET /site` and the public filter at the next page; the case form offers it; a card of a `food` case uses the illustration of `other` | B |
| 2.3 | Create `food` again; `Food` (upper case); `-food`; a 33-character identifier; a 101st category | 409 `category_exists`; 400; 400; 400; 409 `category_limit_reached` | |
| 2.4 | Create a category whose English label is "medical" (another case of "Medical") | 409 `category_label_taken`; nothing created | |
| 2.5 | Labels with a right-to-left override (U+202E), a zero-width space (U+200B), a soft hyphen (U+00AD), a tab, U+2028, a value not in NFC, 41 characters, a card number | 400 `invalid_format` for each, `too_long` for the 41 characters, `card_number` for the last; never repaired | |
| 2.6 | Rename `food` to "Food and water" / « Nourriture et eau »; send the same again | 200, the new names on the public pages at the next load; 409 `category_state_conflict` | B |
| 2.7 | Reorder: move `food` first; send the same order again; an order missing one category; an order naming one twice | 200, positions 1, 2, 3…, the public filter in that order; 409; 409; 400 | B |
| 2.8 | Deactivate `housing`, used by a public case | 200; the case keeps it and still shows its name; `GET /site` still lists it (inactive) while a public case uses it; the public filter list no longer offers it, though `?category=housing` still works; the case form no longer offers it for a new case, but keeps it for that case | B |
| 2.9 | Deactivate `food`, used by no public case | `GET /site` no longer lists it | |
| 2.10 | Deactivate every category but one, then the last | Each 200; the last 409 `category_last_active` | |
| 2.11 | Activate a category already active; deactivate one already inactive; an unknown identifier | 409; 409; 404 `category_not_found` | |
| 2.12 | Two creations sent at the same instant; a creation and an order at the same instant | Consecutive positions; the order applies to the list it read or answers 409, never a duplicate position, a 500 or a deadlock | |
| 2.13 | The audit log after 2.2 to 2.11 | One event per change (`category.created`, `renamed`, `order_set`, `activated`, `deactivated`) with the previous and new values and the actor; no email sent | |
| 2.14 | A lost answer on a creation, then the same creation sent again | 409 `category_exists`; the screen reads the list again and shows it | B |
| 2.15 | A new case, or a case changing to `housing`, saved while `housing` is deactivated at the same instant | Either the case is saved first and keeps it, or the deactivation is first and the case is refused as for any inactive category; never a deadlock or a 500 | |

## 3. The audit log

| # | Test | Expected | B |
|---|---|---|---|
| 3.1 | A search with no filter | 50 events, newest first, `next` set, the search's own `audit.searched` not among them; each with `id`, `occurredAt`, `type`, `kind`, `outcome`, `actor`, `target`, `details`; no `clientAddress`, no `requestId`; `no-store` | |
| 3.2 | Search again with `before` = `next` until it is null | Every event once, in decreasing `id`; none repeated or skipped while new events are written meanwhile; no new `audit.searched` | |
| 3.2b | `before` made up: a number written as text, a cursor changed by one character, the cursor of another search, the right cursor with other filters, another super administrator's cursor with the same filters | 400 on field `before`, `invalid_value`, each; nothing recorded | |
| 3.3 | Each `kind` of SI 3.2 | Only events of that kind, by the table; a sign-in under `access`, a staff link under `staff`, a confirmed gift under `money`, a published detail under `payment_methods`, a category change under `categories`, a gift-email opt-out under `email` | |
| 3.4 | `from` and `to` on one day, in the organization's time zone, around midnight there (events inserted by the test with chosen instants; the append-only rule allows inserts) | Events of that local day only; `from` after `to` is 400 | |
| 3.5 | `person` with an administrator's address; with an address that has no account; a failed sign-in by a visitor with the administrator's address | The events where they acted or were acted on; an empty list; the failed sign-in has `actor` `system` and the administrator as `target` | |
| 3.5b | Events of scheduled tasks (the retention task, the email outbox worker giving up a message, a case email job) and of an operator command, a sweep run by its command included; a password change by a signed-in administrator; a successful sign-in; a second-factor code accepted; a request for new recovery codes refused by its counter; a sign-in refused by its counter before the password | `system` with a `task` detail; `operator` with the operating-system user; the administrator as actor and no target; the account as actor, no target; the account as actor; the account as actor (`session.throttled`); `system` and no target | |
| 3.6 | `outcome=refused` | Only refused events (a refused re-check, a refused sign-up) | |
| 3.7 | `GET /admin/audit/events/{eventId}` for a sign-in | The event with `clientAddress` and `requestId`; one `audit.event_opened` with the event's number and kind and the signed-in account as target, never the address; an unknown identifier 404 `audit_event_not_found` | B |
| 3.8 | A first page of a search with a person filter, then "Older", then one event opened | Exactly one `audit.searched` event, with the filters and the account matched as target (or "no account"), never the address typed; one `audit.event_opened` | |
| 3.9 | An event of a donor account deleted since | `actor` or `target` shown as `deleted`, no name or address | |
| 3.10 | Every response of this section, the logs and the audit; the address bar and the server's access log during 3.5 | No password, code, link, token or session identifier; the address typed in the person filter in no URL and no log | |
| 3.11a | `GET /admin/audit/search`; `POST /admin/audit/events/1` | 405 with `Allow` | |
| 3.11 | The screen: the filters, the list in words in English and French, a type the screen does not know, "Older", opening an event | As SI 3.1 and 10; an unknown type shown as recorded | B |

## 4. The contact form

| # | Test | Expected | B |
|---|---|---|---|
| 4.1 | Signed out: a message about a gift with its reference, in French | 202; stored with `topic` `gift`, the reference, `locale` `fr`, no account; one email to the organisers' address (the catcher), in English, `Reply-To` the sender, the message and a link to `/admin/messages`; nothing to the sender's address | B |
| 4.2 | Signed in as a donor | The name and address filled in; 202; the message records the account | B |
| 4.3 | "Other" on the giving page | Opens the form with "giving another way" chosen | B |
| 4.4 | Each field out of its rule: a name with U+202E, an address of 5 characters, an unknown topic, a reference of three groups, a whole tracking code as reference, a message of 9 characters, of 2,001 characters, with a tab, with a carriage return, with U+2028, with a card number inside a sentence, with a whole tracking code inside a sentence; an unknown property | 400 with the field and its code (`invalid_format`; `too_short` for the address and the 9 characters; `too_long` for the 2,001; `tracking_code`; `card_number`; `unknown_field`); nothing stored or emailed; the card number and tracking code in no log | B |
| 4.4b | A message with "4111 1111 1111 1111 12/27"; "4111-1111-1111-1111"; a tracking code in lower case with spaces between its groups; a 10-digit phone number; a gift reference alone; a 20-digit number with dots between groups of four; a 64-character hexadecimal string | Refused `card_number`; `card_number`; `tracking_code`; accepted; accepted; accepted; accepted. Each refusal on the screen says how to write a long number | B |
| 4.4c | A message with a whole tracking code right after U+1D400 or U+10437, or right before U+1D7CE; one after U+1D400 and a space; one next to U+1F30D | Accepted, 202 and stored as typed; `tracking_code`; `tracking_code`. The same on the screen in Chromium, Firefox and WebKit | B |
| 4.5 | A message with line breaks | Stored with them; shown with them on the screen and in the email | |
| 4.6 | The hidden field filled in; filled with 10,000 characters | 202 each; nothing stored, emailed or audited; the request counted by the per-address counters | |
| 4.7 | 4 messages in one hour from one address; 11 in one UTC day (windows moved by the test clock); the counter rows 24 hours later | The 4th 429; the 11th 429, and again an hour later until the UTC day ends; `Retry-After` at most 60 minutes; the page says to try later or write to info@apv.life; the daily rows still there | B |
| 4.8 | A malformed body after 3 messages in the hour | 429, not 400 (the counters come before the body) | |
| 4.9 | 20 messages stored in 60 minutes from many addresses; the 21st; hidden-field requests beyond 20; a message once the oldest is 60 minutes old | 503 `contact_paused` with `Retry-After` until the oldest is 60 minutes old, one `contact.paused` audit record; the page says to write to info@apv.life; hidden-field requests still 202 and never close the form; accepted | B |
| 4.9b | Two messages from two addresses at the same instant with 19 stored in the last 60 minutes | Exactly one stored; the other 503 | |
| 4.10 | Email off | 202; the message stored and on the screen; no email queued | |
| 4.11 | A sender's name with characters that would break a subject line; HTML in the message | The subject carries the name without control characters; the HTML part shows the message as text, escaped, as its own block; the footer has no contact line; `Reply-To` is the sender, and the next email the site sends has `apv.email.reply-to` again | |
| 4.11b | Seven messages to the organisers in one day while a sign-up is requested for the organisers' address | Every copy queued (EM 9's per-recipient limit does not hold them), and the sign-up email sent | |
| 4.12 | Two messages sent at the same instant from one address at the hourly limit minus one | Exactly one stored; the other 429 | |

## 5. Contact messages

| # | Test | Expected | B |
|---|---|---|---|
| 5.1 | `GET /admin/contact-messages` | Open messages, newest first, 50 a page, with the fields of SI 5.1 and `counts`; `no-store`; `state=answered` and `all` filter | B |
| 5.2 | Mark a message answered; again; mark it open | 200 with `answeredAt` and `answeredBy`; 409 `contact_message_state_conflict`; 200 open again; each audited | B |
| 5.3 | Delete a message (with the screen's confirmation); again | 204, gone from every list; 404 `contact_message_not_found`; one `contact_message.deleted` event with identifier, topic and arrival only | B |
| 5.4 | The daily task with messages received 364, 365 and 366 days before (`receivedAt` from the application's clock, moved by the test) | The one older than 365 days deleted; one `contact_message.expired` event with the count 1, actor `system` and the task named; a run that deletes none writes nothing | |
| 5.5 | The dashboard | "Messages" card with the number open, "Categories" and "Audit log" cards, for the owner only | B |
| 5.6 | Reading the messages | No audit event written | |

## 6. Text rules carried over from milestone 7

| # | Test | Expected | B |
|---|---|---|---|
| 6.1 | A display name with U+202E, U+200B or U+00AD: `POST /admin/staff`, sign-up (`POST /auth/verify-email`), `create-admin`, `create-super-admin` | 400 `invalid_format` on the field, the operator commands refuse with a message; nothing changed; ZWNJ and ZWJ still accepted | B |
| 6.2 | An identity check with the same characters, on the screen and in `issue-password-reset` and `recover-staff-access` | Refused as 6.1 | |
| 6.3 | A payment method's names with the same characters: create, rename, `payment-method-create` | Refused as 6.1 | |
| 6.3b | A recipient label and a recipient value with U+202E or U+200B: on the screen, over HTTP, in the definition file of `payment-method-publish-details`; details published before with such a character | Refused as 6.1, nothing published; the old details still shown until replaced | |
| 6.4 | An account whose stored display name already holds such a character | Still signs in and is listed; changing anything else works | |
| 6.5 | A recipient value, a recipient label and the instructions that are a card number (16 digits, valid check digit), each in turn; a value not in NFC; on the screen, over HTTP, in the definition file | `card_number` on that field; `invalid_format`; nothing published | |
| 6.6 | On the payment-method screen: a C1 control in a recipient label, a value, the instructions, the attestation's "Who checked" | Each field shows its own error and `aria-invalid`; nothing sent; in Chromium, Firefox and WebKit | B |
| 6.6b | A category label, the contact name, a payment method name and a case title ending with U+00A0, U+2007 or U+202F, over HTTP | 400 `invalid_format` on the field; nothing stored (DL 3.3) | |
| 6.7 | Every screen and the contact form in English and French, light and dark, 360 and 1440 pixels, keyboard only, with a screen reader's labels | No overflow; every field labelled; focus after each change on what happened; the hidden field never reached by the keyboard or a screen reader | B |
