# Email contract

Rules behind the operations of `openapi.yaml` version 0.8.0 tagged Email, the email parts of sign-up, reporting and review, and what the site sends by email: address proof at sign-up, password reset, gift emails and changing the address. The frontend and the backend each implement against this document in the email milestone's B phase. Nothing here is implemented yet.

Status: **proposed.** The scope is the owner's decision of 2026-11-30 (all four parts below). Every decision this document had to make is listed in `EMAIL-review.md` as proposed, with a recommendation, and marked here **[Proposed, EMAIL question N]**. Nothing is implemented before the owner has decided and this contract is merged.

Rule labels:

- **[Approved]** decided by the owner, or a rule of an accepted contract, restated here.
- **[Proposed, EMAIL question N]** question N of `EMAIL-review.md`, waiting for the owner. The rule is written as recommended.
- **[EMAIL-A design]** technical design proposed in this contract, to be implemented and verified in the B phase.

"I&S" is `identity-and-security.md`. "DL" is `donation-lifecycle.md`. "DA" is `donor-accounts.md`. "Gift" and "donation" mean the same thing.

The site still never processes a payment (DL, introduction). An email never asks for one.

## 1. What this adds

| Part | Operations | Section |
|---|---|---|
| Address proof at sign-up | `POST /auth/register` (changed: no account until the address is proved), `POST /auth/verify-email`, `POST /auth/verify-email/resend` | 4 |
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
| `apv.email.public-origin` | `https://apv.life` | Scheme, host and optional port; nothing else. Every link in every email starts with it. HTTPS outside `dev` and `test`. |

**[EMAIL-A design]** Transport rules:

- **STARTTLS is required, never opportunistic.** A server that does not offer it, or a certificate that does not verify for the configured host, is a failed attempt (2.3), never a plaintext send. Authentication happens only inside TLS. TLS 1.2 at least.
- Connect timeout 10 seconds, read timeout 30 seconds, so a stuck provider cannot hold the worker.
- The SMTP library's own debug output (Jakarta Mail `mail.debug`) is off in every profile and refused at start-up if switched on: it prints the whole conversation, the token and the body included.

**Tests and development** use a local mail catcher (Mailpit or similar) in a disposable container, with STARTTLS and a certificate the test trusts, so the code path that runs in tests is the production one. Tests read what was sent through the catcher's API. No test, fixture or development profile holds a real provider's token.

### 2.2 The outbox

**[EMAIL-A design]** No request ever talks to the mail server. A change that sends an email writes an outbox row **in the same transaction as the change**, so the two commit together or not at all: a reset link is never sent for a reset that rolled back, and a confirmed gift is never confirmed without its email being queued.

| Outbox row holds | Notes |
|---|---|
| Kind, locale, instants (created, earliest send, last attempt, sent or abandoned), attempt count, the last failure class | Kept 30 days after it is sent or abandoned, then deleted |
| The account or the gift it is about, when there is one | For the audit trail; never the address |
| The recipient address and the rendered message (subject and text) | **Encrypted** with AES-256-GCM under a key from the environment, not the database (as authenticator secrets, I&S 5.2). Erased (set to null) as soon as the row is sent or abandoned |

The rendered message holds the link, which holds the token. The token is stored hashed in its own table (section 3); the only place its plain value exists after the request is this encrypted, short-lived copy. A database copy alone yields neither the addresses nor the links.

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

The operator sees it without reading addresses: the health endpoint reports email as degraded when the oldest unsent row is more than 15 minutes old (no other detail), and the operator command `email-status` prints counts by kind and state and the age of the oldest row. Each change between "sending" and "failing" writes one log line, with counts only.

**Site-wide pace.** At most `apv.email.max-per-hour` messages are handed to the mail server per hour (configuration, default 200, never below one), so a burst never exceeds the provider's limits. Over it, rows wait; they are not dropped. Bounces that come back to `info@apv.life` later are read by the organisers; the site does not process them in this milestone.

### 2.4 Email not configured, and opening sign-up

**[Proposed, EMAIL question 1]**

- `GET /auth/options` gains `emailAvailable`: true when `apv.email.enabled` is true. Absent means false, so an answer of 0.7.0 stays valid. The frontend shows "Forgot your password?" and the email settings only when it is true.
- With email off, the operations that exist only to send email (`POST /auth/password-reset`, `/auth/verify-email/resend`, `/me/email/change`, `/me/email/verify`) answer 403 `email_unavailable` at step 6, after the token and the rate limit, before the body: nothing is recorded. Gift emails are simply not queued.
- **Sign-up needs email.** Since sign-up now creates nothing until the address is proved (section 4), sign-up with email off would create nothing at all. So:
  - In production, the application **refuses to start** when sign-up is open (`apv.identity.registration-open: true`) and email is not fully configured (every setting of 2.1 present, the origin HTTPS). This replaces the rule of I&S 2.2 that refused an open sign-up "while no address proof exists".
  - In any profile, sign-up with email off answers 403 `registration_closed`, and `registrationOpen` is false.
- **Start-up does not test the connection.** A provider outage must not stop the site from starting. The operator command `email-test` sends one message to an address typed on the terminal and prints the outcome, without the token.

Turning sign-up on in production is the owner's act, after `email-test` has worked. Until then production behaves as today.

### 2.5 What every message looks like

**[Proposed, EMAIL question 2]**

- **Plain text only**, UTF-8. No HTML, no images, no remote content, no tracking pixel, no link shortener, no attachments. Every link is written out in full and starts with the public origin.
- Headers: `From: APV-GAKASINAY <info@apv.life>`, `Reply-To: info@apv.life`, `Date`, a `Message-ID` on the domain, `Auto-Submitted: auto-generated` (RFC 3834), `Content-Language`. Gift emails also carry `List-Unsubscribe` with their opt-out link (6.3).
- **Language:** the account's locale; for a guest, the language of the page the gift was reported from (the `Content-Language` of its receipt); for a sign-up, the `locale` sent with it. English or French, never both.
- **What a message never contains:** a password, a tracking code or any part of its secret, a session identifier, a CSRF token, a payment reference, a payer name, a contact detail, a private note, a staff identity, or the reason of a correction. Each message's content is listed in its section; nothing else goes in.
- **Never text typed by someone who has not proved the address.** A sign-up's display name, a gift's payer name or public name, are not in any message sent to an address that is not proved yet. Otherwise anyone could make the site deliver their words to a stranger's inbox (section 9).
- The wording, in both languages, is the owner's to approve, as the frontend's is.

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

**Lifetimes.** **[Proposed, EMAIL question 3]**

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

**[Proposed, EMAIL question 4]** `POST /auth/register` keeps its request and its answer: 202 `{ "status": "accepted" }`, the same for every address, after the same work. What changes is what it does:

- **It creates no account.** It records a **pending sign-up**: the normalized address, the display name, the locale, the Argon2id hash of the chosen password (the password rules and the blocked-password check of I&S 3 are unchanged and apply here), and its expiry, 24 hours later. It queues a confirmation email to the address.
- **The account is created when the link is used, with the password.** `POST /auth/verify-email` with `{ "token": "…", "password": "…" }`. The password must be the one chosen at sign-up. Only then does the account exist, with `emailVerified: true`, and the person is signed in (200, the signed-in form of a sign-in, with a new session identifier and a new CSRF token, as I&S 4.5).

Why the password at the second step: the link goes to the address, not to the person who typed it. Someone could sign up with another person's address and a password of their own; if the link alone created the account, the real owner, clicking an unexpected "confirm" email, would create an account the other person can sign in to. With the password required, the click does nothing for anyone who did not choose that password, and the one who chose it never receives the link.

So an address can never be pre-claimed (I&S 2.2): a pending sign-up is not an account, grants nothing, holds nothing, and is gone after 24 hours.

**What an unproved sign-up can do: nothing.** It cannot sign in: `POST /auth/login` does not look at pending sign-ups, and answers 401 `invalid_credentials` exactly as for an unknown address. The frontend's message after a failed sign-in says: if you just signed up, use the link we sent you first.

**Several pending sign-ups for one address** may exist at once, from different people or from one person trying twice, at most 3; a fourth replaces the oldest. Each has its own password and its own link. The first confirmed wins: the account is created, and every other pending sign-up for that address is deleted with its link. A pending sign-up is never merged into an account.

**Cleanup.** A scheduled task deletes pending sign-ups at their expiry. Nothing of a never-confirmed sign-up outlives 24 hours, except the throttle counters' keyed hashes and an audit record without the address (section 10).

### 4.2 An address that already has an account

**[Approved]** no enumeration: the answer is the same 202, after the same work (the password is hashed in both cases, and in both cases exactly one email is queued, unless a limit of section 9 holds it back). Nothing about the existing account changes; its password is not replaced; no pending sign-up is recorded.

**[Proposed, EMAIL question 4]** The real owner is told instead: an email to the address saying someone, perhaps them, tried to sign up with it; that they already have an account; the sign-in link and, for a donor, the "forgot your password" link. It names nothing typed in the attempt. If they did nothing, they ignore it.

The same holds for an address with a pending sign-up from someone else: a second pending sign-up is recorded (4.1), and the address receives a second confirmation email. It is the address owner who decides which, if either, to confirm, and only the one who knows its password can.

### 4.3 Resending

`POST /auth/verify-email/resend` with `{ "email": "…" }`: 202 `{ "status": "accepted" }`, always. When the address has a pending sign-up, the newest one gets a new link and its 24 hours start again; the earlier link of that sign-up stops working. Otherwise nothing is sent. Limits: section 9.

### 4.4 The confirmation operation in detail

`POST /auth/verify-email`, session states `anonymous`, `mfa_required`, `mfa_enrollment_required` (as sign-in: a pending sign-in is discarded once step 7 has passed; a fully signed-in session gets 409 `already_signed_in`).

Step 8, in this order:

1. The token: unknown, malformed, expired, used or invalidated: 400 `credential_invalid`, before any hashing.
2. The counters: the client address's sign-in counter (I&S 7.2) and the pending sign-up's own: 5 wrong passwords and its link is dead (then `credential_invalid`).
3. The password: wrong is 401 `invalid_credentials`; the link stays usable until its fifth wrong password.
4. The account is created, under the unique constraint on the normalized address. If an account for the address was created meanwhile (another sign-up confirmed, or a change of address to it), the answer is 400 `credential_invalid` and nothing is created.

`staySignedIn` may be sent, with the meaning it has on sign-in (DA 4).

**Lost answer.** `GET /me`: 200 means it worked. Otherwise sign in with the address and password; if that fails, the link may still work, or ask for a new one.

### 4.5 Accounts that existed before

Accounts created before version 0.8.0 (staff accounts made by the operator; donor accounts of development and test) keep `emailVerified: false` and keep working as they do. An unproved address is still never treated as evidence (I&S 2.2): no gift email goes to it. Its holder can ask for proof with `POST /me/email/verify` (7.3).

## 5. Password reset by email

### 5.1 Asking

`POST /auth/password-reset` with `{ "email": "…" }`: 202 `{ "status": "accepted" }`, **always the same answer, after the same work**, whether the address has an account, a pending sign-up, or nothing. Session states as sign-in; a fully signed-in session gets 409 `already_signed_in` (it changes its password with `POST /auth/change-password`).

What is sent:

| The address | Email |
|---|---|
| A donor account, enabled | A reset link, valid 30 minutes. Earlier reset links of the account stop working. |
| A staff account | **[Proposed, EMAIL question 5]** No link. An email saying that staff passwords are reset by the operator (I&S 8.5), and to contact the owner. |
| A disabled account | Nothing |
| A pending sign-up, or nothing | Nothing |

Nothing is sent for the last two rows, so a stranger cannot use this form to make the site write to arbitrary addresses (section 9). The answer does not say which row applied.

**[Proposed, EMAIL question 5]** Staff keep the operator's reset only: their accounts are few, each has a second factor, and a reset by email would make the mailbox a way to the password. A reset never touches the second factor either way (I&S 5.5).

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

**[Proposed, EMAIL question 6]**

| Gift | Recipient | Condition |
|---|---|---|
| Linked to an account (reported while signed in, claimed, or the re-entry of one) | The account's address at the moment of sending | The address is proved (`emailVerified`) and the account has not turned gift emails off |
| A guest gift whose reporter gave `updatesEmail` | That address | The address has not opted out (6.3) |
| A guest gift without `updatesEmail`; a staff entry | Nobody | |

- **`updatesEmail`** is a new optional field of the report, separate from `contact`. Giving it is the opt-in: the form shows it as "Email me when this gift is confirmed or changes", unticked and empty by default. `contact` keeps its rule, "the site sends nothing to it" (DL 3.3), so nothing the donor already agreed to changes meaning. It is an email address with the rules of I&S 2.1. A fully signed-in report may not carry it (400 `invalid_value`): the account's own address and preference apply.
- It is private like the contact detail: never in a response except to the super administrator's review of that gift, never in a log, erased with the gift's private details (DL 14.1).
- When a guest gift is claimed (DA 3), its `updatesEmail` is erased: from then on the account's rules apply. When an account is deleted, its gifts become guest gifts with no address: nothing more is sent about them.
- A re-entry (DL 8.3) takes over the original's `updatesEmail` with its tracking code and account link.

**Per-account preference.** `GET /me/email-preferences` answers `{ "giftEmails": true }`; `POST /me/email-preferences` with the same body changes it. On by default: the account holder proved the address and gave while signed in. Permission `donations.read_own`, the own-data counters of DA 6.4.

### 6.2 Which events

**[Proposed, EMAIL question 6]**

| Event | Email says | Sent |
|---|---|---|
| Confirmed (DL 6.3), or a re-entry entered (DL 8.3) | The reference, the confirmed amount, the case's title and code, the date; that it now counts toward the case; a link to the case page | Yes |
| Rejected (DL 6.4) | The reference, the reported amount and case, the reason in words (`not_received`, `duplicate`, `other`), how to contact the organisers | Yes, unless the super administrator unticks "tell the donor" (`notifyDonor: false`) |
| Refunded (DL 8.1) | The reference, the amount refunded, what still stands | Yes |
| Reversed (DL 8.1), not followed by a re-entry within the hold (6.4) | The reference, that the record was corrected, what still stands | Yes |
| Reported, reopened, listing changed, evidence deleted | — | No |

Every gift email ends with where to follow the gift: for an account, `{origin}/account/gifts`; for a guest, `{origin}/track`, with the words "use the tracking code from your receipt". **The tracking code is never in the email, its link or its headers.** The reference (the first two groups) is in it: it is what a donor quotes to the organisers, and it is not the secret (DL 5.1).

Never in a gift email: the payer name, the public name, the payment reference, the contact detail, a note, a correction's reason or provider reference, the staff member, the screenshot.

**`notifyDonor`** on a rejection, default true: rejecting reports made up to annoy a stranger should not send that stranger an email (section 9). The review screen offers it only as an unticked "do not tell the donor".

### 6.3 Turning them off

- **An account:** `POST /me/email-preferences` with `giftEmails: false`, or the link at the bottom of every gift email, which does the same in one click without signing in.
- **A guest:** the link at the bottom of every gift email, `{origin}/email/opt-out#…`. The page shows one button; it sends `POST /email/opt-out` with the token. Answer 204. It works in any session state and needs no account.

**[Proposed, EMAIL question 7]** A guest's opt-out stops every gift email to that address, for every gift, now and later: the site keeps the keyed hash of the address (I&S 7.3) in a suppression list, never the address, and a later report giving that address as `updatesEmail` sends nothing to it. That is what protects a stranger whose address someone keeps typing (section 9). It does not affect an account with that address, whose own preference governs.

The opt-out token is bound to the gift and is not single-use: it may be used again and does the same thing (204). It lives as long as the gift's private details (DL 14.1). `List-Unsubscribe` carries the same link. **[EMAIL-A design]** One-click unsubscription by the mail client itself (RFC 8058, a cross-site `POST` without a CSRF token) is not offered: it would be the one operation exempt from the checks of I&S 9.1 and 9.2, and the site's volume does not need it.

### 6.4 Held for a few minutes

**[EMAIL-A design]** A gift email is queued with its earliest send instant 10 minutes after the event. When the worker comes to send it, it re-reads the gift:

- If a later event has happened to the same payment (the gift or its re-entry) within those 10 minutes, the earlier email is abandoned and the later one stands. A reversal followed by its re-entry therefore sends one email, about the re-entry; a rejection reopened at once sends nothing.
- The recipient is decided at sending: the account's current address and preference, or the guest address if still present and not suppressed.

So a mistake the super administrator puts right at once does not reach the donor's inbox.

## 7. Changing the address

### 7.1 Asking

`POST /me/email/change` with `{ "currentPassword": "…", "newEmail": "…" }`, signed in, permission `account.change_email` (every role, **[Proposed, EMAIL question 8]**). Answer 202 `{ "status": "accepted" }`.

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
4. **[Proposed, EMAIL question 8]** **Every session of the account ends**, as for a password set with a credential: the security version is raised (I&S 6.3). The person signs in with the new address.
5. A notice to the **old** address: the account's address was changed on that date to an address shown masked (`n•••@e•••.org`), and what to do if it was not them: contact the organisers (section 8).

**[Proposed, EMAIL question 8]** No "undo" link in that notice. An undo link would hand control of the account to whoever reads the old mailbox, which is exactly what a change of address is meant to end when the old mailbox is lost or compromised. The organisers restore an address after the check of I&S 8.4.

### 7.3 Proving the current address

`POST /me/email/verify`, no body, signed in, permission `account.change_email`. When `emailVerified` is false, it sends a link to the current address (24 hours; earlier ones stop working); confirming it through `POST /auth/email-change/confirm` sets `emailVerified` to true and changes nothing else, and ends no session. When it is already true, nothing is sent. Answer 202 either way.

This is for accounts made before 0.8.0 (4.5).

## 8. Security notices

**[Proposed, EMAIL question 9]** Sent to the account's address, without an opt-out, because they are how a person learns that someone else acted on their account:

| Event | Notice |
|---|---|
| Password changed by the person (`POST /auth/change-password`) | The password was changed; if not you, reset it |
| Password set with a reset link | As above |
| Address changed | To the old address (7.2) |
| Account deleted (DA 5) | The account was deleted, with what remains (DA 5); sent to the address it had. Its queued copy is the one exception to "the address is erased at deletion": the outbox holds it encrypted until it is sent, at most 72 hours. |

They are sent whether or not the address is proved: they go to the address the account already has, about the account itself. A notice names no device, place or client address.

## 9. Rate limits and abuse

The site must not become a way to fill someone else's inbox. **[Proposed, EMAIL question 10]** for the numbers; all are configuration, never below one.

| Counter | Limit | When exceeded |
|---|---|---|
| Sign-up, per client address (I&S 7.2, unchanged) | 5 in 1 hour | 429 |
| Reset and resend requests, per client address, shared | 5 in 1 hour | 429 |
| **Emails asked for by someone not signed in as the recipient** (sign-up confirmation, "already registered", reset, resend), per recipient address | 3 in 1 hour, 6 in 24 hours | **Not sent, and nothing is recorded: no pending sign-up, no link. The answer is unchanged (202).** |
| Address change requests, per account | 3 in 1 hour, 10 in 24 hours | 429 |
| Current-address proof, per account | 3 in 1 hour | 429 |
| Gift emails to one guest address, all gifts | 5 in 24 hours | Not sent; later events are sent once the window allows |
| Link uses (`verify-email`, `email-change/confirm`, `set-password`, `email/opt-out`), per client address | 10 in 1 hour (I&S 7.2, "one-time credential", shared) | 429 for 15 minutes |
| Wrong passwords on one pending sign-up | 5 | Its link is dead |
| Messages handed to the mail server, whole site | 200 in 1 hour (2.3) | Queued, not dropped |

The per-recipient limit is the defence against mail bombing: whatever an attacker sends, one address receives at most six unsolicited emails a day from the site, and the answer never shows whether the limit held. The counters keep the keyed hash of the recipient (I&S 7.3), never the address.

What else stops abuse:

- **Nothing typed by the requester reaches an unproved address** (2.5). An attacker cannot use the site to deliver a message of their choosing: what arrives is the site's fixed text in the recipient's language.
- **A reset is sent only to an existing, enabled donor account** (5.1). Typing random addresses makes the site write to nobody.
- **Guest gift emails** need a report, which is bounded by the report limits and brakes of DL 12; the site sends nothing at report time, only after a super administrator acted; the super administrator can reject without notifying (6.2); and one click by the recipient stops every future gift email to that address (6.3).
- **Address change** needs a signed-in account and its password, and sends nothing to an address that has an account.

## 10. Audit

Written to `audit_event` (I&S 10.1) in the transaction of the change. Details from an allowlist. Never an address, a link, a token or a body.

| Event | Recorded |
|---|---|
| Sign-up requested | Outcome class (`pending_recorded`, `already_registered`, `pending_replaced`, `not_sent_limit`), keyed hash of the address. Visible only in the audit log. |
| Sign-up confirmed, refused (wrong password, dead link) | Account when created; client address |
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
| `POST /auth/register`, `/auth/verify-email`, `/auth/verify-email/resend`, `/auth/password-reset`, `/auth/set-password` | `anonymous`, `mfa_required`, `mfa_enrollment_required`; 409 when fully signed in | None |
| `POST /auth/email-change/confirm`, `POST /email/opt-out` | Every state | None: the token is the proof |
| `POST /me/email/change`, `POST /me/email/verify` | `authenticated` | `account.change_email` |
| `GET`, `POST /me/email-preferences` | `authenticated` | `donations.read_own` |
| `POST /admin/donations/{donationId}/reject` with `notifyDonor` | Unchanged (DL 11) | `donations.confirm` |

The order of I&S 4.3 applies unchanged. Step 6 also gives 403 `email_unavailable` when the operation exists only to send email and email is off (2.4), as it gives `registration_closed`. Step 8: the counters keyed on an account, a pending sign-up or a recipient (429, or "not sent" for the per-recipient one), then the secret (token, then password), then the rules.

**Same work for every address.** Sign-up, resend and reset do the same work whatever the address is: the same database reads, the same password hashing for sign-up, and an outbox row or none decided inside the same transaction. Sending happens later, in the worker, so the answer's time never depends on the mail server.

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
| `pending_signup` | Normalized address, address as typed, display name, locale, password hash, created and expiry instants, wrong-password count. At most 3 per address. Deleted at expiry or confirmation. |
| `email_link` | Keyed hash of the token (unique), key label, purpose, subject (pending sign-up, account or gift), the new address's normalized form for a change, created, expiry and used instants. Rows are deleted 30 days after expiry. |
| `email_outbox` | Section 2.2. |
| `email_suppression` | Keyed hash of a guest address that opted out, and when. Never the address. |
| `account` | `gift_emails` (boolean, default true). `email_verified` becomes meaningful. |
| `donation` | `updates_email` (private, nullable), and the language the report was made in; erased with the other private details (DL 14.1). |

## 14. Browser rules

For the frontend, which owns their implementation. They extend I&S 11, DL 16 and DA 11, which apply unchanged.

- **Link pages** (`/auth/verify-email`, `/auth/set-password`, `/auth/confirm-email`, `/email/opt-out`) read the token from the fragment, remove it from the address bar and history (`history.replaceState`) before anything else, keep it in memory only, and send it in a `POST` body. Never in storage, a query, a log or an analytics event. The pages load no third-party resource, so nothing can read the address before it is cleaned.
- **After sign-up**: "Check your email. Open the link we sent and enter your password to finish. The link works for 24 hours." The same for every address. A "send it again" action calls the resend operation.
- **Sign-in screen**: "Forgot your password?" only when `emailAvailable`; it asks for the address and then always says the same: "If an account exists for this address, we sent a link. It works for 30 minutes."
- **Confirming a sign-up**: the page asks for the password chosen at sign-up, with `autocomplete="current-password"`, and may offer "stay signed in".
- **Changing the address**: on the account screen, with the current password; after 202: "Open the link we sent to the new address. Until then, nothing changes." After the confirmation, the person is signed out everywhere and signs in with the new address.
- **Email settings**: the gift-email switch on the account screen.
- **The report form**: the optional "Email me about this gift" field, separate from the contact field and its "we will not email you" text; not shown when signed in. The receipt's "Nothing will be emailed to you" becomes, when the field was filled, "We will email you when this gift is confirmed or changes."
- **Screens** are tested in English and French, in both colour themes, at phone width, with the keyboard alone, and with errors announced and tied to their fields.

## 15. Threat model

| Threat | Defence | Residual risk |
|---|---|---|
| Pre-claiming an address at sign-up | No account until the link is used, and using it needs the password chosen at sign-up (4.1) | None known |
| An owner tricked into confirming a stranger's sign-up | The link alone does nothing: it needs the stranger's password | None known |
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

## 16. Not in scope

Not in this milestone: HTML email; processing bounces and complaints; RFC 8058 one-click unsubscription; email for any event not listed in 6.2 and 8; a "sign out everywhere" button; seeing past emails on the site; staff reset by email (unless the owner answers question 5 otherwise); the contact form; newsletters or any email not tied to an account or a gift.
