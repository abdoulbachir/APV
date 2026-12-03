# Money out contract review (milestone 5A)

The contract for money out: disbursements, transfers, their corrections and the confirmation that keeps them from being recorded by accident. Contract and decisions only; no runtime code.

- Baseline: `main` at `71a798c` (milestone 4 merged).
- Branch: `contract/m5-money`.
- Contract version: 0.10.0 (minor bump; additive).
- Status: **accepted.** On 2026-12-02 the owner chose option A for every decision, adding to decision 1 a confirmation step so nothing is recorded by accident. The rules are in `money-out.md`.

| File | What |
|---|---|
| `money-out.md` | The rules |
| `tests/money-acceptance.md` | The acceptance scenarios |
| `M5A-review.md` | This file |
| `openapi.yaml`, `tests/negative-*.json`, `tools/`, generated types | 0.10.0 |
| `identity-and-security.md`, `case-administration.md`, `email.md`, `README.md`, `../docs/decisions.md` | The additions of `money-out.md` 15 |

## What is left after milestone 4

Everything the earlier contracts set aside for "milestone 5":

| Area | Where it was deferred |
|---|---|
| Disbursements (money handed to a beneficiary) and their reversal | CA 1, M4A decision 2 |
| Transfers between cases and the general fund, and their reversal; overflow above a goal | DL, FT 2 and 6, design doc |
| Payment-method screens (methods and versioned recipient details) | DL 2.5 |
| Other currencies (XOF) and mobile money for donors in Niger | owner decision of 2026-11-30 |
| Category management | M4A decision 12 |
| Staff management in the browser: invite, disable, roles, `can_disburse` | I&S 8 (operator command until then) |
| Reading the audit log | I&S 1.2 (`audit.read`) |
| The contact form and reading its messages | DL 2.3 ("Other"), M2A |

## What is already decided, and is not asked again

- **Ledger** (FT 1, 2): `disbursement` raises `delivered`; `transfer_out` and `transfer_in` move `allocated`; every correction points at one original, never exceeds it, is final; a transfer reversal writes both sides in one transaction.
- **Shortfalls** (FT 6): real events are always recorded; a new disbursement, a transfer out or a transfer-in reversal is refused while it would leave `available` below zero.
- **The general fund** (decisions, 2026-11-24): money reaches a beneficiary only through a case; the fund never disburses; it receives overflow and tops up cases.
- **Overflow** (design doc): money above a goal moves to the next open case (the staff choose which) or to the general fund; every move is a public ledger entry.
- **Who** (I&S 1.2): `disbursements.record` for the super administrator and administrators with `can_disburse`; `funds.transfer` for the super administrator only.
- **Recorded with a disbursement** (design doc): case, amount, date, how it was delivered, optional proof (photo or receipt), a note, who recorded it. **With a transfer:** from, to (either may be the fund), amount, reason, date, who.

### 0. How to split what is left

*Accepted 2026-12-02: option A.*

- **A (recommended). Three milestones, in this order.**
  1. **M5, money out:** disbursements, transfers, overflow, `can_disburse` granted by the operator command. Small and central: it makes `delivered` real and closes the case story (the "help delivered" email can then show the amount handed over).
  2. **M6, payment methods and currencies:** the payment-method screens with versioned recipient details, and XOF with mobile money. Together, as the owner decided for currencies ("with the payment-screens milestone").
  3. **M7, super administration:** staff in the browser (invitations by email, disabling, roles, `can_disburse`), categories, the audit log, the contact form.
- B. Two milestones: M5 money out with payment methods and currencies; M6 super administration. Fewer rounds, each much larger.
- C. One milestone for everything. One long contract and one very large review.

## Decisions for M5, money out

### 1. Does a disbursement need the super administrator's approval?

*Accepted 2026-12-02: option A, with a confirmation so nothing is recorded by accident (owner's condition), as `money-out.md` 7:*

- *The form never records on its first press. It shows a summary in words, "Record $300.00 handed over to HELP-031 (Amina) on 5 December 2026, in cash?", and only the second, explicit "Yes, record it" sends the request.*
- *The amount is shown formatted with its currency, so $3,000 typed for $300 is visible before it counts.*
- *A double press or a resent request records once: each disbursement carries an idempotency key, as donation corrections do (FT 2).*
- *If the case already has a disbursement with the same amount in the last 7 days, the summary says so ("A disbursement of $300.00 was recorded on 3 December") before the confirmation.*
- *The same confirmation for transfers and for reversals.*

The site's premise for cases is that administrators propose and the super administrator decides.

- **A (recommended). No: it takes effect when recorded, and the super administrator is told.** A disbursement records something that already happened (the help was handed over). Holding it back would make the public numbers wrong for a while. Every disbursement is audited, emailed to the super administrators (a staff email like the review emails), and can be reversed by them.
- B. Yes: an administrator's disbursement waits as "proposed" until the super administrator confirms it; only then is it in the ledger. Two-person control on money out, at the price of delays.

### 2. Who reverses a disbursement

*Accepted 2026-12-02: option A.*

- **A (recommended). The super administrator only.** Like donation corrections, which only the super administrator makes (DL 8). The person who recorded it asks them.
- B. Anyone with `disbursements.record`.

### 3. The proof of a disbursement

*Accepted 2026-12-02: option A.*

- **A (recommended). Optional, private, like payment evidence.** A photo or a receipt (JPEG or PNG; a PDF is not accepted, as for evidence), re-encoded by the server, readable only by staff with `disbursements.record` or `donations.confirm`, never public. Kept as long as the case exists, deleted when the case is withdrawn. The public ledger shows the entry (date, amount) and never the proof or the note.
- B. No proof on the site: proofs are kept outside it.

### 4. How a disbursement relates to "help delivered"

*Accepted 2026-12-02: option A.*

Marking a case delivered (M4) is a status; a disbursement is money.

- **A (recommended). They stay separate, and the screen links them.** Recording a disbursement never changes the status by itself. Marking a case delivered asks, if no disbursement was recorded, "Record the money handed over first?" with a link. The "help delivered" email shows the amount handed over when there is one ("$1,200 was handed over to the family"), and nothing about money otherwise.
- B. Marking delivered requires at least one disbursement.

### 5. Transfers, and overflow

*Accepted 2026-12-02: option A.*

- **A (recommended).** The super administrator transfers between any two published, non-withdrawn cases, or a case and the fund, in either direction, with a reason (public, one language at least, like an update) and a date. Overflow is not automatic: a case whose `received` is above its goal shows "Above goal: $X" on the staff screen with a "Transfer the surplus" action that proposes the fund or a chosen case. A transfer reversal (both sides) is the super administrator's too.
- B. Overflow is moved automatically to the fund when a case is closed.

### 6. Is a transfer's reason public?

*Accepted 2026-12-02: option A.*

- **A (recommended). Yes**, in the ledger, like the design doc says ("every move … visible in the ledger"): "Moved to HELP-031: goal reached" lets donors see where the surplus went. Written in one language at least, the other falling back. No private detail; staff are told so on the form.
- B. No: the public ledger shows only from, to, amount and date.

### 7. Emails about money out

*Accepted 2026-12-02: option A.*

- **A (recommended).** No new donor email in M5. The "help delivered" email gains the amount (decision 4). Transfers are visible on the public ledger; the donors of a case are not emailed when its surplus moves. The super administrators get a staff email for each disbursement recorded by an administrator (decision 1).
- B. Donors of a case are also emailed when its surplus moves to another case or the fund.

### 8. Limits

*Accepted 2026-12-02: option A.*

- **A (recommended).** One disbursement or transfer: 1 cent to 10,000,000,000 cents (FT 5). A disbursement or a transfer out never leaves `available` below zero (FT 6). Dates: not in the future, not before the case was published. "How it was delivered": cash, mobile money, bank transfer, in kind, other (a list, so it can be counted), and a note of at most 500 characters. A transfer's reason: 10 to 300 characters. Proof as payment evidence: 5 MiB, 40 million pixels.
- B. Other numbers.

## Backend review of `d416b62`, and what changed

The backend agent's review (vault, "Contract 0.10.0 Backend Review (d416b62)"): two medium-high, five medium, several low findings and nits, none changing an owner decision. All are taken in `money-out.md`:

| Finding | Change |
|---|---|
| M1 a resend refused instead of replayed | 7.2 and 11: the idempotency key is looked at right after the counters, as DL 11.2; test 3.6 |
| M2 proofs and the wrong directory | 3.2, 13: proofs live in the evidence storage and the evidence sweep knows them |
| M3 transfers and locks | 13: both cases locked in code order before the first entry; no operation locks a case it does not write; test 4.8 |
| M4 older corrections | 4 and `MoneyCorrection`: reason, note and author nullable; test 7.7 |
| M5 review flag and status | 3.1: only correction kinds flag a delivered or closed case; transfers move active and funded; disbursements never change a status; test 7.8 |
| M6, M7 withdrawal | 3.4: notes erased, proofs deleted, no new proof, transfer reasons overwritten with the neutral notice on both sides; test 7.6 |
| Dates | 3.1, 5: the start of the day in the organisation's zone |
| Money format | 9.1 and test 7.1 follow the email frame ("$1,200") |
| Staff email and withdrawal | 9.2: kept |
| Order of checks | 11: unknown codes 404, a date before publication 400 after the state, correcting a correction 404 |
| Nits | 7.2 replay shows the entry as it is now; 6 the fund's view not paged; 11 one declared permission is enough |

The backend's re-check of `0a65700` (vault, "Contract 0.10.0 Backend Re-check (0a65700)") confirmed every fix and found one medium point and three low ones, all taken: notes and transfer reasons recorded **after** a withdrawal are stored as empty and as the neutral notice (N1, 3.4, test 7.6b); gift confirmations and corrections still flag a delivered or closed case, as DL 9.3 (L1, 3.1, test 7.6c); a test of transfers against the featured renumbering (L2, test 4.10); a waiting staff notice is queued again with the neutral title at withdrawal (L3, 9.2); and the nits on older entries' dates, which notice replaces a reason, proof rows and lock wording.

