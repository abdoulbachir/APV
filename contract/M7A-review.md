# Super administration contract review (milestone 7A)

The contract for super administration, first part: payment methods and administrators managed in the browser by the super administrator, behind a re-check of the password and an authenticator code on every change. Contract and decisions only; no runtime code.

- Baseline: `main` at `0b9fda5` (milestone 6 and contract 0.11.2 merged).
- Branch: `contract/m7-super-admin`.
- Contract version: 0.12.0 (minor bump). Seventeen operations (three reads, fourteen changes) and two permissions are added; nothing accepted before changes shape.
- Status: **proposed.** The owner's decisions of 2026-12-04 are in force. The owner accepted D1 to D15 on 2026-12-04. The backend agent reviewed 9222fc3 ("Contract 0.12.0 Backend Review (9222fc3)"); its findings are taken below. The owner accepted D16 (email off) on 2026-12-04.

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
| D1 | The re-check comes after every other check of step 8: the password before the change's transaction, the code last inside it, after its locks (6.1) and the state checks repeated under them. A request refused for any other reason uses no code; one refused before its password checks no password. | 2.3, 6, 6.1 | A typo in a field does not cost the person a code and a wait; no password is hashed while the change holds its locks. Adding an address that has an account answers `account_exists` before the password, which a super administrator's session could learn anyway from gift addresses in review. |
| D2 | An accepted code is used up (I&S 5.2), so the next change waits for the next code; the screen says so. | 2.2 | Follows from "once per change" and the replay rule that already exists. |
| D3 | A new method goes last; the order is set as a whole list at `POST /admin/payment-method-order`, refused with 409 when it is not exactly the current methods. Creating and ordering lock every method first, so they run one after the other. Not under `/admin/payment-methods/` because `order` is a valid identifier. | 3.2, 3.3, 6.1 | The team order works this way (TM); positions stay unique without a renumbering rule. |
| D4 | Publishing names the version it replaces (`replaces`); another publication meanwhile is 409 `payment_details_stale`. | 3.5 | Two super administrators never silently replace each other's details. |
| D5 | The publishing screen asks three times: new beside current, as donors will see it, the identifier typed again; then the re-check. | 3.5 | As the operator command; a wrong handle sends every gift to the wrong place. |
| D6 | The eligibility attestation is asked at every activation in production, reactivation included. | 3.6 | As the operator command; terms may have changed since the last check. |
| D7 | The email shows new recipient details in full beside the previous ones. | 5.1 | Whoever reads first sees a changed handle. The details are public by nature. |
| D8 | The staff list shows super administrators read-only; a change naming one is 409 `staff_operator_only`. A donor is answered 404 like an unknown account. | 4.1 | Question 4; the staff screens never reveal donor accounts. |
| D9 | An address with any account, donor or staff, cannot be added (409 `account_exists`). | 4.4 | No silent promotion of a donor account; a donor becomes staff with another address or through the operator. |
| D10 | Changes made with the operator commands are emailed the same way: every payment-method command except the list, and every staff command on a staff account, super administrators included. Not a donor's reset. | 5.1 | The email describes a change, whoever made it; someone with server access is seen too, above all on super administrators. |
| D11 | The administrator concerned gets a security notice when their disbursement permission changes, when they are enabled again, and when a reset or recovery link is issued for them; none on disabling (their emails are abandoned, EM 3). | 5.2 | A link issued on a false request is noticed by the real person. |
| D12 | Super administrators are told when a staff member completes activation (second factor enrolled), administrator or super administrator, except the first super administrator. | 5.1 | Question 3 asks for an email "on creation and activation". |
| D13 | No `Idempotency-Key`: after a lost answer the screen reloads and shows what is now true. A resent change is refused (a rename to the current names and the current order included); a link operation issues a new link that cancels the lost one. | 2.5 | The code cannot be reused anyway; a lost link must be replaceable. |
| D14 | A refused re-check is audited (`reauth.refused`), not emailed. | 7 | One wrong code is a slip; repeated ones show in the audit log, readable in M8. |
| D15 | The four operations that issue a link answer the link alone; the screen reads the list again for the account. | 4.9 | The contract's audience rule: a one-time secret is never returned beside account data (`tools/check-openapi.mjs`). |
| D16 | **New, after the backend review (M2); accepted by the owner on 2026-12-04.** When the server does not send email, the fourteen changes answer 403 `email_unavailable`; reading works; the operator commands stay the fallback and print that nothing was emailed. | 5.4 | The emails are how an unexpected change is noticed (M6A question 3). The other answer, changes applied and audited only, would remove that detection whenever email is off. |

## Compatibility

Additions only. `Permission` gains `payment_methods.manage` and `staff.manage`; `ErrorCode` gains ten codes (clients treat an unknown code as a generic failure for its status). The operator commands keep working unchanged, and now also email the super administrators (D10). The public `GET /giving/methods` is unchanged.

## Backend review of 9222fc3

The backend agent found no way for a session to change a method or an account without the password and a code, and `npm run validate` passed. What changed:

| Finding | Change |
|---|---|
| M1: the password hashed under the change's locks; locks not placed | 2.3 in two parts (password before the transaction, code last inside it); 6.1 the locks and their order; the actor's row in share mode only (test 1.5); tests 1.5, 1.6b, 4.11c |
| M2: email off | D16 (5.4), `SuperAdminForbidden` with `email_unavailable` on the fourteen changes; EM 2.4 pointer; tests 2.6, 2.7 |
| L1: counters | Shared, as written; they count failures; the per-address counter at step 5 (2.3, 6); tests 1.8b, 1.8c |
| L2: the guard and the lock order | 4.1 every staff change takes the guard; 6.1 guard, actor (share), target; a super administrator's role read before locking; test 4.11b |
| L3: which operator commands email | 5.1 the list (D10), D12 scope, the operator wording in 9; tests 5.4, 5.4b, 5.5b |
| L4: activation link or reset | Preconditions by `state` (4.2, 4.5 to 4.7); tests 4.5 to 4.7 |
| L5: resent changes | 2.5 reworded (D13); the current names and the current order are 409 (3.3); test 7.5 |
| L6: two creations at once | 3.2, 3.3 and 6.1 lock every method; test 3.2b |
| N1 | 4.1 reworded; D1's reason |
| N2 | EM 2.3 class 1 holds the notices; test 5.5c |
| N3 | EM 8: staff-typed text, escaped; the requester rule is about outsiders |
| N4 | 3.6: the operator command uses the same date rule; test 3.13 |
| N5 | 4.2: `pendingLink` is a one-time credential of I&S 8.2; the sort ends by identifier |
| N6 | 2.1 and 8: a recovery code doesn't work here; test 1.8d |
| N7 | 2.2: up to a minute |
| N8 | 4.7: a recovery cancels the reset and address-change links too |
| N9 | Seventeen operations (this file) |

## For the backend build

From the review: an actor that is either an account or the operator in `StaffAdministration` and `PaymentMethodAdministration`; the browser's own 409s beside the operator's lighter checks; a `published_by_account_id` column, null for the operator and for existing versions; the activation email (D12) in the transaction of `POST /auth/mfa/confirm`.
