# Team members acceptance tests

The tests the team implementation must pass before it is accepted. Each is an observable behaviour, so the backend implements it against real PostgreSQL and the browser suite repeats the marked ones end to end. It mirrors `donation-acceptance.md`; the rules are in `../team-members.md` ("TM"). Nothing here is implemented yet.

Where they run:

- **API**: the whole application over HTTP against real PostgreSQL (Testcontainers), with a cookie jar per simulated browser.
- **Browser**: a real browser driving the real frontend against the real backend. Marked **B**.
- **Unit**: no database.

"Same answer" means the same status and the same body apart from `requestId`. "The owner" is a fully signed-in super administrator. "An administrator" is a fully signed-in account with the role `admin`. Every name in a test is fictional.

These tests rest on the owner decisions of `../TEAM-review.md`, all approved on 2026-11-28. Where a scenario rests on a decision, its row names it.

## 1. The public read

| # | Test | Expected | B |
|---|---|---|---|
| 1.1 | `GET /team` with nobody published, on a database that has members | 200, `members: []`; the About page shows no team section and no name from the code (decision 5) | B |
| 1.2 | `GET /team` on a database with no member at all | Same answer as 1.1 | |
| 1.3 | Three members published in places 3, 1 and 5, two unpublished in 2 and 4 | The three, in the order 1, 3, 5 | B |
| 1.4 | The answer for a published member with a short text and a public photo | Exactly `name`, `title`, `bio`, `photo`; `title`, `bio` and `photo.alt` in both languages; valid against `TeamMemberList` | |
| 1.5 | The answer carries nothing else | No identifier, no date, no attestation, no account data; no forbidden property; no private marker | |
| 1.6 | A published member without a short text | `bio: null` | |
| 1.7 | A member published with `photoConsentAttested: false` that has a stored photo | `photo: null`; the stored photo has no public address | |
| 1.8 | `GET /team` with `Accept-Language: fr`, then `en` | Same body both times; both languages are in it | |
| 1.9 | `GET /team` twice, then with the `ETag` in `If-None-Match` | `Cache-Control: no-cache`, the same `ETag`; then 304 | |
| 1.10 | `GET /team` with and without a session cookie, signed in or not | Same answer; never `no-store`; no `Set-Cookie` | |
| 1.11 | `POST /team` | 405 with `Allow` | |
| 1.12 | The About page in English, then switched to French | Names unchanged; titles and texts in the page's language; no second request needed | B |

## 2. List, create and edit

| # | Test | Expected | B |
|---|---|---|---|
| 2.1 | The owner creates a member with a name and both titles | 201, unpublished, last place, `photo: null`, `consent: null`; `GET /team` unchanged | B |
| 2.2 | Create without `title.fr`; with an empty `title.en` | 400, field `title.fr` `required`; field `title.en` `too_short` (decision 3) | |
| 2.3 | Create with `bio` in one language only; with `photoAlt` in one language only | 400, the missing language named, `required` (decision 3) | |
| 2.4 | Create with a name of 1 and of 81 characters; a title of 61; a short text of 401; a description of 161 | 400, `too_short` or `too_long` on the field (decision 2) | |
| 2.5 | Create with a property `role`, `accountId`, `published`, `position`, `photoUrl` or `consentAttested` | 400, `unknown_field`, for each; nothing created | |
| 2.6 | Create a 25th member | 409 `team_limit_reached`; still 24 (decision 2) | |
| 2.7 | Three creates sent at the same moment with 23 members | One 201, two 409 `team_limit_reached`; 24 members | |
| 2.8 | `GET /admin/team/members` | Every member, published or not, by place; valid against `TeamRoster`; `Cache-Control: no-store` | B |
| 2.9 | Edit an unpublished member | 200; the four text fields replaced; photo, place and publication unchanged | B |
| 2.10 | Edit with `bio: null` on a member that had one | The short text is removed | |
| 2.11 | Edit the title of a published member | 200; `GET /team` shows the new title on the next request; the attestation is unchanged (decision 7) | B |
| 2.12 | Edit a member published with its photo, with `photoAlt: null` | 409 `team_member_incomplete`; nothing changed | |
| 2.13 | Edit an unknown member; a malformed identifier | 404 `team_member_not_found`; 400 on `memberId` | |

## 3. Order

| # | Test | Expected | B |
|---|---|---|---|
| 3.1 | Set the order of five members | 200; places 1 to 5 as listed; `GET /team` follows for the published ones | B |
| 3.2 | A list with one identifier twice | 400, field `memberIds`, `invalid_value`; order unchanged | |
| 3.3 | A list missing one member; a list naming a deleted member | 409 `team_state_conflict`; order unchanged | |
| 3.4 | An order set while another request deletes a member | Each answers; afterwards the places are 1 to n without a gap or a repeat | |
| 3.5 | Delete the member in place 2 of 4 | The places are 1, 2, 3 | |

## 4. Publication and consent

| # | Test | Expected | B |
|---|---|---|---|
| 4.1 | Publish with `consentAttested: true`, `photoConsentAttested: false` | 200; the member is in `GET /team` on the next request; `consent` names the owner and the instant | B |
| 4.2 | Publish with `consentAttested: false`; without it; with the body `{}` | 400; not published; no attestation recorded | |
| 4.3 | Publish without `photoConsentAttested` | 400, `required` | |
| 4.4 | Publish with a property `attestedBy` or `attestedAt` | 400, `unknown_field` | |
| 4.5 | Publish with `photoConsentAttested: true` and a stored photo with its description | 200; `photo` is in `GET /team` with a `MediaPath`; that address serves the picture | B |
| 4.6 | Publish with `photoConsentAttested: true` and no photo; with a photo and no description | 409 `team_member_incomplete`; not published | |
| 4.7 | Publish a member that is already published | 409 `team_state_conflict`; the first attestation is unchanged | |
| 4.8 | Two publications of one member sent at the same moment | One 200, one 409; one attestation, one audit record | |
| 4.9 | The attestation's account and instant | The session's account and the server's clock, whatever the request carried | |
| 4.10 | The publish screen | Both statements shown in full in the page's language, each box unticked; the button is inactive until the first is ticked | B |
| 4.11 | The owner is disabled while a publication is in flight | Committed before the change, or refused; never committed after (TM 7.2) | |

## 5. Unpublishing and deleting

| # | Test | Expected | B |
|---|---|---|---|
| 5.1 | Unpublish a member published with its photo | 200; the next `GET /team` does not have it; the next request to the photo's address is 404 | B |
| 5.2 | The 404 of 5.1 compared with a token that never existed | Same answer | |
| 5.3 | Publish that member again with its photo | A new address; the old one still answers 404 | |
| 5.4 | Unpublish a member that is not published | 409 `team_state_conflict` | |
| 5.5 | After unpublishing | `consent: null`, `publishedAt: null`; texts and photo still stored; the staff route still serves the photo | |
| 5.6 | Delete a published member with a photo | 204; gone from `GET /team` and from the roster on the next request; the photo's address is 404; the stored file is gone | B |
| 5.7 | Delete an unpublished member | 204; `GET /team` unchanged | |
| 5.8 | Any operation on the deleted member's identifier | 404 `team_member_not_found` | |
| 5.9 | The database after 5.6 | No row holds the member's name, titles, texts or description; the audit log holds its identifier and the name it was published under (decision 4) | |
| 5.10 | Unpublish with a body | 400 | |

## 6. Photos

| # | Test | Expected | B |
|---|---|---|---|
| 6.1 | Upload a JPEG of 1,600 by 1,200 pixels to an unpublished member | 200; `photo` is 800 by 600, `public: false`, `url: null`; `GET /team` unchanged | B |
| 6.2 | Upload a PNG of 400 by 400 | Stored as a PNG of 400 by 400: never enlarged | |
| 6.3 | The stored file compared with what was sent | Different bytes; no EXIF, no location, no text chunk; a JPEG's orientation applied | |
| 6.4 | A file with a picture followed by appended data | Stored without the appended data | |
| 6.5 | `Content-Type: image/gif`, `application/pdf`, `image/svg+xml` | 415; nothing stored | |
| 6.6 | Declared length above 5 MiB; more than 5 MiB arriving | 413; the body is not read past the limit | |
| 6.7 | A GIF, a PDF, an SVG or a text file declared as `image/png` | 400 `team_photo_invalid`; the previous photo, if any, is unchanged | |
| 6.8 | A picture of more than 40 million pixels; one of 150 by 150 | 400 `team_photo_invalid` (decision 2) | |
| 6.9 | Upload to a published member without `X-Photo-Consent-Attested` | 409 `team_attestation_required`; the public photo, its address and the attestation are unchanged; nothing was stored (decision 7) | B |
| 6.10 | Upload to a member that has a photo, unpublished | The new picture replaces the old; one stored file for the member afterwards | |
| 6.11 | Upload with both decoders busy | 503 with `Retry-After`; nothing stored; the same upload works afterwards | |
| 6.12 | Upload without `team.manage`, to an unknown member, or to a published member without the attestation, with a picture that would take long to decode | Refused without decoding: the decoder is not entered (TM 7.2) | |
| 6.13 | `GET /admin/team/members/{memberId}/photo` | The stored picture; `Cache-Control: no-store`, `nosniff`, `Content-Disposition: inline`, `Content-Security-Policy: default-src 'none'; sandbox` | |
| 6.14 | That route for a member without a photo; for an unknown member | 404 `team_photo_not_found`; 404 `team_member_not_found` | |
| 6.15 | The public address of a published photo | `Cache-Control: public, max-age=300`; a picture type; `nosniff`; never the file as sent | |
| 6.16 | Remove the photo of a published member | 200; `photo: null` in `GET /team` on the next request; the address is 404; the member stays published | B |
| 6.17 | Remove the photo of a member that has none | 404 `team_photo_not_found` | |
| 6.18 | A public address built from a member identifier, a name or a counter | 404 | |
| 6.19 | Every `MediaPath` returned over a run of publications | Each token differs; none is ever reused | |

## 6a. Replacing the photo of a published member (decision 7)

"The header" is `X-Photo-Consent-Attested: true`.

| # | Test | Expected | B |
|---|---|---|---|
| 6a.1 | Upload with the header to a member published with its photo | 200 in one request; `photo.url` is a new address serving the new picture; `consent` names this session's account and this instant and covers the photo; `publishedAt` unchanged | B |
| 6a.2 | The previous address after 6a.1 | 404 from the next request, the same answer as for a token that never existed; never issued again | |
| 6a.3 | `GET /team` during and after 6a.1 | The member is in every answer, with the old photo or the new one; never without a photo, never with two | |
| 6a.4 | The member after 6a.1 | One stored file; no field for a pending or previous photo; valid against `TeamMemberDetail` | |
| 6a.5 | The header with `false`, `1`, `TRUE`, an empty value | 400, the header named, `invalid_value`; nothing changed | |
| 6a.6 | The header sent for a member that is not published | 409 `team_state_conflict`; nothing stored; no attestation recorded | |
| 6a.7 | An upload without the header to a member that is not published | 200; the photo is private; `consent: null`: as before decision 7 | |
| 6a.8 | Upload with the header to a member published without a photo, whose description exists | 200; the photo is public; the attestation is replaced by one that covers the photo | |
| 6a.9 | 6a.8 without the description in both languages | 409 `team_member_incomplete`; nothing stored; still published without a photo | |
| 6a.10 | Upload with the header and a file that is not a picture; with both decoders busy | 400 `team_photo_invalid`; 503: the previous photo is still served at its address and the previous attestation stands | |
| 6a.11 | The replacement's transaction fails after the picture was decoded | Nothing changed: old photo, old address, old attestation; no audit record of a replacement | |
| 6a.12 | Two replacements with the header sent at the same moment | Both answer 200, applied one after the other; afterwards one photo and one live address; the other address issued answers 404 | |
| 6a.13 | 6a.1 with extra headers naming another account and another date | Ignored like any header the operation does not define: the attestation records the session's account and the server's instant | |
| 6a.14 | The audit record of 6a.1 | One, in the transaction: member, actor, the file's facts, that the attestation covers the photo, the published name, the previous address retired; no title, text or description | |
| 6a.15 | The replace dialog for a published member | The statement of TM 5.4 in full in the page's language, its box unticked each time a picture is chosen; the upload is not sent until it is ticked | B |
| 6a.16 | Two uploads in a row from the screen, the box ticked for the first only | The second is sent without the header and is refused 409 `team_attestation_required` | B |
| 6a.17 | Upload with the header from another origin, or with a wrong CSRF token | 403, before the member is looked at; nothing stored | |
| 6a.18 | Limits and order of checks on this request | 413 above 5 MiB, 415 for another type, 429 at the 21st upload of the hour, the pixel limits: all as in section 6 | |

## 7. Permissions and the order of checks

| # | Test | Expected | B |
|---|---|---|---|
| 7.1 | Each of the ten staff operations without a session | 401 `unauthenticated` on a `GET`; 403 `csrf_invalid` on a `POST` without a token; 401 with a fresh anonymous token | |
| 7.2 | Each, in the states `mfa_required` and `mfa_enrollment_required` | 401 with the state's code | |
| 7.3 | Each, as a donor; as an administrator; as an administrator with `can_disburse` | 403 `forbidden` (decision 1) | |
| 7.4 | 7.3 with a known and with an unknown member identifier | Same answer: the identifier is not looked at | |
| 7.5 | `GET /me` as the owner; as an administrator | `team.manage` present; absent | |
| 7.6 | A `POST` from another origin | 403 `forbidden`, before the token is looked at | |
| 7.7 | A `POST` with a body above 16 KiB; with `text/plain` | 413; 415: before the token | |
| 7.8 | A `POST` with a wrong CSRF token and a valid body | 403 `csrf_invalid`; nothing changed | |
| 7.9 | `PUT`, `PATCH` and `DELETE` on every team path | 405 with `Allow` | |
| 7.10 | Every answer of the ten operations, at every status | `Cache-Control: no-store`, no `ETag` | |
| 7.11 | The owner signs out in another tab, then presses Publish | 403 `csrf_invalid`; the screen reads `GET /me` and sends nothing again by itself | B |
| 7.12 | An administrator opens the managing screen's address | The screen is not offered and shows nothing of the team's private state | B |

## 8. Text safety

| # | Test | Expected | B |
|---|---|---|---|
| 8.1 | A name `<img src=x onerror=alert(1)>`, a title `<script>alert(1)</script>`, a short text with `&lt;b&gt;` | Accepted, stored and returned character for character | |
| 8.2 | The About page and the managing screen with the member of 8.1 | The characters are visible as text; no element is created, no script runs, no request leaves | B |
| 8.3 | A name containing U+202E; U+2066; U+200F; U+061C | 400, field `name`, `invalid_format`, for each | |
| 8.4 | The same characters in `title.en`, `bio.fr` and `photoAlt.en` | 400 on that field | |
| 8.5 | A name with a line break, a tab or U+0000 | 400 `invalid_format` | |
| 8.6 | A name with leading or trailing white space | 400 `invalid_format` | |
| 8.7 | A name sent in decomposed form (NFD) | 400 `invalid_format`, as every text field of DL 3.3 | |
| 8.8 | A short text that is a valid payment card number | 400, `card_number` | |
| 8.9 | A name in Arabic script beside a name in Latin script on the About page | Each reads correctly; neither reorders the other or the page's words | B |
| 8.10 | `GET /team` and `GET /admin/team/members` content type | `application/json` with `nosniff`; never rendered as a page | |

## 9. Audit and privacy

| # | Test | Expected | B |
|---|---|---|---|
| 9.1 | Create, edit, order, publish, unpublish, upload, remove photo, delete | One audit record each, in the transaction of the change, with the actor and the member | |
| 9.2 | The details of every record of 9.1 | Keys from the allowlist of TM section 9 only | |
| 9.3 | A journey with a distinctive title, short text and description | None of the three appears in the audit log, in any log at TRACE, or in any table but `team_member` | |
| 9.4 | The name of a member that was never published | Appears in no audit record and no log | |
| 9.5 | The publication record | Holds the name published and whether the photo is covered | |
| 9.6 | Rename a published member | The record holds the new name; rename an unpublished one: it holds no name | |
| 9.7 | A publication refused for a missing attestation or an incomplete member | No attestation recorded; one record of the refusal | |
| 9.8 | An operation refused for lack of permission | The existing record: account and operation | |
| 9.9 | A change whose audit record cannot be written | The change is not stored either | |
| 9.10 | Reading the roster and a photo through the staff route | No audit record | |

## 10. Limits

| # | Test | Expected | B |
|---|---|---|---|
| 10.1 | 61 writes by one account in one minute, across team and donation review operations | The 61st is 429 with `Retry-After` (decision 6) | |
| 10.2 | 301 reads by one account in one minute | The 301st is 429 | |
| 10.3 | 21 photo uploads by one account in one hour | The 21st is 429, before the body is decoded | |
| 10.4 | A 429 | Nothing changed; `Retry-After` at most 60 minutes | |
| 10.5 | Three uploads at once | At most two decoded together, on the whole site, evidence included | |

## 11. Nothing accepted earlier changed

| # | Test | Expected | B |
|---|---|---|---|
| 11.1 | The seven public reads of milestone 0, on a database with members | Unchanged answers; no member data in any of them | |
| 11.2 | The identity and donation suites | Pass unchanged, apart from tests that enumerate the declared routes or a super administrator's permissions, which gain the eleven operations and `team.manage` | |
| 11.3 | An account, a session and a member of the same person | Nothing links them: disabling the account changes no member, deleting the member changes no account | |
| 11.4 | A real database after the migration | No member; no fictional data | |
| 11.5 | `npm run validate` | Passes | CI |
