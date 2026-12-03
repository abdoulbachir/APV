# Currencies contract review (milestone 6A)

The contract for currencies: F CFA as the kept currency, gifts in dollars and euros counted at the super administrator's rates, and every visitor seeing amounts in their own currency. Contract and decisions only; no runtime code.

- Baseline: `main` at `a60ecd1` (milestone 5 merged).
- Branch: `contract/m6-currencies`.
- Contract version: 0.11.0 (minor bump). The unit of every case amount changes from US cents to whole F CFA; the shapes stay compatible (see "Compatibility").
- Status: **accepted.** On 2026-12-03 the owner accepted the design choices D1 to D16 (with the merge of this contract) and kept the case goal bound at 100,000,000 F CFA. The backend agent's review (3 medium, 7 low, nits) and re-check were all taken; see the end. The owner's decisions are tagged **[Approved]** in `currencies.md`; the accepted design choices **[M6 design]**.

| File | What |
|---|---|
| `currencies.md` | The rules |
| `tests/currency-acceptance.md` | The acceptance scenarios |
| `M6A-review.md` | This file |
| `openapi.yaml`, `tests/negative-requests.json`, `tools/`, generated types | 0.11.0 |
| `financial-terms.md`, `donation-lifecycle.md`, `money-out.md`, `email.md`, `identity-and-security.md`, `README.md`, `../docs/decisions.md` | The unit, the gift's currency, the new permission, the examples in F CFA |

## What the owner decided (2026-12-03)

| Topic | Decision |
|---|---|
| Kept currency | Case money is kept in F CFA. Administrators always enter case amounts in F CFA. |
| Donors | Pay in USD, F CFA or EUR. |
| Rates | The super administrator sets them. The euro's is in practice fixed (655.957). |
| Visitors | See case amounts in their own currency, defaulted from the browser's settings (region, time zone), with a switch next to the language. No lookup of the visitor's address. |
| Rounding | Converted amounts to the nearest whole unit: 82.46 → 82, 82.50 → 83, 82.56 → 83. What a donor paid is kept and shown exactly. |
| When | Now, before launch. |
| Scope | M6 is currencies only. The payment-method screens move to M7 (super administration), where changing recipient details asks for the password and an authenticator code again, emails every super administrator, is audited and takes effect at once. |
| Money out | The amount actually handed over in local money: disbursements are recorded in F CFA, so it is the recorded amount. |

## Design choices to review

| # | Choice | Where | Why |
|---|---|---|---|
| D1 | F CFA is implicit, any other currency explicit: `currency`, `counted`, `rate`, `netCounted` and the ledger's `paid` and `rate` appear only for a gift in dollars or euros. | `currencies.md` 2, 7 | A gift in F CFA needs no conversion data; and every response of the current backend stays valid. |
| D2 | One currency per payment method, chosen at creation; changeable with the operator command `payment-method-currency` only while no gift names the method. Mobile money are ordinary F CFA methods. | 4.1 | Gifts refer to their method; a method changing currency would change what old gifts mean. |
| D3 | A gift in another currency is counted at the current rate when it is confirmed or entered, and keeps that rate. The request carries `expectedRate`, the rate the summary showed; a different current rate is 409 `exchange_rate_changed`. | 4.3 | The super administrator confirms the F CFA amount they saw, never one recomputed behind their back. |
| D4 | Corrections of such a gift are typed in its currency, at its own rate, rounded on the running total: each removes `round(corrected so far × rate)` minus what the earlier ones removed. | 4.4 | Never more than `counted`, the last removes exactly what remains, never a correction of 0 F CFA. Rounding each correction alone could pass `counted` (backend review M2). |
| D5 | Setting a rate shows a summary in words and, beyond a 10 % change, a warning naming the difference. | 3.2 | A typo in a rate miscounts every gift confirmed after it. |
| D6 | Rates are decimal strings (at most 7 + 4 digits), never floating-point numbers. | 3.1 | Exact arithmetic on both sides. |
| D7 | A currency without a rate: its methods are hidden, a report naming one is 409 `exchange_rate_missing`, as is confirming one; visitors who chose it see F CFA. USD starts without a rate. | 3.4 | Nobody is asked to pay in a currency the site cannot count. |
| D8 | The visitor's default: a time zone or language region in the West African monetary union gives F CFA, in the euro area EUR, anything else USD. Kept in `localStorage` (`apv-currency`), never sent. | 6.1 | Browser settings only, as decided. |
| D9 | Ratios (progress, "funded", sorting) are computed in F CFA, never from rounded amounts; an amount that rounds to 0 reads "less than $1"; each page states the rate and its date once. | 6.2 | Rounding shows cleaner numbers; it must not change who is funded or mislead. |
| D10 | Emails: a gift's own amount in its currency, plus "counted as … F CFA" once confirmed; case money in F CFA with "about $…" for a donor who gave in another currency. | 8 | EM 2.5 already formats amounts per currency. |
| D11 | On a database that is not disposable (I&S 10.2), the migration refuses to run while any ledger entry, any gift or any case goal exists, naming what it found. It seeds EUR at 655.957; existing methods become F CFA. | 9 | The stored numbers are re-read in a new unit; no real money has been recorded yet, and none may be re-read by accident. |
| D12 | `GET /currencies` is public, never cached, with its own counter (600 a minute per address); the frontend reads it once per visit and shows F CFA when it fails. | 3.3 | A stale rate shows wrong amounts; every page needs it, and visitors in Niger often share an address. |
| D13 | A rate is from 100 to 10,000 F CFA per unit; compared as numbers; written in its shortest form. | 3.1 | One cent always counts at least one franc; a missing digit is refused; the screen sends back what it read. |
| D14 | `Site.currency` becomes XOF; it accepts USD until both milestone 6 builds merge, then a small contract PR narrows it. | 2 | The one field the current backend cannot keep valid otherwise (backend review M1). |
| D15 | A re-entered gift keeps the replaced gift's currency and rate; its screen takes the rate from the replaced gift, and another rate is 400. | 4.6 | It is the same payment; a rate change in between must not change what the case received. |
| D16 | "Help delivered" adds the amount in the currency of the recipient's latest confirmed gift to the case that still stands. | 8 | One currency per email. |

## Compatibility

- Every new response field is optional, so the closed-schema validation in the backend tests still passes against the current backend; `Site.currency` accepts USD until the build (D14). Main's backend passed `mvnw verify` against this contract (772 integration tests, 0 failures). New request fields (`expectedRate`, `currency` on a manual entry) are optional in the schema; their conditional rules are in `currencies.md` 4.
- `Cents`, `MovementCents` and `SignedCents` are renamed `Xof`, `MovementXof` and `SignedXof`. The frontend keeps a `Cents` alias until its currency work replaces it. No backend test names these schemas.
- `netAmount` on gift views is now in the gift's currency (`GiftTotal`), as its amounts are.
- Case goals stay 1 to 100,000,000, now F CFA: about $167,000 instead of $1,000,000. The owner kept it (2026-12-03).
- The fixtures and the development data keep their numbers, now read as F CFA. The M6 build may give them more realistic F CFA amounts, together in the backend's loader and the frontend's mock (the live check compares them).
- `ExampleFixtureIT` pins 0.11.0.

## For the M6 build (6B)

- Backend: the rates table and its history, `GET /currencies`, `POST /admin/exchange-rates/{currency}`, the method's currency, counting at confirmation and manual entry, corrections at the gift's rate, the new fields, the migration guard, the audit, the emails; and the folded fix: confirm, manual entry and the refund correction check their date before the counters (DL 11.2, found during M5).
- Frontend: the currency switch, conversion and rounding on every public page, the rate note, the giving form per method currency, the staff screens in F CFA, the gift views with their currency, the rate screen for the super administrator, the confirmation summary naming the rate.

## Not in this milestone

The payment-method screens (M7), rates fetched from another service, a currency per case.

## Backend agent's review (2026-12-03), and what changed

| Finding | Resolution |
|---|---|
| M1 `Site.currency` still USD | D14. |
| M2 Rounding each correction alone can pass `counted` or reach 0 | D4 now rounds on the running total; D13 keeps every correction at least 1 F CFA; tests 4.3 (7, 6, 7) and 4.6. |
| M3 The migration guard: "dev or test", ledger only, asks the operator | D11: "not disposable" (I&S 10.2); gifts and goals too, named in the error; `payment-method-currency` for methods; tests 8.1 to 8.3, 2.6. |
| L1 Positions of the new checks | CU 10 places every new check, as proposed. |
| L2 The folded fix too narrow | Every step-7 check, database lookups included, before the counters; test 3.9. |
| L3 `usd` in the path | 400 at step 7; test 1.4. |
| L4 Comparing and writing rates | D13; test 1.9. |
| L5 The currencies read's limit | D12: its own counter, F CFA when it fails; tests 1.8, 1.10. The suggested revalidated caching is not taken: every answer of this group is `no-store`, and the page reads it once per visit. |
| L6 Re-entering a gift in another currency | D15; test 3.10. |
| L7 Several currencies in "help delivered" | D16; test 7.4. |
| Nits | "cents" wording replaced (case administration, money out, the API conventions); `package.json` 0.11.0; audit of corrections and method currency (CU 11); development data (CU 12, test 2.7). The goal bound is under "Compatibility" for the owner. |

## Backend agent's re-check (2026-12-03)

All ten findings confirmed fixed; the section 10 table matches the build. Then:

| Finding | Resolution |
|---|---|
| Test 3.10 re-entered one gift three times (DL 8.3 allows one) | The refused attempts first, then the accepted one, then 409 `reentry_not_allowed`. |
| A re-entry's wrong rate answered `exchange_rate_changed`, which sends the screen to the current rate | 400 on `expectedRate`; the screen takes the replaced gift's rate (4.6, D15). |
| Who narrows `Site.currency` | A small contract PR after both builds merge (D14). |
| D16 and a fully refunded latest gift | The latest gift that still stands; test 7.4. |
| Wording | CU 3.1, CA "it moves". |
