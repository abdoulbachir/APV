# ADR 0002: Identity, sessions and request security

- Status: accepted as the M1A design baseline on 2026-11-25, following independent acceptance at `b5ea149fb3e33380dd622ad734117a15051b4bfd` and the owner's approval of the seven policy decisions in `docs/decisions.md`. Implementation remains subject to the four compatibility probes below and M1B runtime acceptance.
- Date: 2026-11-24
- Scope: how sign-in, sessions, the second factor and request protection are built on the architecture approved in ADR 0001. It changes none of ADR 0001.

The rules themselves are in `contract/identity-and-security.md`. This record holds the technical choices, the compatibility evidence and the alternatives.

## Decision

| Concern | Choice |
|---|---|
| Framework | Spring Security, the version Spring Boot manages |
| Sessions | Spring Session JDBC on the existing PostgreSQL |
| Session schema | The tables Spring Session documents for PostgreSQL, created by a Flyway migration. Automatic schema initialization is switched off. |
| Password hashing | Argon2id through `Argon2PasswordEncoder`, wrapped in `DelegatingPasswordEncoder` so hashes can be upgraded |
| CSRF | Spring Security's CSRF protection with the token stored in the server-side session (its default `HttpSessionCsrfTokenRepository`), served to the page by `GET /api/auth/csrf`. Not the cookie-based variant. |
| Anonymous sessions | Created only by `GET /api/auth/csrf`, to hold the token; short-lived and rate-limited |
| Super administrator invariant | One guard row locked by every transaction that can change the set of usable super administrators, plus a commit-time constraint trigger as a backstop |
| Second factor | Spring Security's multi-factor support for the rules, with a small RFC 6238 verifier written on the JDK's `javax.crypto` |
| Secret encryption | AES-256-GCM from the JDK, key supplied by the environment |
| Rate limiting | A table in PostgreSQL, updated with `insert … on conflict do update` |
| Staff provisioning | An operator mode of the same application, run on the server |
| New modules | `identity` (accounts, credentials, sessions, second factor, operator commands) and `audit` (append-only events). Both were already named in ADR 0001. |

## Compatibility

No dependency version changes. Everything is what Spring Boot 4.1.3, already in use, manages.

| Component | Version | Evidence |
|---|---|---|
| Spring Boot | 4.1.3 | In use since milestone 0B |
| Spring Security | 7.1.3 | `spring-security.version` in the Spring Boot 4.1.3 dependency list |
| Spring Session | 4.1.2 | `spring-session.version` in the same list |
| Starters | `spring-boot-starter-security`, `spring-boot-starter-session-jdbc`, and their `-test` companions | Present in the same list |
| Bouncy Castle | 1.85, not managed by Spring Boot | Required by `Argon2PasswordEncoder`. `org.bouncycastle:bcprov-jdk18on:1.85`, the version Spring Security 7.1.3 is built against; verified by probe 4. |

Checked on 2026-11-24 in the official documentation:

- CSRF protection, the session-stored token repository (the default) and the cookie-based alternative: https://docs.spring.io/spring-security/reference/7.1/servlet/exploits/csrf.html
- Argon2 support and its Bouncy Castle requirement; `DelegatingPasswordEncoder`: https://docs.spring.io/spring-security/reference/7.1/features/authentication/password-storage.html
- Multi-factor support (`@EnableMultiFactorAuthentication`, factor authorities): https://docs.spring.io/spring-security/reference/7.1/servlet/authentication/mfa.html
- Spring Session JDBC tables for PostgreSQL: https://docs.spring.io/spring-session/reference/configuration/jdbc.html
- Session cookie customization and lookup of sessions by account: https://docs.spring.io/spring-session/reference/api.html
- Argon2id minimum parameters: https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html
- Password length rules (minimum 15 for a single factor, at least 64 allowed, no composition rules, no periodic change, blocklist): https://pages.nist.gov/800-63-4/sp800-63b.html
- Time-based one-time passwords: RFC 6238. `__Host-` cookie prefix: RFC 6265bis.

## Compatibility probes

The four points that were "not verified by running" have been run. The probes are executable tests in `backend/probes/`, a separate throwaway project on the same Spring Boot parent as the backend. Evidence: commit `a1b7f000a966e6c5dd69ff436500cd68e87b25c9`, [Backend checks run 45548617064](https://github.com/abdoulbachir/APV/actions/runs/45548617064), 59 probe tests, 0 failures, with PostgreSQL 18.7 started by Testcontainers. The accepted backend's 114 tests passed in the same run.

This is framework evidence, not runtime acceptance of identity: the probe application has in-memory accounts, its own paths, no rate limits, no audit and no migrations.

| # | Question | Result | How it was shown |
|---|---|---|---|
| 1 | Can a custom time-based-code factor take part in Spring Security's multi-factor model? | **Pass.** No fallback needed. | The password step grants the framework's `FACTOR_PASSWORD` authority, the custom code check grants `FACTOR_TOTP` (`FactorGrantedAuthority.fromFactor("TOTP")`), and `AuthorizationManagerFactories.multiFactor().when(isStaff).requireFactors(…)` makes "authenticated" mean both for staff and the password alone for donors. A password-only staff session is refused on every fully signed-in operation, by the framework's own authorization manager. |
| 2 | Per-role idle timeout, fixed absolute deadline, pending expiry, and refusal of expired sessions before cleanup, on Spring Session JDBC? | **Pass.** | Each `SPRING_SESSION` row carries its own `MAX_INACTIVE_INTERVAL` (1800 anonymous, 600 pending, 7200 donor, 1800 staff). An idle-expired row is refused while it is still in the table, with cleanup switched off. The absolute deadline is a session attribute checked by a filter before the CSRF check; activity moves the idle clock in the row and never the deadline. |
| 3 | Is the session-stored CSRF token replaced at every session transition? | **Pass.** | At password sign-in, second-factor verification, enrollment confirmation and password change: the session identifier and the token are both replaced; the old token on the new session, and any token with the old identifier, answer 403 `csrf_invalid`; a `GET` with the old identifier is 401; a fresh token works. A protected `POST` with a fresh anonymous token is 401, and sign-in with it works. |
| 4 | Which Bouncy Castle version, and does Argon2id behave as accepted? | **Pass.** `org.bouncycastle:bcprov-jdk18on:1.85`. | 1.85 is the version Spring Security 7.1.3 itself is built against (`gradle/libs.versions.toml` at tag 7.1.3). Hashes are `$argon2id$v=19$m=19456,t=2,p=1$…` with a 16-byte salt and 32-byte output; 128-code-point Unicode passwords are never cut; NFC is applied by the application, not the encoder; hashes upgrade when parameters rise. |

### What the implementation must take from the probes

- **Transitions are explicit.** The contract's sign-in, second-factor and password-change operations are JSON endpoints, not the framework's login filter, so the framework does not rotate anything by itself. One component must apply `ChangeSessionIdAuthenticationStrategy` and then `CsrfAuthenticationStrategy`, set the session's own idle timeout, and save the security context. The probe's `SessionTransitions` is that component in miniature.
- **The absolute deadline is ours.** Spring Session has only an idle timeout. The deadline is a session attribute enforced by a filter placed before the CSRF filter, which ends the session; from then on the request is handled as one with no session. That ordering is what gives 403 `csrf_invalid` on a `POST` and 401 on a `GET`, as the contract requires.
- **Idle expiry is exact.** Spring Session JDBC refuses a row whose idle time has passed when it loads it, independently of the cleanup job.
- **Sessions are found by account.** `findByPrincipalName` returns all sessions of an account, so deleting them on revocation works as the contract's first mechanism assumes. The principal name stored in the row must therefore be the stable account identifier, not something that can change.
- **Session content is serialized.** The authentication, including the factor authorities with their issue instants, is stored in the row with Java serialization and read back correctly. Classes stored there must stay serializable and compatible across deployments, or sessions must be discarded on upgrade.
- **The pending state needs no extra flag.** "Staff with the password factor and without the code factor" is the pending state; the framework's access-denied handling is where the contract's 401 `mfa_required` is produced instead of a 403.
- **Spring Session creates its tables in the probe.** The implementation creates the same tables in a Flyway migration and switches automatic initialization off.

### Argon2id timings

Median of nine single-threaded verifications after one warm-up.

| Parameters | CI runner (4 processors, 4 GiB heap) | Development machine (24 processors, 8 GiB heap) |
|---|---|---|
| 19 MiB, 2 iterations (the accepted floor) | 24 ms | 18 ms |
| 46 MiB, 1 iteration | 39 ms | 38 ms |
| 46 MiB, 2 iterations | 68 ms | 51 ms |
| 64 MiB, 3 iterations | 142 ms | 108 ms |

Limits of these numbers: both machines are faster than a small server is likely to be; a shared CI runner is noisy; the measurement is single-threaded, while the design allows four hashes at once; and it is the Java implementation in Bouncy Castle, not native code. The production value must be measured on the production machine. What the numbers do show is that the accepted floor is far below the 0.25 to 0.5 second target on this class of hardware, so production will most likely run well above the floor, and the memory for four simultaneous hashes (four times the chosen memory cost) must be budgeted when the server is sized.

### Still open after the probes

- The probes used single-instance, in-process state for accounts and for the "last accepted time step". The database versions of those (conditional updates) are implementation work and are covered by the acceptance matrix, not by these probes.
- Rate limiting, the origin and fetch-metadata check, the security-version check and the super administrator guard were not probed; none was listed as a framework risk.
- Bouncy Castle 1.85 is the version Spring Security 7.1.3 is built against. Newer releases exist (1.85.2, 1.86, 1.87). I did not review their release notes or advisories; that review belongs with the dependency pin in the implementation.
- Java-serialized session attributes are a compatibility commitment across upgrades.

The API contract does not depend on any of these.

## Implementation notes (milestone 1B, phase 2)

What the production implementation does where the contract left room, and what it found.

- **Nothing from the probes is reused.** The probe project stays in `backend/probes`, with its own build; the production classpath has none of its classes. Accounts, replay protection and counters are PostgreSQL tables.
- **Bouncy Castle is pinned to `bcprov-jdk18on` 1.85**, the version Spring Security 7.1.3 is built and tested against. Reviewed before pinning: the Bouncy Castle release notes for 1.85 and the advisories published for `bcprov` in the GitHub advisory database. Every published advisory is fixed in 1.85 or earlier; none is open against 1.85 at the time of writing. Only Argon2 is used from it. To be re-checked at each dependency update.
- **Where each rate limit is counted: the exact precedence.** Step 5 counts the limits keyed by client address, because the address is all that is known before the session and the body are looked at: sign-in (30 in 15 minutes), sign-up, one-time credential, token and options, and the requests to the two operations of a signed-in session that check a password (see the next point). A request refused at steps 1 to 4 counts toward nothing. A request refused at step 6 or 7 has counted toward its address limit and nothing else. The limits keyed by what the body names cannot be evaluated at step 5, since the body is validated at step 7: the email-and-address pair and the per-account password counter, and the per-account second-factor counter, are counted at the start of step 8, each immediately before its secret is checked and never after, and a request over one of them is answered 429 there. So "429 comes from step 5" is true for address limits only; a 429 for an account or a pair is produced inside the operation, after state and validation. The password or code is in no case checked once a counter has refused.
- **A wrong code at enrollment confirmation counts among the five** of the pending session, like a wrong code at verification. Section 11 of the contract names both steps; section 6 only words it for verification.
- **A session is bound to the identifier it was issued under.** Spring Session writes the identifier of a session back when a request ends. A slow request that began before a rotation could in principle restore the old identifier. Each privileged session therefore stores the identifier it was created with, and a session whose current identifier differs is ended at the state check. Found by reasoning about the concurrent confirmation scenario (6.5), not by a failing test.
- **Who won a simultaneous enrollment confirmation is recorded, not inferred.** The row of the activated factor keeps a hash of the pending session identifier that activated it. A losing request on the same session is answered 409 `already_signed_in`; one on another pending session of the account is answered 401 `mfa_code_invalid`.
- **Database connections.** Password hashing takes about 50 ms and four may run at once. No request holds a database connection while it hashes, and counters and audit records are written outside the main transaction, so a flood of sign-ins cannot exhaust the connection pool.
- **Two keys, not three.** `APV_MFA_ENCRYPTION_KEY` encrypts authenticator secrets. `APV_HASH_KEY` is the root of two derived keys (HMAC with a fixed label each): one for recovery-code hashes, one for rate-limit and audit key hashes. The contract speaks of server-side keys without fixing their number.
- **The disposable marker is a schema**, `apv_disposable_database`, rather than a row: a row would have to live in a table created by a migration, and the rule is that no migration and no application code can produce the marker.
- **The built-in password blocklist is small** (the most common passwords and site-specific ones). A full breached-password list is supplied as a local file through `APV_PASSWORD_BLOCKLIST_PATH`; nothing is fetched from the network.
- **Argon2id cost** is the OWASP minimum (19 MiB, 2 iterations, 1 lane) by default and can only be raised. Calibrating it on the production machine is a deployment task.
- **The framework error page** (`/error`) is not a route of the API: requested directly it answers 404.
- **An encoded percent sign in a path** is let through the HTTP firewall so that a malformed case code keeps answering 404 as accepted in milestone 0B. All other firewall rules are the defaults.

Not done in this phase, on purpose: any email; any staff administration over HTTP.

## Corrective review of the implementation (milestone 1B)

Changes made after the coordinator's source review of `f36ca68`, and the questions the contract leaves open.

- **The five wrong codes of a pending sign-in are counted in PostgreSQL** (`pending_sign_in`, migration V4), not in a session attribute. Every request that checks a code of a pending sign-in locks its row first, so wrong codes are counted exactly on any number of instances, a correct code is never accepted after the fifth wrong one, and a second request of a sign-in that was just completed is answered 409. The request filter also treats a pending session whose row says exhausted or expired as no session.
- **A replaced session identifier cannot come back.** Spring Session writes a session's identifier at the end of each request; a request that began before a rotation would write the old one back. A trigger on `spring_session` records each replaced identifier and discards, whole, any later write that tries to restore one. The identifier binding added earlier stays as a second line.
- **Lock order, everywhere:** pending sign-in, then the guard, then the account. Operator changes take the guard and the account and never a pending row.
- **Every operation that grants or writes re-reads the account under a row lock** and compares its security version with the one the request started from; where a password was verified first, also that the stored hash is still the one verified. This covers sign-in (including the upgrade of an old hash and the closing of an enrollment window, which are now conditional and inside that transaction), password change, verification, enrollment, confirmation and recovery-code regeneration. Hashing still happens outside any transaction. In regeneration the authenticator code is consumed and the codes are replaced in one transaction.
- **A sign-in that fails still ends a pending sign-in**, as sign-up and set-password already did: once the request is valid the operation proceeds as from anonymous. A request refused earlier (address limit at step 5, validation at step 7) did not proceed and leaves the pending sign-in alone.
- **One password counter per account**, keyed by the normalized address in sign-in, password change and recovery-code regeneration alike, so the three draw on one budget and an address with no account has a counter like any other.
- **Cooldown transitions are serialized per key** with a transaction-level advisory lock taken before the marker is read, so requests arriving together at the boundary start exactly one cooldown.
- **Hashes run on a pool of at most four ordinary threads, not on the request's thread.** Found by the HTTP saturation test. Requests run on virtual threads; a hash computed on one holds a carrier thread until it finishes, and with every carrier hashing nothing else in the server ran, including the timeout of requests waiting for a slot: forty simultaneous sign-ins were all served, the last after twenty seconds, none answered 503. Now the request thread waits while a pool thread hashes, the rest of the server keeps running, and the wait is also checked against the clock. Measured after the change: 4 checked, 36 answered 503 with `Retry-After: 5`, peak of 4 simultaneous hashes, 2.6 seconds in all.
- **Response objects that carry a secret do not print it.** Found by the log inspection: at DEBUG the web framework logs the object it is about to write, and the records for the enrollment secret and the recovery codes printed their fields. Their text form is now fixed. Production logs at INFO, where this line is not written at all.
- **Hashing limits are bounds, not defaults:** start-up is refused above four simultaneous hashes or a wait above two seconds, in every profile.

### Final targeted corrections (owner decisions of 2026-11-25)

- **A comprehensive local breached-password list is mandatory outside dev and test.** The server and the operator command refuse to start when it is missing, unreadable or unsuitable. The list is a file of sorted SHA-1 hashes searched on disk, with a manifest carrying its size and SHA-256; "unsuitable" is defined in `docs/backend-password-blocklist.md`, including a fixed minimum of 100,000,000 entries that configuration cannot lower. The earlier optional plain-text extra list is gone: one setting, one format. The selected source is Have I Been Pwned's Pwned Passwords. No breach data is in the repository.
- **No session identifier is logged, retired ones included, at any level.** The identifier that the log inspection had found at DEBUG came from Spring Security's session fixation strategy ("Changed session id from ..."). Looking further, at TRACE the embedded server prints raw requests and cookies, and the SQL parameter logger and the database driver print bound values, which include session identifiers and password hashes. A filter installed with the logging system drops those loggers below INFO whatever their configured level and replaces identifier shapes and Argon2 hashes in every other message. The log inspection now runs at TRACE with no exemption.
- **The client-address budget for password change and recovery-code regeneration is confirmed** as implemented: 30 requests in 15 minutes, shared by the two operations, separate from sign-in, counted at step 5.

Questions 1 and 5 below are thereby decided. Questions 2 to 4 remain open as wording and retention questions.

### Corrections after the first real-browser run (2026-11-25)

The joint acceptance run (`docs/m1b-acceptance-evidence.md` on the integration branch) found four backend defects. None changes a schema, an error code, the order of checks or an approved decision.

- **A token that cannot be unmasked is a wrong token.** Spring Security masks the session's token differently at every read and unmasks what the client sends. A value of the right length and alphabet with wrong content usually unmasks to bytes that are not text, and the framework's handler then throws, which was answered 500 with no body. The application's handler (`CsrfTokenHandler`) delegates to the framework's and turns any such failure into "no token", which the CSRF filter refuses with 403 `csrf_invalid` like every other wrong token.
- **A session's token is stored when the session changes, not when it is first read.** The framework's strategy removed the old token at sign-in and left the new one to be created by the first request that asked. Two requests asking at once both created and stored one; the second insert failed and was answered 500. `Sessions.establish` now creates and stores the new token together with the new identifier and state, so every session that exists has its token, and concurrent readers only read. Considered and rejected: making the session store's attribute insert tolerate a conflict. It would hide the failure and, for every attribute, let two simultaneous session changes mix silently.
- **Exceptions are redacted like messages.** The log filter searched the message of a log line and not the exception attached to it; a database error quotes the row it failed on, and printed a session row's key. The message of the exception, of every cause and of every suppressed exception is now searched, and when anything is replaced the stack trace is printed from a redacted copy that keeps the original frames and names the original class.
- **Identity has its own clock, and it is the real time in every profile.** The development fixture loader pins the application clock so public responses are repeatable; identity shared it, so real authenticator codes were refused, rate-limit windows never ended and session deadlines were in the past. `IdentityClock` cannot be pinned by anything in the application. The automated tests move it by supplying a time source as a bean, which the application never defines (asserted in the dev-profile test). `AppClock` remains for the public read responses only.
- **Optional `APV_PASSWORD_BLOCKLIST_SHA256`** (reviewer's recommendation, adopted): the digest recorded at build time, checked against the manifest by the server and the operator command, so replacing the list together with its manifest is refused. Optional so that an existing configuration keeps working; recommended in production.

### Corrections after the independent review of bfb1abb (2026-11-25)

The independent runtime review found six new defects, all failing closed. Five are corrected; one is accepted as a known limitation. None changes a schema, an error code, the order of checks or an approved decision.

- **D2. A request refused at the token check leaves nothing behind.** Spring Security's CSRF filter, asked to check a request that has no stored token, first creates one, and with it a session, a row and a cookie; only then does it refuse. A `POST` with no session was therefore a free, unthrottled way to fill the session table (the rate limit is step 5, after the token check). `BeforeCsrfFilter` now gives step 4's own answer, 403 `csrf_invalid`, when a request that changes something has no session or its session holds no token. Reading the stored token never creates a session. The order of checks is unchanged: the same request got the same answer before, it just no longer gets a session with it. Section 4.1 of the contract is now true as written: the token endpoint is the only way to an anonymous session.
- **D1. A sign-in whose session was ended while it ran is refused, and not recorded as a success.** Verifying a password takes tens of milliseconds; a sign-out sent at the same moment on the same anonymous session deletes the session row first. The sign-in then changed a session that no longer existed, the session store failed when it wrote the attributes, the answer was 500, and the audit log already said "success". Now the sign-in stores its session before it answers or records anything (`Sessions.storeNow`: it sends the headers of the 200 answer, which is what makes the session store write). When the row is gone the request is refused **403 `csrf_invalid`**: exactly what it would have been answered had it arrived just after the sign-out, since the token it sent belonged to a session that no longer exists. The frontend already handles that answer everywhere. No cookie is issued, nobody is signed in, and the audit log records `session.sign_in` as `refused` with `reason: session_ended`. Rejected: answering 401 `invalid_credentials` (the credentials were right) and re-creating the session (the sign-out was answered 204, so nobody may be left signed in).
  - The other order of the same race is closed too. A sign-out that read the session before a sign-in replaced its identifier used to end "the session with the old identifier", which by then was nothing, and the person stayed signed in after a 204. Every replaced identifier is recorded with its session since migration V4, so sign-out now also ends the session that used to have the identifier it holds (`SessionStore.endSuccessorOf`).
  - Not changed: the second factor and the password change racing a sign-out. The review saw no error there. If the sign-out deletes the row first they would fail the same way as sign-in did, closed, with a 500; `storeNow` is written for answers that are 200 with a body and is used by sign-in only.
- **D5. TRUNCATE is refused on a real database.** Append-only and never-deleted rules were row triggers, and row triggers do not fire on TRUNCATE: one statement emptied the audit log. Migration `V5` adds a statement-level trigger to every table whose protection is a row trigger: `audit_event`, `ledger_entry`, `ledger_platform_total`, `identity_guard`, `account`, `account_totp`, `spring_session_retired`. TRUNCATE stays possible only on a disposable database (marked when created, operator command never used), which is what the fixture loader and the tests reset with; adding the marker to a real database later changes nothing. A statement that reaches a protected table through `CASCADE` is refused as a whole. Limit: the application's role owns the tables, and an owner can drop a trigger. This stops the statement, not a determined owner; running the application under a role that does not own the schema is a deployment decision for later.
- **D4. Under `/api`, never HTML and never the framework's error body.**
  - The embedded server refuses some paths before the application sees them (an encoded slash, an encoded null) and answered with its own HTML page. Its error page is now `ApiErrorReportValve`, which writes the contract's envelope. The framework's error page and its `/error` route are switched off, so there is one place such an answer comes from.
  - What the security firewall refuses (a semicolon, a doubled slash, a traversal sequence) is answered by a `RequestRejectedHandler`. Both are **400 `validation_error`**, the only 400 code the contract has, with no `fields`. The status is what it was; only the body changed.
  - An exception raised inside a filter (the security filters, the session store) never reaches the controller advice. The outermost filter, `RequestIdFilter`, now logs it and answers the generic 500 `internal_error` with the request identifier.
  - TRACE was answered by the server itself with an empty 405 and an `Allow` line naming methods the API does not have. The server now passes TRACE on, and the firewall no longer judges methods, so step 1 of the request order answers every method there is: 405 `method_not_allowed` with the path's real `Allow`, or 404. Nothing serves TRACE and nothing is echoed.
  - `X-Forwarded-For` holding no entry (`,`) from the trusted proxy address was an out-of-bounds read, answered 500. It is now treated like any other header with no believable entry: the address is the connection's.
- **D6. Hexadecimal byte literals are redacted.** When a write of session attributes fails, the database driver quotes the statement with its values, and a stored attribute is printed as `'\x…'::bytea`: a serialized identifier or CSRF token that no text pattern recognises. In the review these all belonged to writes that were rolled back, so none was ever valid; that was luck of the transaction, not the filter's doing. The filter now replaces such literals whole, and any other `\x` followed by eight bytes or more, with `[redacted-bytes]`, in messages and in exception text.
- **D3, accepted as a known limitation (owner decision).** Contract 6.2 says that on a password change the current session "continues under a new identifier". When another request of the same session is in flight during the change, the change is answered 204 and the continuing session is sometimes gone afterwards (3 of 60 rounds in the review with six `GET /me` in flight). The password is changed, the old identifier is never valid again and no session row is left behind. This is the bound-identifier protection doing its work: a request that started before the rotation writes the old identifier back, the session no longer matches the identifier it is bound to, and it is ended at the next request. The cost is that the person signs in again with the new password. Nothing is changed for it in this milestone.
- **D7 (informational).** Scenario 13.6 says that marking a database disposable after the operator command has run is "refused by the database". PostgreSQL accepts the `create schema`; what holds is that the flag cannot be unset and that the marker then opens nothing: no fixture, no development account, and since V5 no TRUNCATE. The wording of the scenario is the owner's.

### Correction after the independent re-check of 1d5a766 (2026-11-25)

The re-check confirmed D1, D2, D4, D5 and D6 and found one new defect, low severity.

- **R1. A sign-out ends the session it was sent for, whatever identifier that session has by then.** A sign-out that read its session just before a password change finished answered 204 while the person stayed signed in under the identifier the password change issued (25 of 210 rounds in the re-check). The correction of D1 had closed this order for sign-in only, and only by accident of where it looked: sign-out took the identifier from the session the request still held when the operation ran. A password change also raises the security version, so step 6 had already dropped that session from the request (and recorded `session.revoked`); the operation then found no session, looked for no successor, and answered 204.
  - Sign-out now names the session by the identifier the request **arrived with**, which no earlier step can take away (first read from the cookie, which was the defect R2 below; now the identifier of the session the request resolved), and ends both the session stored under it and the session that used to have it (`spring_session_retired`, migration V4). The order of checks, the answers and the contract are unchanged; step 6 still ends nothing but the request's own view.
  - Step 6 itself does not end a successor, on purpose: any other request of the same session that is in flight during a password change is also seen as revoked there, and ending the successor for those would sign the person out after every password change that overlaps a page load (compare D3).
  - **The second factor did not have the gap.** Verifying a code and confirming an enrollment replace the identifier but do not raise the security version, and step 6 keeps a pending session whose sign-in was completed by another request, so the sign-out still held its session and already ended the successor through the D1 correction. The tests cover all three orders so that it stays so.
  - In this order the audit log holds `session.revoked` for the sign-out request and no `session.sign_out`, because by the time the operation runs the request carries no identity to attribute it to. Nothing is lost for an investigation: the password change and the revocation are both recorded with the same account.
  - `SignOutDuringSessionChangeIT` makes the order on purpose: a filter that exists only in the test holds the sign-out after it has read its session, the change runs as a real request, and the sign-out is released.

### Corrections after the third independent round at 7aa1679 (2026-11-25)

R1 was confirmed corrected. Its correction introduced R2; R3 is older.

- **R2. Sign-out acts on the session the request resolved, never on cookie text.** The R1 correction named the session by `getRequestedSessionId()`. That is the first value of the session cookie in the `Cookie` header, whether or not it named a session; the session the request actually gets, and whose token step 4 checks, is the first value that names a live one. With two values, a replaced identifier of someone else's session followed by the caller's own, the caller passed the token check with their own token and the sign-out ended the other person's session through its retired identifier. A forced sign-out, no access; possible for an anonymous caller.
  - The first filter that looks at the session (`BeforeCsrfFilter`, before the absolute-deadline check and before step 4) now notes the identifier of the stored session the request resolved (`Sessions.rememberArrival`). Sign-out ends that session and its successor, and nothing else. It still does so when step 6 has dropped the session from the request, so R1 stays corrected.
  - **Audit of the same mistake.** `getRequestedSessionId()` was used in two places and nowhere else; no identity code reads the `Cookie` header or `getCookies()` itself. The second place was `Sessions.storeNow` (the D1 correction), which asked whether the row of "the identifier the request arrived with" still existed. With a second cookie value naming some other live session it would have asked about the wrong row and answered 500 where 403 `csrf_invalid` is meant; it could not affect the other session. It uses the noted identifier now.
  - **A request with more than one session cookie is not refused.** Decision and reasons: it would be a new refusal the contract does not describe, placed before step 1 and applied to public reads that never use a session; a stray cookie of the same name from another path on a development host would break the whole site for that browser; and in production the cookie has the `__Host-` prefix, so a browser cannot hold two. What made two values dangerous was acting on a value that was not the resolved session, and that is gone. Which session such a request resolves is unchanged: the first value that names a live session, and the token must be that session's.
- **R3. A session cookie that is not an identifier is no cookie.** Session identifiers are random UUIDs. A cookie that decoded to anything else was still looked up, and a value with a null byte is one the database refuses to compare: 500 on every path, with a stack trace per request. `SessionCookieResolver` wraps the cookie resolver and drops every value that is not a lower-case UUID before any lookup.
- Tests: `ThirdRoundFindingsIT` (both cookie orders, an anonymous and a signed-in caller, the victim's live identifier with the caller's token, a retired identifier alone; malformed cookies on public reads, identity reads and a `POST`, with nothing logged as an error) and `SessionCookieResolverTest`.

Questions for the contract, reported and not decided here:

1. **Section 7.1 says password change and recovery-code regeneration draw on "client address"; section 7.2 defines no limit for that counter.** Implemented as its own counter, 30 requests in 15 minutes per client address, counted at step 5 and separate from the sign-in counter. The number and whether it should instead share the sign-in counter need confirming.
2. **Section 4.3 puts "rate limits" at step 5, but the pair and account counters need the validated body** (step 7) and, for the signed-in operations, the session (step 6). They are counted at the start of step 8. If the contract means something else, it has to say what a body-keyed limit is keyed on before the body is read.
3. **"A pending session that calls sign-in, sign-up or set-password is discarded first"** does not say whether "first" is before validation. Implemented as: discarded when the operation proceeds, that is after step 7.
4. **Retention of one-time credentials** (used, cancelled, expired) is not stated. They are kept.
5. **The built-in password blocklist is a small starter list.** The contract's breached-password rule needs a real list, supplied as a local file through `APV_PASSWORD_BLOCKLIST_PATH`. Which list, and whether production should refuse to start without one, is an owner decision.

### Where the audit record of a success is written (2026-11-28, after milestone 2B)

Two statements above are changed by this, and nothing else in this document: "counters and audit records are written outside the main transaction" (implementation notes), and, in D1, "the sign-in stores its session before it answers or records anything".

- **A1. The record of a success is written in the transaction of what it describes.** Written after it, the record could be lost with the work already committed: the request answered 500, and the error answer then stored the session the operation had changed in memory. A staff member was signed in, told it had failed, and the audit log held nothing. Now a sign-up, a password change, a set-password, a second factor, an enrolment and its confirmation and new recovery codes write their record inside their transaction, on the same connection, so the rule "no request holds two connections" is untouched. If the record cannot be written, nothing of the operation is stored. Counters, and the records of refusals and failures, stay outside, kept whatever becomes of the request.
- **A2. The session is changed last.** Only after that transaction has committed, and nothing follows it but the session's own write. A request that is answered as an unexpected failure stores no change of its session at all and is sent no cookie.
- **A3. A sign-in's session and its record are one transaction.** A sign-in changes no account; its record describes the session. The session, the pending sign-in of a staff account and the record of the success are written together: the session store joins the transaction it is called in (by default it opens one of its own for every write), and that is the only place it is called inside one. D1 holds as it was decided: when the session was ended meanwhile, that transaction fails, nothing of it is stored, the request is refused 403 `csrf_invalid` and recorded as `refused`. Rejected: writing the record first (D1 exists because the log once said "success" for a sign-in that did not happen), and writing it after the answer has started with a log line in its place when it fails (a session without its record).
- **A4. What is left.** A session being ended, by a sign-out or because it was found revoked, is removed first and recorded after, as before: lost between the two, the request answers 500 with the session gone and no record. Sign-out was left as accepted. And a second factor, an enrolment confirmation or a password change can be recorded as a success and then fail to store its session: 500, nobody signed in by it.

## Alternatives considered

| Alternative | Why not |
|---|---|
| JWT in browser storage | Readable by any injected script, hard to revoke. Rejected in the assignment and in ADR 0001. |
| CSRF token in a script-readable cookie (double submit, `csrf.spa()`) | First proposed, then dropped after review. A cookie-held token is not bound to the session: anything able to set a cookie for the site could supply its own pair. The session-bound token costs one short-lived session row per visitor who opens a form, which is bounded by expiry and rate limits. |
| A commit-time trigger alone for the last super administrator | Two transactions removing different administrators each see the other still present. A shared lock taken first is required. |
| Serializable isolation with retries for those writes | Correct, but every such write path would need retry logic. One guard row is simpler and these writes are rare. |
| NFKC password normalization | Makes visibly different characters equal. NFC is what the cited NIST revision asks for stability across devices. |
| A roles-and-permissions schema | Three fixed roles and one flag do not need it. The API exposes `role` and `permissions`, so it can be introduced later without a contract change. |
| An external identity provider | Not required, adds an account and a dependency for a site run by one person. |
| SMS or email codes as second factor | SMS is weak and costs money; the site sends no email yet. |
| Passkeys | Stronger than time-based codes, and worth revisiting. More frontend work and recovery design than milestone 1 allows. |
| A library for time-based codes | The algorithm is about thirty lines on the JDK and has published test vectors; a dependency would add more risk than it removes. |
| Redis for sessions or rate limits | PostgreSQL is enough at this size. ADR 0001 excludes it without a measured need. |
| bcrypt | Supported, but OWASP recommends Argon2id first, and bcrypt silently ignores input past 72 bytes, which conflicts with "never cut a password". |

## Consequences

- Every authenticated request costs one extra primary-key read of the account, which is what makes revocation immediate.
- Password hashing is deliberately slow and memory-hungry; concurrency is capped and sign-in is rate-limited.
- The key that encrypts authenticator secrets, and the keys for hashing recovery codes and rate-limit counters, are new secrets to manage and back up separately from the database. Losing the encryption key means every staff member must enroll again.
- Until the site can send email, password recovery and staff activation depend on the owner, and public sign-up is proposed to stay closed in production.
- Every visitor who opens a form that posts gets a short-lived session row. Expiry, cleanup and the rate limit on the token endpoint bound this.
- All changes to who the super administrators are run one at a time. They are rare, so this costs nothing in practice.
