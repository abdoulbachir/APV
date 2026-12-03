# Money out acceptance tests

The tests the milestone 5B implementation must pass. The rules are in `../money-out.md` ("MO"); the decisions in `../M5A-review.md`, approved on 2026-12-02. Same conventions as `case-acceptance.md`: **API** over HTTP against real PostgreSQL; **B** a real browser against the real backend; **M** the local mail catcher. "The owner" is a fully signed-in super administrator; "a disbursing administrator" an administrator with `can_disburse`; "an administrator" one without. Every name and picture is fictional.

## 1. Recording a disbursement

| # | Test | Expected | B |
|---|---|---|---|
| 1.1 | A disbursing administrator records $300 in cash on a published case with $500 available | 201; public ledger has a `disbursement` of 30000 dated `deliveredOn`; `delivered` +30000; status unchanged | B |
| 1.2 | An administrator without `can_disburse`; a donor; signed out | 403; 403; 401 | |
| 1.3 | More than `available`; on a draft; on a case in review; on `FUND` | 409 `money_exceeds_available`; 409; 409; 409 `case_state_conflict` | |
| 1.4 | On a withdrawn case with money available | 201 (a real handover) | |
| 1.5 | `deliveredOn` tomorrow in America/Chicago; before the case was published | 400 at step 7; 400 | |
| 1.6 | `method` not in the list; a note of 501 characters; a body naming `recordedBy` | 400; 400 `too_long`; 400 `unknown_field` | |
| 1.7 | The same request twice with the same `Idempotency-Key`; with the same key and another amount | One entry, the same answer twice; 409 `idempotency_key_reused` | |
| 1.8 | Two disbursements at the same moment that together exceed `available` | One 201, one 409; `available` never below zero | |
| 1.9 | The public answers after 1.1 | No method, note, proof or recorder anywhere; valid against the closed public schemas | |
| 1.10 | The owner's own disbursement; an administrator's | No staff email; one email to each super administrator with code, title, amount, date, method, recorder, no note | M |

## 2. Proof

| # | Test | Expected | B |
|---|---|---|---|
| 2.1 | Upload a JPEG with GPS metadata | Stored re-encoded, metadata gone; served by the staff route with the evidence headers | |
| 2.2 | A PDF renamed `.jpg`; a picture of 6 MiB | 400 (judged by content, as evidence, DL 4.1); 413 | |
| 2.3 | Read it as an administrator without `can_disburse`; as a donor | 403; 403 | |
| 2.4 | Withdraw the case | The proof row and its file are gone (discard list) | |

## 3. Correcting a disbursement

| # | Test | Expected | B |
|---|---|---|---|
| 3.1 | The owner corrects $100 of a $300 disbursement, `money_returned` | A `disbursement_reversal` of 10000 correcting it; `delivered` −10000; what stands 20000 | B |
| 3.2 | A disbursing administrator corrects one | 403 (decision 2) | |
| 3.3 | Corrections summing above the original | 409 `correction_exceeds_remaining` | |
| 3.4 | A correction that leaves a shortfall | Recorded (a real event); `hasShortfall` true | |
| 3.5 | Correct a correction | 404 `disbursement_not_found`: a correction is final | |
| 3.6 | Resend a disbursement whose first request used up `available`, same key | The first answer replayed, never 409 `money_exceeds_available` (MO 7.2, 11) | |

## 4. Transfers

| # | Test | Expected | B |
|---|---|---|---|
| 4.1 | The owner moves $120 from a funded case to `FUND` with an English reason | `transfer_out` and `transfer_in`, same amount and date, each naming the other; the public ledger shows the reason, `reasonLanguage: en` for a French reader | B |
| 4.2 | A disbursing administrator transfers | 403 | |
| 4.3 | Same code twice; to a draft; to a withdrawn case; from a withdrawn case | 400; 409; 409; 201 | |
| 4.4 | More than the source's `available` | 409 `money_exceeds_available` | |
| 4.5 | Two transfers out of one case at the same moment that together exceed `available` | One 201, one 409 | |
| 4.6 | Undo $50 of the transfer | Both reversal entries in one transaction; refused if it would leave the destination below zero | |
| 4.7 | A transfer recorded before 0.10.0 (fixtures) | No `reason` property | |
| 4.8 | Transfer from HELP-031 to FUND while a gift is confirmed for FUND and a disbursement is recorded on HELP-031, many times | No deadlock, no 500; `available` never below zero (MO 13) | |
| 4.9 | An unknown `fromCode` | 404 `case_not_found` | |
| 4.10 | Transfers between two featured cases while one is paused, its collection ended or withdrawn, many times | No deadlock, no 500; the featured ranks stay without gaps | |

## 5. The staff money view and surplus

| # | Test | Expected | B |
|---|---|---|---|
| 5.1 | `GET /admin/cases/{code}/money` on a case $200 above its goal | `surplus` 20000; the financial fields equal the public `CaseFinancials` | |
| 5.2 | The same for `FUND` | Works; surplus 0 (no goal) | |
| 5.3 | "Transfer the surplus" on that case | The transfer form opens with $200.00 and the fund as destination | B |

## 6. Confirmation (owner's condition)

| # | Test | Expected | B |
|---|---|---|---|
| 6.1 | Fill the disbursement form and press its button once | No request sent; a summary in words with the formatted amount, the case, the date, the method | B |
| 6.2 | Press "Yes, record it" | Exactly one POST with an `Idempotency-Key` | B |
| 6.3 | Change the amount after the summary | Back to the form; the next press shows a new summary | B |
| 6.4 | A disbursement of the same amount was recorded 3 days ago | The summary says so before the confirmation | B |
| 6.5 | Double-press "Yes, record it"; lose the answer and press again | One entry (the key is reused for that action) | B |
| 6.6 | The transfer form; the correction form | The same two steps; the transfer summary says the reason will be public; the correction form asks first whether money came back | B |

## 7. "Help delivered" and the rest

| # | Test | Expected | M |
|---|---|---|---|
| 7.1 | Mark delivered a case with $1,200 of standing disbursements | The email says "$1,200 was handed over to the family.", formatted as every email amount (E 2.5) | M |
| 7.2 | Without a disbursement | No sentence about money handed over | M |
| 7.3 | Every answer of these operations | `no-store`; the order of checks of MO 11 | |
| 7.4 | Logs at TRACE through the whole journey | No note, no proof, no private reason text | |
| 7.6 | Withdraw a case with disbursements (notes, proof) and a transfer with a reason | Notes erased, proof deleted, both sides' reasons overwritten with the neutral notice; amounts and entries kept; a new proof refused 409; a new disbursement accepted | |
| 7.6b | After a withdrawal: a new disbursement with a note, a correction with a note, a transfer out with a reason | All recorded; the notes stored as empty; the transfer's public reason is the neutral notice on both ledgers | |
| 7.6c | A gift confirmed on a delivered case | The review flag is raised (DL 9.3) | |
| 7.7 | The money view of every case of the development dataset | Valid against `CaseMoney`, including older corrections without reason, note or author | |
| 7.8 | A disbursement on a delivered case; a disbursement correction on it | The review flag stays down; it is raised by the correction | |
| 7.5 | Screens in English and French, both themes, phone width, keyboard only | No overflow, contrast, focus, errors tied to fields; heading order | B |
