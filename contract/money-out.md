# Money out contract

Rules behind the Money administration endpoints of `openapi.yaml` (version 0.10.0): recording the help handed to a beneficiary (disbursements), moving money between cases and the general fund (transfers), correcting either, and what the public and the donors see of it. The frontend and the backend each implement against this document in milestone 5B. Nothing here is implemented yet.

Status: **accepted.** The owner approved the scope and the decisions of `M5A-review.md` on 2026-12-02: every recommendation, with one answer of their own (decision 1: a disbursement takes effect when recorded, **with a confirmation step so nothing is recorded by accident**).

Rule labels: **[Approved]** a rule of an accepted contract or an owner decision restated here; **[Approved, decision N]** owner decision N of `M5A-review.md`; **[M5 design]** technical design accepted with this contract.

"FT" is `financial-terms.md`. "DL" is `donation-lifecycle.md`. "I&S" is `identity-and-security.md`. "CA" is `case-administration.md`. "E" is `email.md`.

Additive: new operations and permissions, an optional reason on public transfer entries, and the amount handed over in the "help delivered" email. No accepted answer changes meaning.

## 1. What this adds

| Area | What | Section |
|---|---|---|
| Disbursements | Record the help handed to a beneficiary, attach a private proof, correct it | 3, 4 |
| Transfers | Move money between two cases, or a case and the general fund; undo it | 5 |
| Staff view of a case's money | Goal, received, delivered, available, surplus, disbursements, transfers | 6 |
| Confirmation | A summary in words before anything is recorded; once only | 7 |
| Public | A transfer's reason on the ledger | 8 |
| Emails | The amount handed over in "help delivered"; a staff email per disbursement | 9 |

**Not in this version:** payment-method screens and other currencies (milestone 6); staff in the browser, categories, the audit log, the contact form (milestone 7). **[Approved, decision 0]** Until milestone 7, `can_disburse` is granted with the operator command `set-can-disburse` (I&S 8.1). **[0.12.0]** From version 0.12.0 the super administrator also sets `can_disburse` in the browser (`super-administration.md` 4.8).

## 2. What is already decided

**[Approved]** (FT 1, 2, 6; decisions of 2026-11-24; I&S 1.2)

- A `disbursement` raises `delivered`; a transfer writes `transfer_out` on one side and `transfer_in` on the other, one amount, one date, one transaction.
- Every correction points at one original, never exceeds what is left of it, and is final. A transfer reversal writes both sides in one transaction.
- Real events are always recorded. A new disbursement, a transfer out and a transfer-in reversal are discretionary: refused while they would leave `available` below zero, 409 `money_exceeds_available`.
- The general fund never records a disbursement. Money reaches a beneficiary only through a case.
- `disbursements.record`: the super administrator and administrators with `can_disburse`. `funds.transfer`: the super administrator only.

## 3. Disbursements

### 3.1 Recording

`POST /admin/cases/{code}/disbursements` with an `Idempotency-Key` (7.2). **[Approved, decision 1]** It takes effect when recorded: the ledger entry is public from the next request, `delivered` rises, and an administrator's disbursement is emailed to the super administrators (9.2).

| Field | Rule **[Approved, decision 8]** |
|---|---|
| `amount` | 1 to 10,000,000,000 FCFA (FT 5; **[0.11.0]** whole FCFA, `currencies.md` 2), and not more than the case's `available` (FT 6) |
| `deliveredOn` | The day the help was handed over: not in the future in the organisation's zone, not before the day the case was published. **[M5 design]** The ledger entry's instant is the start of that day in the organisation's zone, so a correction recorded the same day is never dated before it (FT 2.4). |
| `method` | `cash`, `mobile_money`, `bank_transfer`, `in_kind`, `other` |
| `note` | Private, optional, at most 500 characters, the text rules of CA 2.2 with line breaks |

- **Which cases.** Any published case, whatever its status, a withdrawn one included: handing over help is a real event. Not a draft or a case in review (409 `case_state_conflict`), never the general fund (409 `case_state_conflict`, the fund never disburses).
- **Who.** `disbursements.record`. The server records the account and the instant; neither can be sent.
- **No status change.** **[Approved, decision 4]** Recording a disbursement never changes the case's status, and never raises the review flag. **[M5 design]** Disbursements and transfers never flag a case; the correction kinds (a disbursement correction, a transfer reversal) flag a `delivered` or `closed` case for review, as FT 9 says, and gift confirmations and corrections still do, as DL 9.3 says; a transfer moves `active` ⇄ `funded` with the goal, as a gift does (FT 9). Marking it delivered stays the action of CA 6.4.

### 3.2 The proof

**[Approved, decision 3]** Optional and private, the rules of payment evidence (DL 4): JPEG or PNG judged by content, at most 5 MiB and 40 million pixels, re-encoded by the server, metadata dropped, never stored as sent.

| Operation | Rule |
|---|---|
| `POST /admin/disbursements/{entryId}/proof` | The file as the body. Replaces an earlier proof. |
| `GET /admin/disbursements/{entryId}/proof` | Served as evidence is (DL 4.4): `no-store`, `nosniff`, inline, sandboxed. |
| `POST /admin/disbursements/{entryId}/proof/delete` | Removes it. |

- **Who reads and changes it:** `disbursements.record` or `donations.confirm`. Never public: no public address, no mention in a public answer, an email or a log.
- **Stored with payment evidence** **[M5 design]**: in the evidence storage, under its own random key, and known to the evidence sweep (DL 4.3), which never mistakes a proof for an unknown file.
- **Kept** while the case exists; deleted when the case is withdrawn (CA 6.6), its file removed by the evidence sweep. **After a withdrawal** a disbursement can still be recorded (a real event), but no proof can be added to it: 409 `case_state_conflict`.

### 3.3 Correcting

**[Approved, decision 2]** Only the super administrator: `POST /admin/disbursements/{entryId}/reversals`, permission `disbursements.correct` (new, super administrator only), with an `Idempotency-Key`.

| Field | Rule |
|---|---|
| `amount` | 1 cent up to what still stands of the disbursement (FT 2) |
| `reason` | `recorded_in_error`, `wrong_amount`, `wrong_case`, `money_returned`, `other` |
| `note` | Private, required, 1 to 500 characters |

It writes one `disbursement_reversal` correcting the disbursement, dated when recorded (FT 2.4). A reversal is a real event, never refused for a shortfall. `money_returned` is the one where money came back from the beneficiary; the others repair a record. The screen asks first: "Did money come back from the beneficiary?" (as DL 8.1 for gifts).

### 3.4 Withdrawal

**[M5 design]**, in the spirit of CA 6.6 (the person's content disappears, the numbers stay): withdrawing a case, in the same transaction,

- erases the notes of its disbursements and of their corrections (private text about the person, like the private record), and deletes its proofs;
- overwrites the public reason of every transfer and transfer reversal touching the case, on both sides, with the neutral notice of CA 6.6;
- keeps every amount, date, method and ledger entry.

**After a withdrawal** the same holds for what is recorded later: a disbursement, a correction or a transfer touching the case can still be recorded (real events), but the server keeps no note sent for it (stored as empty) and stores the neutral notice as the public reason of any transfer or undo touching it, whatever reason was sent. The screens say so before the summary. The neutral notice used as a reason is the notice's sentence (CA 6.6), not its title.

## 4. Disbursement data

| Staff-visible field | Notes |
|---|---|
| Ledger entry identifier, case, amount, `deliveredOn`, `method`, `note` | The note and method are staff-only |
| Recorded by, recorded at | The account and the instant |
| Disbursements and corrections from before 0.10.0 | Their method, note, reason and author are null (the development data has such entries). Their `deliveredOn` or `transferredOn` is their ledger date's day in the organisation's zone, and their `recordedAt` the ledger instant. |
| Proof | Format, dimensions, size, upload instant, or null |
| Corrections | Each: amount, reason, note, by, at |
| What still stands | `amount` minus its corrections |

The public ledger shows the entry as today: kind `disbursement`, amount, date (`deliveredOn`), the localized label, corrections. Never the method, the note, the proof or who recorded it.

## 5. Transfers

**[Approved, decision 5]** `POST /admin/transfers`, permission `funds.transfer` (the super administrator), with an `Idempotency-Key`.

| Field | Rule |
|---|---|
| `fromCode`, `toCode` | Two different codes; either may be `FUND`. Both published. The source may be withdrawn (moving the money of a withdrawn case is allowed); the destination may not (409 `case_state_conflict`). |
| `amount` | 1 to 10,000,000,000 FCFA, and not more than the source's `available` (409 `money_exceeds_available`) |
| `transferredOn` | Not in the future; not before the day either case was published. The entries' instant is the start of that day in the organisation's zone, as for a disbursement. |
| `reason` | **Public** **[Approved, decision 6]**: in one language at least, 10 to 300 characters each, the other falling back; the text rules of CA 2.2. The form says it is public and must name no private detail. |

It writes `transfer_out` on the source and `transfer_in` on the destination, one amount, one date, in one transaction, each naming the other end (`counterpartCaseCode`). The transfer is identified by its `transfer_out` entry.

**Overflow is never automatic.** A case whose `received` is above its goal shows its surplus (6); the staff screen offers "Transfer the surplus", which opens this form with the amount filled in and the fund as destination, changeable.

**Undoing.** `POST /admin/transfers/{transferId}/reversals`, `funds.transfer`, `Idempotency-Key`, with `amount` (up to what still stands) and a public `reason` like a transfer's. It writes `transfer_out_reversal` and `transfer_in_reversal` in one transaction (FT 2.8). Refused while it would leave the destination's `available` below zero (FT 6: a transfer-in reversal is discretionary).

## 6. A case's money, for staff

`GET /admin/cases/{code}/money`, `{code}` a case code or `FUND`, permission `disbursements.record` or `funds.transfer`:

- `goal`, `received`, `delivered`, `available`, `hasShortfall` as the public `CaseFinancials` (FT 3);
- `surplus`: `received - goal` when a goal is set and `received` is above it, else 0;
- the case's disbursements (4) and transfers in both directions with their reasons and reversals, newest first. Not paged: the fund's list is the longest, and stays small at this site's scale.

`CaseDetail` and `StaffCaseDetail` are unchanged.

## 7. Confirmation, and recording once

### 7.1 The confirmation step

**[Approved, decision 1, owner's condition]** No disbursement, transfer or reversal is ever recorded on the first press.

1. The form, once valid, shows a summary in words, with the amount formatted in its currency: *"Record 300,000 FCFA handed over to HELP-031 (Amina) on 5 December 2026, in cash?"*; *"Move 120,000 FCFA from HELP-031 to the general fund on 5 December 2026? The reason will be public."*; *"Correct 300,000 FCFA of the disbursement of 3 December 2026 on HELP-031: recorded in error?"*
2. **Possible duplicate.** If the case already has a standing disbursement of the same amount recorded in the last 7 days, the summary says so first: *"A disbursement of 300,000 FCFA was recorded on 3 December 2026."* The same for a transfer between the same two cases with the same amount in the last 7 days.
3. Only the second, explicit press (*"Yes, record it"*) sends the request. Changing any field returns to step 1.

This is a browser rule (section 10); the server's guard is 7.2.

### 7.2 Recording once

Each of the four writing operations carries an `Idempotency-Key` (the parameter of DL 6.6), made by the screen when the summary is shown and kept for that one intended action. A double press or a resent request records nothing more and answers as the first did, with the entry as it stands now (its corrections included); the same key with another request is 409 `idempotency_key_reused`. The key is looked at **before** the state and money rules (11), so a resend is replayed even after the first request used up `available`.

## 8. The public ledger

**[Approved, decision 6]** `LedgerEntry` gains optional `reason` and `reasonLanguage`, present on the four transfer kinds when the transfer or its reversal has a reason, localized like a case's title. Every other entry, and every transfer recorded before 0.10.0, has neither. No other public answer changes: `delivered`, `available` and the totals already follow the ledger.

## 9. Emails

### 9.1 "Help delivered"

**[Approved, decisions 4 and 7]** CA 12.4 gains one line: when the case has standing disbursements at the moment the job runs, the email says *"720,000 FCFA was handed over to the family."* (French: *« 720 000 FCFA ont été remis à la famille. »*; **[0.11.0]** followed by the amount in the gift's currency when it was not FCFA, `currencies.md` 8), the sum of what still stands of them, formatted as every amount in an email is (E 2.5). Without one, the email says nothing about money handed over, as in 0.9.0.

### 9.2 To the super administrators

**[Approved, decision 7]** A disbursement recorded by an administrator (not a super administrator) sends each super administrator, in class 2 (E 2.3, with the staff review emails), at once: the case's code and title, the amount, `deliveredOn`, the method, who recorded it, and "See the case's money" → `{origin}/admin/cases/{code}/money`. Never the note or the proof. A withdrawal does not drop a notice still waiting: it is about staff work. Because a waiting email is sealed when queued, the withdrawal abandons it and queues it again with the neutral title, as CA 6.6 does for gift emails.

No donor email for transfers or corrections. **[Approved, decision 7]**

## 10. Browser rules

They extend I&S 11 and CA 17.

- The confirmation step of 7.1 on every writing form, with its own button; the key of 7.2 is made with the summary and dropped once the answer arrives.
- A transfer's reason field says that it is public.
- The correction form asks first whether money came back.
- The proof is shown only from the staff route, drawn on a canvas, never from a stored copy.
- The case's money screen is linked from the staff case screen and from the fund's text screen.
- Tested in English and French, both themes, phone width, keyboard only.

## 11. Permissions and the order of checks

| Operation | Permission |
|---|---|
| Record a disbursement | `disbursements.record` |
| Its proof: add, read, remove | `disbursements.record` or `donations.confirm` |
| Correct a disbursement | `disbursements.correct` (**new**, super administrator only) |
| Transfer, undo a transfer | `funds.transfer` |
| Read a case's money | `disbursements.record` or `funds.transfer` |

**[M5 design]** The order of I&S 4.3 as CA 13 applies it. Within step 8, as DL 11.2: the account's counters (429); **the idempotency key** (a repeated key is replayed, a reused one is 409 `idempotency_key_reused`); the case, both cases of a transfer, the disbursement or the transfer exists (404 `case_not_found`, `disbursement_not_found`, `transfer_not_found`; an unknown `fromCode` or `toCode` is 404 `case_not_found`; a correction's identifier is not a disbursement, so correcting a correction is 404 `disbursement_not_found`); the state allows it (409 `case_state_conflict`); a date before the day the case was published (400, field `deliveredOn` or `transferredOn`); the money rules (409 `money_exceeds_available`, `correction_exceeds_remaining`); then, for a proof, the decoder (503) and the picture (400). Each operation declares one permission in `openapi.yaml`; the alternatives of the table are the super administrator's too, who holds them all. Every answer is `no-store`. Each operation reads the account again in its transaction (I&S 6.3).

## 12. Audit

Written in the transaction (I&S 10.1); never a note, a reason's text beyond what is public, or a picture.

| Event | Recorded |
|---|---|
| Disbursement recorded | Case code, entry, amount, `deliveredOn`, method, actor |
| Proof added, replaced, removed, refused | Entry, actor, format, size, SHA-256 |
| Disbursement corrected | Entry, correction entry, amount, reason code, actor |
| Transfer, transfer undone | Both codes, entries, amount, actor |
| Refused: money would go below zero, duplicate key | Operation, case code, actor |

## 13. Data design

Proposed. The ledger already holds every kind; the new data is staff-only.

| Table | Content |
|---|---|
| `disbursement_detail` | Ledger entry (one-to-one), `delivered_on`, `method`, `note`, recorded by, recorded at |
| `disbursement_proof` | One row per stored file: entry, storage key in the evidence storage, format, dimensions, size, SHA-256, upload instant, and a "gone" mark once replaced, removed or withdrawn; the evidence sweep deletes the file of a gone row (3.2) |
| `ledger_correction_detail` | Correction entry, reason code, note, by (for disbursement corrections) |
| `transfer_reason` | The `transfer_out` entry (and its reversals), reason in English and French |

`available` checks run under a lock on the case, in the transaction that writes the entries, so two simultaneous writes cannot both pass. **A transfer locks both cases, in code order, before its first ledger entry** (and so before the platform-total counter every entry takes), so it cannot deadlock with a gift, a disbursement or another transfer. No operation of this contract locks for update a case it does not write. (A proof upload holds a shared lock on its case against a concurrent withdrawal.)

## 14. Threats

| Threat | Answer |
|---|---|
| An accidental disbursement, or one recorded twice | The confirmation in words, the duplicate warning, the idempotency key (7) |
| A wrong amount going public | The amount formatted in the summary; the super administrator is emailed and corrects it (3.3, 9.2) |
| Money moved out of a case it was not given to | Transfers are the super administrator's, public with their reason (5, 8) |
| A case spending more than it holds | `available` checked under a lock (2, 13) |
| A proof or note reaching the public | Separate staff-only tables; closed public schemas; never in emails or logs (3.2, 4) |

## 15. Changes to accepted documents

| Document | Change |
|---|---|
| `openapi.yaml` | 0.10.0: the operations above (tag Money administration); `LedgerEntry.reason` and `reasonLanguage`, optional; permissions `disbursements.record`, `funds.transfer`, `disbursements.correct`; error code `money_exceeds_available` |
| I&S 1.2 | `disbursements.record` and `funds.transfer` operational in 0.10.0; a row `disbursements.correct` (super administrator) |
| CA 12.4 | The amount handed over (9.1) |
| E 2.3 | The staff disbursement email in class 2 |
