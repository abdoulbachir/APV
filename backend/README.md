# APV-GAKASINAY backend

The public read API of contract version 0.2.0 (`contract/openapi.yaml`): seven `GET` endpoints backed by PostgreSQL.

There is no sign-in, no donation reporting, no payment handling, no upload and no administration here. Those are later milestones.

## What you need

| Tool | Version | Used for |
|---|---|---|
| Java (JDK) | 21 | Building and running. `backend/.java-version` pins it for CI. |
| Docker with Compose | any recent | Local PostgreSQL, and the integration tests |
| Node | 24 | Generate development/test fixtures and run contract checks; not needed for a production backend build |

Maven is not needed: `./mvnw` downloads the pinned Maven 3.9.16.

## Commands

Run the `docker compose` commands from the repository root and the `./mvnw` commands from `backend/`.

| Task | Command |
|---|---|
| Prepare local settings (once) | `cp .env.example .env` |
| Start PostgreSQL | `docker compose up -d` |
| Start the backend with sample data | `node ../contract/tools/generate-dataset.mjs && (set -a; . ../.env; set +a; ./mvnw spring-boot:run -Dspring-boot.run.profiles=dev)` |
| Run unit tests (no database, no Docker) | `./mvnw test` |
| Run everything, including PostgreSQL integration tests | `node ../contract/tools/generate-dataset.mjs && ./mvnw verify` |
| Run the contract checks | `cd ../contract && npm ci && npm run validate` |
| Look inside the database | `docker compose exec postgres psql -U apv apv` |
| Stop PostgreSQL, keep the data | `docker compose down` |
| Reset the development data | Restart the backend in the `dev` profile: it reloads the fictional dataset. Deleting the volume is rarely needed; read [Deleting the development database](#deleting-the-development-database) first. |
| Run an operator command (real database) | `java -jar target/apv-backend-0.1.0-SNAPSHOT.jar operator <command>`; see [Accounts and sign-in](#accounts-and-sign-in) |

Database migrations run by themselves when the backend starts (Flyway). There is no separate migration command. The application never drops or wipes a schema.

### Sample data

> **The `dev` profile is destructive.** Every time the backend starts in the `dev` profile it **deletes everything in the database** it is connected to and loads a fictional dataset. Use it only with the local development database from `compose.yaml`.

Generate the fixtures before starting the development backend or running integration tests. The generator uses only Node's standard library, and CI runs it automatically. The generated datasets are intentionally absent from a clean checkout and from the packaged backend. By default the development profile loads the full shared dataset, `contract/fixtures/dataset.json`: 200 current cases, two completed, two drafts, the general fund and 292 ledger entries, all fictional. Set `APV_FIXTURES_PATH` to load another file of the same format, for example `../contract/fixtures/example.json` for the small one. The clock of the public read responses is pinned to the instant written in the loaded file (2026-11-24 12:00 UTC for both), so those responses are repeatable. Only that clock is pinned: sign-in, authenticator codes, sessions and rate limits always run on the real time.

Three things stand between the loader and a database that matters:

1. **It does not exist outside development.** The loader is only created in the `dev` and `test` profiles. Without them there is no code path that loads a fixture, and a profile named `prod` or `production` refuses to start together with `dev` or `test`.
2. **Local databases only.** It refuses a database that is not on this machine (`localhost`, `127.0.0.1`, `[::1]`). A container host name can be allowed explicitly with `apv.fixtures.allowed-hosts`.
3. **Never over real data.** The database records whether its content came from a fixture. The loader replaces an empty database or fixture data, and refuses when the database holds cases that did not come from a fixture.
4. **Only a database marked disposable.** Since milestone 1B the loader and the development accounts need a marker that only the creation of a development or test database writes: the schema `apv_disposable_database`, created by `backend/dev/initdb/01-disposable-database.sql` when the Compose database is first created, and by the test setup. The application and the migrations never create it. A database without it is refused, empty or not. A database the operator command has been used on is real for ever and is refused even with the marker.

> **If your development database was created before milestone 1B** it has no marker, and the `dev` profile will refuse to load data into it. Nothing needs to be deleted. After checking that it really is your local development database (next section, steps 1 to 3), mark it:
>
> ```bash
> docker compose exec postgres psql -U apv apv -c 'create schema if not exists apv_disposable_database'
> ```

#### Deleting the development database

`docker compose down -v` deletes the database volume of this Compose project, with everything in it, and cannot be undone. It is only ever for the local development database that `compose.yaml` in this repository created. **Never run it, or any other volume or database deletion, on a server, against a production deployment, or in a directory whose `compose.yaml` is not this one.** Before running it, verify all of the following:

1. You are on your own development machine, in the root of this repository, and `docker compose ls` shows the project `apv-dev`.
2. The database is disposable and has never been used for real: both of these print `t`.
   ```bash
   docker compose exec postgres psql -U apv apv -Atc "select exists (select 1 from information_schema.schemata where schema_name = 'apv_disposable_database')"
   docker compose exec postgres psql -U apv apv -Atc "select not database_real from identity_guard"
   ```
   A database created before milestone 1B has neither yet; then check instead that it holds only fixture data: `select data_origin from organization_settings` prints `fixture`.
3. Nothing in it is worth keeping. Development accounts you created yourself are lost; the three `dev.*@example.test` accounts are recreated at the next start.

Only then: `docker compose down -v`, followed by `docker compose up -d`. If any check fails or you are unsure, stop: restarting the backend in the `dev` profile already resets the fictional data without deleting anything else.


A fresh production database contains the six initial categories, the default timezone and nothing else.

### Try the endpoints

With the backend running in the `dev` profile:

```bash
curl -s localhost:8080/api/site
curl -s localhost:8080/api/stats
curl -s 'localhost:8080/api/cases?status=active&sort=closest&pageSize=12'
curl -s -H 'Accept-Language: fr' localhost:8080/api/cases/HELP-014
curl -s localhost:8080/api/cases/HELP-014/updates
curl -s localhost:8080/api/cases/HELP-101/donors
curl -s 'localhost:8080/api/cases/HELP-101/ledger?page=1&pageSize=5'
curl -s localhost:8080/api/cases/FUND
curl -s -H 'Accept-Language: fr' 'localhost:8080/api/donors/recent?limit=5'
curl -s localhost:8080/api/team
```

### Settings

All settings come from environment variables. `.env.example` lists them with safe placeholder values. `.env` is ignored by git.

| Variable | Default | Meaning |
|---|---|---|
| `APV_DATABASE_URL` | `jdbc:postgresql://localhost:5432/apv` | Database address |
| `APV_DATABASE_USER` | `apv` | Database user |
| `APV_DATABASE_PASSWORD` | none | Database password. No default on purpose. |
| `APV_DATABASE_CONNECTION_WAIT_MS` | `2000` | How long a request may wait for a database connection. No request holds one connection while waiting for another, so a wait this long means every connection is busy or the database is unreachable: the request then answers 503 `unavailable` with `Retry-After: 5`, which always means that nothing it asked for was done; once a request has committed work it is never answered that (see "Key rules"). Never an error after the pool's default of 30 seconds. A request waits this long **once at most**, whatever it carries: after one wait in vain, anything else it asks of the database fails at once. (A request that is served may have waited a shorter time for each connection it used in turn.) |
| `APV_PORT` | `8080` | Port the backend listens on |
| `APV_BIND_ADDRESS` | `127.0.0.1` | Address the backend listens on. This machine only by default. |
| `APV_FIXTURES_PATH` | `../contract/fixtures/dataset.json` | `dev` profile only: the dataset that replaces the database content at every start |
| `APV_FIXTURES_MEDIA_ROOT` | `../contract/fixtures` | `dev` profile only: folder sample pictures are served from |
| `APV_MFA_ENCRYPTION_KEY` | none | 32 random bytes, Base64. Encrypts authenticator secrets. **Required outside `dev` and `test`**; there it is generated at each start when unset. |
| `APV_HASH_KEY` | none | 32 random bytes, Base64. Keys the hashes of recovery codes and rate-limit counters, and since milestone 2B the tracking codes and upload tokens of gifts, which are computed from it and never stored. **Required outside `dev` and `test`.** Changing or losing it makes every tracking code already given to a donor stop working. |
| `APV_SESSION_COOKIE_NAME` | `__Host-apv_session` | Session cookie name. Outside `dev` and `test` it must start with `__Host-`. |
| `APV_SESSION_COOKIE_SECURE` | `true` | Outside `dev` and `test` the backend refuses to start with `false`. |
| `APV_REGISTRATION_OPEN` | `false` | Public sign-up (`contract/email.md` 4): sign-up asks only for the address; no account is created until the emailed link is used and the name and password are chosen on the page it opens (contract 0.8.1). Outside `dev` and `test` the backend refuses to start with `true` unless email is fully configured (every `APV_SMTP_*` and `APV_EMAIL_*` setting below, an HTTPS `APV_PUBLIC_ORIGIN`, `APV_EMAIL_OUTBOX_KEY`). Sign-up is closed whenever email is off, in every profile. Run `operator email-test` first. |
| `APV_EMAIL_ENABLED` | `false` (`true` in `dev` and `test`) | Email (`contract/email.md`). Off: nothing is sent, "forgot your password" and the address operations answer 403 `email_unavailable`, and sign-up is closed. On: every setting below is required, or the backend refuses to start, naming the setting and never its value. |
| `APV_SMTP_HOST` / `APV_SMTP_PORT` | none / `587` | SMTP submission, STARTTLS required (never plain text), the certificate verified for the host. Proton Mail: `smtp.protonmail.ch`. |
| `APV_SMTP_USERNAME` / `APV_SMTP_TOKEN` | none | The submission account and its token. **The token is a production secret**, created by the owner at the production step: never in Git, a log or test output. With Proton Mail the token belongs to one address, so the username and `APV_EMAIL_FROM` are the same address. |
| `APV_EMAIL_FROM` / `APV_EMAIL_FROM_NAME` / `APV_EMAIL_REPLY_TO` | none / `APV-GAKASINAY` / none | The sender (`info@apv.life`), its display name, and the Reply-To address, which the footer of every email names. |
| `APV_PUBLIC_ORIGIN` | none | The site's public origin (`https://www.apv.life`): every link in every email starts with it, never with a host taken from a request. HTTPS outside `dev` and `test`. |
| `APV_EMAIL_OUTBOX_KEY` | none | 32 random bytes, Base64: encrypts each queued message and its recipient until it is sent (then both are erased). **Its own production secret**, shared with no other key. Required when email is on; generated at each start in `dev` and `test`. |
| `APV_EMAIL_OUTBOX_PREVIOUS_KEYS` | empty | Only while replacing the outbox key: set the new key as `APV_EMAIL_OUTBOX_KEY`, put the old one here (comma-separated), restart; after 72 hours remove it and restart again. A message still under a removed key is abandoned, never sent; `operator email-status` counts them. |
| `APV_EMAIL_MAX_PER_HOUR` | `200` | Messages handed to the mail server per hour, whole site. Beyond it they wait, in priority order: account security first (reset links, address links, security notices), then gift emails, then sign-up emails; oldest first within each (`contract/email.md` 2.3, 0.8.2). Sign-up emails may use at most half of it, rounded down and never below one; the rest of the hour is kept for the other two (0.8.4). Set it below the provider's own limit. Never below 1. |
| `APV_EMAIL_MAX_PER_DAY` | `1000` | Messages handed to the mail server in any 24 hours, every class together (`contract/case-administration.md` 12.7), beside the hourly limit. Sign-up emails and announcements (new-case and donor emails) together use at most half of each limit, announcements alone at most a quarter, each rounded down and never below one. Set both limits from the provider's real figures for the sending address before launch. Never below 1. `operator email-status` warns when the announcement backlog is more than 14 days can deliver. |
| `APV_EMAIL_WORKER_RUN_BUDGET` | `PT1M` | How long one run of the email worker goes on taking messages. The worker has a thread of its own, so a mail server that hangs delays email only; this bounds how long one run waits on it before the next run starts. |
| `APV_TRUSTED_PROXIES` | empty | Comma-separated addresses of reverse proxies whose `X-Forwarded-For` (right-most entry) is believed. Empty: the connection's address is used. |
| `APV_ALLOWED_ORIGINS` | empty | The exact origins accepted on state-changing requests, comma-separated. Empty: the origin must equal the scheme, host and port the request was addressed to. **Set it in production behind a TLS-terminating proxy** (`https://your.site`), where the backend itself sees plain HTTP. A proxy that leaves it empty must forward the `Host` header unchanged; one that rewrites `Host` to the backend's address makes every `POST` answer 403 `forbidden`. |
| `APV_ARGON2_MEMORY_KIB` / `APV_ARGON2_ITERATIONS` | `19456` / `2` | Argon2id cost. May be raised, never lowered: lower values refuse to start. Existing hashes are upgraded at the next sign-in. |
| `APV_HASH_CONCURRENCY` | `4` | Password hashes computed at once: 1 to 4, on their own threads so the rest of the server keeps answering. A request waiting more than 2 seconds gets 503 with `Retry-After: 5`. The backend refuses to start with more than 4 at once or a longer wait, in every profile. |
| `APV_PASSWORD_BLOCKLIST_PATH` | empty | The comprehensive local breached-password list: a file of sorted SHA-1 hashes with its manifest. **Required outside `dev` and `test`**: the server and the operator command refuse to start when it is missing, unreadable or unsuitable. Source, format, verification, size and updates: [`docs/backend-password-blocklist.md`](../docs/backend-password-blocklist.md). In `dev` and `test` the small bundled list is enough. Never looked up over the network. |
| `APV_PASSWORD_BLOCKLIST_SHA256` | empty | Optional, recommended in production: the SHA-256 printed when the list was built. When set, the server and the operator command refuse a list whose manifest states another digest, so replacing the list together with its manifest is noticed. Update it with the list. |

| `APV_EVIDENCE_ROOT` | empty | The private directory payment screenshots are stored in, and since milestone 5 the proofs of disbursements (`contract/money-out.md` 3.2), under the same names, the same storage budget and the same daily sweep. Put it on the persistent files volume, outside anything the web server serves, readable and writable by the backend's user only. **Until it is set, gifts can be reported but no screenshot can be attached** (the receipt carries no upload token and an upload answers 503). In `dev` it defaults to a folder in the temporary directory. Its backups hold screenshots: keep them no longer than the retention period. |
| `APV_TEAM_PHOTO_ROOT` | empty | The directory the photos of the team (the About page) are stored in: a directory of its own on the persistent files volume, apart from `APV_EVIDENCE_ROOT`, outside anything the web server serves, writable by the backend's user only. The backend serves a photo itself, at `/media/public/…`, and only while its member is published with an attestation that covers it. **Until it is set, members can be managed and published without a photo, and a photo upload answers 503.** In `dev` it defaults to a folder in the temporary directory. The backend refuses to start when it is the same directory as `APV_EVIDENCE_ROOT`, or one is inside the other: each daily sweep would hold the other's files. |
| `APV_CASE_PICTURE_ROOT` | empty | The directory case pictures are stored in, each at two sizes (`contract/case-administration.md` 8.2): a directory of its own on the persistent files volume, apart from the evidence, team and profile picture directories, outside anything the web server serves, writable by the backend's user only. The backend serves a picture itself, at `/media/public/…`, only while it is public (the case published, not withdrawn, the consent covering pictures, both descriptions set). **Until it is set, cases can be managed and published without pictures, and an upload answers 503.** In `dev` it defaults to a folder in the temporary directory. |
| `APV_CASE_SWEEP_INTERVAL` | `PT5M` | How often the case sweep runs: it records the end of a collection whose deadline passed and queues its email, discards handover pictures unused for 24 hours, and deletes the files of removed pictures (CA 6.3, 9.4, 16). |
| `APV_PROFILE_PICTURE_ROOT` | empty | The directory profile pictures are stored in (`contract/donor-accounts.md` 6): a directory of its own on the persistent files volume, apart from `APV_EVIDENCE_ROOT` and `APV_TEAM_PHOTO_ROOT`, outside anything the web server serves, writable by the backend's user only. The backend serves a picture itself, at `/media/public/…`, only while its owner shows it. **Until it is set, accounts work and a picture upload answers 503.** In `dev` it defaults to a folder in the temporary directory. The backend refuses to start when it is the same directory as either of the other two, or one is inside the other. |
| `APV_PROFILE_PICTURE_BYTES` | `1073741824` | All profile pictures together, in bytes (1 GiB). Beyond it an upload answers 503. Never below 1. |
| `APV_PROFILE_PICTURE_SWEEP_SHARE_PERCENT` / `APV_PROFILE_PICTURE_SWEEP_FLOOR` / `APV_PROFILE_PICTURE_HOLD_DAYS` | `10` / `2` / `7` | The daily sweep of the profile picture directory, with the guards of the other two sweeps. `operator profile-picture-sweep` lets one refused run pass. |
| `APV_TEAM_SWEEP_SHARE_PERCENT` / `APV_TEAM_SWEEP_FLOOR` / `APV_TEAM_HOLD_DAYS` | `10` / `2` / `7` | The bounds of the daily sweep of that directory, as for the evidence directory below. |
| `APV_BRAKE_REPORTS_PER_HOUR` / `APV_BRAKE_REPORT_QUEUE` | `60` / `300` | The site-wide brakes on reporting: reports accepted in one hour, and gifts waiting to be reviewed. Beyond either, new reports answer 503 `reporting_paused`. Never below 1. |
| `APV_BRAKE_EVIDENCE_BYTES` / `APV_BRAKE_DECODES` | `2147483648` / `2` | The total size of stored screenshots, and how many pictures are decoded at once. Beyond either, uploads answer 503; reports continue. Never below 1. |
| `APV_EVIDENCE_SWEEP_SHARE_PERCENT` / `APV_EVIDENCE_SWEEP_FLOOR` | `10` / `2` | How many files the database does not know one run of the daily sweep may move to the holding area: the floor, or that share of the stored files if it is more. Above it the run changes nothing and logs an error. |
| `APV_EVIDENCE_HOLD_DAYS` | `7` | Whole days a file stays in the holding area (`held/` inside the evidence directory) before it is deleted. 1 to 30. |

Generate a key with `openssl rand -base64 32`. Keep both keys outside source control and back them up with the database: without `APV_MFA_ENCRYPTION_KEY` no enrolled authenticator can be verified, and staff would need `recover-staff-access`; without `APV_HASH_KEY` no donor can follow a gift with the tracking code they were given (the gifts themselves are unaffected).

## Accounts and sign-in

Milestone 1B adds the twelve identity operations of `contract/openapi.yaml` 0.3.0 (`/api/auth/*` and `/api/me`). The rules are in `contract/identity-and-security.md`; the decisions, and the notes on how this implementation fills the gaps the contract left, in `docs/adr/0002-identity-and-sessions.md`; which acceptance scenario is covered by which test in `docs/m1b-backend-acceptance-coverage.md`.

### In development

The `dev` profile sends every email to the local mail catcher started by `docker compose up -d` (Mailpit; what was sent is at http://localhost:8025). It requires STARTTLS with the certificate in `dev/mailpit`, which only the `dev` and `test` profiles may trust, so development runs the production code path. Signing up in development therefore means opening the link in the catcher and typing the password again.

The `dev` profile uses the cookie `apv_session` without `Secure` (plain HTTP on localhost), opens public sign-up, and creates three fictional accounts at every start, on a disposable database only. Their passwords and authenticator secrets are generated at that moment and **printed to the console**, never stored in a file:

```
DEVELOPMENT ACCOUNTS (fictional, this start-up only; passwords are regenerated at every start):
  donor  dev.donor@example.test  password: dev-...
  admin  dev.admin@example.test  password: dev-...  authenticator secret: ...
  super_admin  dev.owner@example.test  password: dev-...  authenticator secret: ...
```

Add the secret to any authenticator app (manual entry, time-based, SHA-1, 6 digits, 30 seconds), or compute a code with `oathtool --totp -b <secret>`. Codes are checked against the real time in every profile, the `dev` profile included, so what the app or `oathtool` shows now is what is accepted (the machine's clock has to be right, as for any authenticator). Because the keys are regenerated at each start in development unless you set them, sessions and enrolled authenticators of accounts you created yourself do not survive a restart; the three accounts above are recreated each time.

A browser session, by hand:

```bash
curl -s -c jar localhost:8080/api/auth/csrf                 # {"token": "...", "headerName": "X-CSRF-TOKEN"}
curl -s -b jar -c jar -H 'Content-Type: application/json' -H 'X-CSRF-TOKEN: <token>' \
     -d '{"email":"dev.donor@example.test","password":"<printed password>"}' localhost:8080/api/auth/login
curl -s -b jar localhost:8080/api/me
```

Every sign-in step replaces the session identifier and the CSRF token: fetch `/api/auth/csrf` again after each one.

### Operator commands (real databases)

Staff accounts are never created over HTTP and no account ever has a default password. The operator runs a command on the server, against the real database, with the same environment variables as the backend:

```bash
java -jar apv-backend.jar operator create-super-admin
```

Nothing listens on the network while it runs: it is a separate small start of the application without the web server. The command name is the only argument; the email, the display name and, for recoveries, how the person's identity was confirmed are asked for on the terminal, so nothing sensitive reaches the process list or the shell history. The command prints a **one-time credential**: it is shown once, stored only as a hash, works once, and only lets its holder choose a password.

| Command | What it does |
|---|---|
| `create-super-admin`, `create-admin` | Creates a staff account that cannot sign in yet, and prints an activation credential (60 minutes). After choosing a password the person has 60 minutes to set up their authenticator. |
| `issue-password-reset` | Prints a reset credential (30 minutes) for any account. The second factor is kept. Existing sessions end when it is used. |
| `recover-staff-access` | For staff who lost their authenticator and recovery codes: removes the password and the second factor at once, ends sessions, and prints a recovery credential (60 minutes). The old password stops working immediately. |
| `disable-account`, `enable-account` | Disabling ends the account's sessions at once. |
| `set-can-disburse` | Grants or removes the disbursement permission of an administrator. Ends that account's sessions. |
| `list-staff` | Staff accounts and their state. |

Rules the command and the database enforce:

- The first use on a database marks it **real**, for ever. Fictional data can never be loaded into it afterwards. The command refuses a database marked disposable.
- Once a super administrator has been usable (activated, enabled, authenticator enrolled), no command and no SQL statement can leave the site with none: the change is refused, also when two are attempted at the same time. To replace the only one, create and enroll a second one first.
- Recovery requires confirming the person through a channel you already had before the request. Facts supplied by the requester do not count. What you answer is written to the audit log.

#### Payment methods

Payment methods and their recipient details are managed with the same command until the management screens exist (milestone 5). Whoever can change a recipient detail can redirect every future gift, so in milestone 2 no network operation can: it takes access to the server.

| Command | What it does |
|---|---|
| `payment-method-create` | Creates a method, inactive: its identifier (for example `zelle`; never changed, never reused), its English and French name, and its position in the list. |
| `payment-method-publish-details` | Reads a details definition from a file you name, shows it next to the current version, and publishes it as a new version after you type the method identifier again. The previous version is superseded at that instant; a gift keeps the version its donor saw. |
| `payment-method-activate` | Activates a method that has details. Outside `dev` and `test` it first asks who checked the provider's eligibility rules, on which date, and what was checked, and refuses without all three. The answers are stored and audited. |
| `payment-method-deactivate` | Deactivates. Gifts already reported keep their reference; a report naming its details is still accepted for 24 hours. |
| `payment-method-list` | Methods, versions and attestations. |
| `evidence-sweep` | Lets one run of the daily sweep of the evidence directory pass when it refuses (see the evidence directory under [How it is built](#how-it-is-built)). It shows how many files are stored, how many this database does not know and why the daily task refuses, and goes on only when you type that number. The files are moved to the holding area, not deleted. Recorded with your user name. Check first that the server is connected to the right database for that directory. |
| `team-photo-sweep` | The same for the team's photo directory: lets one refused run of its daily sweep pass, after you type the number of files it will hold. |

The details file is JSON, kept **outside the repository**: recipient handles are server configuration and are never committed.

```json
{
  "instructions": { "en": "Send your gift, then come back to this page to report it.", "fr": "Envoyez votre don, puis revenez sur cette page pour le déclarer." },
  "recipient": [
    { "labels": { "en": "Send to", "fr": "Envoyer à" }, "value": "<the handle>", "format": "text" },
    { "labels": { "en": "Payment page", "fr": "Page de paiement" }, "value": "https://<the page>", "format": "link" }
  ]
}
```

One to six fields. A `link` value is an `https` address without a user name or a password, at most 200 characters. Every command writes an audit record naming the operating-system user who ran it. Until one method is active, `GET /api/giving/methods` returns an empty list and no gift can be reported.

In the `dev` profile two fictional methods (`zelle`, `paypal`, with `example.test` details) are created at start-up on a disposable database that has none, so the giving flow can be tried locally.

First start of a real site: set the database variables and the two keys, build the breached-password list and set `APV_PASSWORD_BLOCKLIST_PATH` (`docs/backend-password-blocklist.md`), start the backend once (it migrates the database), run `operator create-super-admin`, hand the credential over, and let the person choose a password and enroll at the frontend. To open giving: set `APV_EVIDENCE_ROOT`, then create a payment method, publish its details and activate it.

### Container image

`backend/Dockerfile` builds the backend as an image for the private test site (`deploy/test/README.md`, which also has the commands). It is not the production deployment.

- **What is in it:** a Java 21 runtime and the jar, built with the Maven wrapper in a first stage. No Spring profile is set, so every production rule applies. No tests run in the build; CI runs them. The base images are pinned by version and digest.
- **What is not in it:** the breached-password list, keys, fixtures, development data, or any secret. Settings come from environment variables; the list is read from a read-only mount at `/var/lib/apv/blocklist`. `.dockerignore` sends only `pom.xml`, the wrapper and `src/main` to the build.
- **User:** it runs as the unprivileged user `10001`. The mounted list and its manifest must be readable by others (`chmod o+r`), or owned by that id.
- **Arguments pass through** to the jar, so the operator command and the list tool run in the same image. An operator command needs a terminal, which `docker compose run` gives by default:

  ```bash
  docker compose run --rm backend operator create-super-admin
  docker compose run --rm backend blocklist verify /var/lib/apv/blocklist/breached-sha1.bin
  ```

- **Screenshots:** mount a private, persistent volume and name it with `APV_EVIDENCE_ROOT`. It must be writable by user `10001`. Nothing else may serve that volume.
- **Team photos:** another private, persistent directory, named with `APV_TEAM_PHOTO_ROOT`, writable by user `10001`. Keep it apart from the screenshots.
- **Case pictures:** another private, persistent directory, named with `APV_CASE_PICTURE_ROOT`, writable by user `10001`. Keep it apart from the others.
- **Profile pictures:** a third private, persistent directory, named with `APV_PROFILE_PICTURE_ROOT`, writable by user `10001`. Keep it apart from the other two.
- **Port:** 8080 (`APV_PORT`), on all addresses of the container (`APV_BIND_ADDRESS=0.0.0.0`). Publish it to nothing but the reverse proxy.
- **Health:** the container is healthy when `GET /api/site` on its own port answers 200. That needs the web server up, the database reachable and migrated, and the list accepted, since the application does not start without it. Failures do not count during the first five minutes, because the whole list is verified at every start; during that time the check runs every two seconds.

### Logging

Logs never contain a session identifier (live, replaced or expired, in the stored form or as the cookie carries it), a password hash or a raw request, at any level. This does not depend on the logging configuration: a filter installed with the logging system (`SensitiveLogFilter`, `logback-spring.xml`) drops everything below INFO from the loggers that print raw requests, cookies, bound SQL values or a replaced session identifier (the embedded server, the database driver, Spring's SQL parameter logger, the session fixation strategy), and replaces identifier shapes and Argon2 hashes in every other message with `[redacted-id]` and `[redacted-hash]`. The exception attached to a log line is treated the same way: its message and those of its causes are searched (a database error quotes the row it failed on), and when something is replaced the stack trace is printed from a redacted copy, shown as `SensitiveLogFilter$Redacted: <original class>: <message>` with the original frames. Bytes written as a hexadecimal literal (`'\x…'::bytea`, which is how the database driver quotes a stored session attribute when a write fails) are replaced whole with `[redacted-bytes]`, whatever they hold. Setting those loggers to DEBUG or TRACE has no effect. Passwords, codes and one-time credentials have no recognisable shape; they are kept out by never being given to a logger. The default level, INFO, is the one to run with.

### What the server keeps

Sessions are rows in PostgreSQL (`spring_session`), so they survive a backend restart and can be ended from any instance. Passwords are Argon2id hashes; authenticator secrets are encrypted with a key that is not in the database; recovery codes, one-time credentials and rate-limit keys are stored as hashes. `audit_event` is append-only and never holds a password, code, secret, token or credential.

Gifts (milestone 2B): a gift is one row that is never deleted. A donor's tracking code and upload token are computed from a random value stored with the gift and `APV_HASH_KEY`; neither is stored, so a copy of the database alone yields neither, and the organisers cannot read a tracking code either. Idempotency keys are stored as keyed hashes with the identifier of the gift they produced, never with an answer. A screenshot is stored only as the file the server wrote again from its pixels, under a random name in `APV_EVIDENCE_ROOT`; the bytes that were sent are never written. A daily task deletes a screenshot 30 days after the gift is confirmed or rejected, and erases the payer name, payment reference, contact detail and private notes 90 days after a rejection and 24 months after a confirmation; amounts, cases, dates, decisions, ledger entries and audit records are the financial record and are kept. Nothing a donor or a reviewer typed as free text, and no tracking code, upload token or idempotency key, is ever written to the log or the audit log.

## For the frontend

- Base address in development: `http://localhost:8080`. The API is under `/api`, pictures under `/media/public`.
- Proxy both paths from Vite so the browser sees one origin, which is what production will be:

  ```ts
  // vite.config.ts, server section
  proxy: {
    '/api': 'http://localhost:8080',
    '/media': 'http://localhost:8080',
  }
  ```

- Send `Accept-Language: en` or `fr`. Read `Content-Language` if you need to know what was chosen.
- Every response matches `contract/openapi.yaml` exactly; the backend tests validate each one against it.
- Errors always look like `{ "error": { "code", "message", "requestId" } }`, plus `fields` on a 400.
- That holds for every error under `/api`, including the ones the application never sees: a path the server or the security firewall refuses (an encoded slash, a semicolon, a doubled slash, `..`) is 400 `validation_error` with no `fields`, a failure inside a filter is 500 `internal_error`, and any method the path does not have, `TRACE` included, is 405 `method_not_allowed` with `Allow`. There is no HTML error page and no `/error` route.
- A `POST` sent with no session, or before a token was read, is 403 `csrf_invalid` and sets no cookie. Only `GET /api/auth/csrf` starts a session.
- A sign-in can be answered 403 `csrf_invalid` when the same browser signed out while it was being checked. Treat it like every other `csrf_invalid`.
- A method other than `GET`, or a path that is not in the contract, answers 404 `not_found`.
- Start the frontend against it with `VITE_API_MODE=real VITE_SAMPLE_DATA=true npm run dev`.
- Sample pictures are served from `contract/fixtures/images/` in the `dev` profile, with `Cache-Control: public, max-age=300`. The display and thumbnail addresses return the same original file for now; resized copies come with the real storage service in a later milestone.
- With fixture data the picture tokens are derived from the file names, so they are the same on every machine. A real server will use random tokens.
- A picture is served only when its database row is published. Pictures on draft cases, and profile pictures without consent, answer 404 even when the file exists. A file reached through a symbolic link that leaves the picture folder is refused.

## How it is built

One Spring Boot application, split into modules by package. A module's `internal` package is private to it; `ArchitectureTest` fails the build if another module reaches in.

| Package | Responsibility |
|---|---|
| `shared` | Error envelope, paging, language negotiation, search normalization, deadlines, clock |
| `site` | `GET /api/site`, `GET /api/stats` |
| `cases` | Cases, the general fund, categories, updates, gallery; the five `/api/cases` endpoints and `GET /api/donors/recent`, which asks the ledger for the listings |
| `ledger` | Totals, ledger entries, corrections, donor listings |
| `media` | The storage service: public picture addresses and the one public picture route (`/media/public/…`), which asks each module that has public pictures; the picture encoder and the decoder bound shared by the whole site (`PictureEncoding`, `PictureDecoder`); a directory of stored files and its guarded sweep (`StoredFiles`, `GuardedSweep`), used by the evidence and the team photos; development-only serving of sample pictures |
| `identity`, `audit` | Accounts, sessions ("stay signed in" for donors), second factor, a donor deleting their own account, profile pictures, the request pipeline with the order of checks, the operator command; the append-only audit log. A module that keeps something linked to an account says what a deletion does to it (`AccountDeletion`) |
| `donations` | Payment methods, reporting a gift, private screenshots, tracking, review, manual entry, corrections, retention: the fifteen operations of `contract/donation-lifecycle.md`; a signed-in person's own gifts and claiming a guest gift with its tracking code, and the super administrator removing the picture shown beside a gift (`contract/donor-accounts.md`) |
| `team` | The team of the About page: `GET /api/team` and the ten operations under `/api/admin/team` of `contract/team-members.md`, the photos and their public addresses, the daily photo sweep |
| `fixtures` | Development and test only: loads a shared fixture file |

Modules do not read each other's tables. The ledger publishes two database views, `case_balance` and `ledger_entry_detail`, and media publishes `public_media`; other modules read only those. Since milestone 3 the ledger also reads `public_donor_picture`, published for it by migration V9: the shown picture of the account a confirmed gift is linked to, so the donor list never reads an account or a gift row.

The donations module builds on the others and none of them knows it exists. It resolves a case code through the cases module (`CaseResolver`), asks the ledger module to write every entry (`LedgerWriteService`: only the ledger writes the ledger), asks the cases module to apply the status a money movement causes (`CaseStatusService`), and asks the identity module to re-read the acting account under a lock (`StaffAccess`). Its operations run through the same order of checks as the identity operations, with nothing inserted before or between the steps: a controller method declares itself with the shared `@ApiOperation` annotation (who may call it, which per-address limit, which kind of body, which permission), the identity module's pipeline applies steps 1 to 6 from that, and the controller does steps 7 and 8. An architecture test fails the build if a donation operation is not declared that way.

Key rules and where they live:

| Rule | Where |
|---|---|
| Every number in a response comes from one database snapshot | Read services are `@Transactional(readOnly = true, isolation = REPEATABLE_READ)` |
| Public responses contain only public fields | Response records in each module, filled field by field; private beneficiary details are in a separate table no public query reads |
| Names of anonymous donors and pictures without consent never leave the database | The `select` lists in `LedgerRepository` and `CaseRepository` |
| Draft cases do not exist publicly | Every statement in `CaseRepository` excludes them |
| Exact funding-ratio order | `CaseRepository.RATIO`, with the proof in its comment |
| Search identical to the frontend's | `SearchText`, stored in `search_*` columns when a case is written |
| Deadlines survive a timezone change | The date, zone and cutoff are stored on the case |
| No request waits for a second database connection while it holds one | A donation operation's transaction never opens another. A counter that must keep a refused attempt is advanced before the transaction starts; the audit record of a refusal, and of a screenshot being read, is written after it has ended (`donations/internal/OperationBoundary`, through which the controllers call every operation). `DonationThrottle` refuses to run inside a transaction at all. The identity operations already worked this way. Checked on every test of the build by `support/ConnectionNestingCheck` |
| A full pool is a short wait and a 503, never a long wait and a 500 | `spring.datasource.hikari.connection-timeout` (two seconds) and `shared/DatabaseUnavailable`, in the controller advice and in the outermost filter. One warning line per request, no stack trace |
| A request waits for a connection in vain once, not once for each thing it needs | `shared/ConnectionWait`, around the pool: the session lookup the framework makes for every request that carries a session cookie, the page itself, the session being saved and the framework naming the user of a failed request each ask for a connection; after the first is refused the others are refused at once |
| A database that goes away under a request that has recorded nothing is a 503, not a 500 | `shared/DatabaseUnavailable`: a connection lost while a request is using it, before the request has committed any work, answers 503 `unavailable` with `Retry-After`, one warning line naming the SQLSTATE. It is recognised only by what the database and its driver say themselves (SQLSTATE class 08 except 08P01, and 57P01, 57P02, 57P03: the states for which the pool discards a connection), never by the exception class the framework chose, so a genuine fault still answers 500 with an error line. The open transaction ended with the connection: nothing of it is recorded (`shared/Transactions` skips the rollback that cannot be sent, which used to hide the cause). One case stays a 500 on purpose: a connection lost **while committing** (`CommitOutcomeUnknown`), because nobody can say whether the work was recorded; a repeat with the same idempotency key is safe either way |
| 503 `unavailable` means that nothing was done, without exception | `shared/RequestWork`: every commit a request makes is noted where transactions commit (`shared/Transactions`), and from the first one on a database that cannot be had or is lost is answered 500 with an error line, never 503. Three things are not work of the request and say so themselves: a transaction that only counts an attempt (the rate-limit counters, which count every request whatever it is answered), what the session store does for itself, and a transaction declared read-only. A write outside any transaction would pass unseen, so a request makes none: `support/WritesOutsideTransactions` checks every statement of every request in the integration tests |
| The session's last use is the one write whose loss changes no answer | `identity/internal/WatchedSessions`, the session store as the session filter sees it. A request that only used its session writes when it was last used, after its work is done; when the database is lost or cannot be had at that write it is left out, one warning line names the request, and the request is answered as it would have been (its idle time is then counted from the previous use: a session can only end sooner). A request that **changed** its session (created it, signed in, rotated its identifier, replaced its token, ended it) is never treated so: that write failing fails the request, it is not tried again behind the error answer, and the browser's cookie is left as it was, so the stored session, the cookie and the answer agree. A sign-out that could not end the session keeps the cookie, so that sending it again really ends it |
| A session is never established or elevated without its audit record | The audit record of a success is written in the same transaction as what it describes: the account created, the password changed, the credential spent, the code used, the factor activated (`IdentityService`, `MfaService`, through `AuditService.recordWithin`). If the record cannot be written, none of it is stored and the request is answered 503: nothing was done. The session is changed only after that transaction has committed, as the last thing the operation does. A sign-in changes no account, so its record describes the session: the session, the pending sign-in of a staff account and the record are written in one transaction (`WatchedSessions.withTheSession`; the framework's session store joins the transaction it is called in), all three or none. Records of refusals and failures stay in transactions of their own, kept whatever becomes of the request. What can still lack its record is a session being **ended** (a sign-out, a revoked session removed) when the database is lost between the two: that is answered 500 |
| An answer of 500 or 503 never leaves anyone signed in | A request that is answered as an unexpected failure after it had changed its session in memory stores nothing of the change and is sent no cookie (`RequestWork.answersAsFailure`, read by `WatchedSessions`): the stored session and the cookie are what they were, wherever the failure happened |
| An answer is complete or not started | The session is written before the first byte leaves, so a failure there still gets a whole error answer of the right length (`shared/ErrorWriter`). After the first byte **no request asks the database for anything**: from the first time a request's session is written or ended, the session store answers from what the request already knows and does not write an unchanged session again (`WatchedSessions`; the session filter and the web framework both come back for the session when a request ends), and no operation writes after its answer has started. `support/AfterTheAnswerStarted` checks it on every request of the integration tests. Should something fail after the first byte all the same, the status cannot be taken back and no second one is written: the connection is ended, so the client sees an answer that stopped, with one error line and no stack trace (`shared/RequestIdFilter`), also when the failure is the database driver's own input/output error; only a failure of the client's own connection is passed on as it is |
| A team member is published only with a recorded attestation, and its photo is public only while the attestation covers it | `team/internal/TeamService`: the publication, the attestation (the session's account, the server's instant) and the photo's new token are one transaction with their audit record; unpublishing, deleting, removing or replacing the photo retires the token in the same transaction. A token is issued once and never again (`team_photo_token`, never deleted). The database checks at commit that a photo has a token exactly while its member is published with an attestation covering it, and that every token not retired is the token of a photo (migration V8) |
| A member is not an account | No column links them but the account that attested the current publication; `ArchitectureTest` keeps every other module from knowing the team |

### What the database enforces by itself

`src/main/resources/db/migration/`: `V1` creates the schema, `V2` adds the corrections from the milestone 0B review, `V3` and `V4` the identity and audit tables, `V5` the TRUNCATE rule, `V6` and `V7` the donation tables and the general fund, `V8` the team of the About page, `V9` donor accounts (deletion, how a gift was linked, profile pictures, and the view `public_donor_picture` the donor list reads), `V10` email (pending sign-ups, emailed links stored as keyed hashes, the encrypted outbox, the suppression list of guest addresses, the gift-email preference, a guest's opt-in address on a gift and the gift events waiting out their hold). These hold whatever the application does:

- The ledger is append-only: no update, no delete.
- A correction points at one original of the right kind, on the same case, not earlier, and the corrections of one entry never total more than it.
- A transfer is two entries of opposite kinds with the same amount and instant on two cases, checked at commit. A transfer reversal undoes both sides of one transfer.
- No money moves on a draft case. A published case never becomes a draft again.
- A disbursement, a transfer out or a transfer reversal is refused when it would leave the case below zero. A refund or a donation reversal is always recorded, even when it creates a shortfall.
- The general fund never records a disbursement. Its money is transferred to a case, and delivered from that case.
- One movement is at most 10^10 cents; the sum of all movements at most 10^15. The sum is kept in one counter row that every ledger insert updates, so inserts take its lock one after the other and the bound holds when two cases are written at the same time. The cost is that ledger inserts are serialized platform-wide, which is acceptable at this size.
- Both languages are required for the title and story of a published case.
- Category identifiers never change. Adding a category is inserting a row.
- The audit log is append-only, accounts and the identity guard are never deleted, and a bootstrapped site always keeps a usable super administrator.
- A gift is never deleted, its reported values never change, and a confirmed gift is never unconfirmed. Each state requires and forbids its own columns: a confirmed gift has exactly one ledger entry, a case, an amount, a day received and who decided; a reported one has none of them.
- A provider reference is recorded once per payment method among confirmed gifts, and once per gift among refunds. A gift is re-entered at most once.
- A details version of a payment method is never edited or deleted; only its superseded instant is set, once. A method has at most one current version, and its identifier never changes.
- A correction's record is never changed or deleted (its private note can be erased by retention). A gift's history is append-only. A gift has at most one screenshot row, which is kept after the file is deleted.
- The general fund exists on every database (inserted once by `V6`, with the approved text), is never deleted, and never changes code or kind.
- What a disbursement, a correction or a transfer records beside its ledger entry (migration `V14`: the day and method of a handover, the reason of a correction, a transfer's public reason, a proof's row) is never deleted. The one change allowed on a private note is erasing it; a proof row is only ever marked gone, once; a transfer's reason stays on its transfer (it is overwritten with the neutral notice when a case is withdrawn).
- `TRUNCATE` is refused on the ledger, the audit log, accounts, second factors and the guard, and on gifts, their corrections, screenshots, history and payment methods, directly or through `CASCADE`, unless the database is disposable (marked when created, operator command never used). That is how the fixture loader and the tests reset; on a real database nothing is truncated. The application's role owns these tables, so this stops a statement, not an owner who drops the trigger first.

### What is deliberately not here yet

Money out exists since milestone 5B (`contract/money-out.md`, the eight operations of the tag Money administration): disbursements with a private proof, their corrections, transfers between cases and the general fund with a public reason, their undoing, and a case's money for staff. Who may do each is a permission (`disbursements.record`, `disbursements.correct`, `funds.transfer`), and each is audited. Still not here:

- Upload, storage and consent records of public pictures. Only picture metadata exists for those; the one private upload is a gift's screenshot.
- Maintenance mode (503). Rate limits (429) exist on the identity operations since milestone 1B and on giving and review since 2B; the public read endpoints have none yet.
- Browser operations that manage payment methods, and a donor's own gift history: milestones 5 and 3.
- Email: no message is ever sent. Addresses are unverified, which is why public sign-up is closed outside development, and why password resets go through the operator.
- Housekeeping runs every ten minutes in the web application: rate-limit windows and cooldown markers older than two hours (longer than any window or cooldown lasts) and pending sign-ins that ended over an hour ago are removed, a bounded number of rows per run. Expired sessions are removed once a minute by the application's own task (`SessionMaintenance`; Spring Session's timer is switched off). A housekeeping run that fails, for instance because the database is busy or away, logs one warning line, with the kind of failure and the SQLSTATE the database gave when there is one, and the next run tries again. One-time credentials are kept: a used or expired credential is only a hash with its dates, and how long to keep that record is the owner's decision.
- The evidence directory is swept with the daily retention task (five minutes after start, then every 24 hours), by `EvidenceSweep`. It removes the files that are no stored screenshot, and is built so that it cannot remove the screenshots, whatever database the server is connected to:
  - **Own files only.** It looks only at what the storage service wrote: `<two hex digits>/<40 hex digits>.jpg` or `.png` with the directory matching the start of the name, its own partial files, and the holding area. Any other file, directory or link is never touched; one warning line a run says how many there are.
  - **Three kinds of file.** A file whose row says the screenshot is stored is never touched. A file whose row says it is deleted, and a partial file over an hour old, are deleted at once. A file **the database does not know** is the uncertain kind: it is moved to `held/<day>/<its key>` inside the evidence directory and deleted only after `APV_EVIDENCE_HOLD_DAYS` whole days there.
  - **A mass removal is refused.** If the database has no screenshot row at all, or the unknown files are more than `APV_EVIDENCE_SWEEP_FLOOR` and more than `APV_EVIDENCE_SWEEP_SHARE_PERCENT` percent of the stored files, the run holds nothing and deletes nothing from the holding area, logs one ERROR line with the number of files spared, and tries again at its next run. The share is taken of every file that looks stored, the unknown ones included: with 200 live screenshots, 22 unknown files are held (10 % of 222) and 23 are refused. This is what happens when the server is started against the wrong or an empty database, or when files were restored before their rows: fix that, and the next run is quiet.
  - **Never through a link.** A file is never moved, put back or written through a link. If `held`, its directory for the day or a two-character directory in it is a link or a file instead of a real directory, the run holds nothing, logs one ERROR line that says which, and writes a refused audit record (`reason: holding_area_unsafe`) every day until it is a real directory again; `operator evidence-sweep` cannot let such a run pass. A held file whose place is under a link stays held. A read never follows a link either: a stored file that is a link, or lies under a two-character directory that is one, is answered as a missing file with one warning line, on the staff routes and on the public picture route alike, and a file under such a directory is never deleted.
  - **Letting it pass on purpose:** `operator evidence-sweep` on the server (table above). There is no setting that switches the refusal off.
  - **Putting a file back.** The next run does it by itself for any held file the database knows as a stored screenshot. By hand: move the file from `held/<day>/<xx>/<name>` to `<xx>/<name>`, same name; nothing else records where it is.
  - **Retention.** A screenshot deleted by retention or by a privacy request never goes to the holding area: its file is removed with the deletion, or at once by the next run because its row says so. The holding area therefore keeps nothing past the 30 days the contract gives a screenshot, and `APV_EVIDENCE_HOLD_DAYS` cannot be set above 30.
  - **Work in progress.** A file under an hour old is not looked at, nor is a file whose upload this server is still committing, however old the file looks.
  - **Record.** Every run that removed, held, put back or spared a file writes one audit record, `donation.evidence_sweep`, with counts and no file name.
  - Unchanged: an upload whose commit was lost keeps its file, so that a stored row has its picture; a stored row whose file is gone cannot be repaired, and reading it answers 404.
- The team's photo directory is swept the same way, daily, by `TeamPhotoSweep` (the guards are one implementation, `media/GuardedSweep`): own files only, a refused run when the database has no photo row at all or knows too few of the files, a holding area of `APV_TEAM_HOLD_DAYS` days, work in progress left alone, one audit record (`team.photo_sweep`) with counts. One rule is its own: a photo that was replaced, removed or deleted with its member has its key recorded in `team_photo_discarded` in the same transaction; its file is removed right after the commit, and if that fails the next run deletes it at once instead of holding it, so the photo of a person who asked to be removed does not stay on disk for the days of the holding area.

Since milestone 1B a known path called with a method it does not support answers `405 method_not_allowed` with an `Allow` header (it was 404 before). Unknown paths still answer 404.

Concurrency, stated exactly:

- Tested: two simultaneous inserts on two different cases cannot together pass the platform bound (`LedgerRulesIT`).
- Tested since milestone 2B: two simultaneous confirmations of one gift (exactly one succeeds), two simultaneous corrections of one gift that together exceed what stands (exactly one passes), two simultaneous uploads with one token, and a confirmation racing the disablement of its account.
- Tested since milestone 5B (`money/DisbursementsIT`, `money/TransfersIT`): two disbursements on one case that together exceed what it holds (exactly one passes), two transfers out of one case likewise, a transfer, a gift confirmed for the general fund and a disbursement at the same moment, and transfers both ways between featured cases while one leaves the list or is withdrawn: none deadlocks. Proof uploads and removals at the same moment for one disbursement (`money/MoneyReviewFixesIT`) take their turns on a lock on the disbursement's entry: each upload replaces the proof before it, and one proof stands. A money write locks every case it touches in code order before its first ledger entry (`cases/MoneyCases.lockInCodeOrder`), and changing the featured list locks the listed and the featured cases in the same order; the featured rank a reader sees is computed when it is read, so taking a case off the list writes no other case's row.
- The money writes run at read committed, the default; a ledger insert under repeatable-read or serializable writers would fail with a serialization error instead of waiting.

Flyway 12.4 and PostgreSQL 18: the migrations run in every integration test, so the combination works here. I have not read a vendor statement that Flyway 12.4 supports PostgreSQL 18; that part stays unverified.

## Tests

| Kind | Command | Needs | What |
|---|---|---|---|
| Unit and architecture (`*Test`) | `./mvnw test` | Java only | Search normalization, deadlines and daylight saving, language negotiation, request validation, module boundaries |
| Integration (`*IT`) | `./mvnw verify` | Docker | The whole application against PostgreSQL 18 started by Testcontainers |

Integration tests never use an in-memory database. They cover:

- `FullDatasetIT`: all seven endpoints over the full dataset `contract/fixtures/dataset.json`, against `golden/acceptance.json`: 200 current cases on 17 pages, every sort, categories, both languages, search, reconciliation of every case and of the platform, privacy, deadlines, history pages, and every public picture.
- `FixtureSafetyIT`: the loader refuses a database holding real data, and never publishes a picture attached to a draft.
- `ExampleFixtureIT`: all seven endpoints over `contract/fixtures/example.json`, each response validated against `contract/openapi.yaml`, compared with `example.expected.json`, and searched for private markers. The examples written in the contract are reproduced.
- `LedgerRulesIT`: the database rules above, and that all numbers of one read come from one snapshot while another connection commits.
- `SortingIT`: every sort, tie-breakers, and two funding ratios that differ by 10^-20.
- `NegativeFixturesIT`: every broken fixture in `contract/fixtures/negative-cases.json` is refused and leaves the data untouched.
- `ProductionProfileIT`: without a development profile there is no fixture loader and no fictional data.
- `DevProfileHttpIT`: the application started in the `dev` profile on a real port, called over HTTP.
- `JointAcceptanceFindingsIT`, `DevProfileIdentityClockIT`: regression tests for the defects the first real-browser run found: any token of valid shape on every `POST` is 403 `csrf_invalid`; simultaneous first token reads after a session change give one token and no error; a real database error naming a session is logged without its identifier; in the `dev` profile identity runs on the real time while the public responses keep the fixture's clock.
- `IndependentReviewFindingsIT`, with `ApiErrorReportValveTest` and parts of `RealDatabaseIT`, `SensitiveLogFilterTest` and `ClientAddressTest`: regression tests for the defects the independent review found: a refused `POST` creates no session; a sign-in racing a sign-out is refused and not recorded as a success; `TRUNCATE` is refused on a real database; malformed paths, errors inside filters and `TRACE` are answered in the contract's shape; hexadecimal byte literals never reach the log.
- `SignOutDuringSessionChangeIT`: the defect of the independent re-check (R1). A sign-out is held after it has read its session while a password change, a second factor or an enrollment confirmation runs as a real request; after the sign-out answers 204 nobody is signed in.
- `ThirdRoundFindingsIT` and `SessionCookieResolverTest`: the defects of the third independent round. A sign-out with two values of the session cookie ends the caller's own session and never another one (R2); a session cookie that is not an identifier is treated as no cookie, never a 500 (R3).

Two rules for tests, after an unstable run:

- Log levels belong to the whole JVM. A test class that raises or lowers them (`LogInspectionIT`, `SensitiveLogFilterTest`, `OperatorModeIT`) registers `support/RestoreLogLevels`, which puts them back when the class is done, so no test depends on which class ran before it.
- A test that asserts on captured output reads it by record (`support/Logs`): an error is a record at `ERROR` or a printed stack frame of the application, never a word such as `Exception`, which verbose levels print in class names on every request.
- `identity.*IT`: the identity operations over real HTTP with one cookie jar per simulated browser, against PostgreSQL. Each test method is named after the scenario of `contract/tests/security-acceptance.md` it covers (`a6_7_...` is scenario 6.7). After every test, every identity response it received is validated against the contract's closed schemas and checked for `no-store`. `RealDatabaseIT` and `OperatorModeIT` run without a development profile on a database that was never marked disposable.

- `ConnectionPoolIT`, `BrakesIT.d9_3_reportsArrivingAtTheSameMoment...` and `internal/OperationBoundaryTest`: regression tests for the independent review of milestone 2B. More reports, status lookups and staff requests at the same moment than the pool has connections are all answered promptly while a public page is read (defect N1: a request used to hold one connection and wait for a second, and ten of them froze the site for 30 seconds); the bounds on reports are exact under simultaneous requests (N3); with every connection held, a request answers 503 `unavailable` after two seconds.
- `ConnectionPoolIT.whenThePoolIsUsedUp...`, `donations.DatabaseLostIT`, `identity.SessionCleanupIT`, `shared/ConnectionWaitTest`, `shared/DatabaseUnavailableTest` and `shared/TransactionsTest`: the three observations of the re-check of milestone 2B. With every connection held, a request answers 503 after one wait of two seconds whether or not it carries a session cookie (O1: a public page read with a cookie waited twice). A request whose connection is ended by the database while it waits there (a public page, a report, a confirmation, a session lookup, a status lookup) answers 503 `unavailable` with one warning line, records nothing and succeeds when repeated, while a cancelled statement still answers 500 with an error line (O2). The session clean-up logs one warning line for a run that gets no connection, and a later run removes the expired session (O3).
- `donations.RecordedWorkIT`, `identity.SessionWriteLostIT`, `shared/RequestWorkTest`, `identity/internal/WatchedSessionsTest` and more of `shared/TransactionsTest`: the independent check of that branch (findings P1 and P2). The connection is lost at a chosen statement by a trigger that ends its own backend, as the reviewer did (`support/ConnectionCut`). A report, a confirmation and a rejection whose session write is lost after their work is committed answer 201 and 200 with the work recorded once and one warning line; a public page read with a session is answered whole. A sign-in, a staff password step, a password change, a second factor and an enrolment whose session write is lost answer 500, never 503, with the stored session and the cookie unchanged. A sign-out that could not end the session answers 503 and keeps the cookie; one that ended it and then lost its audit record answers 500 and withdraws the cookie. `support/WritesOutsideTransactions`, applied to every test with `ConnectionNestingCheck`, fails a test during which a request wrote outside a transaction.
- `identity/EmailIT`, `identity/EmailDeliveryIT`, `donations/GiftEmailsIT` and `identity/internal/email/*Test`: email, scenario by scenario of `contract/tests/email-acceptance.md` (`e5_4_...` is scenario 5.4). Every integration test sends to one local mail catcher in a container (`support/SharedMailpit`, STARTTLS required with the certificate of `dev/mailpit`) and reads what was sent through its HTTP API (`support/MailCatcher`), as the acceptance harness does; a token is never read from the database or a log. Signing up in a test goes through the emailed link (`IdentityIntegration.register`). `EmailDeliveryIT` puts a scripted mail server behind the real outbox for retries, abandonment and key rotation, and searches the whole log at `TRACE` for every address, token, link and body. `EmailPreviewsTest` writes every email, from synthetic data, to `target/email-previews` for the owner's review.
- `donations/MyGiftsIT`, `donations/AccountDeletionIT`, `donations/ProfilePictureIT`, `donations/DonorAccountChecksIT` and `identity/StaySignedInIT`: milestone 3B, scenario by scenario of `contract/tests/account-acceptance.md` (`m2_7_...` is scenario 2.7). A person's own gifts and the claim of a guest gift with its tracking code, deleting a donor account with what remains, "stay signed in" for donors only, and profile pictures with their removal by the super administrator.
- `team/*IT` and `media/PictureEncodingTest`: the team of the About page, scenario by scenario of `contract/tests/team-acceptance.md` (the map is `docs/team-backend-acceptance-coverage.md`). The rules of the 2B review rounds hold for it from the start: an audit record of a success is in the transaction of what it describes (`TeamDatabaseLostIT`: the connection lost at the record of a publication, a creation, a replacement or a deletion stores nothing and answers 503), and every team answer is whole with no connection to be had once it has started; the three checks applied to every test pass on every team test.
- `donations/internal/EvidenceFilesIT`, `EvidenceSweepOverrideIT` and `EvidenceStoreTest`: the guards of the evidence sweep. Foreign files and a link are left alone and reported in one line; with no screenshot row, or more unknown files than the bound, nothing is removed and one error line and one refused audit record say how many were spared; an unknown file is held, kept seven whole days and then deleted, goes back by itself once the database knows it, and can be put back by hand; a file whose row says deleted is never held; a file whose row is still being committed is not swept however old it looks; the operator command goes on only when the exact number is typed.
- `identity.AuditBeforeSessionIT`, and more of `RecordedWorkIT`, `WatchedSessionsTest`, `RequestIdFilterTest` and `ApiExceptionHandlerTest`: the independent re-check of that correction (findings S1, Q1, Q2, the half-applied sign-in, the evidence files). With the connection lost at the audit record of a second factor (the reviewer's reproduction), an enrolment confirmation, a password change, a sign-up, a set-password, an enrolment or new recovery codes, the request answers 503, nothing of the operation is stored, the session and the cookie are what they were, and the same request sent again does all of it. A sign-in whose record or pending sign-in cannot be written answers 500 and stores nothing: no session, no cookie, no record. With no connection to be had once an answer has started, a report, a decision, a refusal, a page, a registration, a sign-in and a sign-out arrive whole. `support/AfterTheAnswerStarted`, applied to every test with `ConnectionNestingCheck`, fails a test during which a request asked for a database connection after its answer had started. An upload whose commit is lost keeps its file; the daily sweep removes a file that belongs to no stored screenshot.
- `support/ConnectionNestingCheck` is applied to **every** test (`junit-platform.properties`): a test fails if any thread of the application asked for a database connection while it held one, wherever that happened. A new path with that pattern therefore fails the first test that reaches it, with no load needed.

- `donations.*IT` and `donations/internal/*`: the fifteen giving and donation review operations over real HTTP against PostgreSQL, on the same harness as the identity tests. Each test method is named after the scenario of `contract/tests/donation-acceptance.md` it covers (`d4_7_...` is scenario 4.7). After every test, every giving and review answer it received is checked for `no-store`, no `ETag`, `Allow` on a 405, `Retry-After` on a 429 or 503, and validated against the contract's closed schemas. `EvidenceImagesTest` needs no database: it covers what the server writes from the pixels of a screenshot. `PaymentMethodOperatorIT` starts the operator command itself, under production rules, on a database that was never marked disposable; `ProductionProfileIT` covers the general fund on such a database.

- `money/*IT`: money out, scenario by scenario of `contract/tests/money-acceptance.md` (`mo4_8_...` is scenario 4.8). Disbursements with their proof and corrections, transfers and their undoing, a case's money (every case of the development dataset is checked against `CaseMoney`), a withdrawal erasing notes and proofs and neutralising transfer reasons on both ledgers, the order of checks, concurrency without deadlock, and the whole log at `TRACE` searched for every note, reason and proof marker.

`docs/m1b-backend-acceptance-coverage.md` maps all 220 security scenarios to these tests, and `docs/m2b-backend-acceptance-coverage.md` the donation scenarios; both say which ones need a browser or are not automated.

The application never reads `example.expected.json`. It computes every total from ledger rows.

The application never reads `golden/acceptance.json` either.
