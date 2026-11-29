# Team of the About page: joint run evidence

Date: 2026-11-28. This is the coordinator's joint run of the team backend (`feature/team-backend` at `21eaa70`) and the team frontend on one tree. It is not acceptance: the independent review has not been done, and CI has not run on this tree.

## What was run

The whole harness of `tests/acceptance/` on the integration tree: real frontend build, real backend, PostgreSQL 18.7 in disposable containers, real cookies, nothing stubbed. Environment A is the dev profile (two fictional members seeded); environment B is production rules (HTTPS, a database never marked disposable, nothing seeded).

Result at `f813b62`: **143 PASS, 2 PARTIAL (10.15, 10.16), 0 FAIL.** Both backend logs: no identifier-shaped text, no ERROR line. Results: `tests/acceptance/results-2026-11-28-team.json`.

New checks:

| Script | Env | Checks |
|---|---|---|
| `t1.mjs` | A | 12: About page from the server with a photo and the title in the page's language; Contact page; "Another way" on the giving page; no access without the permission (7.12); create with a field error tied to its field and a name with markup shown as text (8.2); publication with unticked statements (7.11); photo of a published member with the statement per upload and no kept tick (6a.15, 6a.16); replacement in one step (old address 404, new bytes from the staff route, new picture on screen); order (4.10); French, dark theme, phone width; unpublish and delete |
| `t1p.mjs` | B | 5: empty team on a real database, no team section and no name in the page; create, private upload, publish with both statements, photo re-encoded to at most 800 pixels and served over HTTPS; an administrator without the permission refused 403 alike for the list, a member and a photo; unpublish; leak search |

The donation, pool and identity checks passed unchanged, which is the joint run's evidence that moving the picture code into the shared media module did not change evidence handling.

## What the run found

| Finding | Where | Outcome |
|---|---|---|
| The link after "Another way?" read "Contact" in English and French | Frontend | Reads "Contact us" / "Nous contacter" |
| After a replacement the managing screen could keep the previous picture | Frontend | Two causes, both corrected. An image element with the same address can be served from the browser's memory: the photo is now fetched from the staff route and drawn. And the screen re-read the photo only when its upload time changed, which has a precision of one second: it now re-reads after every upload. The server served the new file every time; `t-replace` now asserts that separately. |

## Unexplained

In `b3.mjs` (production rules), a staff sign-in in a tab that had just signed out did not reach the second-factor screen, and the script stopped there, in 2 of 15 runs on this tree. Both were the first run of that script after the backend started. The backend log had no error or warning. It did not recur in the eight runs made after diagnostics were added, including the final full run, so the answer the browser received was never captured. It was not seen in about eight earlier full runs on `main`. A fixed-window sign-in rate limit is a hypothesis, not a finding. The diagnostics stay in `b3.mjs`.

## Not covered

- The public picture route now exists outside the dev profile: only its happy path, the 404 after unpublishing and the `nosniff` header were checked here.
- Concurrency on the team operations, the rate limits of decision 6, the limit of 24 members, the picture decoder's refusals, the team photo sweep and its operator command, the link finding L1 of the evidence sweep.
- Keyboard-only use of the team screens, a screen reader, browsers other than Chromium.
- Anything under a lost database connection.

## After the independent review at 9134338 (2026-11-29)

The review did not accept `9134338`: T1 (medium), team answers written whole to the log at TRACE, unpublished members' texts included; L2 and L3 (low), reads following links in the photo directories, and the two photo roots allowed to be the same directory. The backend fixed all three (`feature/team-backend` at `e144e8d`).

The same review answered the open question of the joint run: the sign-in that did not reach the second-factor screen was refused 429 by the per-address limits (30 sign-ins in a fixed 15-minute window, 120 token reads a minute), which the backend does not log as errors. `b3.mjs` now resets the counters before that part.

Frontend changes from the same review: a field the server refuses on the team screens is named by its label; a session check refused with 429 says "too many requests". One of my commits (`c097e1b`) referred to a key that does not exist and broke the build: CI's frontend job failed on it. My type-check had used the root `tsconfig.json`, which checks no file; the project's check is `tsc -b`. Fixed in `8c4e840`.

Whole harness at `8c4e840`: 143 PASS, 2 PARTIAL (10.15, 10.16), 0 FAIL; both backend logs without identifier-shaped text or ERROR lines. Results: `tests/acceptance/results-2026-11-29-team-fixes.json`. CI green at `8c4e840`. The harness does not run the backend at TRACE and does not plant links, so T1, L2 and L3 themselves rest on the backend's tests until the re-check.
