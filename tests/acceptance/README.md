# M1B joint identity acceptance harness

Drives the real production frontend build in Chromium against the real Spring Boot backend and real PostgreSQL. No identity response is mocked. It is run by hand; no CI workflow runs it. Results of the run of 2026-11-25 and what they mean: `docs/m1b-acceptance-evidence.md`.

It needs the backend, so it runs on the integration branch, not on the frontend branch alone.

## Run

```bash
tests/acceptance/setup.sh            # about three minutes; creates everything, all of it new
cd tests/acceptance
node b1.mjs && node b2.mjs && node b3.mjs && node b4.mjs    # production rules, HTTPS; about 20 minutes
node m2p.mjs                                                 # donations under production rules
node a1.mjs && node a2.mjs && node a3.mjs && node m2.mjs && node m2b.mjs   # dev profile, HTTP preview; about 3 minutes
node m3.mjs && node e1.mjs                                   # donor accounts, then email (about 10 minutes)
node m4.mjs && node m5.mjs                                   # case administration, then money out (about 10 minutes)
node m6.mjs                                                  # currencies (about 10 minutes, one of them waiting for a counter)
node m7.mjs                                                  # super administration, last: it reorders the methods (about 15 minutes, most of it waiting for new codes)
node m8.mjs                                                  # site administration, after m7: it adds and reorders categories
node ad.mjs                                                  # email addresses (contract 0.13.2), after m8
./teardown.sh
```

Needs Docker, Java 21, Node 24 and `openssl`. Ports 8080, 8081, 4173, 8443, 55432, 55433, 51025 and 58025 must be free. Chromium comes from `npx playwright install chromium` if it is not already cached.

Run the scripts in that order and one at a time: `b2` to `b4` continue with the accounts `b1` created, and all of them write `evidence/results.json`.

## What setup creates

- Two PostgreSQL 18.7 containers with their own names, ports and volumes: `apv-m1b-accept-dev` (marked disposable when created) and `apv-m1b-accept-prod` (never marked). `setup.sh` refuses to run if either name already exists, and never connects to any other database.
- A mail catcher, `apv-m1b-accept-mail` (Mailpit, the image of `compose.yaml`, no volume): SMTP on 51025 with STARTTLS required and the backend's non-secret local certificate, its API on 58025. Only environment A sends to it; every link starts with `http://127.0.0.1:4173`. Environment B keeps email off, as production does until the provider is configured, so sign-up stays closed there. Since contract 0.8.1 every sign-up in env A goes through its emailed link (`signUpByEmail` and `donorByEmail` in `lib.mjs`).
- `env/`: random database passwords and keys for this run, a self-signed certificate, and a synthetic breached-password list of production size made by the backend's own test generator (2 GB; not breach data).
- Four processes: the `dev` backend on 8080, the production-rule backend on 8081, `vite preview` on 4173, and `tls-proxy.mjs` on 8443, which serves `dist` with the project's policy headers and forwards `/api` and `/media/public` unchanged.

`teardown.sh` removes the processes, the three containers, the two volumes and `env/`. `env/` and `evidence/` are ignored by git; `evidence/` holds logs that print the development accounts' passwords.

## Files

| File | Covers |
|---|---|
| `b1.mjs` | Closed sign-up, operator provisioning, credential redemption, enrollment and the QR decoded offline, cookie attributes, sign-out, second-factor challenge, code and recovery-code replay |
| `b2.mjs` | Regeneration, password rules and change across three browsers, signed-in refusals, token lifetime and location, idle, absolute and pending expiry, the fifth wrong code |
| `b3.mjs` | A stale token on every `POST`, a lost answer after every state change, one browser changing identity under an open tab, announced changes between tabs |
| `b4.mjs` | The four refused sign-ins, the process list during an operator command, a whole staff journey searched for leaks (URLs, referrers, console, storage, server logs, audit rows), backend stopped and restarted |
| `a1.mjs`, `a2.mjs` | Sign-up, policy headers, framing, theme before paint, eight screens in two languages, two themes and two widths, contrast, keyboard, field semantics, public pages with a session cookie |
| `csrf500.mjs`, `csrfrace.mjs`, `devclock.mjs`, `oldid.mjs` | Plain HTTP reproductions of findings 2, 3 and 5, and the check that an old identifier is dead after a password change. They talk to the `dev` backend on 8080. After `a1` and `a2` the address is throttled: clear `auth_throttle` in the harness's `dev` database before `devclock` and `oldid`. |
| `a3.mjs` | After the owner's manual test: the header's "Sign in" or "My account", no page reading `GET /me` twice, one message for a wrong password, the short-password mark, the header that stays at the top, sign-out seen from another tab |
| `m2.mjs`, `m2b.mjs` | Milestone 2B in the dev profile: report, receipt, screenshot, status, review, confirm, refund, reject and reopen, manual entry; then presentation, keyboard, lost answer, stale token, double press, card-shaped value, access, a staff session lost mid-review. Results and limits: `docs/m2b-acceptance-evidence.md` |
| `m2p.mjs` | Milestone 2B under production rules: the fund on a real database, giving closed until the operator activates a method, report over HTTPS, review, an administrator without the permission, leak search. Run after `b1`. |
| `n1.mjs` | B | Review defect N1: simultaneous reports and status lookups beyond the pool size are answered promptly. Run after `m2p.mjs`. |
| `t1p.mjs` | B | Team of the About page under production rules. Run after `b1.mjs`. |
| `t1.mjs` | A | Team of the About page, About and Contact pages, "Another way" on the giving page. |
| `e1.mjs` | A | Email (contract 0.8.0, 0.8.1): the sign-up message itself, a used and a replaced link, an address that already has an account, a lost answer on the finishing page, reset by email (and for staff), changing and proving the address, gift emails to a guest and an account, opting out, a silent rejection, and every link token searched for in addresses, referrers, storage, consoles and the backend log. The 10-minute gift hold is shortened with SQL in the harness's database. Run after `m3.mjs`. |
| `m7.mjs` | A, B | Super administration (contract 0.12.0): the re-check and its refusals, a method from creation to deactivation through the screens, a stale publication from a second session, an administrator from added to recovered, lost answers, one email per change, links searched for where they must not be; the email-off server offers no change. Run last. |
| `m8.mjs` | A, B | Site administration (contract 0.13.0): the three new dashboard cards and what an administrator sees instead, a category from creation to deactivation and what the public pages and the case form then offer, the contact form signed out and signed in, its refusals, hidden field, per-address and site limits, the organisers' copy with the sender as Reply-To, the messages screen, the audit log screen, its signed cursor and who acted, the name rule, leaks; with email off, a message stored and nothing queued; the M8 review's fixes (a draft's inactive category in the case editor, encoded words in the organisers' subject, no-break spaces at a name's ends, the messages cursor within one second, refusals on the messages screen, the audit filters at phone widths, a failed event read, a tracking code joined to a letter); the re-check's R1 (a tracking code next to a letter or digit outside the Basic Multilingual Plane); the cleanup after M8 (a card number in a recipient label or the instructions, refused on the screen and over HTTP; every email subject written as encoded words) |
| `ad.mjs` | A, B | Email addresses (contract 0.13.2, I&S 2.1, tests 1.4b to 1.4e): every address of `contract/tests/email-addresses.json` over HTTP at sign-up, sign-in, a new sign-up link, a reset, the audit log's person filter and the contact form, each with the list's code; every accepted address receives its email and none is abandoned; the screens refuse an address with a dot first, last or twice before the "@" before anything is sent (sign-up, sign-in, contact form, a gift's address for updates, adding an administrator, the audit filter); a whole sign-up with an unusual address, then an address change to a refused one; `create-admin` refuses and accepts. From 0.13.2: an empty address is `required` where the address is required and `too_short` where it is optional, and "😀@b.c" is `too_short` (length in code points); the nine screens read the address as typed: a domain outside ASCII, a Kelvin sign, an address literal, a quoted part, a display name and a 256-character paste are refused by the site on the field, nothing sent; white space at an end, ASCII or not, is trimmed and the address sent; adding an administrator puts focus on the refused field |
| `u1.mjs` | A | The owner's second manual round: pages open at the top, every form problem shown at once, the fund page and its entries, recent supporters (fund, cases, home), sign-in destination and staff dashboard, review search by reference, a hidden private screen kept. Run after `m2b.mjs`. The two checks that scroll (pages open at the top; every giving-form problem at once) ask for reduced motion: the site scrolls smoothly, and a click during that scroll could miss on a slow browser. |

Any script runs in Firefox or WebKit with `APV_BROWSER=firefox` or `APV_BROWSER=webkit` (Chromium by default). WebKit on Linux needs `libwoff1` and `libavif16`.
On macOS, Playwright's Firefox does not start (macOS 27). Run it in Playwright's Linux image instead: `./browser-server.sh` after `setup.sh`, then `APV_BROWSER=firefox APV_BROWSER_WS=ws://127.0.0.1:53333/ node <script>.mjs`. The container passes ports 4173, 8443, 8080 and 8081 to this machine, so the pages keep their origins; `teardown.sh` removes it.
| `r2.mjs` | R2 and R3: a sign-out carrying two session cookies ends only the caller's session; a malformed session cookie is an unknown cookie. Deterministic. Exit 1 on a defect. |
| `r1.mjs` | R1: sign-out racing a password change, 150 rounds; clears the counters itself. Exit 1 if a 204 sign-out leaves the new cookie signed in. |
| `lib.mjs`, `ui-checks.mjs` | Browser profiles with full observation, fault injection on real requests, TOTP, QR decoding, presentation checks |

## How faults are produced

- **Stale token**: the page's next `POST` is sent on with a genuine token the server issued to another session. The server answers.
- **Lost answer**: the page's next `POST` is really sent and processed; its answer is discarded before the page sees it.
- **Time**: the stored session's last-access time or deadline is moved into the past with SQL in the harness's own database.
- **Rate limits**: counters in the harness's own databases are cleared between groups, because every request comes from one address. In the `dev` profile they are cleared continuously (finding 5).

## Known limits

- The first run of 2026-11-25 was done from a scratch directory. The whole sequence was then run from this location at `bfb1abb` (`results-2026-11-25-rerun-bfb1abb.json`).
- `b1` and `b3` wait for a new 30-second step before each authenticator code, which is most of their running time.
- Headless Chromium only. No back-forward cache restoration, screen reader or password manager.
