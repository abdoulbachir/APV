# Milestone 3: donor accounts, acceptance evidence

Date: 2026-11-30. Contract 0.7.0 (`contract/donor-accounts.md`, decisions in `contract/M3A-review.md`). Merged on `main`: PR #27 (contract, `f09def5`), PR #28 (completed cases page, `cc50343`), PR #29 (backend, `429cb19`), PR #30 (frontend, `96e4b85`).

This records what was run and found. It is not a claim that every scenario has passed or that the platform is ready for production.

## Scope

Owner's choice for M3: My gifts; claiming a guest gift; stay signed in for donors; the completed cases page; deleting one's account; profile pictures for donors and staff. Sign-up stays closed in production until an email milestone, so the donor features can only be used in the dev and test profiles for now.

## What was run

The whole harness of `tests/acceptance/`: real frontend build, real backend, PostgreSQL 18.7 in disposable containers, real cookies, nothing stubbed. Environment A is the dev profile; environment B is production rules (HTTPS, an unmarked database, nothing seeded, test-only secrets).

| Tree | Browser | Result |
|---|---|---|
| `c14cbcf` (backend `4262910` + frontend `427547b`; identical to `main` at `96e4b85`) | Chromium, Firefox, WebKit | 174 PASS, 2 PARTIAL (10.15, 10.16), 0 FAIL each |
| `8ce7756` (the above plus the logo, PR #31) | Chromium | 174 PASS, 2 PARTIAL, 0 FAIL |
| `30fa123` (completed cases page alone) | Chromium, Firefox, WebKit | 165 PASS, 2 PARTIAL, 0 FAIL each |

In every run both backend logs had no identifier-shaped text and no ERROR line. Results per browser: `tests/acceptance/results-2026-11-30-m3.json` (Firefox and WebKit from `c14cbcf`, Chromium from `8ce7756`; public picture tokens replaced by `TOKEN`).

Backend `./mvnw verify` at `4262910`: 197 unit and architecture tests and 563 integration tests, 0 failures. Frontend CI steps (type-check, real and mock builds with their checks, 33 unit tests, intercepted browser journey) passed on each frontend head, and CI was green on every PR.

New checks:

| Script | Env | Checks |
|---|---|---|
| `m3.mjs` | A | 9: stay signed in (donor cookie ends at the 30-day deadline, without the box a browser-session cookie, staff unaffected by the box); My gifts shows reference and state and nothing private; claim by tracking code (one request, field emptied, 409 for a second account, 404 for a wrong code, code kept out of addresses and storage); the super administrator confirms a named gift; picture upload stored hidden, showing it needs a description, then shown beside the named gift with that description as its text alternative; removal by the super administrator with a reason (204, gone from the public list and the donor's page); My gifts and Delete my account in EN/FR, light/dark, 360/1440 px with keyboard order; deletion (wrong password refused on its field with no change; then account erased, notice on sign-in, old password refused, gift kept unlinked and listed without the name); no code or password in any address, Referer or storage |
| `u1.mjs` | A | `u-completed-cases`: `/completed` reached from the home page lists exactly the completed cases, each with its status instead of a deadline, no sort menu, and the case page leads back to it |

The identity, donation, team and pool checks passed unchanged.

## What was found

| Finding | Where | Outcome |
|---|---|---|
| F1 (medium, coordinator's review of the backend): with `hideNameOnGifts: true`, deletion hid only confirmed named gifts. A reported or rejected gift asking to be named could later be confirmed with the name. | Backend | Fixed in `4262910`: such requests become anonymous and their public name is cleared, recorded in history and audit. A test fails on `75e44bc` and passes with the fix. Contract wording of the rule clarified; schema unchanged. |
| Owner point 2: a disabled account's picture was still served. | Backend | Hidden while the account is disabled (`75e44bc`). |
| On a wrong password, Delete my account lost its error message: a 401 made the screen refresh the session and remount. | Frontend | A refused password no longer triggers the refresh (`427547b`). |
| The stale sign-in check (4.14) read a ticked "stay signed in" box as a kept value. | Harness | `b3.mjs` reads boxes as ticked or not (`427547b`). |

## Not covered

- Idle expiry after 7 days and the 30-day absolute end were checked as cookie deadlines, not by waiting.
- Profile pictures of staff members in the browser; the picture refusals (format, 5 MiB, 40 Mpx, under 128 px) and the 10-uploads-an-hour limit; claim throttles. These rest on the backend's tests.
- F1's scenario (a rejected named gift, then deletion) and the disabled-account picture rest on the backend's tests, not the browser.
- Production profile (environment B) for the M3 screens: sign-up is closed there.
- A screen reader and a password manager (10.15 and 10.16 stay PARTIAL), and anything under a lost database connection.
- The owner has not done a manual test of M3. The French wording of the new screens waits for the final translation review.
- The frontend has had no review independent of its author.
