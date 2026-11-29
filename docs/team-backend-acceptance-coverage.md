# Team members: backend acceptance coverage

Where each scenario of `contract/tests/team-acceptance.md` is checked by the backend's own tests, for contract 0.5.0 (`contract/team-members.md`, owner decisions of 2026-11-28 in `docs/decisions.md`). Branch `feature/team-backend`.

"Covered" means an executable test checks what the scenario states, over HTTP against real PostgreSQL unless it says otherwise. "Browser" means the scenario is about what the page shows or does; the backend's part of it is named, and the rest is for the frontend and the joint acceptance run. "Partly" says what is and is not checked.

Every test below also passes the three checks applied to every test of the build (`support/ConnectionNestingCheck`): no thread asks for a second database connection while it holds one, no request writes outside a transaction, and no request asks for a connection after its answer has started. Every answer under `/api/admin/team` that a team test receives is checked after the test against the closed schema the contract gives it, `Cache-Control: no-store`, no `ETag`, `Allow` on a 405 and `Retry-After` on a 429 and a 503 (`DonationIntegration.everyDonationAnswerMatchesTheContract`, extended to the team's routes); every `GET /api/team` answer against `TeamMemberList`, `no-cache` and an `ETag` (`TeamIntegration.everyPublicTeamAnswerMatchesTheContract`).

Test classes: `team/TeamPublicReadIT`, `TeamManagementIT`, `TeamPhotoIT`, `TeamPermissionsIT`, `TeamTextAndAuditIT`, `TeamDatabaseLostIT`, `team/internal/TeamPhotoFilesIT`, and the unit test `media/PictureEncodingTest`. Test names start with the scenario numbers they cover.

## 1. The public read

| # | Status | Executable tests and notes |
|---|---|---|
| 1.1, 1.2 | Covered | `TeamPublicReadIT.t1_1_t1_2_...`: `{"members":[]}` with no member and with unpublished members alike. That the page then shows no team section is the frontend's (Browser) |
| 1.3 | Covered | `t1_3_...`: places 3, 1, 5 published, 2 and 4 not: the three in order |
| 1.4, 1.5, 1.6 | Covered | `t1_4_t1_5_t1_6_...`: exactly `name`, `title`, `bio`, `photo`, both languages, valid against `TeamMemberList`; no identifier, date, attestation, account data or place in the body; `bio: null` |
| 1.7 | Covered | `t1_7_...`: published with `photoConsentAttested: false`: `photo: null`, no token issued |
| 1.8, 1.10 | Covered | `t1_8_t1_10_...`: the same body for `fr`, `en`, a signed-in owner and an anonymous session; `no-cache`; no `Set-Cookie` |
| 1.9 | Covered | `t1_9_...`: the same `ETag` twice, then 304 |
| 1.11 | Covered | `t1_11_...`: `POST /api/team` is 405 with `Allow` |
| 1.12 | Browser | Backend part covered by 1.4: both languages in one answer |

## 2. List, create and edit

| # | Status | Executable tests and notes |
|---|---|---|
| 2.1, 2.8 | Covered | `TeamManagementIT.t2_1_t2_8_...` |
| 2.2, 2.3 | Covered | `t2_2_t2_3_...`: `title.fr` required, `title.en` empty and too short, `bio` and `photoAlt` in one language only |
| 2.4 | Covered | `t2_4_...`: each bound, and the upper bounds counted in code points |
| 2.5 | Covered | `t2_5_...`: `role`, `accountId`, `published`, `position`, `photoUrl`, `consentAttested`, `id` and a nested `title.de` are `unknown_field`; a missing `bio` is `required` |
| 2.6 | Covered | `t2_6_...` |
| 2.7 | Covered | `t2_7_...`: three creates at once with 23 members: one 201, two 409, 24 members on 24 places |
| 2.9, 2.10 | Covered | `t2_9_t2_10_...` |
| 2.11, 2.12 | Covered | `t2_11_t2_12_...`: a published member's title corrected and public at once, its attestation unchanged; removing the description of a public photo is 409 `team_member_incomplete` |
| 2.13 | Covered | `t2_13_...` |

## 3. Order

| # | Status | Executable tests and notes |
|---|---|---|
| 3.1, 3.5 | Covered | `t3_1_t3_5_...` |
| 3.2, 3.3 | Covered | `t3_2_t3_3_...`: an identifier twice, an empty list, a non-member identifier, a list missing one, a list naming one that does not exist |
| 3.4 | Covered | `t3_4_...`: an order and a deletion at the same moment leave places 1 to 3 |

## 4. Publication and consent

| # | Status | Executable tests and notes |
|---|---|---|
| 4.1, 4.9 | Covered | `t4_1_t4_9_...`: the attestation names the session's account and the server's instant |
| 4.2, 4.3, 4.4 | Covered | `t4_2_t4_3_t4_4_...` |
| 4.5, 4.6 | Covered | `t4_5_t4_6_...` |
| 4.7, 4.8 | Covered | `t4_7_t4_8_...`: two publications at once: one 200, one 409, one audit record |
| 4.10 | Browser | The publish screen |
| 4.11 | Partly | `t4_11_...`: an identity that changed (raised security version) is refused and nothing is published; that is step 6. The re-read of the account under its lock inside the transaction is `StaffAccess.require`, the same call as donation review (DL 11.3), and is not staged separately for the team |

## 5. Unpublishing and deleting

| # | Status | Executable tests and notes |
|---|---|---|
| 5.1, 5.2, 5.3, 5.5 | Covered | `t5_1_t5_2_t5_3_t5_5_...`: the address is 404 at once with the same body as a token never issued; published again, a new address, the old one still 404; the photo is kept private and served by the staff route |
| 5.4, 5.10 | Covered | `t5_4_t5_10_...` |
| 5.6, 5.8, 5.9 | Covered | `t5_6_t5_8_t5_9_...`: no member row, no photo row, no file; the audit log keeps the identifier and the published name |
| 5.7 | Covered | `t5_7_...` |

## 6. Photos

| # | Status | Executable tests and notes |
|---|---|---|
| 6.1, 6.2 | Covered | `TeamPhotoIT.t6_1_t6_2_...`; `PictureEncodingTest.theLongerSideFitsTheLimit...` |
| 6.3, 6.4 | Covered | `t6_3_t6_4_...`: no EXIF, no camera maker, no appended bytes; the orientation applied; the SHA-256 of the stored file recorded |
| 6.5, 6.6 | Covered | `t6_5_t6_6_...` |
| 6.7, 6.8 | Covered | `t6_7_t6_8_...`: GIF, PDF, SVG and text sent as PNG, and a picture of 150 by 150; `PictureEncodingTest.aPictureBelowTheShortestSide...`. The 40-million-pixel bound is the shared encoder's, checked by `donations/internal/EvidenceImagesTest` |
| 6.9 | Covered | `t6_12_...` and `t6a_10_...`: 409 `team_attestation_required` without the header, everything kept |
| 6.10 | Covered | `t6_10_...` |
| 6.11 | Covered | `t6_11_...`: both decoders taken, 503 with `Retry-After: 5`, nothing stored, then the same upload works |
| 6.12 | Covered | `t6_12_...`: with both decoders taken, an upload to an unknown member and one to a published member without the attestation are answered without waiting for a decoder; a donor's is 403 |
| 6.13, 6.14 | Covered | `t6_13_t6_14_...` |
| 6.15, 6.18 | Covered | `t6_15_t6_18_...`: `public, max-age=300`, `nosniff`, the picture; another variant or extension, the member identifier, the name and a counter as a token are 404 |
| 6.16, 6.17 | Covered | `t6_16_t6_17_...` |
| 6.19 | Covered | `t6_19_...`: nine addresses in four rounds of unpublish, publish and replace, all different, one live |

## 6a. Replacing the photo of a published member (decision 7)

| # | Status | Executable tests and notes |
|---|---|---|
| 6a.1, 6a.2, 6a.4 | Covered | `t6a_1_t6a_2_t6a_4_...` |
| 6a.3 | Covered | `t6a_3_...`: six public reads during a replacement: always one photo |
| 6a.5 | Covered | `t6a_5_...`: `false`, `1`, `TRUE` and empty are 400 naming the header |
| 6a.6, 6a.7 | Covered | `t6a_6_t6a_7_...` |
| 6a.8, 6a.9 | Covered | `t6a_8_t6a_9_...` |
| 6a.10 | Covered | `t6a_10_...`: a refused picture, then a busy decoder: photo, address and attestation as they were |
| 6a.11 | Covered | `TeamDatabaseLostIT.aReplacementWhoseRecordCannotBeWritten...`: the transaction fails after the picture was decoded and written; nothing changed, the new file removed |
| 6a.12 | Covered | `t6a_12_...`: two replacements at once, both 200, applied one after the other: three tokens issued, one live, one file. This test found a defect during the build: a statement that waited for the member's lock saw the joined photo as it was before the other transaction, and a token was left behind. The member is now locked by one statement and read by the next (`TeamRepository.lock`), and the database refuses at commit a token that is not retired and belongs to no photo (migration V8) |
| 6a.13 | Covered | `t6a_13_...`: headers naming another account and date are ignored |
| 6a.14 | Covered | `TeamTextAndAuditIT.t9_1_...`: the record of a replacement holds the attestation, the published name and that the previous address was retired |
| 6a.15, 6a.16 | Browser | The replace dialog. Backend part: an upload without the header to a published member is refused (6a.1 above, 6.9) |
| 6a.17, 6a.18 | Covered | `t6a_17_t6a_18_...` (origin, token, 413, 415); `TeamPermissionsIT.t10_3_...` (the 21st upload of the hour) |

## 7. Permissions and the order of checks

| # | Status | Executable tests and notes |
|---|---|---|
| 7.1 | Covered | `TeamPermissionsIT.t7_1_t7_10_withoutASession`: each of the ten operations |
| 7.2 | Covered | `t7_2_...`: each of the ten, `mfa_required` |
| 7.3, 7.4, 7.5 | Covered | `t7_3_t7_4_t7_5_...`: a donor and an administrator, on a known and an unknown member, all 403 with the same body; `GET /me` holds `team.manage` for the owner only, not for an administrator with `can_disburse`; the refusal is audited |
| 7.6, 7.7, 7.8 | Covered | `t7_6_t7_7_t7_8_...` |
| 7.9 | Covered | `t7_9_...`: `PUT`, `PATCH`, `DELETE` on six paths |
| 7.10 | Covered | `t7_10_...` and the check after every team test |
| 7.11 | Browser | Backend part: a `POST` with the token of an ended session is 403 `csrf_invalid` (I&S, unchanged; the team routes are in the same pipeline, `ArchitectureTest.everyTeamAdministrationOperationRunsThroughTheOrderOfChecks`) |
| 7.12 | Browser | Backend part: 7.3 |

## 8. Text safety

| # | Status | Executable tests and notes |
|---|---|---|
| 8.1, 8.10 | Covered | `TeamTextAndAuditIT.t8_1_t8_10_...` |
| 8.2 | Browser | |
| 8.3, 8.4 | Covered | `t8_3_t8_4_...`: seven direction characters in each of the four fields |
| 8.5, 8.6, 8.7, 8.8 | Covered | `t8_5_t8_6_t8_7_t8_8_...`: line break, tab, U+0000, U+2028, surrounding space, NFD, a card number |
| 8.9 | Partly | `t8_9_...`: a name in Arabic script is stored and returned as typed. How it reads beside a Latin name is the page's (Browser) |

## 9. Audit and privacy

| # | Status | Executable tests and notes |
|---|---|---|
| 9.1, 9.2, 9.5, 9.6 | Covered | `t9_1_t9_2_t9_5_t9_6_...`: one record per change with keys from an allowlist per event; the published name at publication, at renaming a published member and at a replacement; no name of a member never published |
| 9.3 | Covered | `TeamLogIT.t9_3_t1_...`: a whole journey at TRACE (unpublished member created, edited, given a photo; a published member given a photo, replaced, read publicly, removed; roster; order), and the whole log searched for the unpublished member's name and every title, short text and description of both: none is there. Every team answer and request type prints `…[not shown]` (independent acceptance at 9134338, T1). `TeamTextAndAuditIT.t9_1_...` covers the audit log. That the texts are in no other table is not searched |
| 9.4 | Covered | Same test: "Still Hidden" and "Other Person" are in no record |
| 9.7, 9.8 | Covered | `t9_7_t9_8_...` |
| 9.9 | Covered | `TeamDatabaseLostIT`: the connection lost at the record of a publication, a creation, a replacement and a deletion stores none of the change, and the answer is 503 `unavailable` because nothing was recorded |
| 9.10 | Covered | `t9_10_...` |

## 10. Limits

| # | Status | Executable tests and notes |
|---|---|---|
| 10.1, 10.4 | Covered | `TeamPermissionsIT.t10_1_t10_4_...`: 1 create, 30 team edits and 29 donation-review writes, then 429 |
| 10.2 | Covered | `t10_2_...`: 150 roster reads and 150 donation-review reads, then 429 on a team read |
| 10.3 | Covered | `t10_3_...` |
| 10.5 | Covered | `PictureEncodingTest.theBoundIsOneForTheWholeSite`; `TeamPhotoIT.t6_11_...` takes the decoder places through the same `PictureDecoder` that evidence uses (`EvidenceBudgetIT` unchanged and passing) |

## 11. Nothing accepted earlier changed

| # | Status | Executable tests and notes |
|---|---|---|
| 11.1 | Covered | `TeamPublicReadIT.t11_1_...`, and the milestone 0 suites unchanged |
| 11.2 | Covered | The whole suite passes. Tests adjusted on purpose, and only for what this branch changes: the operational permissions of a super administrator now end with `team.manage` (`IdentitySecurityUnitTest`, `AuthorizationAndHeadersIT.a5_3`, `PermissionsAndOrderIT.d8_3_d8_4_d8_5`); the declared routes include `GET /api/team` and the ten team operations (`AuthorizationAndHeadersIT.a5_2`); the latest migration is V8 (`ProductionProfileIT`); `EvidenceStoreTest` imports the record types from `media/StoredFiles`, where they now live; `EvidenceFilesIT` builds the evidence service with the shared `PictureDecoder`; the identity tests' reset also empties the team's tables (`IdentityIntegration`); the donation base's check after each test asks its subclasses for the schema of a staff route they add (`DonationIntegration.successSchema`, `isPicture`). `DevProfileHttpIT` gains a test of the development seed |
| 11.3 | Covered | `TeamManagementIT.t11_3_...`: the attesting account's identity changes and the member stays published; no column of the team's tables refers to an account but the one that attested |
| 11.4 | Covered | `ProductionProfileIT.aFreshDatabaseHoldsNoFictionalDataOnlyTheSeededSettings`: no member, photo or token; no development seeder bean in production |
| 11.5 | CI | No file under `contract/` is changed by this branch |

## The rules of the 2B review rounds, for the team

| Rule | Where | Tests |
|---|---|---|
| No request waits for a second connection while it holds one | Counters before the operation's transaction (`donations/StaffBudget`), refusals recorded after it (`TeamService.change`), the photo read and decoded with no transaction open | The check after every test |
| Every write of a request is in a transaction, and the audit record of a success is in the transaction of the work it describes | `TeamService`: one transaction per change with `AuditService.recordWithin`; the photo's file is written before its row and removed if the row is not stored | `TeamDatabaseLostIT`; the check after every test |
| Nothing asks the database after an answer has started | Every answer is built inside the transaction; the staff photo and the public photo are read from disk after it and before the answer | `TeamDatabaseLostIT.everyTeamAnswerIsComplete...`; the check after every test |
| 503 only when the request recorded nothing | The upload's first look at the member is a read-only transaction; the counters do not count as work | `TeamDatabaseLostIT`, `TeamPhotoIT.t6_11_...` |
| A file and its row are reconciled | `media/GuardedSweep`, the guards of the evidence sweep in one implementation; `TeamPhotoSweep` for the photo directory, with discarded keys removed at once | `team/internal/TeamPhotoFilesIT`: own files only, a refused run with no photo row, an unknown file held and then deleted, the photo of a deleted member removed at once when its removal had failed, a file whose row is still being committed left alone, an upload whose commit was lost, the operator command |

## Independent acceptance at 9134338: T1, L2, L3

| Finding | What changed | Executable tests (each fails on `9134338`) |
|---|---|---|
| T1: the team answers were written whole to the log at TRACE | Every team view (`TeamViews`), the request text (`TeamText`), the rows (`TeamRepository.Member`, `Photo`) and the service's own result records print `…[not shown]`, the public answer included, as identity and donation answers already did | `team/TeamLogIT` |
| L2: a read followed a link in a photo directory | `media/StoredFiles.read` never follows a link: a file that is a link, or lies under a two-character directory that is one, is answered as missing with one warning line; `exists` says the same; `delete` removes a link itself but nothing under a linked directory. One class, so the team and evidence directories both | `TeamPhotoIT.l2_...` (two), `donations/internal/EvidenceHoldingAreaIT.l2_...` |
| L3: the two photo directories could be one, or nested | `TeamSettings` refuses to start, in the server and the operator command, when `APV_TEAM_PHOTO_ROOT` and `APV_EVIDENCE_ROOT` are the same directory (written with a trailing slash, with `..`, or through a link) or one is inside the other | `team/internal/TeamSettingsTest` |

