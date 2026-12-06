# Email contract

Rules behind the operations of `openapi.yaml` version 0.8.1 tagged Email, the email parts of sign-up, reporting and review, and what the site sends by email: address proof at sign-up, password reset, gift emails and changing the address. The frontend and the backend each implement against this document in the email milestone's B phase. Nothing here is implemented yet.

Status: **approved** on 2026-11-30. The scope is the owner's decision of 2026-11-30 (all four parts below). The owner accepted the recommendation of every question of `EMAIL-review.md` except question 2, which the owner answered with designed HTML emails following the owner's design brief (section 2.5, 6.5 and 16), and settled the points where that brief and this contract differed. The rules that answer a question are marked **[Approved, EMAIL question N]**. Nothing is implemented before this contract is merged.

**Version 0.8.1** (owner decisions of 2026-11-30, after the 0.8.0 merge): sign-up asks only for the address and the language; the name and the password are chosen on the page the emailed link opens, which first checks the link (`POST /auth/verify-email/check`). The rule that the link needed the password chosen at sign-up, and its counter, are gone (4). The health-endpoint sentence of 2.3 is removed. `DonationDetail` gains `updatesEmail` (6.1). Marked **[0.8.1]**.

**Version 0.8.2** (owner decision of 2026-12-01, after the independent review of the email milestone, finding E4): the site-wide pace sends in priority order, account security first, then gift emails, then sign-up emails (2.3). No change to `openapi.yaml`, which stays at 0.8.1. Marked **[0.8.2]**.

**Version 0.8.3** (owner decision of 2026-12-01, after finding E2 of the same review): sign-up, resend and reset record the request and answer; the email worker then decides, in its own transaction, what the address calls for (2.2, 10, 11). Wording only: no change to `openapi.yaml` or to any answer. Marked **[0.8.3]**.

**Version 0.8.4** (owner decision of 2026-12-01, after finding R1 of the re-check): sign-up emails may use at most half of each hour's allowance, so account security and gift emails always have room (2.3). No change to `openapi.yaml`. Marked **[0.8.4]**.

Rule labels:

- **[Approved]** decided by the owner, or a rule of an accepted contract, restated here.
- **[Approved, EMAIL question N]** question N of `EMAIL-review.md`, answered by the owner on 2026-11-30.
- **[For review]** wording written in the approved frame and waiting for the owner's translation review (section 16).
- **[EMAIL-A design]** technical design proposed in this contract, to be implemented and verified in the B phase.

"I&S" is `identity-and-security.md`. "DL" is `donation-lifecycle.md`. "DA" is `donor-accounts.md`. "Gift" and "donation" mean the same thing.

The site still never processes a payment (DL, introduction). An email never asks for one.

## 1. What this adds

| Part | Operations | Section |
|---|---|---|
| Address proof at sign-up | `POST /auth/register` (changed: the address and language only, no account until the address is proved), `POST /auth/verify-email/check` **[0.8.1]**, `POST /auth/verify-email` (name and password chosen here), `POST /auth/verify-email/resend` | 4 |
| Password reset by email | `POST /auth/password-reset`, `POST /auth/set-password` (also takes an emailed reset link) | 5 |
| Gift emails | `updatesEmail` on `POST /donations`, `GET` and `POST /me/email-preferences`, `POST /email/opt-out`, `notifyDonor` on `POST /admin/donations/{donationId}/reject` | 6 |
| Changing the address | `POST /me/email/change`, `POST /auth/email-change/confirm`, `POST /me/email/verify` | 7 |
| Whether email works on this server | `emailAvailable` on `GET /auth/options` | 2.4 |

**[Approved]** scope, owner decision of 2026-11-30:

1. The email address is verified at donor sign-up, and sign-up opens in production once email works.
2. "Forgot your password" on the sign-in screen sends a reset link.
3. Gift emails to donors: confirmed, rejected, refunded or reversed.
4. A person can change their email address.

**What this ends.** I&S 2.2 kept public sign-up closed in production "until the site can prove that the person signing up controls the address". Section 4 is that proof. Opening sign-up in production stays a setting the owner turns on (section 2.4); this contract makes it possible, it does not turn it on.

## 2. Sending

### 2.1 Provider and configuration

**[Approved]** Plain SMTP submission with STARTTLS on port 587, so any provider works. The first one is Proton Mail (server `smtp.protonmail.ch`, a token per custom-domain address). Emails come from `info@apv.life`, with `Reply-To: info@apv.life`, and the display name is the site name. The domain's SPF, DKIM and DMARC are managed in Proton Mail. Links point to the site's configured public origin, never to a host taken from a request.

Everything is configuration; nothing in this list is in code, Git, a log or test output:

| Setting | Example | Notes |
|---|---|---|
| `apv.email.enabled` | `true` | False: the site sends nothing and says so (2.4). |
| `apv.email.smtp.host` | `smtp.protonmail.ch` | |
| `apv.email.smtp.port` | `587` | |
| `apv.email.smtp.username` | `info@apv.life` | |
| `apv.email.smtp.token` | — | **A production secret.** Created by the owner at the production step only, given to the server by the environment (`APV_SMTP_TOKEN`) or a file readable only by the service. Never in Git, a log, an error, a test or its output, at any level. |
| `apv.email.from-address` | `info@apv.life` | |
| `apv.email.from-name` | `APV-GAKASINAY` | The site name. |
| `apv.email.reply-to` | `info@apv.life` | |
| `apv.email.public-origin` | `https://www.apv.life` | **[Approved]** Scheme, host and optional port; nothing else. Every link in every email starts with it, and every link is checked against it before a message is queued. HTTPS outside `dev` and `test`. |
| `apv.email.outbox-key` | — | **A production secret of its own** (`APV_EMAIL_OUTBOX_KEY`): 32 random bytes, base64. Encrypts outbox rows (2.2). Not derived from, and never the same as, any other key of the site (the hashing key, the authenticator key). |
| `apv.email.outbox-previous-keys` | — | Only while a key is being replaced (2.2). |
| `apv.email.max-per-hour` | `200` | Site-wide pace (2.3). |
| `apv.contact.to-address` | The value of `apv.email.reply-to` | **[0.13.0]** Where the organisers' copy of a contact message goes (`site-administration.md` 4.5). |

**[EMAIL-A design]** Transport rules:

- **STARTTLS is required, never opportunistic.** A server that does not offer it, or a certificate that does not verify for the configured host, is a failed attempt (2.3), never a plaintext send. Authentication happens only inside TLS. TLS 1.2 at least.
- Connect timeout 10 seconds, read timeout 30 seconds, so a stuck provider cannot hold the worker.
- The SMTP library's own debug output (Jakarta Mail `mail.debug`) is off in every profile and refused at start-up if switched on: it prints the whole conversation, the token and the body included.

**Tests and development** use a local mail catcher (Mailpit or similar) in a disposable container, with STARTTLS and a certificate the test trusts, so the code path that runs in tests is the production one. No test, fixture or development profile holds a real provider's token.

**[Approved]** Because sign-up is closed whenever email is off, in every profile (2.4), the `dev` and `test` profiles **send to the local mail catcher by default**: email is on, the host is the catcher, and its port, the test certificate and a development outbox key (generated at start-up, never committed) come from the profile. Concretely:

- `dev`: the development Compose file runs the catcher beside the database; the `dev` profile points at it. Its web page shows what was sent.
- `test`: the integration tests start the catcher in a Testcontainers container, as they start PostgreSQL, and point the application at it.
- The acceptance harness runs the catcher in its own disposable container and reads the mail through the catcher's HTTP API: it lists the messages for one test address, takes the newest, reads its plain-text part, and finds the link by matching the configured public origin followed by the expected path. It never reads a token from the database or a log. Each scenario uses its own fictional address, so runs do not see each other's mail; the harness clears the catcher between passes.

A developer who wants email off sets `apv.email.enabled: false`, and sign-up is then closed, as everywhere.

### 2.2 The outbox

**[EMAIL-A design]** No request ever talks to the mail server. A change that sends an email writes an outbox row **in the same transaction as the change**, so the two commit together or not at all: a reset link is never sent for a reset that rolled back, and a confirmed gift is never confirmed without its email being queued.

**[0.8.3]** Sign-up, resend and reset work in two steps, so that their answer cannot tell whether the address has an account (11). The request writes one row and answers: the request's kind, language and client address, and the address sealed under the outbox key exactly as an outbox recipient. The email worker then handles the row in a transaction of its own: it does what the address calls for (a pending sign-up, the sign-up link, the "already has an account" email, a reset link, or nothing), applies the per-recipient counters, writes the audit record and the outbox row, and removes the request row, all committing together. A request row the worker fails to handle five times is left alone and later removed with the stale rows; nothing is sent for it. The 30 minutes of a reset link and the hours of a sign-up link start when the worker creates the link.

| Outbox row holds | Notes |
|---|---|
| Kind, locale, instants (created, earliest send, last attempt, sent or abandoned), attempt count, the last failure class | Kept 30 days after it is sent or abandoned, then deleted |
| The account or the gift it is about, when there is one | For the audit trail; never the address |
| The recipient address and the rendered message (subject, plain text and HTML) | **Encrypted** with AES-256-GCM under the outbox key (2.1), with the key's identifier stored beside it. Erased (set to null) as soon as the row is sent or abandoned |

The rendered message holds the link, which holds the token. The token is stored hashed in its own table (section 3); the only place its plain value exists after the request is this encrypted, short-lived copy. A database copy alone yields neither the addresses nor the links.

**The outbox key.** **[Approved]**

- It is its own secret, given by the environment like the SMTP token, and shared with no other use.
- **Missing or malformed:** the application refuses to start when email is on, in production and everywhere else (the `dev` and `test` profiles generate one, 2.1). With email off it is not needed.
- **Rotation:** the operator sets a new key as `apv.email.outbox-key` and moves the old one to `apv.email.outbox-previous-keys`, then restarts. New rows are encrypted under the new key; rows already queued are still read with the old one. After 72 hours (the longest a row can wait, 2.3) no unsent row uses the old key, and the operator removes it and restarts. A row whose key is no longer configured is abandoned, never sent in any other way, and counted in `email-status`. The keys are identified by a short fingerprint, never printed in full.

A worker sends rows whose earliest send instant has passed, taking each with `select … for update skip locked`, so two workers never send the same row and a slow send blocks nobody. One row is one message to one recipient.

**Delivery is at least once.** A crash after the mail server accepted a message and before the row was marked sent sends it again. Each row has a stable `Message-ID`, so mail clients can drop the duplicate. Nothing in a message is harmful twice.

### 2.3 Retries, and when the mail server is down

**[EMAIL-A design]**

| What happened | What the worker does |
|---|---|
| Accepted by the mail server (2xx) | Marked sent; recipient and message erased |
| A temporary failure: no connection, timeout, TLS failure, a 4xx reply | Tries again after 1, 2, 4, 8, 16, 32 and 60 minutes, then every hour |
| A permanent refusal (5xx), such as an unknown mailbox | Abandoned at once; not retried |
| Its link has expired, or the thing it is about changed (6.4) | Abandoned: a dead link is never sent |
| Still not sent 72 hours after it was queued | Abandoned |

**When the mail server is down,** nothing a person does fails because of it: every request still answers as it would, and the emails wait in the outbox. A reset link that cannot be delivered within its 30 minutes is abandoned; the person asks again when mail works. A gift email is sent when the server comes back, unless 72 hours have passed.

The operator sees it without reading addresses: the operator command `email-status` prints counts by kind and state and the age of the oldest unsent row, and each change between "sending" and "failing" writes one log line, with counts only. **[0.8.1]** There is no health endpoint (owner decision of 2026-11-30: no Actuator).

**Site-wide pace.** At most `apv.email.max-per-hour` messages are handed to the mail server per hour (configuration, default 200, never below one), so a burst never exceeds the provider's limits. Over it, rows wait; they are not dropped. **[0.8.2]** Rows are handed over in priority order, not in the order they were queued:

1. **Account security:** password reset links (5), address-change and address-proof links (7.1, 7.3) and security notices (8). **[0.12.0]** The notices of `super-administration.md` 5.1 and 5.2 are in this class.
2. **Gift emails** (6).
3. **Sign-up emails:** the sign-up link, its resend and the "already has an account" email (4.1 to 4.3). **[0.13.0]** The organisers' copy of a contact message (`site-administration.md` 4.5), an outbox kind of its own, is placed in this class for the pace and counts toward its share: anyone can trigger it. It is the one email whose `Reply-To` is not `apv.email.reply-to` but the sender's address, which passed the address rule of I&S 2.1; the outbox row carries it, encrypted like the recipient (2.2). Its footer has no contact line, and it is outside the per-recipient limit of 9.
3b. **[0.10.0]** The staff email about a disbursement recorded by an administrator (`money-out.md` 9.2) is in class 2, with the staff review emails.
4. **[0.9.0] Announcements:** the new-case, collection-ended and help-delivered emails (`case-administration.md` 12). Classes 3 and 4 together use at most half of each hour, sign-ups first within it. A daily limit, `apv.email.max-per-day` (default 1,000), applies beside the hourly one with the same classes and share (`case-administration.md` 12.7).

A row waits for every row of a higher class and for the rows of its own class queued before it: each free place in the hour goes to the oldest row of the highest class waiting. **[0.8.4]** Sign-up emails (class 3) handed over in the last hour count toward a share of their own: at most half of `apv.email.max-per-hour`, rounded down and never below one. Over that share, sign-up rows wait even when the hour still has room, which is kept for classes 1 and 2. Anyone can trigger sign-up emails, so they can delay other sign-up emails but cannot use up the hour for a reset link, a security notice or a gift email. A row of the lowest class can wait until its link expires or 72 hours pass, and is then abandoned as above. (With an allowance of one an hour, the share and the hour are the same; the configuration should not go that low in production.)

Bounces that come back to `info@apv.life` later are read by the organisers; the site does not process them in this milestone.

### 2.4 Email not configured, and opening sign-up

**[Approved, EMAIL question 1]**

- `GET /auth/options` gains `emailAvailable`: true when `apv.email.enabled` is true. Absent means false, so an answer of 0.7.0 stays valid. The frontend shows "Forgot your password?" and the email settings only when it is true.
- With email off, the operations that exist only to send email (`POST /auth/password-reset`, `/auth/verify-email/resend`, `/me/email/change`, `/me/email/verify`) answer 403 `email_unavailable` at step 6, after the token and the rate limit, before the body: nothing is recorded. Gift emails are simply not queued. **[0.12.0]** The changes of `super-administration.md` answer it too, since their emails are how an unexpected change is noticed (its 5.4).
- **Sign-up needs email.** Since sign-up now creates nothing until the address is proved (section 4), sign-up with email off would create nothing at all. So:
  - In production, the application **refuses to start** when sign-up is open (`apv.identity.registration-open: true`) and email is not fully configured (every setting of 2.1 present, the origin HTTPS). This replaces the rule of I&S 2.2 that refused an open sign-up "while no address proof exists".
  - In any profile, sign-up with email off answers 403 `registration_closed`, and `registrationOpen` is false. That is why the `dev` and `test` profiles send to the local mail catcher by default (2.1).
- **Start-up does not test the connection.** A provider outage must not stop the site from starting. The operator command `email-test` sends one message to an address typed on the terminal and prints the outcome, without the token.

Turning sign-up on in production is the owner's act, after `email-test` has worked. Until then production behaves as today.

### 2.5 What every message looks like

**[Approved, EMAIL question 2]**, as the owner answered it: designed HTML emails with a plain-text alternative, following the owner's design brief. The visual rules and the approved wording are here and in 6.5; the rest of the brief (preview pages, screenshots, client testing) belongs to the B phase.

**Structure of a message.**

- `multipart/related` holding a `multipart/alternative` (a `text/plain` part, then a `text/html` part, both UTF-8) and the logo (below). **The same words in both parts**, in the same order: the plain text is the whole email, not a summary.
- No other attachment. No PDF. A gift email is a confirmation, not a receipt; the tracking page is the lasting proof.
- Headers: `From: APV-GAKASINAY <info@apv.life>`, `Reply-To: info@apv.life`, `Date`, a `Message-ID` on the domain, `Auto-Submitted: auto-generated` (RFC 3834), `Content-Language`, and a `Subject` in the message's language. Gift emails also carry `List-Unsubscribe` (6.3).
- A short preview text (the hidden first line most mail clients show beside the subject), in the message's language.

**Nothing is loaded from outside the message.** **[Approved]**

- The logo is a PNG attached inside the message (`Content-Disposition: inline`) and referenced from the HTML by `cid:`. No image is loaded from `apv.life` or anywhere else, and no image is a `data:` URL. The PNG has a **white background**, so it stays readable when a mail client darkens the message. It has explicit width and height, and the alternative text `APV-GAKASINAY`. The coordinator supplies it for the B phase.
- No other image. The status mark (6.5) is a character of text inside a coloured circle, not an image, so it shows with images blocked.
- No remote font, no external stylesheet, no script, no tracking pixel, no link shortener, no analytics parameter in any link. With images blocked, every word and every link still works.

**Visual frame.** **[Approved]** One layout shared by every email, with optional parts; each email fills in its own.

| Part | Rule |
|---|---|
| Page | Soft off-white outer background; a white container at most 600 px wide, centred, subtle rounded corners, a minimal border; generous spacing. Tables for layout, essential styles inline, no CSS grid and no flexbox for anything essential, an email-safe system font stack. It reads at 320 px wide and degrades gracefully where rounded corners or other non-essential styling are not supported. |
| Header | The logo, centred, with generous white space, unaltered. Beneath it a thin full-width divider of three equal segments: blue `#0f6e99`, gold `#f8a80f`, green `#55a52a`. No other illustration. |
| Status mark | Optional. A centred mark in a pale green circle (success), or a neutral one for notices. |
| Heading | Prominent, navy `#042747`. |
| Message | One or two short paragraphs. |
| Information panel | Optional. Light grey, label and value rows. An amount in it is prominent, in the site's green `#087f5b`. |
| Primary action | Optional. A rounded button, green `#087f5b`, white text, which stays a working text link when styles are dropped. |
| Secondary action | Optional. A text link. |
| Notice | Optional. Discreet small text (the tax notice of gift emails). |
| Footer | Separated by a subtle rule: the slogan **SOLIDARITÉ · ENTRAIDE · IMPACT** (the same in both languages), the name APV-GAKASINAY and the mission line, the contact line (**[0.13.0]** not in the organisers' copy of a contact message, `site-administration.md` 4.5), and the link that fits the recipient (6.3). |

**Colours.** **[Approved]** The logo's own (blue `#0f6e99`, gold `#f8a80f`, green `#55a52a`, navy `#042747`) and the site's green `#087f5b` win over every other suggestion. Neutral greys (the panel, secondary text, borders, the page background) are the implementation's choice, with text contrast of at least 4.5 to 1 against its background.

**Footer wording.** **[Approved]**

| | English | French |
|---|---|---|
| Mission | Together, supporting vulnerable parents and their families in Niger. | Ensemble, soutenons les parents vulnérables et leurs familles au Niger. |
| Contact | Questions? Reply to this email or write to info@apv.life. | Des questions ? Répondez à cet e-mail ou contactez-nous à l'adresse info@apv.life. |

The contact line says "reply" only while the configured `Reply-To` is a mailbox the organisers read; it is (`info@apv.life`). The address shown is the configured `reply-to`, never hard-coded.

**Language.** **[Approved]** One language per email, English or French, never both: the language the person used on the site, which the site takes from the device unless they switch.

- **An account:** its locale. The locale is updated to the language of the account's last signed-in use: a fully signed-in request whose language (resolved from `Accept-Language` by the existing rules) differs from the stored locale updates it. The frontend sends the language the person is using, switched or not.
- **A guest gift:** the language of the report page (the language of the report request, stored with the gift).
- **A sign-up:** the language of the sign-up page (the `locale` sent with it).
- French text is written with its accents and its typography (a space before `?`, `:` and `;`).

**Amounts.** **[Approved]** An email formats the gift's own amount in the gift's own currency, for the message's language, as the site formats money (`Intl` currency formatting for `en-US` and `fr-FR`: for example `$50` and `50 $US`; cents shown when there are any). No currency is written into a template: today every amount in the contract is in US dollars (`financial-terms.md`), and a later milestone is expected to add others, starting with XOF; the emails then need no change. Amounts are integers of the currency's smallest unit to the last step; nothing is computed with floating point. **[0.11.0]** Case money in an email is in FCFA, with the gift's currency beside it when that is another one (`currencies.md` 8).

**Dates.** A date in an email is a calendar day, written in the message's language (`December 1, 2026`, `1 décembre 2026`), in the organisation's time zone (`Site.timezone`, `financial-terms.md`), since an email has no browser to tell it the reader's. No time of day.

**Escaping and links.** Every value placed in the HTML is escaped (a case title can hold `<` or `&`); nothing is ever inserted as markup. A long case title wraps; it never widens the layout. Every link is built from the configured public origin and a fixed path, checked to start with that origin before the message is queued, and carries a token only in its fragment (section 3). References and case codes are not translated.

**What a message never contains:** a password, a tracking code or any part of its secret, a session identifier, a CSRF token, a payment reference, a payer name, a contact detail, a private note, a staff identity, the reason or provider reference of a correction, or an internal identifier. Each message's content is listed in 6.5 and section 16; nothing else goes in.

**Never text typed by someone who has not proved the address.** A display name, a gift's payer name or public name, **and the amount a reporter typed** are not in any message sent to an address that is not proved yet. Otherwise anyone could make the site deliver their words or their figures to a stranger's inbox (section 9). Amounts in gift emails are therefore only amounts the super administrator confirmed or recorded; a rejection email shows the reference and the case, never the reported amount (6.2).

**Wording.** The confirmed-gift email's wording is approved by the owner (6.5). The other emails' wording is written in the same frame and marked **[For review]** until the owner has reviewed it in both languages (section 16).

### 2.6 Logs

**[Approved]** No email address, link, token or message body appears in any log at any level, `DEBUG` and `TRACE` included, nor in an error answer, an audit record or a metric label. A log line about email names the outbox row's identifier, its kind and the outcome class (`sent`, `temporary_failure`, `permanent_failure`, `abandoned`). A mail server's reply text is not logged either: it can quote the address.

Audit records about email (section 10) name the account or the gift, never the address. Where one must say which address was involved (a change of address), it holds the keyed hash of I&S 7.3.

A leak test drives every operation of this contract and the worker at `TRACE` and searches the whole log for each address, token, link and body used (section 12 of `tests/email-acceptance.md`).

## 3. Links and their tokens

**[EMAIL-A design]** unless marked.

Every link the site emails carries a token. A token is 256 random bits, written as 43 characters of base64url.

- **In the fragment.** A link is `{public-origin}{path}#{token}`. The fragment is not sent to the server, not written in its access log and not passed in a `Referer` (I&S 11). The page removes it from the address bar and history before doing anything else, then sends it in the body of a `POST`.
- **Stored hashed, under its own key.** The server stores HMAC-SHA-256 of the token under a key derived for this use alone, label `apv/email-link/v1`, as recovery codes and counters have theirs (I&S 5.4, 7.3). A database copy alone cannot produce a working link, and a token of one kind cannot be checked against another kind's key.
- **Bound to one purpose and one subject:** a sign-up, an account, or a gift. A token of one purpose is refused by every other operation.
- **Single use**, by a conditional update of its used instant, so two simultaneous uses cannot both succeed. The guest opt-out link is the one exception (6.3): it may be used again and does the same thing each time.
- **Any text is accepted by the schema.** Wrong, malformed, expired, used and invalidated tokens all answer the same 400 `credential_invalid`, after the same work, as the operator's one-time credentials do (I&S 8.2).

**Lifetimes.** **[Approved, EMAIL question 3]**

| Link | Path | Lifetime |
|---|---|---|
| Confirm a sign-up | `/auth/verify-email#…` | 24 hours |
| Reset a password | `/auth/set-password#…` | 30 minutes, as the operator's reset credential |
| Confirm a new address | `/auth/confirm-email#…` | 24 hours |
| Confirm the current address (7.3) | `/auth/confirm-email#…` | 24 hours |
| Stop gift emails | `/email/opt-out#…` | As long as gift emails can be sent about that gift (6.3) |

**What invalidates a token** before it expires:

| Event | Tokens that stop working |
|---|---|
| It is used | That one |
| A newer link of the same purpose for the same subject | The earlier ones. Only the newest works. |
| The account's password changes, by the person or by any reset | Every reset and address-change link of the account |
| The account's address changes | Every reset and address-change link of the account, and every sign-up link for the new address |
| The account is deleted (DA 5) or disabled | Every link of the account. Its queued emails are abandoned, except the deletion notice (8). |
| A sign-up for an address is confirmed | Every other sign-up link for that address |
| The address of a confirmed change is taken by another account meanwhile | That change link |

## 4. Signing up with address proof

### 4.1 No account until the address is proved

**[0.8.1, approved 2026-11-30]** Sign-up happens in two steps, and only the second creates anything.

1. **`POST /auth/register` with `{ "email": "…", "locale": "en" }`.** Only the address and the language of the sign-up page. The answer is 202 `{ "status": "accepted" }`, the same for every address, after the same work, under the same limits (section 9). It records a **pending sign-up**: the address as typed and normalized, the locale, and its expiry, 24 hours later. No name, no password, nothing else. It queues the sign-up email (16.2) to the address.
2. **The link opens the finishing page.** The page first calls `POST /auth/verify-email/check` with `{ "token": "…" }` (4.4): 200 `{ "email": "…" }`, the address as typed, which the page shows with an "Email verified" badge; or 400 `credential_invalid`, and the page says the link expired or was already used and offers a new one (4.3).
3. **`POST /auth/verify-email` with `{ "token": "…", "displayName": "…", "password": "…", "staySignedIn": false }`.** The name and the password follow the rules of I&S 2.1 and 3, the blocked-password check included, with their field errors. On success the account exists, with `emailVerified: true`, and the person is signed in (200, the signed-in form of a sign-in, with a new session identifier and a new CSRF token, as I&S 4.5).

**Why this still prevents pre-claiming** (I&S 2.2). The account is created only by whoever holds the link, and the link goes only to the address. Someone who types another person's address receives nothing and can do nothing with it; the owner of the address, if they follow an unexpected link, creates an account for themselves, with their own password. A pending sign-up is not an account, grants nothing, holds nothing but an address and a language, and is gone after 24 hours.

**What an unproved sign-up can do: nothing.** It cannot sign in: `POST /auth/login` does not look at pending sign-ups, and answers 401 `invalid_credentials` exactly as for an unknown address. The frontend's message after a failed sign-in says: if you just signed up, use the link we sent you first.

**Several pending sign-ups for one address** may exist at once, at most 3; a fourth replaces the oldest. Each has its own link. The first used wins: the account is created, and every other pending sign-up for that address is deleted with its link. A pending sign-up is never merged into an account.

**Cleanup.** A scheduled task deletes pending sign-ups at their expiry. Nothing of a never-confirmed sign-up outlives 24 hours, except the throttle counters' keyed hashes and an audit record without the address (section 10).

### 4.2 An address that already has an account

**[Approved]** no enumeration: the answer is the same 202, after the same work (in both cases exactly one email is queued, unless a limit of section 9 holds it back). Nothing about the existing account changes; no pending sign-up is recorded.

**[Approved, EMAIL question 4]** The real owner is told instead: an email to the address saying someone, perhaps them, tried to sign up with it; that they already have an account; the sign-in link and, for a donor, the "forgot your password" link. It names nothing typed in the attempt. If they did nothing, they ignore it.

An address with a pending sign-up gets a second pending sign-up and a second email (4.1); either link finishes the sign-up.

### 4.3 Resending

`POST /auth/verify-email/resend` with `{ "email": "…" }`: 202 `{ "status": "accepted" }`, always. When the address has a pending sign-up, the newest one gets a new link and its 24 hours start again; the earlier link of that sign-up stops working. Otherwise nothing is sent. Limits: section 9.

### 4.4 Checking and using the link

**`POST /auth/verify-email/check`** with `{ "token": "…" }`. **[0.8.1]** Session states as `POST /auth/verify-email`: `anonymous`, `mfa_required`, `mfa_enrollment_required`; a fully signed-in session gets 409 `already_signed_in`. It counts toward the per-client-address limit of link uses (section 9). A sign-up link that is alive answers 200 `{ "email": "…" }`, the pending sign-up's address as typed; anything else (wrong, malformed, expired, used, invalidated, or a link of another purpose) answers 400 `credential_invalid`, after the same work. It **does not use the link up**, changes no session (a pending sign-in is left as it is), records nothing but the counter, and sends nothing. The address it returns is the one the link was sent to: the holder of the link has read it already.

**`POST /auth/verify-email`**, the same session states (a pending sign-in is discarded once step 7 has passed). Step 7: the body, `displayName` by the rules of I&S 2.1 and `password` by those of I&S 3 (field errors, the blocked-password check, the context of the address and the name). Step 8, in this order:

1. The token: unknown, malformed, expired, used or invalidated: 400 `credential_invalid`, before any hashing.
2. The account is created, under the unique constraint on the normalized address, and the link used, in one transaction. If an account for the address was created meanwhile (another sign-up finished, or a change of address to it), the answer is 400 `credential_invalid` and nothing is created. Of two uses of one link at the same instant exactly one succeeds.

`staySignedIn` may be sent, with the meaning it has on sign-in (DA 4).

**Lost answer.** `GET /me`: 200 means it worked. Otherwise check the link again: 400 means it was used (sign in with the address and the password just chosen) or expired (ask for a new one).

### 4.5 Accounts that existed before

Accounts created before version 0.8.0 (staff accounts made by the operator; donor accounts of development and test) keep `emailVerified: false` and keep working as they do. An unproved address is still never treated as evidence (I&S 2.2): no gift email goes to it. Its holder can ask for proof with `POST /me/email/verify` (7.3).

## 5. Password reset by email

### 5.1 Asking

`POST /auth/password-reset` with `{ "email": "…" }`: 202 `{ "status": "accepted" }`, **always the same answer, after the same work**, whether the address has an account, a pending sign-up, or nothing. Session states as sign-in; a fully signed-in session gets 409 `already_signed_in` (it changes its password with `POST /auth/change-password`).

What is sent:

| The address | Email |
|---|---|
| A donor account, enabled | A reset link, valid 30 minutes. Earlier reset links of the account stop working. |
| A staff account | **[Approved, EMAIL question 5]** No link. An email saying that staff passwords are reset by the operator (I&S 8.5), and to contact the owner. |
| A disabled account | Nothing |
| A pending sign-up, or nothing | Nothing |

Nothing is sent for the last two rows, so a stranger cannot use this form to make the site write to arbitrary addresses (section 9). The answer does not say which row applied.

**[Approved, EMAIL question 5]** Staff keep the operator's reset only: their accounts are few, each has a second factor, and a reset by email would make the mailbox a way to the password. A reset never touches the second factor either way (I&S 5.5).

### 5.2 Choosing the new password

The link opens the existing set-password page; the page sends the token as `credential` to `POST /auth/set-password` with the new password. That operation, its answers and its rules are unchanged (I&S 8.2): any text is accepted by the schema; a wrong, expired, used or invalidated token is 400 `credential_invalid`; the new password follows every rule of I&S 3, the blocked-password check included; the counter "one-time credential, per client address" applies.

On success, in one transaction:

1. The password is replaced. It signs nobody in.
2. **Every session of the account ends** (I&S 6.2, "Password set with a one-time credential"), stay-signed-in sessions included.
3. Every other link of the account stops working (section 3).
4. Using the link proves the address: `emailVerified` becomes true.
5. A notice is queued to the address: the password was reset; if it was not you, reset it again and contact the organisers (section 8).

The person then signs in normally.

## 6. Gift emails

### 6.1 Who gets them

**[Approved, EMAIL question 6]**

| Gift | Recipient | Condition |
|---|---|---|
| Linked to an account (reported while signed in, claimed, or the re-entry of one) | The account's address at the moment of sending | The address is proved (`emailVerified`) and the account has not turned gift emails off |
| A guest gift whose reporter gave `updatesEmail` | That address | The address has not opted out (6.3) |
| A guest gift without `updatesEmail`; a staff entry | Nobody | |

- **`updatesEmail`** is a new optional field of the report, separate from `contact`. Giving it is the opt-in: the form shows it as "Email me when this gift is confirmed or changes", unticked and empty by default. `contact` keeps its rule, "the site sends nothing to it" (DL 3.3), so nothing the donor already agreed to changes meaning. It is an email address with the rules of I&S 2.1. A fully signed-in report may not carry it (400 `invalid_value`): the account's own address and preference apply.
- It is private like the contact detail: never in a response except to the super administrator's review of that gift (**[0.8.1]** `updatesEmail` on `DonationDetail`, present only when set, so the reviewer knows a rejection would be emailed), never in a log, erased with the gift's private details (DL 14.1).
- When a guest gift is claimed (DA 3), its `updatesEmail` is erased: from then on the account's rules apply. When an account is deleted, its gifts become guest gifts with no address: nothing more is sent about them.
- A re-entry (DL 8.3) takes over the original's `updatesEmail` with its tracking code and account link.

**Per-account preference.** **[0.9.0]** `GET /me/email-preferences` answers `{ "giftEmails": true, "newCaseEmails": false }` (`newCaseEmails`: `case-administration.md` 12.1, an opt-in, off by default, also offered as an unticked box when finishing sign-up); before 0.9.0 it answered `{ "giftEmails": true }`; `POST /me/email-preferences` with the same body changes it. On by default: the account holder proved the address and gave while signed in. Permission `donations.read_own`, the own-data counters of DA 6.4.

### 6.2 Which events

**[Approved, EMAIL question 6]**

| Event | Email says | Sent |
|---|---|---|
| Confirmed (DL 6.3), or a re-entry entered (DL 8.3) | Section 6.5: the confirmed amount, the reference, the case (title and code) or the general fund, the date | Yes |
| Rejected (DL 6.4) | The reference, the case (title and code) or the general fund, the reason in words (`not_received`, `duplicate`, `other`), how to contact the organisers. **Never the reported amount**: it was typed by the reporter, and the address may not be the reporter's (2.5) | Yes, unless the super administrator unticks "tell the donor" (`notifyDonor: false`) |
| Refunded (DL 8.1) | The reference, the case or the general fund, the amount refunded and what still stands (both recorded by the super administrator) | Yes |
| Reversed (DL 8.1), not followed by a re-entry within the hold (6.4) | The reference, the case or the general fund, that the record was corrected, what still stands | Yes |
| Reported, reopened, listing changed, evidence deleted | — | No |

**The general fund** (`FUND`) has no case and no family. **[Approved]** Every gift email about a gift to the fund shows a "Fund: General fund" row (`Fonds : Fonds général`) where a case email shows "Case", links to `{origin}/fund` ("View the general fund", `Voir le fonds général`) where a case email links to the case, and never mentions a family, a case title, a case code or a fundraising goal. The confirmed email uses the brief's general-fund paragraph (6.5); the others use the fund variant of their wording (section 16).

Every gift email offers where to follow the gift: for an account, `{origin}/account/gifts` ("Track your donations"); for a guest, `{origin}/track` ("Track this donation"), the page where the guest enters the code from their receipt. **[Approved]** **The tracking code is never in the email, its link or its headers.** The reference (the first two groups) is in it: it is what a donor quotes to the organisers, and it is not the secret (DL 5.1).

Never in a gift email: the payer name, the public name, the payment reference, the contact detail, a note, a correction's reason or provider reference, the staff member, the screenshot.

**`notifyDonor`** on a rejection, default true: rejecting reports made up to annoy a stranger should not send that stranger an email (section 9). The review screen offers it only as an unticked "do not tell the donor".

### 6.3 Turning them off

- **An account:** `POST /me/email-preferences` with `giftEmails: false`. **[Approved]** The footer of every email to an account links to the account page, `{origin}/account`: "Manage email preferences" (`Gérer mes préférences de notification`). An account's email carries no opt-out token.
- **A guest:** **[Approved]** the footer link "Stop gift emails to this address" (`Ne plus recevoir d'e-mails sur les dons`), `{origin}/email/opt-out#…`. The page says what the button does and shows one button; only pressing it sends `POST /email/opt-out` with the token. Answer 204. It works in any session state, needs no account, and never leads to sign-in or account settings. A guest email never links to an account page.
- **Link scanners.** Mail systems that open every link in a message to check it do not opt anyone out: opening the page does nothing, and the token leaves the browser only in the `POST` sent by the button.

**[Approved, EMAIL question 7]** A guest's opt-out stops every gift email to that address, for every gift, now and later: the site keeps the keyed hash of the address (I&S 7.3) in a suppression list, never the address, and a later report giving that address as `updatesEmail` sends nothing to it. That is what protects a stranger whose address someone keeps typing (section 9). It does not affect an account with that address, whose own preference governs.

The opt-out token is bound to the gift it was sent about, and its effect covers the whole address, as question 7 says. It is not single-use: it may be used again and does the same thing (204). It lives as long as the gift's private details (DL 14.1). `List-Unsubscribe` carries the guest's opt-out link; on an account's gift email it carries `{origin}/account`. **[EMAIL-A design]** One-click unsubscription by the mail client itself (RFC 8058, a cross-site `POST` without a CSRF token) is not offered: it would be the one operation exempt from the checks of I&S 9.1 and 9.2, and the site's volume does not need it.

### 6.4 Held for a few minutes

**[EMAIL-A design]** A gift email is queued with its earliest send instant 10 minutes after the event. When the worker comes to send it, it re-reads the gift:

- If a later event has happened to the same payment (the gift or its re-entry) within those 10 minutes, the earlier email is abandoned and the later one stands. A reversal followed by its re-entry therefore sends one email, about the re-entry; a rejection reopened at once sends nothing.
- The recipient is decided at sending: the account's current address and preference, or the guest address if still present and not suppressed.

So a mistake the super administrator puts right at once does not reach the donor's inbox.

### 6.5 The confirmed-gift email

**[Approved]** wording and layout, from the owner's design brief, with the owner's decisions of 2026-11-30 where the brief and this contract differed. One template, in the frame of 2.5, with conditional parts for its eight combinations: a case or the general fund, an account or a guest, English or French. It confirms that the gift has been verified; it never says or implies that the money has reached a family, which is a separate step (DL, `financial-terms.md`).

| Part | English | French |
|---|---|---|
| Subject **[For review]** | Your donation is confirmed · {reference} | Votre don est confirmé · {reference} |
| Preview text **[For review]** | Thank you. Your donation of {amount} has been verified. | Merci. Votre don de {amount} a été vérifié. |
| Status mark | Success (pale green circle) | |
| Heading | Your donation is confirmed | Votre don est confirmé |
| Message, case | Thank you for your generosity. We have confirmed your donation of {amount}. Your contribution is now counted toward the family's fundraising goal. | Merci pour votre générosité. Votre don de {amount} a été confirmé et contribue désormais à l'objectif de collecte de la famille. |
| Message, general fund | Thank you for your generosity. We have confirmed your donation of {amount}. Your contribution will help support vulnerable parents and their families through our general fund. | Merci pour votre générosité. Votre don de {amount} a été confirmé. Grâce à notre fonds général, votre contribution permettra de soutenir les parents vulnérables et leurs familles. |
| Panel: Amount | Amount: {amount}, prominent, green `#087f5b` | Montant |
| Panel: Reference | Reference: {reference} | Référence |
| Panel, case | Case: {case title} ({case code}) | Cas |
| Panel, general fund | Fund: General fund | Fonds : Fonds général |
| Panel: date | Confirmed on: {date} | Confirmé le |
| Primary action, case | View the case → `{origin}/cases/{code}` | Voir le cas |
| Primary action, general fund | View the general fund → `{origin}/fund` | Voir le fonds général |
| Secondary action, account | Track your donations → `{origin}/account/gifts` | Suivre mes dons |
| Secondary action, guest | Track this donation → `{origin}/track` | Suivre ce don |
| Notice | This email confirms your contribution. It is not a tax receipt. Contributions to APV-GAKASINAY are not tax-deductible. | Ce message confirme votre don. Il ne constitue pas un reçu fiscal. Les dons à APV-GAKASINAY ne sont pas déductibles fiscalement. |
| Footer link, account | Manage email preferences → `{origin}/account` | Gérer mes préférences de notification |
| Footer link, guest | Stop gift emails to this address → `{origin}/email/opt-out#…` | Ne plus recevoir d'e-mails sur les dons |

The rest of the footer is that of 2.5. French uses "Cas", as the site and its glossary do, never "Dossier". `{amount}` is the confirmed amount (for a re-entry, the re-entry's), formatted as 2.5 says; `{date}` the day of the confirmation; `{reference}` the gift's reference; the case title is the public title in the message's language. The plain-text part has the same words, with each link written out in full after its label.

A general-fund email has no "Case" row, no case title or code, no family and no goal. A guest email has no account link; an account email has no opt-out token.

## 7. Changing the address

### 7.1 Asking

`POST /me/email/change` with `{ "currentPassword": "…", "newEmail": "…" }`, signed in, permission `account.change_email` (every role, **[Approved, EMAIL question 8]**). Answer 202 `{ "status": "accepted" }`.

Step 8, in this order: the password counters (the account's password counter and the per-address counter of protected password operations, I&S 7.2), the password (401 `invalid_credentials`, the session stays signed in), the account's change counter (section 9), then:

| The new address | What happens |
|---|---|
| The current address | 400 on `newEmail`, `same_as_current`. Nothing is sent. |
| Free | A link to the new address, valid 24 hours. Earlier change links of the account stop working. Nothing changes yet. |
| The address of another account | **Nothing is sent**, and the answer is the same 202. The requester learns nothing they do not already know: the link would go to that address's owner. |

The link's email to the new address says which site and that someone asked to use this address for their account. It does not include the display name: the new address is not proved yet (2.5).

### 7.2 Confirming

The link opens `/auth/confirm-email#…`; the page sends `POST /auth/email-change/confirm` with `{ "token": "…" }`. It works in any session state, in any browser: the token is the proof that the person controls the new address, and the password was checked when the change was asked. Answer 204.

In one transaction:

1. The token is checked (400 `credential_invalid` if it is not valid, or if the new address now belongs to another account).
2. The address as typed and the normalized address are replaced; `emailVerified` becomes true.
3. Every pending sign-up for the new address is deleted with its links; every reset and change link of the account stops working.
4. **[Approved, EMAIL question 8]** **Every session of the account ends**, as for a password set with a credential: the security version is raised (I&S 6.3). The person signs in with the new address.
5. A notice to the **old** address: the account's address was changed on that date to an address shown masked (`n•••@e•••.org`), and what to do if it was not them: contact the organisers (section 8).

**[Approved, EMAIL question 8]** No "undo" link in that notice. An undo link would hand control of the account to whoever reads the old mailbox, which is exactly what a change of address is meant to end when the old mailbox is lost or compromised. The organisers restore an address after the check of I&S 8.4.

### 7.3 Proving the current address

`POST /me/email/verify`, no body, signed in, permission `account.change_email`. When `emailVerified` is false, it sends a link to the current address (24 hours; earlier ones stop working); confirming it through `POST /auth/email-change/confirm` sets `emailVerified` to true and changes nothing else, and ends no session. When it is already true, nothing is sent. Answer 202 either way.

This is for accounts made before 0.8.0 (4.5).

## 8. Security notices

**[Approved, EMAIL question 9]** Sent to the account's address, without an opt-out, because they are how a person learns that someone else acted on their account:

| Event | Notice |
|---|---|
| Password changed by the person (`POST /auth/change-password`) | The password was changed; if not you, reset it |
| Password set with a reset link | As above |
| Address changed | To the old address (7.2) |
| **[0.12.0]** An administrator's disbursement permission changed, their account enabled again, a reset or recovery link issued for them | As `super-administration.md` 5.2 |
| Account deleted (DA 5) | The account was deleted, with what remains (DA 5); sent to the address it had. Its queued copy is the one exception to "the address is erased at deletion": the outbox holds it encrypted until it is sent, at most 72 hours. |

They are sent whether or not the address is proved: they go to the address the account already has, about the account itself.

**[0.12.0]** The notices to every super administrator about payment methods and administrators (`super-administration.md` 5.1) are sent the same way: no opt-out, whether or not the address is proved. They carry text that a super administrator typed (names, recipient details, an identity check, attestation notes), escaped like every value. The rule that nothing typed by a requester reaches an unproved address (2.5, 9) is about outsiders; staff are not requesters in that sense. A notice names no device, place or client address.

## 9. Rate limits and abuse

The site must not become a way to fill someone else's inbox. **[Approved, EMAIL question 10]** for the numbers; all are configuration, never below one.

| Counter | Limit | When exceeded |
|---|---|---|
| Sign-up, per client address (I&S 7.2, unchanged) | 5 in 1 hour | 429 |
| Reset and resend requests, per client address, shared | 5 in 1 hour | 429 |
| **Emails asked for by someone not signed in as the recipient** (sign-up confirmation, "already registered", reset, resend), per recipient address | 3 in 1 hour, 6 in 24 hours | **Not sent, and nothing is recorded: no pending sign-up, no link. The answer is unchanged (202).** |
| Address change requests, per account | 3 in 1 hour, 10 in 24 hours | 429 |
| Current-address proof, per account | 3 in 1 hour | 429 |
| Gift emails to one guest address, all gifts | 5 in 24 hours | Not sent; later events are sent once the window allows |
| Link uses (`verify-email`, `verify-email/check` **[0.8.1]**, `email-change/confirm`, `set-password`, `email/opt-out`), per client address | 10 in 1 hour (I&S 7.2, "one-time credential", shared) | 429 for 15 minutes |
| Messages handed to the mail server, whole site | 200 in 1 hour (2.3) | Queued, not dropped |

**[0.13.0]** The organisers' copy of a contact message is not counted by the per-recipient limit: it goes to the organisers' own address, bounded by the contact form's limits (`site-administration.md` 4.3).

The per-recipient limit is the defence against mail bombing: whatever an attacker sends, one address receives at most six unsolicited emails a day from the site, and the answer never shows whether the limit held. The counters keep the keyed hash of the recipient (I&S 7.3), never the address.

What else stops abuse:

- **Nothing typed by the requester reaches an unproved address** (2.5). An attacker cannot use the site to deliver a message of their choosing: what arrives is the site's fixed text in the recipient's language.
- **A reset is sent only to an existing, enabled donor account** (5.1). Typing random addresses makes the site write to nobody.
- **Guest gift emails** need a report, which is bounded by the report limits and brakes of DL 12; the site sends nothing at report time, only after a super administrator acted; the super administrator can reject without notifying (6.2); and one click by the recipient stops every future gift email to that address (6.3).
- **Address change** needs a signed-in account and its password, and sends nothing to an address that has an account.

## 10. Audit

Written to `audit_event` (I&S 10.1) in the transaction of the change. **[0.8.3]** For sign-up, resend and reset requests, that is the email worker's transaction that handles the request (2.2), with the client address and request identifier the request recorded. Details from an allowlist. Never an address, a link, a token or a body.

| Event | Recorded |
|---|---|
| Sign-up requested | Outcome class (`pending_recorded`, `already_registered`, `pending_replaced`, `not_sent_limit`), keyed hash of the address. Visible only in the audit log. |
| Sign-up finished, refused (dead link, address taken) | Account when created; client address. A link check is not recorded; its counter bounds it. |
| Verification resent, reset requested | Outcome class, keyed hash of the address |
| Password set with an emailed link | Account, sessions ended (as I&S 10.1 for one-time credentials) |
| Address change requested, refused (wrong password, same address), confirmed | Account; keyed hashes of the old and new addresses on confirmation |
| Gift email preference changed | Account, from and to |
| Guest opt-out used | Gift |
| Gift email abandoned for a permanent failure | Gift or account, kind |
| `email-test`, `email-status` run | Operator, outcome |

Sent emails themselves are not audit events: the outbox row, kept 30 days without address or body, is their record.

## 11. Permissions, session states and the order of checks

| Operation | Session states | Permission |
|---|---|---|
| `POST /auth/register`, `/auth/verify-email`, `/auth/verify-email/check` **[0.8.1]**, `/auth/verify-email/resend`, `/auth/password-reset`, `/auth/set-password` | `anonymous`, `mfa_required`, `mfa_enrollment_required`; 409 when fully signed in | None |
| `POST /auth/email-change/confirm`, `POST /email/opt-out` | Every state | None: the token is the proof |
| `POST /me/email/change`, `POST /me/email/verify` | `authenticated` | `account.change_email` |
| `GET`, `POST /me/email-preferences` | `authenticated` | `donations.read_own` |
| `POST /admin/donations/{donationId}/reject` with `notifyDonor` | Unchanged (DL 11) | `donations.confirm` |

The order of I&S 4.3 applies unchanged. Step 6 also gives 403 `email_unavailable` when the operation exists only to send email and email is off (2.4), as it gives `registration_closed`. Step 8: the counters keyed on an account, a pending sign-up or a recipient (429, or "not sent" for the per-recipient one), then the secret (token, then password), then the rules.

**Same work for every address.** **[0.8.3]** Sign-up, resend and reset do the same work whatever the address is: they write one request row and answer (2.2). What the address calls for, including the per-recipient counters of step 8, is decided afterwards by the email worker, and sending happens later still, so the answer's time depends neither on the address nor on the mail server. The per-client-address counters still answer 429 in the request itself.

**CSRF and origin.** Every `POST` here needs the token of I&S 9.1 and passes the origin check of I&S 9.2, the opt-out included. Same origin, no CORS. `POST /me/email/verify` defines no body.

**Headers.** Every answer of every operation here is `Cache-Control: no-store` with no `ETag` (I&S 9.4).

## 12. Error codes

New in 0.8.0:

| Code | Status | Where |
|---|---|---|
| `email_unavailable` | 403 | `POST /auth/password-reset`, `/auth/verify-email/resend`, `/me/email/change`, `/me/email/verify`: email is off on this server (2.4) |

Existing codes, with their existing meaning: `credential_invalid` (every link), `invalid_credentials`, `registration_closed`, `already_signed_in`, `validation_error` (field codes `required`, `invalid_type`, `invalid_value`, `too_long`, `too_short`, `invalid_format`, `unknown_field`, `compromised`, `same_as_current`), `unauthenticated`, `mfa_required`, `mfa_enrollment_required`, `forbidden`, `csrf_invalid`, `method_not_allowed`, `payload_too_large`, `unsupported_media_type`, `rate_limited`, `internal_error`, `unavailable`. No new field code.

## 13. Data design

Proposed for the B phase. The `identity` module owns sign-ups, links, the outbox, the preference and the suppression list; the `donations` module owns `updatesEmail`, and asks identity to queue gift emails through a published interface, as it does for account deletion (DA).

| Table | Purpose |
|---|---|
| `pending_signup` | **[0.8.1]** Normalized address, address as typed, locale, created and expiry instants. No name, no password. At most 3 per address. Deleted at expiry or when one of the address's sign-ups is finished. |
| `email_link` | Keyed hash of the token (unique), key label, purpose, subject (pending sign-up, account or gift), the new address's normalized form for a change, created, expiry and used instants. Rows are deleted 30 days after expiry. |
| `email_outbox` | Section 2.2. |
| `email_suppression` | Keyed hash of a guest address that opted out, and when. Never the address. |
| `account` | `gift_emails` (boolean, default true). `email_verified` becomes meaningful. `locale` follows the language of the last signed-in use (2.5). |
| `donation` | `updates_email` (private, nullable), erased with the other private details (DL 14.1), and the language the report was made in. |
| `email_outbox` keys | Each row names the identifier of the outbox key that encrypted it (2.2). |

## 14. Browser rules

For the frontend, which owns their implementation. They extend I&S 11, DL 16 and DA 11, which apply unchanged.

- **Link pages** (`/auth/verify-email`, `/auth/set-password`, `/auth/confirm-email`, `/email/opt-out`) read the token from the fragment, remove it from the address bar and history (`history.replaceState`) before anything else, keep it in memory only, and send it in a `POST` body. Never in storage, a query, a log or an analytics event. The pages load no third-party resource, so nothing can read the address before it is cleaned.
- **Sign-up** asks for the address only (and sends the page's language). After 202: "Check your email. Open the link we sent to finish creating your account. The link works for 24 hours." The same for every address. A "send it again" action calls the resend operation.
- **Sign-in screen**: "Forgot your password?" only when `emailAvailable`; it asks for the address and then always says the same: "If an account exists for this address, we sent a link. It works for 30 minutes."
- **Finishing a sign-up** **[0.8.1]**: the page calls `POST /auth/verify-email/check` when it opens. On 200 it shows the address with an "Email verified" badge and asks for the display name and a new password (`autocomplete="name"` and `"new-password"`), and may offer "stay signed in"; on 400 it says the link expired or was used and offers to send a new one. It keeps the token in memory only, as every link page.
- **Changing the address**: on the account screen, with the current password; after 202: "Open the link we sent to the new address. Until then, nothing changes." After the confirmation, the person is signed out everywhere and signs in with the new address.
- **Email settings**: the gift-email switch on the account screen, which every account email's footer links to (`/account`).
- **The opt-out page** (`/email/opt-out`) says that gift emails to this address will stop, for every gift, and has one button. Loading it changes nothing; only the button sends the request. It never asks to sign in.
- **Language**: the frontend sends the language the person is using on every request (`Accept-Language`), so the account's locale, a report's and a sign-up's language follow it (2.5).
- **The report form**: the optional "Email me about this gift" field, separate from the contact field and its "we will not email you" text; not shown when signed in. The receipt's "Nothing will be emailed to you" becomes, when the field was filled, "We will email you when this gift is confirmed or changes."
- **Screens** are tested in English and French, in both colour themes, at phone width, with the keyboard alone, and with errors announced and tied to their fields.

## 15. Threat model

| Threat | Defence | Residual risk |
|---|---|---|
| Pre-claiming an address at sign-up | No account until the link is used, and only the address receives the link; the name and password are chosen by whoever uses it (4.1) | **[0.8.1]** A forwarded link: whoever the owner forwards it to can finish the sign-up, as with a reset link |
| A stranger's sign-up finished by the owner of the address | The owner who follows the link creates their own account with their own password; the stranger has nothing | None known |
| Learning whether an address has an account | Same 202 and same work for sign-up, resend and reset; nothing sent to unknown addresses; change of address sends nothing to an address that has an account | The address owner learns it from their own inbox, which is theirs to know |
| Mail bombing a stranger | Per-recipient limits that never show in the answer; nothing sent for unknown addresses; guest gift emails only after a staff decision, with opt-out and suppression | Six unsolicited emails a day to one address at most, in the site's own words |
| Using the site to deliver an attacker's text | Nothing typed by the requester reaches an unproved address (2.5) | None known |
| A link read from logs, referrers or history | Token in the fragment, removed at once; sent in a `POST` body; never logged | A link forwarded by its recipient |
| A stolen database yielding working links or addresses | Tokens stored as keyed hashes under a key outside the database; outbox addresses and bodies encrypted and erased once sent | None known |
| A compromised mailbox taking over a donor account | It can reset the password: that is what a reset by email means. Every session ends; the owner is told at the address | The mailbox is the account's recovery; a donor who loses their mailbox to someone else loses the account |
| A compromised mailbox taking over a staff account | No emailed reset for staff (question 5); the second factor stands | None known |
| A stolen session changing the address to lock the owner out | Current password required; notice to the old address; all sessions end | Someone with both the session and the password |
| Mail server down, or a slow one | Outbox in the transaction; retries; timeouts; nothing a person does waits for it | Links that expire before delivery must be asked for again |
| A spoofed message pretending to be the site | SPF, DKIM and DMARC on `apv.life`, managed in Proton Mail | Look-alike domains, which no setting here prevents |
| The SMTP token leaking | Environment only; never logged; debug output refused | Someone with access to the server |
| Secrets in logs | Addresses, links, tokens and bodies never logged at any level; mail server replies not logged; a leak test at `TRACE` | A future log line; covered by the leak test |
| Tracking codes leaving the site | Never in an email, a link or a header | None known |
| HTML injection through a case title or other value | Every value escaped; nothing inserted as markup; links built only from the configured origin and fixed paths | None known |
| A mail system's link scanner opting a guest out | The opt-out page acts only on its button's `POST` | None known |
| Reading who opened an email | No remote image, font or tracking; the logo is inside the message | None |
| A stolen outbox key | Its own secret, rotated as 2.2 says; rows are erased once sent | Unsent rows of the last 72 hours |

## 16. Wording of the other emails

**[For review]** Written in the frame of 2.5 and the voice of the approved confirmed-gift email (6.5), for the owner's translation review in both languages. Until it is approved, the B phase builds these emails with this wording and the owner reviews it on the preview pages. Every email has the shared header and footer of 2.5; the footer link is that of 6.3 for gift emails, and none for the others. No email greets the person by name: several go to addresses that are not proved (2.5), and one rule for all is simpler.

`{origin}` is the configured public origin. A link with `#…` carries its token in the fragment (section 3). Links are written out in full in the plain-text part.

### 16.1 Gift emails

**Rejected** (6.2). Neutral mark.

| Part | English | French |
|---|---|---|
| Subject | We could not confirm your donation · {reference} | Nous n'avons pas pu confirmer votre don · {reference} |
| Heading | We could not confirm your donation | Nous n'avons pas pu confirmer votre don |
| Message | We checked the payment account by hand and could not confirm the donation with this reference. | Nous avons vérifié le compte de paiement et n'avons pas pu confirmer le don portant cette référence. |
| Reason `not_received` | We found no matching payment. | Nous n'avons trouvé aucun paiement correspondant. |
| Reason `duplicate` | This payment is already recorded in another report. | Ce paiement est déjà enregistré dans une autre déclaration. |
| Reason `other` | Please contact us so we can look at it together. | Contactez-nous afin que nous puissions l'examiner ensemble. |
| Panel | Reference; Case: {title} ({code}), or Fund: General fund | Référence ; Cas, ou Fonds : Fonds général |
| Primary action | Contact us → `{origin}/contact` | Nous contacter |
| Secondary action | Track your donations / Track this donation (6.2) | Suivre mes dons / Suivre ce don |
| Notice | If you have already paid, keep your payment confirmation and quote the reference when you write to us. | Si vous avez déjà payé, conservez la confirmation de paiement et indiquez la référence en nous écrivant. |

No amount appears: the reported amount was typed by the reporter (2.5).

**Refunded** (6.2). Neutral mark.

| Part | English | French |
|---|---|---|
| Subject | A refund was recorded for your donation · {reference} | Un remboursement a été enregistré pour votre don · {reference} |
| Heading | A refund was recorded | Un remboursement a été enregistré |
| Message | We have recorded a refund of {refunded} for your donation. | Nous avons enregistré un remboursement de {refunded} pour votre don. |
| Panel | Refunded: {refunded}; Still counted: {net}; Reference; Case or Fund | Remboursé ; Toujours comptabilisé ; Référence ; Cas ou Fonds |
| Primary action | View the case / View the general fund | Voir le cas / Voir le fonds général |
| Secondary action | As 6.5 | |

**Reversed** (6.2). Neutral mark.

| Part | English | French |
|---|---|---|
| Subject | Your donation's record was corrected · {reference} | L'enregistrement de votre don a été corrigé · {reference} |
| Heading | Your donation's record was corrected | L'enregistrement de votre don a été corrigé |
| Message | We corrected the record of your donation. No money was moved by this correction. | Nous avons corrigé l'enregistrement de votre don. Cette correction n'a déplacé aucun argent. |
| Panel | Still counted: {net}; Reference; Case or Fund | Toujours comptabilisé ; Référence ; Cas ou Fonds |
| Primary action | Contact us → `{origin}/contact` | Nous contacter |
| Secondary action | As 6.5 | |

For the general fund, every "Case" row is "Fund: General fund" and every case link is `{origin}/fund` (6.2).

### 16.2 Sign-up and password

**Complete your registration** (4.1, 4.3). **[0.8.1]** English approved by the owner on 2026-11-30; French **[For review]**. No opt-out link. Sent to an unproved address: no name, nothing typed by the requester.

**Status mark** **[Approved, owner decision of 2026-12-01]**: an envelope instead of the check mark, to match the owner's design, in the same pale-green circle: the text character ✉ (U+2709) followed by U+FE0E (text presentation), in the site's green `#087f5b`. It is text, not an image, so it shows with images blocked and nothing is loaded from outside the message. Should a mail client draw it as a coloured emoji, the fallback the owner accepted is a small envelope PNG (a green line drawing on a transparent background, shown at about 28 by 28 pixels from twice as many) attached inline by Content-ID like the logo, with `alt=""` because it is decorative; it would be this email's only other image. Every other email keeps its mark.

| Part | English (approved) | French (for review) |
|---|---|---|
| Subject | Complete your APV registration | Finalisez votre inscription à APV |
| Preview text | Verify your email address and join the APV community. | Vérifiez votre adresse e-mail et rejoignez la communauté APV. |
| Heading | Welcome to APV | Bienvenue chez APV |
| Message, first paragraph | Thank you for your interest in joining our community. | Merci de l'intérêt que vous portez à notre communauté. |
| Message, second paragraph | You're one step away from creating your account and becoming part of a community dedicated to helping vulnerable parents and their families in Niger. | Plus qu'une étape pour créer votre compte et rejoindre une communauté engagée aux côtés des parents vulnérables et de leurs familles au Niger. |
| Primary action | Complete my registration → `{origin}/auth/verify-email#…` | Finaliser mon inscription |
| Under the button | For your security, this link expires in 24 hours. | Pour votre sécurité, ce lien expire dans 24 heures. |
| Notice | If you did not request to create an APV account, you can safely ignore this email. No account will be created. | Si vous n'avez pas demandé la création d'un compte APV, vous pouvez ignorer cet e-mail en toute sécurité. Aucun compte ne sera créé. |

**You already have an account** (4.2). Neutral mark.

| Part | English | French |
|---|---|---|
| Subject | You already have an account | Vous avez déjà un compte |
| Heading | You already have an account | Vous avez déjà un compte |
| Message | Someone, perhaps you, tried to create an account with this address. An account already exists for it, and nothing has changed. | Quelqu'un, peut-être vous, a essayé de créer un compte avec cette adresse. Un compte existe déjà pour elle, et rien n'a changé. |
| Primary action | Sign in → `{origin}/sign-in` | Se connecter |
| Secondary action | Forgot your password? → `{origin}/sign-in` (donor accounts only) | Mot de passe oublié ? |
| Notice | If it was not you, you can ignore this email. | Si ce n'était pas vous, vous pouvez ignorer cet e-mail. |

**Reset your password** (5.1). Neutral mark.

| Part | English | French |
|---|---|---|
| Subject | Reset your password | Réinitialisez votre mot de passe |
| Heading | Reset your password | Réinitialisez votre mot de passe |
| Message | We received a request to reset the password of your APV-GAKASINAY account. The link works for 30 minutes and only once. | Nous avons reçu une demande de réinitialisation du mot de passe de votre compte APV-GAKASINAY. Le lien est valable 30 minutes et une seule fois. |
| Primary action | Choose a new password → `{origin}/auth/set-password#…` | Choisir un nouveau mot de passe |
| Notice | If you did not ask for this, ignore this email: your password stays as it is. | Si vous n'êtes pas à l'origine de cette demande, ignorez cet e-mail : votre mot de passe reste inchangé. |

**Staff: ask the organisers** (5.1, question 5). Neutral mark.

| Part | English | French |
|---|---|---|
| Subject | Password reset for a team account | Réinitialisation du mot de passe d'un compte de l'équipe |
| Heading | Team accounts are reset by the organisers | Les comptes de l'équipe sont réinitialisés par les organisateurs |
| Message | Someone asked to reset the password of this team account. Team passwords are not reset by email. If it was you, contact the organisers. | Quelqu'un a demandé la réinitialisation du mot de passe de ce compte de l'équipe. Ces mots de passe ne sont pas réinitialisés par e-mail. Si c'était vous, contactez les organisateurs. |
| Notice | If it was not you, nothing has changed. | Si ce n'était pas vous, rien n'a changé. |

### 16.3 The address

**Confirm your new address** (7.1). Sent to the new, unproved address. Neutral mark.

| Part | English | French |
|---|---|---|
| Subject | Confirm your new email address | Confirmez votre nouvelle adresse e-mail |
| Heading | Confirm your new email address | Confirmez votre nouvelle adresse e-mail |
| Message | Someone asked to use this address for their APV-GAKASINAY account. Nothing changes until the link is opened. The link works for 24 hours. | Quelqu'un a demandé à utiliser cette adresse pour son compte APV-GAKASINAY. Rien ne change tant que le lien n'est pas ouvert. Le lien est valable 24 heures. |
| Primary action | Confirm this address → `{origin}/auth/confirm-email#…` | Confirmer cette adresse |
| Notice | If you did not ask for this, ignore this email. | Si vous n'êtes pas à l'origine de cette demande, ignorez cet e-mail. |

**Confirm your address** (7.3): the same, with "Confirm your email address" / "Confirmez votre adresse e-mail" and the message "Open the link to confirm that this address is yours. The link works for 24 hours." / "Ouvrez le lien pour confirmer que cette adresse est bien la vôtre. Le lien est valable 24 heures."

### 16.4 Security notices (section 8)

Neutral mark, no opt-out link.

| Notice | English | French |
|---|---|---|
| Password changed: subject and heading | Your password was changed | Votre mot de passe a été modifié |
| Message | The password of your APV-GAKASINAY account was changed on {date}. If it was you, there is nothing to do. If it was not, reset your password now and contact us. | Le mot de passe de votre compte APV-GAKASINAY a été modifié le {date}. Si c'était vous, il n'y a rien à faire. Sinon, réinitialisez votre mot de passe sans attendre et contactez-nous. |
| Primary action | Reset my password → `{origin}/sign-in` | Réinitialiser mon mot de passe |
| Password reset: subject and heading | Your password was reset | Votre mot de passe a été réinitialisé |
| Message | The password of your APV-GAKASINAY account was reset with a link sent to this address on {date}. You have been signed out everywhere. If it was not you, contact us. | Le mot de passe de votre compte APV-GAKASINAY a été réinitialisé le {date} grâce à un lien envoyé à cette adresse. Vous avez été déconnecté partout. Si ce n'était pas vous, contactez-nous. |
| Address changed (to the old address): subject and heading | Your email address was changed | Votre adresse e-mail a été modifiée |
| Message | On {date}, the email address of your APV-GAKASINAY account was changed to {masked}. If it was not you, contact us: we will check who you are before restoring it. | Le {date}, l'adresse e-mail de votre compte APV-GAKASINAY a été remplacée par {masked}. Si ce n'était pas vous, contactez-nous : nous vérifierons votre identité avant de la rétablir. |
| Account deleted: subject and heading | Your account was deleted | Votre compte a été supprimé |
| Message | Your APV-GAKASINAY account was deleted on {date}. Your donations remain counted, without being linked to an account. If it was not you, contact us. | Votre compte APV-GAKASINAY a été supprimé le {date}. Vos dons restent comptabilisés, sans être liés à un compte. Si ce n'était pas vous, contactez-nous. |
| Primary action of the last three | Contact us → `{origin}/contact` | Nous contacter |

`{masked}` shows the first character of the local part and of the domain, the rest as `•••`, and the top-level domain: `n•••@e•••.org` (**[Approved]**).

## 17. Not in scope

Not in this milestone: attachments other than the logo, PDF receipts; processing bounces and complaints; RFC 8058 one-click unsubscription; email for any event not listed in 6.2 and 8; a "sign out everywhere" button; seeing past emails on the site; staff reset by email (unless the owner answers question 5 otherwise); the contact form; newsletters or any email not tied to an account or a gift.
