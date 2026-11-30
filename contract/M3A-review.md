# Milestone 3A review: donor accounts

The contract for donor accounts: a signed-in donor's own gifts, claiming a guest gift with its tracking code, staying signed in, deleting a donor account, and profile pictures for donors and staff. Contract and decisions only; no runtime code.

- Baseline: `main` at `5062f73`.
- Branch: `contract/m3-donor-accounts`.
- Contract version: 0.7.0 (minor bump; see 1.4 for what changes in existing documents and schemas).
- Status: **approved.** The scope is the owner's decision of 2026-11-30. On 2026-11-30 the owner accepted every recommendation of section 2 unchanged (option A of questions 1 to 4 and of 5a, 5b and 5c), and the residual risk of point 4 of section 3. The contract was written as recommended, so no rule changed. The summary is in `../docs/decisions.md`.

Deliverables in this pull request:

| File | What |
|---|---|
| `openapi.yaml` | 0.7.0: 9 new operations (8 for the signed-in person under `/me`, tag My account; 1 for the super administrator, approved in question 5b), `staySignedIn` on sign-in, two optional fields on a public donor, 3 permissions, 3 error codes, their schemas and responses |
| `donor-accounts.md` | The rules, in the style of `donation-lifecycle.md` and `team-members.md`, with the threat table (section 12) |
| `tests/account-acceptance.md` | The acceptance scenarios the implementation must pass |
| `tests/negative-*.json` | 10 wrong responses, 12 wrong requests and 6 damaged contracts that the checks must reject |
| `tools/check-openapi.mjs`, `tools/generate-public-types.mjs` | The tag My account; four new rules (1.3); a separate `AccountOperations` interface |
| `identity-and-security.md`, `donation-lifecycle.md`, `media-and-privacy.md` | The additions listed in 1.4 |
| `src/api/generated/*.ts` | Regenerated |
| `backend/…/ExampleFixtureIT.java` | The one assertion that tracks the contract version, 0.6.0 to 0.7.0, as in milestones 2A and 0.5.0 |
| `M3A-review.md` | This file |

"DA" is `donor-accounts.md`. "I&S" is `identity-and-security.md`. "DL" is `donation-lifecycle.md`. "M&P" is `media-and-privacy.md`.

## 1. What the contract adds

### 1.1 Operations

| Method | Path | Who | Purpose |
|---|---|---|---|
| GET | `/me/donations` | Signed in, `donations.read_own` | The account's gifts, newest first, paginated |
| POST | `/me/donations/claim` | Signed in, `donations.read_own` | Link a guest gift with its tracking code |
| POST | `/me/delete` | Signed-in donor, `account.delete_own` | Delete the account, with the current password |
| GET | `/me/picture` | Signed in, `account.picture` | The picture's settings |
| POST | `/me/picture` | Signed in, `account.picture` | Upload or replace the picture |
| GET | `/me/picture/file` | Signed in, `account.picture` | The stored copy, for the person's own screen |
| POST | `/me/picture/settings` | Signed in, `account.picture` | Description, and the consent to show it |
| POST | `/me/picture/delete` | Signed in, `account.picture` | Remove the picture |
| POST | `/admin/donations/{donationId}/picture/delete` | Super administrator, `donations.confirm` | Remove the picture shown beside a gift (question 5b) |

And one change to an existing operation: `POST /auth/login` takes an optional `staySignedIn`.

Every change is a `POST`, needs the CSRF token and passes the origin check (I&S 9.1, 9.2). Every answer is `no-store`. Nothing takes an account identifier: everything under `/me` acts on the session's own account, and the staff operation names a gift, never an account.

### 1.2 How it stays inside the accepted design

- **The tracking code is the only proof** of a claim (DL 3.1). Nothing is matched by email or name.
- **A claim never reveals more than the code did.** The owner's view of a gift (`MyDonation`) holds what the status page shows, the corrections and how the gift is listed: no payer name, contact, payment reference, public name, note, staff identity or tracking code. `npm run validate` refuses any other property. DA 2 says why.
- **"Stay signed in" is the same server-side session**, with a longer lifetime and a cookie that survives the browser closing. No second token, nothing in storage. It ends through the two mechanisms of I&S 6.3 like any session; DA 4 lists each event.
- **Pictures** reuse the decoder limits, the re-encoding, the site-wide decoding brake and the address rules of payment evidence and team photos (M&P 1 to 4). A picture is never public before it is described and its owner chose to show it.
- **The order of checks is I&S 4.3, unchanged.** Secrets (password, tracking code) are checked at step 8 after their counters.
- **Staff sessions are unchanged.** The box has no effect on a staff account; staff cannot delete themselves.

### 1.3 Tooling

`check-openapi.mjs`: the tag My account joins the non-public family. Four new rules, each proved by a damaged contract: `MyDonation` may hold only the status fields and the listed extras; `DeleteAccountRequest` requires `currentPassword`; `LoginRequest.staySignedIn` is an optional boolean; and the two picture-description fields of `PublicDonor` exist and are not required. `generate-public-types.mjs`: the eight operations under `/me` are emitted as a separate `AccountOperations` interface with `accountPaths`, so `IdentityOperations` keeps its operations; the staff removal joins `DonationOperations`. Fixtures and their tools are unchanged (point 8 of section 3).

`npm run validate` passes on Node 24: Redocly lint clean; 9 public and 46 non-public operations; 120 examples; 996 references; 91 closed object schemas; 135 wrong requests and responses and 66 damaged contracts rejected; fixtures (8 documented examples reproduced, 53 broken fixtures rejected), the full dataset (1812 responses), golden results and frontend mock parity (1838 responses) pass; generated types match.

### 1.4 What changes in existing documents and schemas

| Where | Change |
|---|---|
| I&S, top | A dated note listing every place marked **[0.7.0]** |
| I&S 1.2 | `donations.read_own` operational; `account.picture` and `account.delete_own` added |
| I&S 1.3 | The gift history and the claim point to DA 2 and 3 |
| I&S 2.1 | Deletion of a donor account is the one exception to "disabled, not deleted" |
| I&S 4.2 | The cookie's lifetime: `Max-Age` for a stay-signed-in donor session |
| I&S 4.4 | A row for stay-signed-in donor sessions; "There is no remember me" replaced |
| I&S 4.5, 6.2, 7.1, 7.2, 10.1 | Rotation keeps the deadlines; deletion ends all sessions; the new password and tracking-code checks and their counters; the new audit events |
| DL 3.1, 12.2, 18 | Pointers to DA; a claim draws on the status-lookup counters |
| M&P 2, 6, 7 | The profile picture's condition (described and chosen to be shown), the picture column made operational, the requirement recorded |
| `LoginRequest` | `staySignedIn`, optional. A request sent by a 0.6.0 client is still valid. |
| `PublicDonor` | `avatarAlt` and `avatarAltLanguage`, optional, present whenever `avatarUrl` shows an account's picture. Every 0.6.0 answer stays valid, so the backend's current answers pass the schema until 3B. |
| `Permission`, `ErrorCode` | Three values each, added |

Consequences for the other side:

- **Frontend.** The generated types gain `AccountOperations`, the new schemas and enum values, `staySignedIn`, and the two optional donor fields. All additive: no frontend code changes, and the mock's answers stay valid.
- **Backend.** One test assertion tracks the contract version (0.7.0). Until milestone 3B the backend ignores the new part of the contract: its answers are valid 0.7.0 answers because the new public fields are optional.

## 2. Questions for the owner

**Accepted 2026-11-30: every recommendation, unchanged.** Each heading below is marked; the options are kept for the record.

### Question 1 — Sign-up in production

*Accepted 2026-11-30: option A.* Not a new question; a reminder. I&S 2.2 keeps public sign-up closed in production until the site can prove who owns an email address (owner decision 1 of 2026-11-25). Until then the only accounts in production are staff accounts, and nothing in this milestone reaches a donor there.

- **A recommended. Keep it closed until address proof exists.** Milestone 3 is built and tested with sign-up open in development and test, as milestone 1 was. Opening production is its own decision, with the email work it needs.
- B. Open it after milestone 3B without address proof. Anyone could then pre-claim an address (I&S 2.2, "Preclaimed addresses"), and question 5b becomes urgent.

### Question 2 — What the owner sees of a gift

*Accepted 2026-11-30: option A.*

- **A recommended. What the status page shows, the corrections, and how it is listed (DA 2).** A claim then never shows more than the tracking code already did.
- B. Also the donor's own payer name, contact and public name. Useful to the donor, but anyone who obtains a tracking code could claim the gift and read them.

### Question 3 — Lifetimes of "stay signed in"

*Accepted 2026-11-30: option A.*

- **A recommended. 7 days idle, 30 days absolute.** Thirty days is the longest NIST SP 800-63B allows between authentications at its lowest assurance level; a week unused asks again.
- B. 30 days idle, 90 days absolute. Fewer sign-ins; a lost phone stays signed in for up to three months.
- C. 24 hours idle, 7 days absolute. Little more than today's 24 hours.

### Question 4 — Names on gifts when an account is deleted

*Accepted 2026-11-30: option A.*

The owner said gifts stay counted and are unlinked. A gift listed by name keeps the name the donor typed for it, which DL 14.1 keeps for ever.

- **A recommended. The donor chooses, on the deletion screen.** `hideNameOnGifts` is required, with no default: true lists every linked named gift without the name from then on (the "show less" of DL 8.4); false leaves listings as they are.
- B. Names always stay. Simplest; a person who wants to disappear from the lists asks the organisers.
- C. Names are always removed. The donor list changes for every deletion, including donors who were proud to be named.

### Question 5 — Pictures

**(a) Pictures in the recent-supporters row of the home page.** *Accepted 2026-11-30: option A.* Today the owner's default is no picture.

- **A recommended. No picture there in this milestone.** The row moves, is small, and is the first thing every visitor sees; the case pages show the picture. Revisit once removal (b) has been used for a while.
- B. Show them, with `avatarUrl`, `avatarAlt` and `avatarAltLanguage` added to `RecentDonor` under the same conditions as the case list.

**(b) Can staff remove a donor's picture.** *Accepted 2026-11-30: option A.*

- **A recommended. Yes: the super administrator removes a picture, naming the gift it is shown beside (DA 6.5).** With a reason, audited; the account may upload another, which starts not shown; repeated abuse is handled by disabling the account with the operator command. The review screens never learn which account it is.
- B. Yes, and every picture waits for approval before it can be shown. Nothing offensive is ever public, at the price of a review queue for one person.
- C. No. Only the person and the deletion of the account remove a picture. With open sign-up, nothing then stops an offensive picture beside a named gift.

**(c) Size and format.** *Accepted 2026-11-30: option A.*

- **A recommended.** As sent: JPEG or PNG, at most 5 MiB and 40 million pixels (the limits of payment evidence), at least 128 pixels on the shorter side. Stored: re-encoded, scaled down to fit 256 by 256 pixels, never cropped, without metadata. 10 uploads an hour per account; 1 GiB of pictures in total.
- B. The same with a centred square crop. Uniform pictures, but a crop can cut a face.
- C. Other numbers. They change four lines of DA 6 and two schema bounds.

## 3. Points to know

Not questions, but choices the owner or the reviewers may want to see.

1. **Sign-up is closed in production** (question 1). This milestone matters to donors only once it is opened.
2. **A stolen tracking code can be claimed before the donor claims it.** The donor then gets 409 and contacts the organisers, quoting the reference. The code was already the only proof of a guest gift; claiming does not change what it reveals (DA 2).
3. **A deleted account's gifts can be claimed again** with their codes, by whoever holds them, including the same person under a new account.
4. **A claimant can show their own picture beside another person's named gift** if they hold that gift's code and it is listed by name. Removal (5b) and "show less" (DL 8.4) repair it. *Accepted by the owner on 2026-11-30 as a residual risk, removal under 5b being the remedy.*
5. **No "sign out everywhere".** Changing the password ends every other session, of any lifetime.
6. **The picture description is in one language**, which is named and never translated, like a name. Team photos need both languages because the organisers write them; a donor writes one.
7. **Staff pictures beside case updates** wait for milestone 4; `CaseUpdate` will gain the same description fields then.
8. **The two new public donor fields are optional in the schema** although always present with an account's picture. This keeps every 0.6.0 answer valid, so neither the backend nor the frontend breaks before milestone 3B. The fixtures are unchanged: their sample donor picture (on the fund, `D1`) predates accounts and has no description, and the fixture bytes are pinned by an accepted golden test that a change would need its own review for. Milestone 3B decides whether those sample pictures stay as they are or are dropped when pictures come from accounts.

## 4. Review status

| Check | Result |
|---|---|
| Redocly lint | Pass |
| References, examples, closed schemas, audiences | Pass: 996 references, 120 examples, 91 closed object schemas |
| Operations | 9 public, 46 non-public |
| Wrong responses and requests rejected | 135 (22 new) |
| Damaged contracts rejected | 66 (6 new) |
| Fixtures, full dataset, golden results | Pass, unchanged |
| Frontend mock parity | Pass: 1838 responses |
| Generated types match the contract | Pass |
| Accepted behaviour changed | "There is no remember me" (I&S 4.4), as the scope asks; nothing else |
