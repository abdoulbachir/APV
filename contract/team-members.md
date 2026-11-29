# Team members contract

Rules behind the team endpoints of `openapi.yaml` (version 0.5.0): the public list of the people behind the initiative, shown on the About page, and the operations by which the super administrator manages it. The frontend and the backend each implement against this document in the milestone that follows. Nothing here is implemented yet.

Status: **accepted.** The owner decided on 2026-11-28 that the members of the About page come from the database and are managed in the browser by the super administrator, and on the same day approved the eight decisions of `TEAM-review.md`: decisions 1 to 6 and 8 as recommended, and decision 7 with a choice of their own (the photo of a published member is replaced in one request that carries its attestation). Every rule below is the design the implementation milestone builds.

Rule labels:

- **[Approved]** decided by the project owner, or a rule of an accepted contract (`media-and-privacy.md`, `identity-and-security.md`, `donation-lifecycle.md`, `../docs/adr/0001-backend-architecture.md`). Restated here, not changed.
- **[Team design]** technical design accepted with this contract, to be implemented and verified in the implementation milestone.
- **[Approved, decision N]** owner decision N of `TEAM-review.md`, approved on 2026-11-28.

"I&S" is `identity-and-security.md`. "DL" is `donation-lifecycle.md`. "M&P" is `media-and-privacy.md`.

Everything here is additive. No operation, schema, answer or rule accepted in milestones 0 to 2 changes; what is added to the three accepted documents is listed in section 15.

## 1. What a member is

### 1.1 A record of its own

**[Approved]** A member is a person shown on the About page: a name, what the person does in the initiative, a short text, and optionally a photo. It is a record of its own. It is **not a user account**: it has no email address, no password, no role, no permission and no session, and nothing in this version links a member to an account, in the database or in the API. What a later link would need is in section 12.

The two are kept apart on purpose. An account exists so that a person can sign in; a member exists so that a person can be shown. A founder can be shown without ever signing in, and a staff account is never shown because it exists.

### 1.2 Fields

| Field | Rule |
|---|---|
| Name | One text, 2 to 80 characters. Never translated. **[Approved, decision 2]** |
| Title | What the person does in the initiative ("Founder", "Treasurer"), in English and in French, 2 to 60 characters each. Required in both languages. **[Approved, decisions 2 and 3]** |
| Short text | In English and in French, 2 to 400 characters each, one paragraph. Optional, but both languages or none. **[Approved, decisions 2 and 3]** |
| Photo | Optional. One picture, stored as written again by the server (section 6). |
| Description of the photo | For screen readers, in English and in French, 2 to 160 characters each. Both languages or none. Required for a photo to be public. **[Approved, decisions 2 and 3]** |
| Place | A whole number from 1, unique and without gaps among all members. |
| Published | Yes or no. A new member is not published. |
| Attestation | While published: who attested that the person agreed, when, and whether it covers the photo (section 5). |

The API calls the second field `title`, not `role`. In this contract a role is what an account has (I&S 1.1), and `npm run validate` refuses a property of that name in a public response.

There are at most 24 members, published or not. **[Approved, decision 2]**

### 1.3 Text rules

One rule for the name, the title, the short text and the description of the photo. **[Team design]**

- Unicode NFC, no leading or trailing white space, and no payment card number, exactly as DL 3.3 says of every text field.
- No control character, which includes a line break and a tab.
- No character that changes the direction of text or hides it: U+061C, U+200E, U+200F, U+202A to U+202E, U+2066 to U+2069. A name is shown beside other names and beside the page's own words; these characters can make one text read as another.
- No character that shows as nothing and lets one name look like another: U+200B, U+FEFF, U+00AD, U+2060 to U+2064, U+180E, U+034F, and the Hangul fillers U+115F, U+1160, U+3164, U+FFA0. ZWNJ and ZWJ (U+200C, U+200D) and the variation selectors stay allowed: names in Persian and Indic scripts, and emoji, need them. (Owner decision of 2026-11-29.)
- Refused with 400, the field named as it is written in the body (`title.fr`), code `invalid_format`. Nothing is removed or repaired silently: what is stored is what was typed.
- Markup is not refused, because refusing it is not what protects a reader. `<b>` and `&amp;` are stored and returned as the characters they are, and every client shows every one of these fields **as text, never as HTML** (section 11). A value that looks like markup is harmless there and stays what its author typed.

## 2. The public read

`GET /team` returns the published members in display order. **[Approved]** scope; **[Team design]** shape.

- **Published only.** A member that is not published is not in the answer, in any form.
- **Four fields.** `name`, `title`, `bio`, `photo`. There is no identifier, no date, no attestation and nothing of whoever manages the list. The schema is closed, so a fifth property fails contract tests (M&P section 5).
- **Not localized.** The title, the short text and the photo's description are returned in both languages, as `GET /site` returns category labels, so the page switches language without asking again. `Accept-Language` is not used.
- **Order.** The published members, by place ascending.
- **Nobody published.** 200 with `members: []`. The page then shows no team section. **[Approved, decision 5]**
- **Photo.** `photo` is null unless the member is published with its photo (section 5). Its `url` is a `MediaPath` (M&P section 1); `width` and `height` are those of the served picture.
- **Caching** as the other public reads: `Cache-Control: no-cache` with an `ETag`, never dependent on who asks (I&S 9.4). It is the eighth public read endpoint and follows every rule the seven follow: `GET` only, no session, no CSRF token, 405 with `Allow` for another method.
- **Rate limit.** None of its own, like the other public reads in this version.

## 3. Managing the members

Ten operations under `/admin/team`, all for a fully signed-in session holding `team.manage` (section 7). **[Team design]**

| Operation | What it does |
|---|---|
| `GET /admin/team/members` | Every member, published or not, in order |
| `POST /admin/team/members` | Create a member: unpublished, last |
| `POST /admin/team/members/{memberId}` | Replace the name and the texts |
| `POST /admin/team/order` | Set the order of all members |
| `POST /admin/team/members/{memberId}/publish` | Publish, with the attestation |
| `POST /admin/team/members/{memberId}/unpublish` | Take off the About page |
| `POST /admin/team/members/{memberId}/delete` | Delete the member and its photo |
| `GET /admin/team/members/{memberId}/photo` | The stored photo, for the managing screen |
| `POST /admin/team/members/{memberId}/photo` | Upload or replace the photo |
| `POST /admin/team/members/{memberId}/photo/delete` | Remove the photo |

Like the rest of this contract, every change is a `POST`; there is no `PUT`, `PATCH` or `DELETE`.

### 3.1 List

One answer holds every member: there are at most 24, so there are no pages. A member's `photo.url` is its public address while the photo is public and null otherwise; a private photo is shown from the staff route (6.5), never from a public address.

### 3.2 Create and edit

- The body of both is the whole text of the member: `name`, `title`, `bio`, `photoAlt`. `bio` and `photoAlt` are sent as `null` when there is none. A property that is not one of the four is refused (`unknown_field`), so a body cannot set the place, publish, attach a picture address or name an account.
- Create answers 201 with the member, unpublished, in the last place. With 24 members already: 409 `team_limit_reached`.
- Edit replaces all four. It changes neither the photo, nor the place, nor whether the member is published.
- **Editing a published member is allowed**, and the change is public from the next request. The attestation is that the person agreed to appear; it is not renewed for a corrected word. One edit is refused: removing the photo's description while the photo is public, 409 `team_member_incomplete`. **[Approved, decision 7]**
- No `Idempotency-Key`. A create sent twice makes two unpublished members, visible to the super administrator only, one of which is deleted. Nothing public can be doubled.

### 3.3 Order

`POST /admin/team/order` takes every member's identifier exactly once, published or not, in the order wanted, and gives them the places 1, 2, 3 and so on in one transaction.

- An identifier that appears twice: 400, field `memberIds`, `invalid_value`.
- A list that is not exactly the current members (one was created or deleted meanwhile): 409 `team_state_conflict`. Nothing is changed; the screen reads the list again.

### 3.4 Delete

**[Approved, decision 4]** `POST /admin/team/members/{memberId}/delete` removes the member for good: the row, its texts, the stored photo and the photo's description. It works on a published member too, which leaves the About page at the same instant (5.5). The members after it move up one place.

Nothing of the person stays in the member tables. The audit log keeps that a member with that identifier existed, who deleted it and when, and, if it was ever published, the name it was published under (section 9). A person who asks to be removed is removed.

## 4. Identifiers

A member has an opaque identifier, `mem_` and 22 letters and digits, random, not derived from the name. It is used by the staff operations only and is never in a public response. **[Team design]**

## 5. Publication and consent

### 5.1 The rule

**[Approved]** A member is published only with a recorded attestation that the person agreed to appear, as a beneficiary's picture is (M&P section 7). The record says who attested and when. It is an attestation by the person who publishes, not proof.

### 5.2 The attestation

`POST /admin/team/members/{memberId}/publish` carries two statements by the signed-in person. **[Team design]**

| Property | The statement | Rule |
|---|---|---|
| `consentAttested` | "This person is an adult and agreed to appear on the public About page with the name, the title and the text shown." | Must be `true`. Anything else is 400. |
| `photoConsentAttested` | "This person agreed to show this photo." | `true` or `false`, always sent. |

- With `photoConsentAttested: true`, the member is published with its photo. That needs a stored photo and its description in both languages; without either, 409 `team_member_incomplete`, and nothing is published.
- With `photoConsentAttested: false`, the member is published without a photo. A stored photo stays private, and `photo` is null in the public read.
- The server records the instant and the session's account. Neither can be sent: a body naming who attests is refused (`unknown_field`).
- A member who is already published: 409 `team_state_conflict`. A new photo for a published member carries its own attestation, in the upload itself (5.4). To attest again for anything else, unpublish first.
- The screen shows both statements in full, in the language of the page, each with its own unticked box. It never ticks one for the person (section 11).

**Minors.** **[Approved, decision 8]** The attestation says the person is an adult. The team of this initiative is its organisers; a minor is not published as a member in this version, so there is no guardian's consent to record.

### 5.3 What an attestation covers

One attestation belongs to one publication and to the photo shown in it. It ends when the member is unpublished or deleted, and publishing again needs a new one. While published:

- the name and the texts may be corrected (3.2);
- the photo may be replaced, **with a new attestation in the same request** (5.4): the agreement recorded was for the picture that was there, so a new picture needs its own;
- the photo can be removed at any time (6.6): showing less never needs an attestation.

### 5.4 Replacing the photo of a published member

**[Approved, decision 7]** In one request, without unpublishing.

**How the attestation travels.** The body of an upload is the picture itself and nothing else (6.3), so the statement cannot be in the body. It travels in a request header of the same upload:

```
X-Photo-Consent-Attested: true
```

Its only value is `true`. By sending it the signed-in person states: "This person is an adult, agreed to appear on the public About page with the name, the title and the text shown, and agreed to show this photo." That is the two statements of 5.2 together, the adult statement of decision 8 included, made for the picture in this request.

A header, and not a multipart form, because every upload in this contract is the file as the body with no form around it (DL 4.2), and `npm run validate` refuses any other body type on an upload. The limits of 6.2 and the order of checks of 7.2 are untouched: a header adds no step.

| The member | The header | Result |
|---|---|---|
| Published | `true` | The replacement below |
| Published | Absent | 409 `team_attestation_required`. Nothing changes. |
| Not published | Absent | The photo is stored, private (6.3). No attestation is involved. |
| Not published | `true` | 409 `team_state_conflict`. Nothing changes: an attestation belongs to a publication, and one is never recorded or dropped in silence. |
| Either | Any other value | 400, the header named, `invalid_value` |

**The replacement**, in one transaction:

1. the new picture is stored, as written again by the server (6.4);
2. the previous photo is retired: its public address answers 404 from the next request and is never used again (M&P section 4), and its stored file is deleted;
3. the new photo is public at a new address;
4. the attestation of the member is replaced by this one: the session's account, the server's instant, covering the photo. Neither the account nor the instant can be sent;
5. the change is audited (section 9).

- **No waiting photo.** There is no hidden, pending or unapproved photo of a published member at any instant: a photo of a published member is stored and public with its attestation, or it is not stored.
- **All or nothing.** If the picture is refused, the decoder is busy, or anything fails, the member keeps its previous photo, that photo's address and its previous attestation, exactly.
- **The description.** A public picture always has its description in both languages. A published member without one (it was published without a photo) is refused 409 `team_member_incomplete` until the description is written.
- **A member published without a photo** gains one the same way: an upload with the header stores the photo, makes it public and replaces the attestation by one that covers it.
- **The member stays published throughout.** `publishedAt` does not change; `consent` shows the new attestation.
- **Two replacements sent together** are applied one after the other: one photo and one address remain, and every earlier address is retired.

The screen shows the statement in full with an unticked box each time a picture is chosen for a published member, and sets the header only when the box was ticked for that upload (section 11).

### 5.5 Unpublishing and deleting

**[Approved]** Both take effect at once, in one transaction.

1. From the next request, `GET /team` no longer has the member.
2. From the next request, the address of its photo answers 404, as for a token that never existed (M&P section 2).
3. That address is retired and never used again. Published again, the photo gets a new one (M&P section 4).

What this cannot do is what M&P section 4 already says of every public picture, and the managing screen says it before the first publication: a browser or a proxy may show its copy for up to five minutes, and nothing removes a copy somebody saved or captured.

An unpublished member keeps its texts and its photo, private, until it is published again or deleted.

## 6. Photos

### 6.1 A public kind

**[Approved]** A member's photo is a public kind of picture under M&P, the fifth beside the profile picture, the case cover, the case gallery and the update picture. It is public **only while its member is published and the attestation covers it**: that picture, not an earlier one of the same member. At every other moment it has no public address at all and is reachable only through the authenticated route of 6.5.

### 6.2 What is accepted

**[Approved, decision 2]** The decoder limits are those of payment evidence (DL 4.1), unchanged.

| Limit | Value |
|---|---|
| Formats | JPEG and PNG, decided from the content of the file, not from its name or declared type |
| Size as sent | At most 5 MiB (5,242,880 bytes) |
| Picture size as sent | At most 40 million pixels, at least 200 pixels on the shorter side |
| Per member | One. A new upload replaces it. |

No PDF, no HEIC, no animated picture, no vector picture, no archive.

### 6.3 How it is sent

`POST /admin/team/members/{memberId}/photo` sends the file itself as the body (`Content-Type: image/jpeg` or `image/png`) with the CSRF header, and for a published member the attestation header of 5.4. No multipart form, no file name. The answer is the member with its new photo.

For a member that is not published the photo is stored private: it becomes public only when the member is published with `photoConsentAttested`.

| Refusal | Answer |
|---|---|
| Declared type is neither of the two | 415 |
| Declared length above 5 MiB, or more bytes than that arrive | 413. The body is not read past the limit. |
| The attestation header has a value other than `true` | 400, the header named, `invalid_value` |
| No such member | 404 `team_member_not_found` |
| The member is published and the attestation header is absent | 409 `team_attestation_required` (5.4) |
| The member is not published and the attestation header is sent | 409 `team_state_conflict` (5.4) |
| The member is published and the photo's description is missing | 409 `team_member_incomplete` |
| Too many pictures are being processed | 503 with `Retry-After` |
| The content is not a JPEG or PNG that can be decoded within the limits, or is too small | 400 `team_photo_invalid` |

A refusal leaves the member, its previous photo, that photo's address and the attestation exactly as they were. A replacement swaps the stored file only after the new one is written whole.

### 6.4 What is stored

**[Approved]** Re-encoded by the server like payment evidence, never stored as sent, with the metadata dropped. **[Team design]** the details, which are those of DL 4.3:

- **Re-encoded.** The server decodes the picture to pixels, scales it down so that it fits 800 by 800 pixels, keeping its proportions, and writes a new JPEG or PNG from those pixels. Only that file is stored. The bytes that were sent are discarded and never written to disk. A picture is never enlarged and never cropped: the page frames it, and a square picture fills the frame best.
- **Metadata.** Everything else the file carried is gone: location, device, dates, colour profiles, text chunks, thumbnails, anything appended. The orientation a JPEG states is applied to the pixels first. This matters more here than for evidence, because this file is served to everyone.
- **A damaged file** is judged as DL 4.3 judges it: by whether the decoder yields a picture.
- **The decoder** is the one evidence uses, with its bounds: content sniffing before decoding, the pixel limit, a time limit, and at most two pictures being decoded at once on the whole site, evidence and photos together.
- **Where.** In the storage service, under a random key that is derived from nothing. The database holds the key, the format, the dimensions, the size, a SHA-256 of the stored file and the instant of upload. No file-system path leaves the storage service.

### 6.5 How it is served

| Reader | Route | Rules |
|---|---|---|
| Everyone | `/media/public/<token>/display.<format>` | Only while the member is published with its photo. `Cache-Control: public, max-age=300`. The token is at least 22 random characters, made when that picture becomes public (at publication, or at its replacement) and retired when it stops being public (M&P sections 1 to 4). |
| A session with `team.manage` | `GET /admin/team/members/{memberId}/photo` | The checks of section 7. `Cache-Control: no-store`, the stored content type, `X-Content-Type-Options: nosniff`, `Content-Disposition: inline` with a generated file name, `Content-Security-Policy: default-src 'none'; sandbox`, `Cross-Origin-Resource-Policy: same-origin`. |

The public route decides at the moment of each request (M&P section 2). It never serves a photo because a token once existed.

### 6.6 Removing a photo

`POST /admin/team/members/{memberId}/photo/delete` deletes the stored file. If it was public, its address answers 404 from the next request and is retired; the member stays published, without a photo. 404 `team_photo_not_found` when there is none. The description of the photo is text of the member and stays until it is edited.

## 7. Permissions, session states and the order of checks

### 7.1 Who

| Operation | Session states | Permission |
|---|---|---|
| `GET /team` | Any. It does not depend on the session. | None |
| Every operation under `/admin/team` | `authenticated` only | `team.manage` |

**[Approved, decision 1]** `team.manage` is a new permission, held by the super administrator only, and returned in `GET /me` for a super administrator from the version that implements these operations. An administrator does not hold it. A session in a pending state has no permission at all (I&S 4.3) and is answered 401 with its state's code.

The session and CSRF rules of I&S apply unchanged: the cookie, the token on every `POST`, the lifetimes, the rotation, the second factor for staff.

### 7.2 Order of checks

The order of I&S 4.3, as DL 11.2 applies it to the donation review routes. Nothing is inserted before or between its steps. **[Approved]** order; **[Team design]** what each step means here.

| Step | Check | Here |
|---|---|---|
| 1 | Path and method | 404 `not_found`; 405 with `Allow`. An address with a malformed member identifier is a known path with a bad parameter: refused at step 7, not here. |
| 2 | Origin and fetch metadata, on `POST` | 403 `forbidden` |
| 3 | Body size and declared type | JSON operations: 413 above 16 KiB, 415 unless `application/json`. Photo upload: 413 above 5 MiB, 415 unless `image/jpeg` or `image/png`. An operation without a body: a non-empty one is 400. |
| 4 | CSRF token, on `POST` | 403 `csrf_invalid` |
| 5 | Rate limits keyed on the client address | None for these operations; the step is where it is. |
| 6 | Session state, then permission | 401 with the state's code; 403 `forbidden` for a signed-in account without `team.manage` |
| 7 | Validation of the path parameter, the body (the text rules of 1.3 included) and, on an upload, the attestation header when it is present: its value must be `true` | 400 |
| 8 | The operation's own checks, in this order: the counters keyed on the account (429); the member exists (404 `team_member_not_found`); its state (409 `team_state_conflict`; for an upload, 409 `team_attestation_required` when the member is published and the header is absent); the rules of the operation (409 `team_member_incomplete`, `team_limit_reached`; 404 `team_photo_not_found`); for an upload, a free decoder (503), then the picture itself (400 `team_photo_invalid`) | |

Consequences, each of which is a test:

- A request without `team.manage` is answered at step 6, before the member identifier is looked at. It never learns whether a member exists.
- The picture of an upload is read and decoded only at step 8, after the session, the permission, the member, its state and, for a published member, the attestation were accepted. An upload that will be refused for any of those costs the server no decoding.
- Whether the attestation header is needed depends on the member, so it is decided at step 8 with the member's state. Step 7 only refuses a header that is present with another value. The order of the steps is the accepted one; nothing is inserted.
- A request refused at any step wrote nothing.
- A lost staff session behaves as I&S 4.3 says: a `POST` still carrying its token answers 403 `csrf_invalid`; the frontend then reads `GET /me` and resends nothing by itself.
- The rule of I&S 6.3 applies as DL 11.3 states it: each of these operations reads the account again inside its own transaction. A super administrator disabled or demoted while a publication is in flight either had it committed before, or has it refused.

### 7.3 Headers

Every answer of every operation under `/admin/team`, at every status, is `Cache-Control: no-store` with no `ETag` (I&S 9.4). `GET /team` has the headers of a public read.

## 8. Limits

**[Approved, decisions 2 and 6]** Counters use the mechanism of I&S 7.3 and are counted before the work is done.

| What | Limit | When exceeded |
|---|---|---|
| Members | 24 | 409 `team_limit_reached` on create |
| Staff reads, per account | 300 in 1 minute, the counter of DL 12.2 | 429 until the minute ends |
| Staff writes, per account | 60 in 1 minute, the counter of DL 12.2 | 429 until the minute ends |
| Photo uploads, per account | 20 in 1 hour | 429 until the window ends, at most 60 minutes |
| Pictures being decoded at once, on the whole site | 2, with a 2-second wait: the brake of DL 12.3, shared with evidence | 503 with `Retry-After: 5` |

The two staff counters are the ones the donation review operations already use: one budget per account for all staff work, not one per screen. An upload counts as a write and against its own counter.

No storage budget is needed: 24 members with one stored picture each, scaled to 800 pixels, is a few megabytes.

## 9. Audit

**[Approved]** Every change is audited, with no free text of the member in the details beyond what is already public. **[Team design]** the events.

Every event below is written to `audit_event` (I&S 10.1) in the transaction of the change it records. Each record has the instant, the event, the outcome, the actor, the client address, the request identifier and a details object built from an allowlist.

| Event | Recorded |
|---|---|
| Member created | Member, actor |
| Member edited | Member, actor, which of the four fields changed (their names only), whether the member was published. When the name of a published member changed: the new name. |
| Order set | Actor, the identifiers in their new order |
| Member published | Member, actor, the name published, whether the attestation covers the photo, whether a short text is shown |
| Member unpublished | Member, actor |
| Member deleted | Member, actor, whether it was published, whether it had a photo |
| Photo uploaded or replaced | Member, actor, format, dimensions, size and SHA-256 of the stored file, whether one was replaced. For a published member also: the attestation given with it (that it covers the photo), the name it is published under, and that the previous address was retired |
| Photo refused | Member, actor, the kind of reason |
| Photo removed | Member, actor, whether it was public |
| A change refused by a rule | Member, actor, which rule |
| Staff operation refused for lack of permission | Account, operation (the event of DL section 13) |

- **The only text of a member ever written** is its name, and only in the three events where it is public at that instant: a publication, the renaming of a published member, and a new photo attested for a published member. That is what lets an attestation be tied to a person after the member is deleted.
- **Never written**, to the audit log or any log: a title, a short text, a description of a photo, the name of a member that is not published, the content of a picture, or a request body of these operations.
- **Reads are not audited.** Reading the list or a member's own photo changes nothing, and the managing screen reads them constantly. This differs from payment evidence on purpose: a screenshot is a stranger's private document, a member's photo is a picture its subject gave to be shown.

## 10. Data design

Proposed tables. No migration is written yet. A new module `team` owns them; it uses the storage service and the audit service, and no other module reads them.

| Table | Purpose | Key constraints |
|---|---|---|
| `team_member` | One row per member: identifier, name, the two titles, the two short texts, the two descriptions of the photo, place, publication instant, who attested, when, whether the attestation covers the photo, creation and last change | Places unique, checked at commit so an order can be set in one transaction. Both titles present. Each pair of texts both present or both absent. Published exactly when an attestation is recorded. At most 24 rows, enforced under a lock on create. No column refers to an account other than the one that attested. |
| `team_member_photo` | Storage key, format, dimensions, size, SHA-256, upload instant, and the public token while there is one | At most one per member. A public token exists exactly when the member is published with its photo. |
| Retired picture tokens | Every public token that was ever issued for a member's photo | A token is never issued twice. |

Deliberate choices:

- **The public read names its columns one by one**, as milestone 0 does for cases: name, titles, short texts, and through the photo row its token, dimensions and descriptions. It selects no identifier and no attestation column.
- **A publication, an unpublication, a deletion and the replacement of a published member's photo are each one transaction** that changes the member, makes or retires the token, records the attestation where there is one and writes the audit record. There is no instant at which a member is unpublished and its photo still public, and none at which a published member has two public photos or a photo without its attestation.
- **A state change is a conditional update** (I&S 10), so two publications sent together cannot both succeed.
- **A photo is replaced by writing the new file, then switching the row (and, for a published member, the token and the attestation with it), then removing the old file.** A failure in between leaves a file that belongs to no row, which a housekeeping task removes, as for evidence files.
- **Development data.** A fictional team may be seeded on a database marked disposable only (I&S 10.2). A real database starts with no member; the real ones are entered in the browser. No real person's name belongs in the repository.

## 11. Browser rules

For the frontend, which owns their implementation. They extend I&S 11, which applies unchanged.

- **Text is text.** A name, a title, a short text and a description are placed in the page as text nodes and attribute values by the framework, never through `innerHTML` or its equivalents, in the public page and in the managing screen alike.
- **Direction.** Each name and each text is shown in an element that isolates its direction (`<bdi>`, or `dir="auto"` on its own element), so that a name cannot reorder the words beside it. The server refuses the characters of 1.3; this is the second line.
- **Language.** The title and the short text shown are those of the page's language, with `lang` set to it. The name carries no `lang`.
- **The photo** is an `img` with the `alt` of the page's language and the `width` and `height` of the answer, loaded lazily. A member without a photo shows a neutral placeholder that is hidden from screen readers. The picture address is used as returned; nothing is built from a name.
- **The About page** reads `GET /team` and shows no team section when `members` is empty. It does not fall back to names written in the code.
- **The managing screen** is a private screen (I&S 11): its data is cleared on sign-out and never stored. It shows a private photo only from the staff route, as a picture fetched with the session, never from a stored copy.
- **The attestation.** Both statements of 5.2 are shown in full with their own boxes, unticked each time. Replacing the photo of a published member shows the statement of 5.4 in full with its own unticked box, each time a picture is chosen; the header is set for that one upload only when the box was ticked, never by default, and never kept for the next upload. Before a first publication the screen says what unpublishing can and cannot undo (5.5).
- **Never resend by itself.** After `csrf_invalid` no change is sent again automatically (I&S 9.1).
- **No fallback to mock data** in real-API mode.
- **Screens.** The About page and the managing screen are tested in English and French, in both colour themes, at phone width, with the keyboard alone, and with errors announced and tied to their fields.

## 12. A later link between a member and an account

Not in this version. If the project later wants a member to be a signed-in person (to edit their own text, or to show the same picture beside an update they wrote), these are the things that link would need, none of which exists now:

1. **A column and its rule.** An optional reference from a member to one account, unique, set by the super administrator and never by matching a name or an email address (the rule I&S 1.3 states for guest gifts).
2. **Whose consent.** The person could then agree themselves, signed in, which is stronger than an attestation. The contract would have to say which of the two a publication rests on, and what happens to an attestation when the person later disagrees.
3. **Ownership.** A permission for an account to edit its own member (I&S 1.3: role alone is never enough for data that belongs to a person), separate from `team.manage`.
4. **What stays apart.** The link must not make any account field public: not the email address, not the role, not the display name unless the person chose it as their public name. The public schema would stay the four fields.
5. **What ends it.** A decision on what happens to the member when the account is disabled or deleted, and to the account's sessions when the member is unpublished: today the two have nothing to do with each other.
6. **One picture or two.** M&P section 7 plans a profile picture for users and administrators. A linked member either shares it, under one consent, or keeps its own.
7. **Audit.** Events that name both the account and the member.

## 13. Threat model

| Threat | Defence | Residual risk |
|---|---|---|
| The upload used to store or spread files | Only a session with `team.manage` can upload; one picture per member, at most 24 members; JPEG and PNG by content only; re-encoded, so a file built to be two things does not survive; never served as sent | A super administrator's own misuse, bounded to 24 small pictures |
| A harmful file reaching visitors | Only a file written by the server from pixels is served; the public route serves a fixed picture type with `nosniff`; no script can be carried | A fault in the picture decoder, bounded as in DL 4.3 |
| The decoder used to exhaust the server | Decoding happens only after the session, the permission, the member and its state are accepted; the pixel limit; a time limit; two decodes at once on the whole site; 20 uploads an hour per account | A signed-in super administrator slowing evidence uploads for a moment |
| Location or device data in a photo | Dropped by re-encoding | What is visible in the picture itself |
| A staff account publishing a person without consent | Only `team.manage`, which the super administrator alone holds, behind the second factor; a publication is refused without the attestation, and so is a new photo for a published member; the attestation names the account and the instant, cannot be backdated or attributed to someone else, and is audited with the name published; unpublishing is one request and immediate | The attestation is a statement, not proof. A super administrator can state what is not true; the record shows who did. |
| A photo published although the person agreed to the text only | A separate attestation for the photo, always sent; `false` publishes without it | The same: a false statement, recorded |
| The photo of a published member swapped for one the person never agreed to | A photo sent for a published member is refused without an attestation in the same request; that attestation is for this picture, names the account and the instant, replaces the earlier one and is audited with the member's name; there is no state in which the new picture is stored without it | The same: a false statement, recorded |
| The attestation set by something other than the person's choice | A custom header cannot be sent from another site without the browser asking first, and the CSRF token and origin checks apply as to every `POST`; the screen sets it only for the upload whose box was ticked; the server takes the account and the instant from the session, never from the request | A client written to always send it. Covered by a browser test. |
| An old picture still reachable after its replacement | Its address is retired in the transaction that stores the new one, answers 404 at once and is never reused; its file is deleted | Copies in caches for up to five minutes; copies somebody saved (M&P section 4) |
| A member staying public after the person withdrew | Unpublish and delete take effect in one transaction; the picture's address answers 404 at once and is never reused; the public read is revalidated on every use | Copies in caches for up to five minutes; copies somebody saved (M&P section 4) |
| Markup or script in a name, a title or a text | Stored and returned as text; shown as text by every client, never as HTML; the API answers JSON with `nosniff`; the content policy of I&S 11 | A future client that renders these fields as HTML. Covered by a browser test. |
| Direction-override characters making a name read as something else | Refused at input, in all four fields; each text is direction-isolated when shown | Look-alike letters from another alphabet. Only the super administrator writes these fields. |
| A member's name used to impersonate an organiser | Only the super administrator writes names; every publication is audited with the name | A super administrator publishing a false name |
| A guessed or listed picture address | A random token of 128 bits or more, made per publication, never derived from the member | None practical |
| An unpublished member or a private photo leaking | The public read selects published members and named columns only; a private photo has no public token; the staff route needs the permission and answers `no-store`; closed schemas and leak tests | Whoever can read the server's disk or its backups |
| Learning whether a member exists | The permission is checked before the identifier | None known |
| A change slipped through another site | Session-bound CSRF token and origin checks on every `POST` (I&S 9) | None known |
| Private details in logs | Bodies never logged; audit details from an allowlist; one name, only when public | A future log line; covered by a leak test |
| Fictional members in production | Seeds run only on a database marked disposable (I&S 10.2) | None known |
| A member mistaken for an account, or the reverse | No link in either direction; a member has no field an account has; `role` cannot be a public property name | None known |

## 14. Not in scope

Not in this version: a link between a member and an account (section 12); a member editing their own entry; more than one photo per member, or cropping in the browser; a history of past members; social links, an email address or any other way to reach a member (the Contact page is how the organisers are reached); the text of the About page itself, which stays in the frontend; administrators other than the super administrator managing the team.

## 15. What is added to accepted documents

Three additions, each one line or one row, and no change to what those documents already say:

| Document | Addition |
|---|---|
| `identity-and-security.md` 1.2 | A row for `team.manage`: super administrator only. A note that `GET /team` is a public read of the kind 9.4 describes. |
| `media-and-privacy.md` section 2 | "Team member photo" joins the public kinds, with its condition: the member is published and the attestation covers the photo. |
| `media-and-privacy.md` section 7 | The requirement is recorded: a member's photo, its description and its attestation. |
