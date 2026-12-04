# Super administration contract review (milestone 7A)

The contract for super administration, first part: payment methods and administrators managed in the browser by the super administrator, behind a re-check of the password and an authenticator code on every change. Contract and decisions only; no runtime code.

- Baseline: `main` at `0b9fda5` (milestone 6 and contract 0.11.2 merged).
- Branch: `contract/m7-super-admin`.
- Contract version: 0.12.0 (minor bump). Fourteen operations and two permissions are added; nothing accepted before changes shape.
- Status: **proposed.** The owner's decisions of 2026-12-04 are in force; the design choices D1 to D15 wait for the owner, and the contract for the backend agent's review.

| File | What |
|---|---|
| `super-administration.md` | The rules |
| `tests/super-admin-acceptance.md` | The acceptance scenarios |
| `M7A-review.md` | This file |
| `openapi.yaml`, `tests/negative-responses.json`, `tools/check-openapi.mjs`, generated types | 0.12.0 |
| `identity-and-security.md`, `donation-lifecycle.md`, `email.md`, `currencies.md`, `money-out.md`, `README.md`, `../docs/decisions.md` | Pointers to the new rules |

## What the owner decided

| Topic | Decision | When |
|---|---|---|
| Protection | Payment-method changes in the browser are the super administrator's only; each re-checks the password and an authenticator code, is emailed to every super administrator, is audited, and takes effect at once. | 2026-12-03 (M6A question 3) |
| Split | M7 is payment methods and staff; categories, the audit log and the contact form are M8. | 2026-12-04 (decision 0) |
| The re-check | Once per change, no time window. | 2026-12-04 (question 1) |
| What needs it | Every change to payment methods or staff, deactivating and disabling included. Reading does not. | 2026-12-04 (question 2) |
| A new administrator's first link | Shown once on the super administrator's screen and passed on in person or by a known phone number; never emailed. Every super administrator is emailed on creation and activation. | 2026-12-04 (question 3) |
| Super administrators | Stay with the operator commands; the browser manages administrators only. | 2026-12-04 (question 4) |
| A lost password or authenticator | In the browser too, the same way: the identity check recorded, the link shown once, never emailed. Super administrators by the operator only. | 2026-12-04 (question 5) |

## Design choices to review

| # | Choice | Where | Why |
|---|---|---|---|
| D1 | The re-check is the last check of step 8, inside the change's transaction. A request refused for any other reason checks no password and uses no code. | 2.3, 6 | A typo in a field does not cost the person a code and a 30-second wait; a wrong password reveals nothing the session could not already read. |
| D2 | An accepted code is used up (I&S 5.2), so the next change waits for the next code; the screen says so. | 2.2 | Follows from "once per change" and the replay rule that already exists. |
| D3 | A new method goes last; the order is set as a whole list at `POST /admin/payment-method-order`, refused with 409 when it is not exactly the current methods. Not under `/admin/payment-methods/` because `order` is a valid identifier. | 3.2, 3.3 | The team order works this way (TM); positions stay unique without a renumbering rule. |
| D4 | Publishing names the version it replaces (`replaces`); another publication meanwhile is 409 `payment_details_stale`. | 3.5 | Two super administrators never silently replace each other's details. |
| D5 | The publishing screen asks three times: new beside current, as donors will see it, the identifier typed again; then the re-check. | 3.5 | As the operator command; a wrong handle sends every gift to the wrong place. |
| D6 | The eligibility attestation is asked at every activation in production, reactivation included. | 3.6 | As the operator command; terms may have changed since the last check. |
| D7 | The email shows new recipient details in full beside the previous ones. | 5.1 | Whoever reads first sees a changed handle. The details are public by nature. |
| D8 | The staff list shows super administrators read-only; a change naming one is 409 `staff_operator_only`. A donor is answered 404 like an unknown account. | 4.1 | Question 4; the staff screens never reveal donor accounts. |
| D9 | An address with any account, donor or staff, cannot be added (409 `account_exists`). | 4.4 | No silent promotion of a donor account; a donor becomes staff with another address or through the operator. |
| D10 | Changes made with the operator commands are emailed the same way. | 5.1 | The email describes a change, whoever made it; someone with server access is seen too. |
| D11 | The administrator concerned gets a security notice when their disbursement permission changes, when they are enabled again, and when a reset or recovery link is issued for them; none on disabling (their emails are abandoned, EM 3). | 5.2 | A link issued on a false request is noticed by the real person. |
| D12 | Super administrators are told when an administrator completes activation (second factor enrolled). | 5.1 | Question 3 asks for an email "on creation and activation". |
| D13 | No `Idempotency-Key`: after a lost answer the screen reloads and shows what is now true; a resent change is refused, never applied twice. | 2.5 | The code cannot be reused anyway, and every change is a state transition the server can refuse a second time. |
| D14 | A refused re-check is audited (`reauth.refused`), not emailed. | 7 | One wrong code is a slip; repeated ones show in the audit log, readable in M8. |
| D15 | The four operations that issue a link answer the link alone; the screen reads the list again for the account. | 4.9 | The contract's audience rule: a one-time secret is never returned beside account data (`tools/check-openapi.mjs`). |

## Compatibility

Additions only. `Permission` gains `payment_methods.manage` and `staff.manage`; `ErrorCode` gains ten codes (clients treat an unknown code as a generic failure for its status). The operator commands keep working unchanged, and now also email the super administrators (D10). The public `GET /giving/methods` is unchanged.

## For the backend agent's review

Points worth a close look:

- The re-check inside the change's transaction (D1) with the replay rule of I&S 5.2: two changes sent at once with the same code must give exactly one success.
- The counters of the re-check (2.3) and whether they should be shared with `POST /auth/mfa/recovery-codes` as written.
- Moving the staff operations of `StaffAdministration` behind the browser with the account as actor, and the guard of I&S 8.6.
- The email to every usable super administrator through the outbox, and the activation email (D12) at the end of enrollment.
- Anything that could let a session without the password and code change a method or an account.
