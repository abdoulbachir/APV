# Donor accounts contract

Rules behind the operations of `openapi.yaml` version 0.7.0 tagged My account, and the changes milestone 3 makes to sign-in, the donor list and pictures. The frontend and the backend each implement against this document in milestone 3B. Nothing here is implemented yet.

Status: **approved** on 2026-11-30. The scope is the owner's decision of 2026-11-30, and the owner accepted every recommendation of `M3A-review.md` unchanged the same day (`../docs/decisions.md`). The rules that answered an owner question are marked **[Approved, owner question N]**.

Rule labels:

- **[Approved]** decided by the owner, or a rule of an accepted contract, restated here.
- **[M3A design]** technical design proposed in milestone 3A, to be implemented and verified in milestone 3B.
- **[Approved, owner question N]** question N of `M3A-review.md`, answered by the owner on 2026-11-30 with the recommended option.

"I&S" is `identity-and-security.md`. "DL" is `donation-lifecycle.md`. "M&P" is `media-and-privacy.md`. "Gift" and "donation" mean the same thing.

The site still never processes a payment (DL, introduction). Nothing here adds one.

## 1. What milestone 3 adds

| Operation | Who | Permission | Section |
|---|---|---|---|
| `GET /me/donations` | Signed in | `donations.read_own` | 2 |
| `POST /me/donations/claim` | Signed in | `donations.read_own` | 3 |
| `POST /auth/login` with `staySignedIn` | Anyone signing in | None; has an effect for donors only | 4 |
| `POST /me/delete` | Signed-in donor | `account.delete_own` | 5 |
| `GET /me/picture`, `GET /me/picture/file`, `POST /me/picture`, `POST /me/picture/settings`, `POST /me/picture/delete` | Signed in | `account.picture` | 6 |
| `POST /admin/donations/{donationId}/picture/delete` | Super administrator | `donations.confirm` | 6.5, **[Approved, owner question 5b]** |

**[Approved]** The permissions are those of the I&S 1.2 matrix, now operational: `donations.read_own` for every role (a staff member who gave while signed in has gifts too), `account.picture` for every role, and `account.delete_own` for donors only, because staff cannot delete themselves (staff accounts stay the operator's, I&S 8.1). `GET /me` returns them from version 0.7.0.

Not changed: the public read of completed cases (`GET /cases?status=completed`) is already in the contract, and the frontend builds that page now.

**Sign-up is still closed in production.** I&S 2.2 (owner decision 1 of 2026-11-25) keeps public sign-up closed in production until the site can prove who owns an email address. Until the owner opens it, the only accounts in production are staff accounts, so what this document gives donors is reachable only in development and test. `M3A-review.md` point 1.

## 2. My gifts

`GET /me/donations` lists the gifts linked to the session's account, newest first, 12 to a page by default (`page`, `pageSize` 1 to 48, as the public lists).

**Which gifts.** **[Approved]** Those whose account link is the session's account, in every state (`reported`, `confirmed`, `rejected`). A gift is linked when it was reported while signed in to that account (DL 3.1), when it was claimed with its tracking code (section 3), or when it is the re-entry of a gift that was linked (DL 8.3: a re-entry takes over the original's account link). The list is looked up by the session only: the request carries no account identifier, so another account's gifts cannot be named, and there is no staff variant of this read.

**What each gift shows.** **[M3A design]** What its tracking page already shows, plus the corrections and how it is listed. Nothing more about a person.

| Shown | Never shown |
|---|---|
| Reference, state, how it came to be linked (`report` or `claim`) | The tracking code: it is not stored, and the organisers cannot read it either (DL 5.1) |
| The reported case and its title, the reported amount, when it was reported (`recordedAt`) | The payer name, the payment reference, the contact detail |
| When decided; the confirmed amount, case and title | The public name typed for the gift |
| Each refund and reversal: kind, amount, instant; what still stands (`netAmount`) | The reason or provider reference of a correction, any note |
| The rejection reason (`not_received`, `duplicate`, `other`) | Who decided, or any staff identity |
| How it is listed now: `named`, `anonymous` or `hidden`, after any "show less" (DL 8.4) | The screenshot, beyond whether one is attached |
| The reference of the gift a re-entry corrects | Possible-duplicate hints and flags of the review screens |

Why so little, although the donor typed the payer name and the contact themselves: a claim links a gift to whoever holds its code (section 3). If this list showed more than the status page, a stolen tracking code would be worth more after a claim than before. With this rule a claim never reveals anything the code did not already reveal. `npm run validate` refuses a `MyDonation` property outside that list.

**Order.** `recordedAt` descending, then `reference` descending by code point. `recordedAt` is the instant of the report, or for a re-entry the instant it was entered.

**Language.** Case titles follow `Accept-Language` (`FUND` has the fund's title), with `Content-Language` and `Vary` on the answer. Titles always exist: a gift's case is public or the fund, and a published case never returns to draft.

**Headers.** Like every identity answer: `Cache-Control: no-store`, no `ETag` (I&S 9.4).

## 3. Claiming a guest gift

`POST /me/donations/claim` with `{ "trackingCode": "…" }`.

**[Approved]** The tracking code is the only proof. A guest gift is never linked because an email address, a name, a payer name or anything else matches (DL 3.1, I&S 1.3). Only the holder of the code can claim.

| The code names | Answer |
|---|---|
| A guest gift (linked to no account) | 200 with the gift as section 2 shows it. It is now linked, with `linkedBy: claim`. |
| A gift already linked to this account | 200, the same answer again. Nothing changes. A lost answer can be repeated. |
| A gift linked to another account | 409 `donation_already_linked`. It does not say which account, or whether that account is still active. Nothing changes. |
| Nothing: a wrong code, a malformed code, an unknown reference | 404 `donation_not_found`, exactly as `POST /donations/status` answers, in the same time. |

**One payment, every record.** **[M3A design]** A code names one payment. After a wrong-case correction it names the re-entry, which carries the original's code (DL 8.3); claiming links both, the original and its re-entry, in one transaction. A plain staff entry has no code and cannot be claimed.

**Any state.** A gift can be claimed while reported, confirmed or rejected.

**Two claims at once.** Linking is one conditional update, "link where no account is linked", on every record of the payment, under the gift's row lock (DL 15, lock order). Of two accounts claiming the same gift at the same instant exactly one succeeds; the other gets 409.

**Afterwards.** **[Approved]** The tracking code keeps working, and the status page answers as before: it never says whether a gift is linked. Being linked changes nothing public by itself; whether a picture appears beside the gift is section 6.

**After an account is deleted** (section 5) its gifts are guest gifts again. Whoever holds a code can claim one, including the same person under a new account.

**Throttle.** **[Approved]** the same family as tracking; **[M3A design]** how. A claim draws on the two counters of DL 12.2 that status lookups use, shared with them, so trying codes by claiming is no cheaper than by looking up:

| Counter | Limit | Step |
|---|---|---|
| Status lookups and claims, per client address | 10 in 15 minutes, shared | 5 |
| Wrong codes, per reference, status lookups and claims together | 10 in 1 hour, then 429 for 15 minutes for that reference | 8 |
| Claims with a wrong code, per account | 10 in 1 hour, then 429 for 15 minutes | 8 |

**Order of checks** (I&S 4.3, unchanged): steps 1 to 7 as everywhere; at step 6 a session that is not fully signed in is answered 401 with its state's code. Step 8, in this order: the per-reference and per-account counters (429); the code (404); the link (200, or 409).

**Audit.** A claim, and a claim refused because the gift is linked to another account, are recorded (section 9). A wrong code is not, as wrong status lookups are not (DL 13); the counters bound it.

## 4. Stay signed in (donors only)

This changes I&S 4.2 and 4.4, which said "There is no remember me". The new text there points here.

**The choice.** **[Approved]** An opt-in box on the sign-in form, unticked by default, sent as `staySignedIn: true` on `POST /auth/login`. Absent means false. The sign-in form is the same for everyone (the role is not known before the password is checked), so the box is on it for everyone; for an administrator or a super administrator it has no effect at all: the session is the ordinary staff session, a session cookie with the lifetimes of I&S 4.4, as today. It never makes a pending second-factor session last longer either.

**Lifetimes.** **[Approved, owner question 3]**

| Session | Idle timeout | Absolute lifetime |
|---|---|---|
| Donor, ordinary (unchanged) | 2 hours | 24 hours |
| **Donor, stay signed in** | **7 days** | **30 days** |
| Staff (unchanged) | 30 minutes | 12 hours |

Activity moves the idle deadline and never the absolute one; the absolute deadline is fixed at sign-in (I&S 4.4, unchanged). Thirty days is the longest NIST SP 800-63B allows between authentications at its lowest assurance level; seven idle days means a phone left unused for a week asks again.

**The cookie.** **[M3A design]** Same name, same attributes (`__Host-`, `HttpOnly`, `Secure`, `SameSite=Lax`, `Path=/`, no `Domain`). The one difference: a stay-signed-in session's cookie carries `Max-Age` equal to the seconds left until its absolute deadline, so it survives closing the browser; an ordinary session's cookie has none and is gone when the browser closes. The server decides expiry in both cases: the cookie surviving never extends a session. When the identifier is replaced (I&S 4.5), the new cookie carries the remaining `Max-Age` of the same deadline.

**The session is the same kind of thing.** A server-side row like every session (I&S 4.1), holding the choice, its two deadlines and everything else it held before. No second token, no long-lived secret in the browser, nothing in storage. `GET /auth/csrf` on a returning browser answers the token of that existing session; it creates an anonymous session only when there is none.

**How such a session ends.** Exactly as any session does, through the two mechanisms of I&S 6.3 (rows deleted in the same transaction as the change, and the account and its security version checked on every request):

| Event | Stay-signed-in sessions |
|---|---|
| Sign-out | The current session's row is deleted and the cookie cleared (`Max-Age=0`). Sessions in other browsers continue. |
| Password change by the person | Every other session ends, whatever its lifetime. The current one continues under a new identifier, keeping its choice and its absolute deadline: a password change never makes a session last longer. |
| Password set with a one-time credential | All end. |
| Account deleted (section 5) | All end, the current one included; the cookie is cleared. |
| Account disabled | All end. |
| Role changed | All end (I&S 6.2). A stay-signed-in session is therefore always a donor's: if the account becomes staff, the session is gone before any staff permission can be used, and the staff member signs in again under the staff rules. A session is also refused at the next request when its account's role is no longer `donor` but the session claims a stay-signed-in lifetime. |
| Idle or absolute deadline | That session. |

**What it costs.** Whoever has the browser has the account for up to 30 days. The box's label says not to tick it on a shared device; the frontend's text is the owner's to approve. A stolen cookie lives longer too; the defences of I&S 12 (no script access, same-site, HTTPS only) are unchanged. There is no "sign out everywhere" button in this milestone: changing the password does it.

**Audit.** The sign-in record (I&S 10.1) gains one detail, whether the box was ticked and had effect.

## 5. Deleting a donor account

`POST /me/delete` with `{ "currentPassword": "…", "hideNameOnGifts": false }`, answered 204.

**Who.** **[Approved]** A donor, for their own account only: `account.delete_own` exists on donors. A staff account gets 403 `forbidden` at step 6 and is removed by the operator instead. There is no identifier in the request.

**The password.** **[Approved]** The current password is required. A wrong one is 401 `invalid_credentials`, counts toward the account's password counter and the per-address counter shared with `POST /auth/change-password` (I&S 7.1, 7.2), and changes nothing: the session stays signed in (I&S 4.7). Checked at step 8, after the counters, like every secret.

**What happens, in one transaction.** **[M3A design]**

1. Every gift linked to the account is unlinked. Gifts are never deleted (DL 1.1): each stays in every total, every ledger and every donor list exactly as before.
2. **[Approved, owner question 4]** With `hideNameOnGifts: true`, every linked gift that is listed by name, or asking to be, is listed without the name from then on: the "show less" of DL 8.4 for a confirmed gift; for a gift not confirmed yet (reported, or rejected and so able to be reopened) its request is changed to anonymous and its public name cleared, so a later confirmation "as the donor asked" never shows the name. Each is recorded as asked by the donor, in the gift's history and the audit log. With `false`, listings stay as they are: each name was agreed per gift, and DL 14.1 keeps a public name the donor agreed to show. The person must choose; the field has no default.
3. The picture is deleted with its file, and its public address answers 404 from the next request (section 6).
4. The display name, the email address as typed and the normalized email are erased; the password hash is deleted. The normalized email is free at once: the address can sign up again. A new sign-up makes a new account with a new identifier; nothing of the old account returns, and its old gifts come back only by claiming them with their codes (section 3).
5. Every session of the account ends, this one included, and the cookie is cleared. The answer is 204; the page fetches a new CSRF token.
6. One audit record.

**What remains, and why.**

| Remains | Why |
|---|---|
| A tombstone row: internal number, public identifier `acc_…`, role `donor`, created and deleted instants, security version | Audit records and gift histories refer to the account by identifier; the identifier is never reused (I&S 2.1). It holds nothing about the person. |
| Audit records naming the account identifier, as they were: instants, client addresses, request identifiers, and for sign-in records the keyed hash of the address attempted | The audit log is append-only (I&S 10.1). A keyed hash cannot be read back without the server's key. |
| The gifts, unlinked, with their own private details (payer name, payment reference, contact) | They are the financial record of each gift, not of the account, and follow DL 14 retention: erased 24 months after confirmation, 90 days after a rejection. |
| A public name on a gift, unless `hideNameOnGifts` | Agreed per gift (DL 3.4); kept for ever by DL 14.1. |
| Copies in backups, until the backups age out | DL 14.2: this is not legal advice and does not reach backups. |

Nothing else: no email, no display name, no picture, no session, no password.

**Lost answer.** `GET /me` answers 401 `unauthenticated`: the account is gone, or the session ended for another reason. Signing in with the old password then fails as for any unknown address.

**Order of checks.** Steps 1 to 7 as everywhere; step 6 includes the permission (403 for staff). Step 8: the password counters (429), the password (401), then the deletion.

## 6. Profile pictures (donors and staff)

**[Approved]** A person with an account can have one picture. It is handled like the payment screenshots and team photos: decoded, re-encoded by the server, without the data the file carried. It has a description for screen readers. Showing it is a consent of its own, separate from being named (M&P 6). It appears beside a gift listed by name in a case's donor list; a staff member's beside the case updates they write, in milestone 4.

### 6.1 Upload

`POST /me/picture`, the picture as the body. **[Approved, owner question 5c]** for the numbers:

| What | Limit |
|---|---|
| As sent | JPEG or PNG, at most 5 MiB and 40 million pixels (the decoder limits of payment evidence), at least 128 pixels on the shorter side |
| As stored | Scaled down to fit 256 by 256 pixels, proportions kept, never enlarged, never cropped; the format kept; nothing of the file's metadata |
| Served publicly | That copy, as variant `thumb`, at `/media/public/<token>/thumb.<format>` (M&P 1) |

The donor list shows a picture at about 40 pixels; 256 leaves room for sharp screens and the larger staff portrait of milestone 4. Not cropping keeps an editorial choice out of the server, as for team photos; the page frames the picture.

400 `picture_invalid` when the content cannot be decoded within the limits; 413 above 5 MiB, refused before the body is read past it; 415 for another declared type. Decoding happens at step 8 only, under the site-wide brake shared with evidence and team photos (DL 12.3: two at once, a 2-second wait, then 503).

**A new picture starts not shown and without a description**, also when it replaces a picture that was shown. The previous picture's public address answers 404 from the next request and is never used again. So a picture is never public before its owner has described it and chosen to show it, and replacing a picture never shows the new one by surprise.

### 6.2 Description and consent

`POST /me/picture/settings` with `{ "shown": true, "description": { "text": "…", "language": "en" } }`.

- **The description.** 2 to 160 characters, in one language, which is named (`en` or `fr`); it is never translated, like a name. It follows the rules of names of DL 3.3: NFC, no control character, no surrounding white space, no character that changes the direction of text or shows as nothing, and a card number is refused with `card_number`. A refused description is 400 on `description.text` with `invalid_format`, never repaired.
- **`shown`.** The consent to show this picture. `shown: true` needs a description, else 400 on `description` with `required`. `shown: false` takes the picture off every public page from the next request, and its address is retired: shown again later, it gets a new one (M&P 4).
- The choice and its instant are the record of the consent, as for being named (DL 3.4).

`GET /me/picture` returns the settings; `GET /me/picture/file` the stored copy, for the person's own screen, with `no-store`, `nosniff`, `Content-Disposition: inline` and `Content-Security-Policy: default-src 'none'; sandbox`, as the staff read of a team photo. `POST /me/picture/delete` removes it.

### 6.3 Where it is shown

**[Approved]** M&P 6, now operational. A picture is shown beside a gift in `GET /cases/{code}/donors` (and in the donors of `GET /cases/{code}`) exactly when, at the moment of the request:

1. the gift is listed by name now (`named`, after any "show less");
2. the gift is linked to an account (reported while signed in, or claimed);
3. that account has a picture with `shown: true`, which implies a description;
4. the account is not deleted;
5. the account is not disabled. **[Approved, owner decision of 2026-11-30]** While the operator has disabled an account (I&S 8.1), its picture is on no public page and its address answers 404, as if it were not shown. When the account is enabled again and the picture is still marked `shown`, it is shown again, at the same address: its owner never withdrew it, so its token was not retired.

Then `avatarUrl` is the picture's address, and `avatarAlt` and `avatarAltLanguage` carry its description. Otherwise `avatarUrl` is null and the other two are absent. They are new in 0.7.0 and optional in the schema, so that every answer of 0.6.0 stays valid; from 0.7.0 on they are present whenever `avatarUrl` shows an account's picture, which always has a description. The sample donor pictures of the development fixtures (milestone 0) belong to no account, have no description, and keep their answers unchanged: fixtures hold no accounts (I&S 10.2). An anonymous or hidden gift never shows a picture, whatever the account chose; a guest gift has none.

The same picture appears beside every named gift of the account: there is no per-gift choice. A gift that is listed but not by name shows no picture.

**[Approved, owner question 5a]** `GET /donors/recent` shows no picture, as now: its schema is unchanged.

**Milestone 4.** A staff member's picture beside the case updates they write (`CaseUpdate.authorAvatarUrl`) follows the same consent; the update schema will gain the same description fields then.

### 6.4 Rate limits and storage

| Counter or brake | Limit |
|---|---|
| Picture uploads, per account | 10 in 1 hour; 429 until the window ends |
| Own-data reads (`GET /me/donations`, `GET /me/picture`, `GET /me/picture/file`), per account | 120 in 1 minute |
| Own-data writes (picture settings, picture delete), per account | 30 in 1 minute |
| Profile pictures stored, in total | 1 GiB; further uploads 503 until space is freed. Configuration, never below one. |
| Pictures decoded at once, whole site | 2, shared with evidence and team photos (DL 12.3) |

### 6.5 Removal by the organisers

**[Approved, owner question 5b]** Open sign-up means anyone can upload a picture and show it beside their named gifts. The super administrator can remove it.

`POST /admin/donations/{donationId}/picture/delete` with a reason (`offensive`, `impersonation`, `other`), permission `donations.confirm`. The super administrator names the gift the picture is shown beside, never an account: the review screens say only whether a gift is linked (`linkedAccount`), never to which account, and this operation keeps it so. The picture of the account linked to that gift is deleted, as by its owner, and the removal is audited with the actor, the gift and the reason. 404 `picture_not_found` when the gift is linked to no account or the account has no picture, alike; 404 `donation_not_found` when there is no such gift.

The account can upload another picture; it starts not shown (6.1). Repeated abuse is the operator's to handle by disabling the account (I&S 8.1). The donor is not told by email: the site sends none; their account page shows no picture.

### 6.6 What a picture can and cannot do

- It is never public before its owner described it and chose to show it.
- It is public only beside the owner's own named gifts, never beside anything else in milestone 3.
- Withdrawal has the limits of M&P 4: from the next request the server refuses it; caches may keep it for five minutes; saved copies are out of reach.
- Someone who claims a gift with another person's tracking code (section 3) can put their picture beside that gift's name, if it is listed by name. The organisers can remove the picture (6.5) or show less of the gift (DL 8.4). `M3A-review.md` point 4. **[Approved]** The owner accepted this residual risk on 2026-11-30, with removal under 6.5 as the remedy.

## 7. Permissions, session states and the order of checks

| Operation | Session states | Permission |
|---|---|---|
| `GET /me/donations`, `POST /me/donations/claim` | `authenticated` | `donations.read_own` |
| `POST /me/delete` | `authenticated` | `account.delete_own` (donors only) |
| The five picture operations under `/me/picture` | `authenticated` | `account.picture` |
| `POST /admin/donations/{donationId}/picture/delete` | `authenticated` | `donations.confirm` |
| `POST /auth/login` | Unchanged (I&S 4.3) | None |

A pending session (`mfa_required`, `mfa_enrollment_required`) has no permission (I&S 4.3) and gets 401 with its state's code. A signed-in account without the permission gets 403 `forbidden` at step 6, before the body is read.

The order of I&S 4.3 applies unchanged. Nothing is inserted before or between its steps. Step 3 for the picture upload: 413 above 5 MiB, 415 unless `image/jpeg` or `image/png`. Step 7: the body, and for the list the query. Step 8: the operation's counters keyed on an account or a reference, then its secret (password or tracking code), then its rules. A request refused before step 8 changed nothing and decoded nothing.

**CSRF and origin.** Every `POST` here needs the token of I&S 9.1 and passes the origin check of I&S 9.2. Same origin, no CORS. `POST /me/picture/delete` defines no body: a non-empty one is 400 (I&S 9.3).

**Headers.** Every answer of every operation here, at every status, is `Cache-Control: no-store` with no `ETag`. The other headers of I&S 9.4 apply unchanged. Public pictures are cached as M&P 3 says.

**A change that races a request.** I&S 6.3 applies: a write re-reads the account under a shared lock in its own transaction. A deletion takes the exclusive lock on the account row, so a claim, an upload or a settings change either committed before the deletion (and is undone by it) or is refused after it.

## 8. Error codes

New in 0.7.0:

| Code | Status | Where |
|---|---|---|
| `donation_already_linked` | 409 | `POST /me/donations/claim`: the gift is linked to another account |
| `picture_not_found` | 404 | `GET /me/picture`, `GET /me/picture/file`, `POST /me/picture/settings`, `POST /me/picture/delete`: no picture. `POST /admin/donations/{donationId}/picture/delete`: no linked account, or no picture |
| `picture_invalid` | 400 | `POST /me/picture`: not a JPEG or PNG that can be decoded within the limits |

Existing codes, with their existing meaning, on the new operations: `validation_error` (with field codes `required`, `invalid_type`, `invalid_value`, `out_of_range`, `too_long`, `too_short`, `invalid_format`, `unknown_field`, `card_number`), `unauthenticated`, `mfa_required`, `mfa_enrollment_required`, `invalid_credentials`, `forbidden`, `csrf_invalid`, `donation_not_found`, `method_not_allowed`, `payload_too_large`, `unsupported_media_type`, `rate_limited`, `internal_error`, `unavailable`. No new field code.

## 9. Audit

Written to `audit_event` (I&S 10.1) in the transaction of the change. Details from an allowlist.

| Event | Recorded |
|---|---|
| Gift claimed | Account, gift, the re-entry if one was linked with it |
| Claim refused, gift linked to another account | Account, gift. Never the other account in the details: it is reachable from the gift by those who may read the gift. |
| Account deleted | Account, number of gifts unlinked, whether `hideNameOnGifts` was chosen and how many listings it changed, whether a picture was removed, sessions ended |
| Account deletion refused, wrong password | Account |
| Picture uploaded | Account, format, width, height, bytes, SHA-256, whether it replaced one |
| Picture settings changed | Account, `shown` from and to, the description's language. Never the description. |
| Picture removed | Account, by whom (the account, a super administrator with the gift and the reason, or the deletion) |
| Sign-in succeeded | As I&S 10.1, plus whether stay-signed-in took effect |

Never written, to the audit log or any log, at any level: a tracking code, a password, a session identifier, a CSRF token, the email address, the display name, a picture description, the picture itself, or a request body of these operations. **[Approved]** No password and no hash is ever sent to another service.

## 10. Data design

Proposed for milestone 3B. The `identity` module owns the account and the picture; the `donations` module owns the link.

| Table | Change |
|---|---|
| `account` | A deleted instant. When set: email, normalized email, display name and locale are null, the role is `donor`, and the account cannot sign in. The unique constraint on the normalized email ignores nulls. |
| `account_password` | The row of a deleted account is deleted. |
| `account_picture` | New. One row per account at most: storage key, format, width, height, bytes, SHA-256, uploaded instant, description text and language, shown flag and the instant it was set, public token while shown. |
| `donation` | The existing account link (DL 15), plus how it was made (`report`, `claim`) and when. A claim is a conditional update of the link from null. |
| `SPRING_SESSION` | The session's lifetime class (ordinary or stay-signed-in) is held with its deadlines. |

Tokens of retired picture addresses are never reused, as M&P 4 requires: the column of retired tokens, or a table of them, is the implementation's choice.

## 11. Browser rules

For the frontend, which owns their implementation. They extend I&S 11 and DL 16, which apply unchanged.

- **The tracking code** typed into the claim form follows DL 16: never in an address, storage or log; the form field is cleared after the answer.
- **Stay signed in** is a box, unticked by default, with its text approved by the owner, saying not to tick it on a shared device. Nothing about it is stored by the page: the server's cookie is the whole of it.
- **Deleting the account** is a screen of its own that says what is removed and what remains (section 5), asks for the password and for the choice about names, and needs a deliberate confirmation. After 204, private state is cleared as after a sign-out.
- **My gifts** and **my picture** are private screens: they follow I&S 11 for clearing private state, and show the private picture only from `GET /me/picture/file`, never from a stored copy.
- **The picture** is uploaded as the file itself. The page may scale it down before sending; the server does its own work regardless.
- **Description and consent** are on the same screen as the picture, and the consent says where the picture will appear: beside the gifts listed with the person's name.
- **Screens.** My gifts, claim, stay signed in, delete account and picture are tested in English and French, in both colour themes, at phone width, with the keyboard alone, and with errors announced and tied to their fields.

## 12. Threat model

| Threat | Defence | Residual risk |
|---|---|---|
| Reading another account's gifts | No identifier in the request; looked up by the session | None known |
| Linking someone else's gift by knowing their email or name | Never matched by anything but the tracking code (DL 3.1) | None |
| Guessing a tracking code by claiming | 60 secret bits; the counters of status lookups, shared, plus one per account | None practical |
| Learning more from a stolen tracking code by claiming it | A claimed gift shows only what the status page showed, and how it is listed (section 2); enforced by `npm run validate` | Someone with the code can claim before the donor does; the donor then gets 409 and contacts the organisers |
| Learning who owns a linked gift | 409 names no account; the status page never says a gift is linked | That a gift is linked to some account |
| Two accounts claiming at once | Conditional update under the gift's lock | None known |
| A long-lived session on a shared or stolen device | Opt-in, donors only, 30 days at most, ended by password change, deletion, role change, disabling; same cookie protections | Whoever has the browser has the account until one of those happens |
| A stay-signed-in session becoming a staff session | Role change ends every session; a stay-signed-in lifetime is refused on a non-donor account | None known |
| Deleting an account from an unattended signed-in browser | The current password is required, rate-limited | Someone who also knows the password |
| A deleted account's data lingering | Erased in the deletion transaction; what remains is listed (section 5) | Backups until they age out; the financial record of each gift by DL 14 |
| Offensive or misleading pictures | Not public until described and chosen to be shown; only beside the owner's named gifts; removal by the super administrator (6.5) | A picture is seen until someone notices and removes it |
| A claimant putting a picture beside another person's named gift | The tracking code is the proof the owner accepted; removal; "show less" | Possible for whoever holds the code; accepted by the owner on 2026-11-30, removal (6.5) being the remedy |
| Location or device data in a picture | Re-encoded, metadata dropped | What is visible in the picture itself |
| A harmful file | Decoded with limits, re-encoded, served `nosniff` with a sandboxing policy | A fault in the picture decoder |
| Secrets in logs | Bodies of these operations never logged; audit details from an allowlist | A future log line; covered by a leak test |

## 13. Not in scope

Not in milestone 3: email to donors, address proof, and opening sign-up in production (I&S 2.2), which version 0.8.0 proposes in `email.md`; editing the display name or the email address; a "sign out everywhere" button; seeing or ending one's other sessions; deleting a staff account by its holder; a picture per gift; pictures on `GET /donors/recent` (owner question 5a); pictures beside case updates (milestone 4); exporting one's data.
