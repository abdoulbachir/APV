# Milestone 2B backend: coverage of the donation acceptance scenarios

Which executable test covers each scenario of `contract/tests/donation-acceptance.md`, as of the commit that contains this file. A test method named `d4_7_...` covers scenario 4.7.

This is the backend's part only. **It is not a statement that milestone 2B is accepted.** Scenarios marked **B** in the list are repeated by the real frontend in a real browser in the joint integration; the scenarios that are only about what a screen says or does are the frontend's.

How the backend tests run: the whole application on a real port, real HTTP with one cookie jar per simulated browser, PostgreSQL 18 started by Testcontainers. After every test, every giving and review answer it received is checked against scenario 8.9 and validated against the contract's closed schemas (`DonationIntegration.everyDonationAnswerMatchesTheContract`).

Test classes are in `backend/src/test/java/org/apvgakasinay/donations/` unless a path is given.

## 1. Payment methods

| # | Status | Executable tests and notes |
|---|---|---|
| 1.1 | Covered. Browser repeat: joint integration | `PaymentMethodsIT.d1_1_...` |
| 1.2 | Covered. Browser repeat: joint integration | `PaymentMethodsIT.d1_2_...` |
| 1.3 | Covered | `PaymentMethodsIT.d1_3_d1_7_...` |
| 1.4 | Covered | `PaymentMethodsIT.d1_4_...`; closed-schema validation of every answer |
| 1.5 | Server part covered. Browser: joint integration | `PaymentMethodsIT.d1_5_...`: a `link` value that is not an `https` address without credentials cannot be published. How the page opens it is the frontend's |
| 1.6 | Browser only | The server returns the value as a string and never as HTML |
| 1.7 | Covered | `PaymentMethodsIT.d1_3_d1_7_...`, `d1_7_...`; `PaymentMethodOperatorIT.d1_10_aMethodIsCreated...` |
| 1.8 | Covered | `PaymentMethodOperatorIT.d1_8_...`, under production rules |
| 1.9 | Covered | `PaymentMethodOperatorIT.d1_9_...` |
| 1.10 | Covered | `PaymentMethodOperatorIT.d1_10_everyCommandIsAudited...`; `PaymentMethodsIT.d1_10_...` (no network route) |
| 1.11 | Covered | `PaymentMethodsIT.d1_11_...` |

## 2. Reporting a gift

| # | Status | Executable tests and notes |
|---|---|---|
| 2.1 | Covered. Browser repeat: joint integration | `ReportingIT.d2_1_...` |
| 2.2 | Covered | `ReportingIT.d2_2_...`, `FundIT.d10_6_d10_7_...` |
| 2.3 | Covered | `ReportingIT.d2_3_d2_19_...` |
| 2.4 | Covered | `ReportingIT.d2_4_...` |
| 2.5 | Covered | `ReportingIT.d2_5_...` |
| 2.6 | Covered | `ReportingIT.d2_6_...` |
| 2.7 | Covered | `ReportingIT.d2_7_d2_8_...` |
| 2.8 | Covered | `ReportingIT.d2_7_d2_8_...`, `d2_8_theDetailsOfAMethodDeactivated...` |
| 2.9 | Covered | `ReportingIT.d2_9_...` |
| 2.10 | Covered | `ReportingIT.d2_10_...`; not logged: `AuditAndPrivacyIT` |
| 2.11 | Covered | `ReportingIT.d2_11_...` |
| 2.12 | Covered | `ReportingIT.d2_12_...` |
| 2.13 | Covered | `ReportingIT.d2_13_d2_14_...` |
| 2.14 | Covered | `ReportingIT.d2_13_d2_14_...`. No operation of this milestone lets an account read a gift, its own included (milestone 3); what is asserted is that a guest gift is linked to no account whatever name or address it carries, and that review is refused to a donor |
| 2.15 | Covered. Browser repeat: joint integration | `ReportingIT.d2_15_...` |
| 2.16 | Covered | `ReportingIT.d2_16_...` |
| 2.17 | Covered, with 20 reports | `ReportingIT.d2_17_...`. Twenty, not one hundred: the site takes sixty reports an hour (12.3). Every public read is byte-identical before and after, with gifts reported and rejected |
| 2.18 | Covered | `ReportingIT.d2_18_...` |
| 2.19 | Covered | `ReportingIT.d2_3_d2_19_...` |

## 3. Private evidence

| # | Status | Executable tests and notes |
|---|---|---|
| 3.1 | Covered. Browser repeat: joint integration | `EvidenceIT.d3_1_d3_8_...` |
| 3.2 | Covered | `EvidenceIT.d3_2_d3_9_...` |
| 3.3 | Covered | `EvidenceIT.d3_3_d3_12_...`; `internal/EvidenceImagesTest.d3_3_...` (also a file cut off inside its header, from which nothing can be decoded, and one above 40 million pixels). A damaged file from which the decoder still yields a picture is accepted and stored re-encoded, as contract 4.3 now says: `internal/EvidenceImagesTest.d3_3_aDamagedFileTheDecoderStillYieldsAPictureFrom...` |
| 3.4 | Covered | `EvidenceIT.d3_4_...`: the 413 for a declared length arrives without one byte of the body having been sent; a stream that exceeds the limit is cut off there |
| 3.5 | Covered | `EvidenceIT.d3_5_...` |
| 3.6 | Covered | `EvidenceIT.d3_6_...` |
| 3.7 | Covered | `EvidenceIT.d3_7_...` |
| 3.8 | Covered | `EvidenceIT.d3_1_d3_8_...`; `internal/EvidenceImagesTest.d3_8_...` |
| 3.9 | Covered | `internal/EvidenceImagesTest.d3_9_...` (all eight orientations of a JPEG); `EvidenceIT.d3_2_d3_9_...`. An orientation stated inside a PNG is not applied (contract 4.3) |
| 3.10 | Covered | `internal/EvidenceImagesTest.d3_10_...` |
| 3.11 | Covered | `internal/EvidenceBudgetIT.d3_11_...`: both decoders are held by the test, as two pictures being decoded would hold them |
| 3.12 | Server part covered. Browser: joint integration | `EvidenceIT.d3_3_d3_12_...` |
| 3.13 | Covered | `EvidenceIT.d3_13_d8_10_...` |

## 4. Review: confirm, reject, reopen

| # | Status | Executable tests and notes |
|---|---|---|
| 4.1 | Covered. Browser repeat: joint integration | `ReviewIT.d4_1_...` |
| 4.2, 4.3 | Covered. Browser repeat: joint integration | `ReviewIT.d4_2_d4_3_...` |
| 4.4, 4.5 | Covered | `ReviewIT.d4_4_d4_5_...` |
| 4.6 | Covered | `ReviewIT.d4_6_d4_15_...` |
| 4.7 | Covered | `ReviewIT.d4_7_...` |
| 4.8 | Covered | `ReviewIT.d4_8_...` |
| 4.9 | Covered | `ReviewIT.d4_9_...` |
| 4.10, 4.11 | Covered | `ReviewIT.d4_10_d4_11_...` |
| 4.12, 4.13 | Covered. Browser repeat of 4.12: joint integration | `ReviewIT.d4_12_d4_13_...` |
| 4.14 | Covered | `ReviewIT.d4_14_...` |
| 4.15 | Covered | `ReviewIT.d4_6_d4_15_...` |
| 4.16 | Covered | `ReviewIT.d4_16_...` |
| 4.17 | Covered | `ReviewIT.d4_17_...` |
| 4.18 | Covered | `ReviewIT.d4_18_...` |
| 4.19 | Covered | `ReviewIT.d4_19_...`; degrading with retention: `RetentionIT.d4_19_...` |
| 4.20 | Browser only | What the confirm screen says |

## 5. Manual entry

| # | Status | Executable tests and notes |
|---|---|---|
| 5.1 | Covered | `ManualEntryIT.d5_1_aCashGift...`, `d5_1_theSameEntrySentTwice...`. The optional provider reference (contract 0.4.2): `d5_1_aManualEntryTakesAProviderReference...` (stored; duplicate against a confirmed report; duplicate in the other order), `d5_1_theReferenceOfAnEntryWithAFreeTextMethod...`, `d5_4_aReentryIsLinked...` |
| 5.2, 5.3 | Covered | `ManualEntryIT.d5_2_d5_3_...` |
| 5.4 | Covered | `ManualEntryIT.d5_4_d6_10_...` |
| 5.5 | Covered | `ManualEntryIT.d5_5_...` |
| 5.6 | Covered | `ManualEntryIT.d5_6_...` |

## 6. Corrections

| # | Status | Executable tests and notes |
|---|---|---|
| 6.1, 6.2 | Covered | `CorrectionsIT.d6_1_d6_2_...` |
| 6.3 | Covered | `CorrectionsIT.d6_3_...` |
| 6.4 | Covered | `CorrectionsIT.d6_4_d6_7_...` |
| 6.5 | Covered | `CorrectionsIT.d6_5_...` |
| 6.6 | Covered | `CorrectionsIT.d6_6_...` |
| 6.7 | Covered | `CorrectionsIT.d6_4_d6_7_...` |
| 6.8 | Covered | `CorrectionsIT.d6_8_...` |
| 6.9 | Covered | `CorrectionsIT.d6_9_...` |
| 6.10 | Covered | `ManualEntryIT.d5_4_d6_10_...` |
| 6.11 | Covered | `CorrectionsIT.d6_11_...` |
| 6.12 | Covered | `CorrectionsIT.d6_1_d6_2_...`, `d6_12_...` |

## 7. Tracking and what the donor is told

| # | Status | Executable tests and notes |
|---|---|---|
| 7.1 to 7.3 | Covered. Browser repeat of 7.1: joint integration | `TrackingIT.d7_1_d7_2_d7_3_...`; after a correction: `CorrectionsIT.d9_3_...` |
| 7.4 | Covered, except timing | `TrackingIT.d7_4_...`: the same status and body for a wrong code, a malformed one and an unknown reference. The same work is done for each (one keyed hash, one lookup by reference); a timing measurement over many runs, as for sign-in, is not made |
| 7.5 | Covered | `TrackingIT.d7_5_...` |
| 7.6 | Covered | `TrackingIT.d7_6_d7_8_...` |
| 7.7 | Browser only | The wording of the receipt |
| 7.8 | Covered | `TrackingIT.d7_6_d7_8_...`. That no access log holds the code follows from its being in a body: `AuditAndPrivacyIT` searches the whole console at TRACE |

## 8. Permissions, order of checks and headers

| # | Status | Executable tests and notes |
|---|---|---|
| 8.1 | Covered | `PermissionsAndOrderIT.d8_1_...`: all eleven review operations, as a donor and as an administrator, for an existing, an unknown and a malformed identifier, with identical answers |
| 8.2 | Covered | `PermissionsAndOrderIT.d8_2_...` |
| 8.3 | Covered | `PermissionsAndOrderIT.d8_3_d8_4_d8_5_...`; `identity/AuthorizationAndHeadersIT.a5_3_...` |
| 8.4, 8.5 | Covered | `PermissionsAndOrderIT.d8_3_d8_4_d8_5_...` |
| 8.6 | Covered | `PermissionsAndOrderIT.d8_6_...` |
| 8.7 | Covered | `PermissionsAndOrderIT.d8_7_d13_3_...` |
| 8.8 | Covered in one direction | `PermissionsAndOrderIT.d8_8_...`: a confirmation that begins while the disablement holds the account row waits, and is refused once it commits. The other direction (the confirmation first, the disablement waiting for it) is the same lock and is not separately staged |
| 8.9 | Covered | Applied to every answer of every donation test: `DonationIntegration.everyDonationAnswerMatchesTheContract` |
| 8.10 | Covered | `EvidenceIT.d3_13_d8_10_...` |

## 9. Rate limits and abuse

| # | Status | Executable tests and notes |
|---|---|---|
| 9.1 | Covered | `LimitsIT.d9_1_...` (reports, methods, uploads, staff reads and writes); `TrackingIT.d9_1_...` (status lookups) |
| 9.2 | Covered | `BrakesIT.d9_2_d9_8_...`, with the brake configured at three an hour. Exactly at the real bound, with 72 reports at the same moment: `ConnectionPoolIT.n1_reportsPastTheBoundOfTheHour...` (60 recorded, 12 answered 503, one audit record) |
| 9.3 | Covered | `BrakesIT.d9_3_...`, with the queue configured at five. Exact under simultaneous reports: `BrakesIT.d9_3_reportsArrivingAtTheSameMomentNeverTakeTheQueuePastItsBound` |
| 9.4 | Covered | `EvidenceIT.d9_4_...` |
| 9.5 | Covered | `LimitsIT.d9_5_...` |
| 9.6 | Covered, except timing | `LimitsIT.d9_6_...` |
| 9.7 | Covered | `LimitsIT.d9_7_...` |
| 9.8 | Covered | `BrakesIT.d9_2_d9_8_...`, `d9_3_...`, `EvidenceIT.d9_4_...`, `internal/EvidenceBudgetIT` |
| 9.9 | Server part covered | `PaymentMethodsIT.d1_1_...` asserts the unchanged content policy header. That the frontend loads no third-party script is the frontend's |

### Independent review of 2B (commit b79228f): the connection pool

Not scenarios of the acceptance list; regression tests for defect N1 and finding N3 of that review.

| Finding | Executable tests and notes |
|---|---|
| N1: a request waited for a second database connection while holding one, and as many such requests as the pool has connections froze the site for 30 seconds | `ConnectionPoolIT.n1_...` (five tests): more reports, status lookups and staff requests at the same moment than the pool has connections, the review's own reproduction (12 reports from two addresses), and reports past the hour's bound. Every request is answered with the contract's status within 10 seconds, a public page is read meanwhile, and the counters and refusal records are all there. `internal/OperationBoundaryTest`: work that needs its own transaction runs only when the operation's transaction has ended |
| N1, every path | `support/ConnectionNestingCheck` runs after **every** test of the build: a test fails if, while it ran, any thread asked for a connection while holding one. `ConnectionPoolIT.theCheckAppliedToEveryTest...` shows the check sees it. Two places are exempt by name, neither a request: the migration tool at start, and the operator's staff commands |
| The pool used up for any other reason | `ConnectionPoolIT.whenThePoolIsUsedUp...`: with every connection held, a public read, a giving read, a status lookup and a staff read each answer 503 `unavailable` with `Retry-After` after the two-second wait, and 200 again once connections are free |
| N3: the queue bound overshot under simultaneous reports | `BrakesIT.d9_3_reportsArrivingAtTheSameMoment...` |

### Re-check of 2B (commit b086765): three observations

Not scenarios of the acceptance list either. No answer, schema or contract text changed: 503 `unavailable` with `Retry-After` was already defined for every operation.

| Observation | Executable tests and notes |
|---|---|
| O1: with the pool exhausted, a public read carrying a session cookie waited twice (4 s) before its 503 | `ConnectionPoolIT.whenThePoolIsUsedUp...` now also sends public reads with a visitor's, a donor's and a staff member's session and requires every answer within one wait. `shared/ConnectionWaitTest`: after one wait in vain a request's later demands never reach the pool |
| O2: a connection lost under a request answered 500 with error lines | `donations.DatabaseLostIT.o2_...`: the database ends the connection of a public read, a report, a confirmation, a session lookup and a status lookup while each waits there; each answers 503 `unavailable`, logs one warning line, records nothing and succeeds when repeated. `o2_whatIsNotALostConnection...`: a cancelled statement still answers 500 with an error line. `shared/DatabaseUnavailableTest` and `shared/TransactionsTest`: which SQLSTATEs count, and a connection lost while committing does not |
| O3: the session clean-up logged an error with a stack trace on every run without a connection | `identity.SessionCleanupIT.o3_...`: one warning line for a run that fails, an expired session removed by a later run, and no timer of the session store's own |

### Independent check of that branch (commit 76a6477): findings P1 and P2

No answer, schema or contract text changed here either. The connection is lost at a chosen statement by `support/ConnectionCut`, a trigger that ends its own backend, which is the reviewer's own reproduction.

| Finding | Executable tests and notes |
|---|---|
| P1: a request that had committed its work, and then lost the database at the session write, answered 503 `unavailable` | `donations.RecordedWorkIT.p1_...`: a report, a confirmation and a rejection are answered 201 and 200, recorded once, with one warning line (`Session's last use not noted`); a refusal is still the refusal. `shared/TransactionsTest` and `shared/RequestWorkTest`: a commit of a request is noted, and what is not counted (a read-only transaction, a counter, the session store's own, a rollback). `identity/internal/WatchedSessionsTest`: which session writes may be left out and which may not |
| P1, the identity operations | `identity.SessionWriteLostIT.p1_...`: a sign-in, a staff password step, a password change, a second factor and an enrolment whose session write is lost answer 500, never 503, and neither the stored session nor the cookie changes. A sign-out that could not end the session answers 503, keeps the cookie and ends the session when sent again; a sign-out that ended it and lost the audit record after it answers 500 and withdraws the cookie. A new session that could not be stored issues no cookie |
| P1, every path | `support/WritesOutsideTransactions`, checked after **every** test of the build with `ConnectionNestingCheck`: a test fails if a request wrote to the database outside a transaction, where the rule could not see it |
| P2: an answer that stopped half-way, with an error line and a stack trace | `RecordedWorkIT.p2_aPublicPageReadWithASession...`: the page is answered whole (it used to announce the page's length and send an error's bytes). The sign-in that wrote its audit record after its answer had started no longer does: see S1 below |
| Note N3: a scheduled task that lost its connection logged no SQLSTATE | `shared/DatabaseUnavailableTest.aScheduledTaskSaysWhatFailed...` |

### Independent re-check of that correction (commit 9bbdd10): findings S1, Q1, Q2 and what was found with them

No answer, schema or contract text changed here either. Branch `fix/audit-before-session`.

| Finding | What changed | Executable tests |
|---|---|---|
| S1: when the audit record was lost after the work had committed, a second factor, an enrolment confirmation and a password change answered 500, yet the session was stored signed in, its cookie was sent, and there was no record | The record of a success is written **in the same transaction as what it describes**: the code's use and the completed pending sign-in, the activated factor, the changed password. If the record cannot be written, none of it is stored, the session was not touched yet, and the answer is 503 `unavailable`: nothing was done, and the same request sent again does all of it. The session is changed only after that transaction has committed, as the last thing the operation does. And whatever fails afterwards: a request answered as an unexpected failure (500 or 503) **stores no change of its session** and issues no cookie (`identity/internal/WatchedSessions`, `RequestWork.answersAsFailure`) | `identity.AuditBeforeSessionIT.s1_...` (the reviewer's reproduction for the second factor; a recovery code; the enrolment confirmation; the password change). `s1_aRequestThatFailsAfterItsSessionWasChangedStoresNoneOfTheChange`: a second factor accepted and recorded whose answer cannot be built (the database out of reach for the account view, staged by `support/NoConnectionFor`) answers 500 with no cookie and the pending session as it was. `WatchedSessionsTest.aRequestAnsweredAsAFailureStoresNoChangeOfItsSession`, `ApiExceptionHandlerTest.anUnexpectedFailureIsSaidSoBeforeItsAnswerIsWritten` |
| S1, sign-in: an error line stood in for a missing audit record | A sign-in changes no account; what its record describes is the session. The session, the pending sign-in of a staff account and the record of the success are written in **one transaction** (`WatchedSessions.withTheSession`; the framework's session store joins the transaction it is called in). If any of the three cannot be written, none is: 500, nobody signed in, cookie unchanged. Nothing is written after the answer has started, and the error line is gone with the gap it covered. Decision D1 of ADR 0002 holds as it was: a sign-in whose session was ended meanwhile is refused 403 and recorded as refused, never as a success | `AuditBeforeSessionIT.s1_aSignInWhoseRecord...`, `s1_aStaffPasswordStepWhoseRecord...`; `WatchedSessionsTest.whatIsHandedOverIsWrittenInTheTransactionThatStoresTheSession` and the two after it; `SignOutDuringSessionChangeIT` unchanged |
| S1, the same shape elsewhere in identity | Sign-up, setting a password with a credential, starting an enrolment and replacing the recovery codes wrote their record after their transaction too: an account, a spent credential, a stored secret or new codes could exist without a record. Their records are in their transactions now. So is the record of an enrolment window found closed at sign-in | `AuditBeforeSessionIT.anAccountIsNotCreatedWithoutItsRecord`, `aCredentialIsNotSpent...`, `anAuthenticatorSecretIsNotStored...`, `recoveryCodesAreNotReplaced...` |
| Half-applied sign-in: a sign-in failing at the pending sign-in answered 500 but stored a rotated, half-established session and sent its cookie | The pending sign-in is written in the session's transaction (above), so it cannot fail by itself; and a failed request stores no session change in any case | `AuditBeforeSessionIT.aSignInThatCannotOpenItsPendingSignInStoresNothingAndLeavesTheCookie` |
| Q1: the 201 of a recorded report could be cut short, because the session was looked up again after the answer had started | From the first time a request's session is written or ended, the session store answers from what the request already knows and does not write an unchanged session again (`WatchedSessions`). Two things asked the database after the first byte: the session filter when the request ends, and the web framework, which asks for the session after every request (a look-up when the session had been ended). With the sign-in's record moved, **no request asks for a database connection after its answer has started** | `support/AfterTheAnswerStarted`, checked after **every** test of the build with `ConnectionNestingCheck`: a test fails if a request asked for a connection after its answer was committed. `RecordedWorkIT.q1_...` and `AuditBeforeSessionIT.q1_...`: with no connection to be had from the first byte on, a report (201), a confirmation (200), a refusal (409), a public page, a registration (202), a sign-in (200), a 401 that ended its session and a sign-out (204) arrive whole. `WatchedSessionsTest.onceTheSessionWasWritten...` and the five after it |
| Q2: for a connection lost at the network, the stack trace was back | `RequestIdFilter.ofTheStream` took the database driver's input/output error for the client going away. An I/O error is the client's only when nothing of the database stands above it in the chain of causes | `RequestIdFilterTest.aDatabaseLostAtTheNetworkAfterTheAnswerHasStarted...`, `anInputOutputErrorIsTheClientsOnly...` |
| E1: an upload whose commit was lost on the way back answered 500 and deleted the file of a row that was stored | When the outcome of the commit is unknown the file is kept (`EvidenceService.attach`), so a stored row has its picture. If the row was not stored, the file belongs to nothing and the sweep below removes it | `donations/internal/EvidenceFilesIT.e1_...` (both outcomes) |
| E2: a deletion whose commit was lost on the way back left the file of a row marked deleted, and nothing removed it | The daily sweep of the evidence directory (`EvidenceSweep` since the section below; `DonationMaintenance.removeStrayFiles` when this row was written), run with the daily retention task (five minutes after start, then every 24 hours): every file of the evidence directory that was written more than one hour ago and belongs to no stored screenshot (no row has its key, or its row says deleted) is removed; partial files a stopped server left are removed the same way. It also repairs a deletion whose file could not be removed at the time | `EvidenceFilesIT.e2_aFileWhoseRowSaysDeletedIsRemovedByTheSweep` |

What the housekeeping repairs and what it does not: a **file without a stored screenshot** is removed within a day, never sooner than an hour after it was written. A **stored row without its file** is not repaired, because there is nothing to restore it from; it no longer arises from an upload (E1), and reading such a screenshot answers 404.

### Evidence sweep guard (re-check at 68fb901, "evidence sweep risk")

Branch `fix/evidence-sweep-guard`. No answer, schema or contract version changed; `contract/donation-lifecycle.md` gained text in 4.3, 13 and 14.1 that says what the daily task does.

| Point | What changed | Executable tests |
|---|---|---|
| 1. Own files only | `EvidenceStore.inventory` recognises a stored file, a partial file and the holding area by place and name together; everything else is counted and never touched; one warning line a run, without a name | `EvidenceFilesIT.p1_...`; `EvidenceStoreTest` |
| 2. A mass removal is refused | With no screenshot row at all, or more unknown files than `max(2, 10 % of the stored files)`, a run holds nothing and expires nothing from the holding area, logs one error with the number spared, and tries again at its next run. `operator evidence-sweep` lets one run pass after the exact number is typed | `EvidenceFilesIT.p2_...` (three tests); `EvidenceSweepOverrideIT` |
| 3. Held before removed | A file the database does not know is moved to `held/<day>/<key>` and deleted after 7 whole days; the next run puts it back if the database has come to know it; one move by hand does the same. A file whose row says deleted, and an old partial file, are deleted at once and never held, so the holding area keeps nothing past the retention period | `EvidenceFilesIT.p3_...` (five tests) |
| 4. A row still in flight | The upload registers its key with the storage service from before the file is written until its transaction has ended; the sweep skips those keys, and partial files being written | `EvidenceFilesIT.p4_...`: the task runs while the upload's commit is pending and the file looks two hours old |
| 5. Audit | One `donation.evidence_sweep` record for every run that removed, held, put back or spared a file: counts under fixed keys, outcome `refused` for a refused run, the operator's name and `override` for a run let pass | `EvidenceFilesIT.p5_...`, and the record asserted in the tests above |
| L1 of the re-check at 6342fa4: a holding area that is a link was written through | `media/StoredFiles` never moves, puts back or writes a file through a link; `media/GuardedSweep` refuses a run whose holding area, day directory or two-character directory in it is not a real directory (`holding_area_unsafe`: one error line, a refused audit record, no override). The share of 10 % is taken of every stored-looking file, the unknown ones included, as the README and `donation-lifecycle.md` 4.3 now say | `donations/internal/EvidenceHoldingAreaIT` (five tests, all failing on `87235c8`); `team/internal/TeamPhotoFilesIT.aHoldingAreaThatIsALinkHoldsNothing` |

#### What each operation writes after its first commit, and what is answered if that write is lost

This table replaces the one written for commit 9bbdd10, which was wrong in the rows for sign-in, the second factor, the enrolment confirmation and the password change, and in what it said of a report under a full pool.

"Lost" means the database could not be had for the write or the connection was lost during it. Before the first commit of a request, a lost database is answered 503 `unavailable` and nothing was done (an attempt may have been counted, as it is for every request whatever it is answered). Three things hold for every row:

- **A request answered 500 or 503 stores no change of its session and is sent no session cookie.** The stored session and the browser's cookie are what they were before the request, unless the request had already ended the session.
- **Nothing is asked of the database once an answer has started.** An answer is complete or not started.
- **The session's last use** is the one write whose loss changes no answer: it is left out, with one warning line.

| Operation | Its transaction, then what is written after it, in order | Answer if what comes after is lost |
|---|---|---|
| Any public read with a session cookie; `GET /api/giving/methods`; `POST /api/donations/status`; staff queue and detail; `GET /api/auth/csrf` with a session; `GET /api/auth/options`; `GET /api/me` | no transaction of their own that counts. After: the session's last use | the real answer, whole; one warning line |
| `POST /api/donations` (report) | one transaction: the gift, its history, the audit record, the idempotency record, the site's count. After: the session's last use | 201 with the receipt, whole; one warning line |
| `POST /api/donations/evidence` | the file is written first; then one transaction: the row, its history, the audit record. If it fails the file is removed; if the connection is lost during its commit the file is kept (E1). After: the session's last use | 204; one warning line |
| Staff read of a screenshot | after the gift was read: 1. the audit record that it was read, in a transaction of its own; 2. the session's last use | 1. 500, the picture is not sent; 2. the picture; one warning line |
| Staff writes: confirm, reject, reopen, manual entry, reversal, refund, listing, delete evidence | one transaction: state, ledger, history, audit record, idempotency record. After: the session's last use; for a deleted screenshot, its file (left to the daily sweep if it cannot be removed) | the real answer, 200 or 201, whole; one warning line |
| A donation operation refused by a rule (409, 403, 503 brake) | nothing committed. After: 1. the audit record of the refusal, where there is one; 2. the session's last use | 1. 503 `unavailable`; 2. the refusal; one warning line |
| `GET /api/auth/csrf`, first visit | nothing committed. After: the new session | 503 `unavailable`, no cookie |
| `POST /api/auth/register` | one transaction: the account and its password when the address is new, and **the audit record**. After: the session's last use | 202; one warning line |
| `POST /api/auth/login` | the account is read again under its lock, in a transaction that counts (a weaker hash is replaced there; an enrolment window found closed is closed there, with its record). After: **one transaction: the session (new identifier, new token, the identity), for staff the pending sign-in, and the audit record of the success** | 500. None of the three is stored: nobody is signed in, the stored session and the cookie are unchanged, no pending sign-in, no success in the audit log. The same browser signs in when it tries again |
| `POST /api/auth/logout` | nothing committed. After: 1. **the session's removal**; 2. the removal of a session that took over its identifier; 3. the audit record | 1. 503 `unavailable`: the session stands and the cookie is kept, so sending it again ends it. 2. and 3.: 500: the session is gone, the cookie is withdrawn, and for 3. the sign-out has no audit record |
| `POST /api/auth/change-password` | one transaction: the password, the security version, the account's other sessions, and **the audit record**. After: **the session** (new identifier, new token, the new security version) | 500. The password is changed and recorded. This session was not stored anew and no cookie was sent; it was issued for the account as it was before, so it is refused at its next request, and the person signs in with the new password |
| `POST /api/auth/set-password` | one transaction: the credential spent, the password, the activation, the account's sessions, and **the audit record**. After: the session's last use | 204; one warning line |
| `POST /api/auth/mfa/verify` | one transaction: the code used (an authenticator step or a recovery code), the pending sign-in completed, and **the audit record**. After: **the session** | 500. The code is used and the sign-in's second factor is recorded, but the session is not stored and no cookie is sent: the browser holds the pending session, whose sign-in is completed, so it is refused, and the person signs in again from the password. The audit log then holds a second-factor success whose session never existed |
| `POST /api/auth/mfa/enroll` | one transaction: the pending secret and **the audit record**. After: the session's last use | 200 with the secret; one warning line |
| `POST /api/auth/mfa/confirm` | one transaction: the factor activated, the recovery codes, the activation, the pending sign-in completed, and **the audit records**. After: **the session** | 500. The factor is active and recorded; the session is not stored, no cookie is sent and the recovery codes were not shown: the person signs in with the password and the authenticator and makes new codes |
| `POST /api/auth/mfa/recovery-codes` | one transaction: the authenticator code used, the codes replaced, and **the audit record**. After: the session's last use | 200 with the codes; one warning line |
| Any checked request whose session is found revoked or past its deadline | nothing committed. After: 1. **the session's removal**; 2. for a revoked one, the audit record | 1. 503 `unavailable`, the cookie is kept; 2. 500, the session is gone and its removal has no audit record |

When "its transaction" itself is lost, nothing of it is stored and the answer is 503 `unavailable`, as for any request that has recorded nothing; where the request had committed something before it (a session that was waiting for a second factor is ended before a sign-up, a sign-in or a set-password proceeds) it is 500. A connection lost **during a commit** is 500 everywhere, as before: what that transaction wrote is stored whole or not at all, and for the session's transaction no cookie is issued, so a session stored that way is known to nobody and expires.

**What the audit log can and cannot lack.** No account is created or changed, no code or credential used, no factor activated and no session established or elevated without its audit record: each is in the transaction of what it describes. Two things can still happen without their record, both of them a session being **ended**, both answered 500: a sign-out, and the removal of a session found revoked, when the database is lost between the removal and its record. The opposite also exists and is named in the table: a second factor, an enrolment confirmation or a password change that is recorded as a success, after which the session could not be stored and the request was answered 500.

## 10. The general fund on a real database

| # | Status | Executable tests and notes |
|---|---|---|
| 10.1, 10.2, 10.3, 10.5 | Covered | `ProductionProfileIT.d10_...` and `aFreshDatabaseHoldsNoFictionalDataOnlyTheSeededSettings`, on a database never marked disposable. 10.3 runs the migration's own guarded statement again |
| 10.4 | Covered | `FundIT.d10_4_...`; `fixtures/FixtureSafetyIT` |
| 10.6 | Covered | `FundIT.d10_6_d10_7_...` |
| 10.7 | Covered | `FundIT.d10_6_d10_7_...`, `ProductionProfileIT.d10_...`. The existing guard covers code and kind; migration V7 adds that the row is never deleted |

## 11. Audit and privacy

| # | Status | Executable tests and notes |
|---|---|---|
| 11.1 | Covered | `AuditAndPrivacyIT`: every event of a full journey is present and carries keys from the allowlist only; each area's test asserts its own events' fields |
| 11.2, 11.3 | Covered | `AuditAndPrivacyIT`: the console at TRACE, the audit log, and the tables that remember and count requests are searched for every private value of the journey |
| 11.4 | Covered | `EvidenceIT.d3_13_d8_10_...` |
| 11.5 | Covered | `ListingIT.d11_5_...` |
| 11.6 | Covered | `ListingIT.d11_6_...` |

## 12. Retention

| # | Status | Executable tests and notes |
|---|---|---|
| 12.1 | Covered | `RetentionIT.d12_1_d12_5_...` |
| 12.2, 12.3 | Covered | `RetentionIT.d12_2_d12_3_...` |
| 12.4 | Covered | `RetentionIT.d12_4_...` |
| 12.5 | Covered | `RetentionIT.d12_1_d12_5_...`, `d12_2_d12_3_...` |

## 13. Nothing accepted earlier changed

| # | Status | Executable tests and notes |
|---|---|---|
| 13.1 | Covered | The milestone 0 and 1 suites pass unchanged (`api/*IT`, `ledger/LedgerRulesIT`); with gifts in every state: `ReportingIT.d2_17_...` |
| 13.2 | Covered | The identity suite passes. Three of its tests were adjusted for what this milestone changes on purpose, and nothing else: `a5_2` now also accepts the fifteen declared donation routes; `a5_3` and the permission unit test expect `donations.confirm` for a super administrator (6.1); `RealDatabaseIT.a12_2` names the ledger together with the gift tables that now reference it, and adds those tables |
| 13.3 | Covered | `PermissionsAndOrderIT.d8_7_d13_3_...`; `identity/PrecedenceIT` unchanged |
| 13.4 | Covered | `api/DevProfileHttpIT`, `identity/DevProfileIdentityClockIT`, `fixtures/*IT` |
| 13.5 | CI | No file under `contract/` is changed by this milestone; `npm run validate` runs in the contract workflow |
