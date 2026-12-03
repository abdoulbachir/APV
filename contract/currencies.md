# Currencies

Rules behind contract 0.11.0 (milestone 6): which currencies exist, the kept currency, exchange rates, how a gift paid in another currency is counted, and how amounts are shown to visitors. Tags: **[Approved]** is an owner decision (2026-12-03, `docs/decisions.md`); **[M6 design]** is a design choice the owner may still change; neither tag means a rule carried over from an earlier contract.

Abbreviations: FT `financial-terms.md`, DL `donation-lifecycle.md`, MO `money-out.md`, CA `case-administration.md`, I&S `identity-and-security.md`, EM `email.md`.

## 1. The three currencies

**[Approved]** Donors give in one of three currencies. The list is fixed by this contract; adding one is a contract change.

| Code (ISO 4217) | Name | Minor unit | Shown as (en / fr) |
|---|---|---|---|
| `XOF` | West African CFA franc (F CFA) | none: whole francs | `F CFA 60,000` / `60 000 F CFA` |
| `USD` | US dollar | cents (2 decimals) | `$100.00` / `100,00 $US` |
| `EUR` | Euro | cents (2 decimals) | `€91.50` / `91,50 €` |

An amount in a currency is an integer in its minor unit: `60000` is 60,000 F CFA (no minor unit), `10000` is $100.00 or €100.00. Every client formats with the platform's number formatting for the page's language (`Intl.NumberFormat`), never with hand-written symbols.

## 2. The kept currency: F CFA

**[Approved]** All case money is kept in whole F CFA (`XOF`): goals, every ledger entry, every total, the platform statistics, disbursements, transfers and the general fund. Staff enter goals, disbursements and transfers in F CFA. This replaces "integer US cents" in FT: every amount FT defines is in whole F CFA, and its bounds (FT 5) keep their numbers.

A gift keeps the amount and the currency the donor actually paid (4). What it counts for, in F CFA, is fixed once, when it is confirmed.

**[M6 design] F CFA is implicit; any other currency is explicit.** In the API an amount of case money never carries a currency: it is F CFA. A gift paid in F CFA carries no currency field either. Only a gift paid in another currency says so (`currency`), with what it was counted for (`counted`) and at which rate (`rate`). The same holds in the public ledger (7).

## 3. Exchange rates

### 3.1 What a rate is

A rate says how many F CFA one unit of another currency counts for: `xofPerUnit`, written as a decimal string with at most 7 digits before the point and at most 4 after it, greater than zero (`"600"`, `"655.957"`). Rates are never floating-point numbers: the backend uses exact decimals and the frontend integer arithmetic on the string.

### 3.2 Who sets it

**[Approved]** The super administrator sets the rates. New permission `exchange_rates.manage`, super administrator only (I&S table).

`POST /admin/exchange-rates/{currency}` (`USD` or `EUR`; `XOF` is 404 `currency_not_found`, it has no rate) with `{ "xofPerUnit": "600" }`:

- Sets the rate from this instant. The previous rate is kept in the history with its period; a rate is never edited or deleted.
- Gifts already confirmed keep the rate they were counted at (4.3). Only what is shown to visitors (6) and gifts confirmed afterwards change.
- Answers the currency as `GET /currencies` shows it.
- Audited (11). Not emailed.
- **[M6 design]** The screen asks twice, as money screens do (MO 7.1): a summary in words ("From now on, 1 $ counts as 600 F CFA. Gifts already confirmed keep their rate."), and when the new rate is more than 10 % away from the current one, a warning that names the difference ("This is 35 % more than the current rate. Check it."). A typo in a rate miscounts every gift confirmed after it.

**[Approved]** The euro's rate is in practice fixed (the F CFA is pegged to the euro). The migration sets `EUR` to `655.957`; the super administrator can still change it. `USD` has no rate until the super administrator sets one.

### 3.3 Public read

`GET /currencies`, no account or session, rate-limited by client address like `GET /giving/methods` (DL 12.2). `Cache-Control: no-store`: a stale rate would show visitors wrong amounts.

```json
{ "kept": "XOF",
  "currencies": [
    { "code": "XOF", "minorUnit": 0, "xofPerUnit": null, "setAt": null },
    { "code": "USD", "minorUnit": 2, "xofPerUnit": "600", "setAt": "2026-12-03T15:00:00Z" },
    { "code": "EUR", "minorUnit": 2, "xofPerUnit": "655.957", "setAt": "2026-12-03T15:00:00Z" } ] }
```

Always the three currencies, in this order. A currency without a rate has `xofPerUnit` and `setAt` null.

### 3.4 A currency without a rate

- Its payment methods are not listed by `GET /giving/methods` and a report naming one answers 409 `exchange_rate_missing`: nobody can be asked to pay in a currency the site cannot count.
- A gift in it cannot be confirmed or entered by hand: 409 `exchange_rate_missing`.
- Visitors who chose it see F CFA (6.2).

## 4. A gift paid in another currency

### 4.1 Its currency

**[M6 design]** A payment method has one currency, chosen when it is created and never changed: gifts refer to it. Mobile money (Orange Money, Moov Money, Airtel Money) are ordinary method records in F CFA. `PaymentMethod.currency` is present only when it is not F CFA (2). Until the payment-method screens of milestone 7, the operator command `payment-method-create` (DL 2.5) asks for the currency.

A reported gift is in its method's currency: the report carries no currency. A manual entry (DL 7) whose `method` is a description gives `currency` when it is not F CFA; one that names a method uses that method's currency, and a `currency` that differs answers 400, field `currency`, `invalid_value`.

### 4.2 Its amounts

`amount` (report), `confirmedAmount` (confirm), `amount` (manual entry, corrections) are in the minor unit of the gift's currency: cents for USD and EUR, whole francs for F CFA. Bounds of DL 3.3 unchanged: 1 to 10,000,000,000. The confirmation screen formats them in that currency.

### 4.3 Counting it at confirmation

**[Approved]** When a gift in another currency is confirmed (DL 6.3) or entered by hand (DL 7), it is counted in F CFA at the current rate of its currency:

`counted = confirmedAmount ÷ 10^minorUnit × xofPerUnit`, rounded to the nearest whole franc, halves up.

Example: $82.46 at 600 counts 49,476 F CFA. The ledger entry (DL 9.1) is written for `counted`; the gift keeps `confirmedAmount`, `currency`, `counted` and `rate` (the `xofPerUnit` used), and never changes them.

**[M6 design] The screen names the rate it showed.** The confirm and manual-entry requests of a gift in another currency carry `expectedRate`: the `xofPerUnit` the summary used. If the current rate differs, 409 `exchange_rate_changed` and nothing is recorded; the screen reads the rate again and shows a new summary. `expectedRate` is required for a gift in another currency (400, field `expectedRate`, `required`) and refused for a gift in F CFA (400, `invalid_value`).

Order of checks (DL 11.2, step 8): after the gift's state and before the case checks, the rate exists (409 `exchange_rate_missing`), then it matches (409 `exchange_rate_changed`). The counted amount is checked against the movement bound of FT 5 like any amount (400, field `confirmedAmount` or `amount`, `out_of_range`).

### 4.4 Correcting it

A reversal or a refund (DL 8) of a gift in another currency is typed in the gift's currency, up to what still stands of it in that currency. Its F CFA effect is counted at the gift's own rate, never the current one: `round(amount ÷ 10^minorUnit × rate)`, as in 4.3. **[M6 design]** The correction that leaves nothing standing of the gift removes exactly what still stands of `counted`, so a gift corrected in full leaves no franc behind through rounding. The F CFA total of a gift's corrections never exceeds its `counted`.

### 4.5 What the gift views show

The tracking page, the donor's account, the staff list and detail (DL 5, 6.2; donor accounts) show the gift's own amounts in its currency, and, once confirmed, "counted as 49,476 F CFA (1 $ = 600 F CFA)". In the API: `currency`, `counted` and `rate` beside the gift's amounts, present only for a gift in another currency; `netAmount` is in the gift's currency, `netCounted` in F CFA.

## 5. Disbursements and transfers

Recorded in F CFA (2), as the help is handed over in Niger. **[Approved]** This answers the owner's wish to show the amount actually handed over in local money (M6A question 4): it is the recorded amount. MO is otherwise unchanged; its examples are read in F CFA.

## 6. Showing amounts to visitors

### 6.1 The visitor's currency

**[Approved]** Every visitor sees case money in their own currency: USD, F CFA or EUR.

- **Default, from the browser's own settings** (time zone, then the region of the browser's languages), never from the visitor's address and never through another service. **[M6 design]** A time zone or region in a country of the West African monetary union (Benin, Burkina Faso, Côte d'Ivoire, Guinea-Bissau, Mali, Niger, Senegal, Togo) gives F CFA; one in a euro-area country gives EUR; anything else gives USD.
- **A switch next to the language switch** changes it. The choice is kept in the browser (`localStorage` key `apv-currency`) and is never sent to the server.

### 6.2 Converting

**[Approved]** Case money (goals, totals, statistics, ledger amounts, money out) is converted from F CFA and **rounded to the nearest whole unit**, halves up (82.46 → 82, 82.50 → 83): `round(xof ÷ xofPerUnit)`. A converted amount has no decimals. A visitor whose currency has no rate sees F CFA.

- Ratios (progress bars, "funded" percentages, sorting by how close a case is to its goal) are computed in F CFA, exactly, never from rounded amounts.
- A converted amount that rounds to 0 is shown as "less than $1" (or €1).
- **[M6 design]** Every page that shows converted amounts says once, near them: "Amounts in dollars are converted from F CFA at 1 $ = 600 F CFA (rate of December 3, 2026) and rounded."

### 6.3 What is never converted

- **What a donor paid** is shown exactly as paid, in its currency, with its decimals: the receipt, the tracking page, the account, emails, and the ledger line of a gift in another currency ("$82.46, counted as 49,476 F CFA").
- **Staff screens** show case money in F CFA, exactly, and staff type it in F CFA.

### 6.4 Giving

The giving form shows each method with its currency. The amount is typed in the chosen method's currency, with that currency's decimals (none for F CFA). **[M6 design]** Under it, as a hint, what the case still needs converted into that currency (6.2).

## 7. The public ledger

A `donation`, `donation_reversal` or `refund` entry of a gift in another currency carries `paid` (the gift's own amount of that movement, in its currency) and `rate`; `amount` stays the F CFA effect. Entries of gifts in F CFA, and all other kinds, carry neither. Donor lists show F CFA amounts like every total.

## 8. Emails

**[M6 design]** EM 2.5 stands: a gift's own amount in its own currency. Once confirmed, a gift in another currency adds "counted as 49,476 F CFA". Case money in an email (the amount handed over in "help delivered", MO 9) is shown in F CFA, followed, when the recipient's gift was in another currency, by the converted amount in that currency at the current rate ("60,000 F CFA, about $100").

## 9. On a real database

**[M6 design]** The unit changes from US cents to whole F CFA without changing any stored number. On a database that is not a `dev` or `test` one, the migration refuses to run if any ledger entry exists: no real money has been recorded yet, and none can be re-read in another unit by accident. It sets the euro's rate (3.2) and records methods that exist as F CFA unless the operator says otherwise.

## 10. Order of checks and permissions

| Operation | Permission | Notes |
|---|---|---|
| `GET /currencies` | None | Public. |
| `POST /admin/exchange-rates/{currency}` | `exchange_rates.manage` | Steps of I&S 4.3; step 7: body (`xofPerUnit` format, 400 `invalid_format`); step 8: the account's write counter, then the currency (404 `currency_not_found`). |

**Implementation fix folded into milestone 6 (found during M5; no rule changes):** DL 11.2 already checks the body, the date included (step 7), before the account's counters (step 8). The milestone 6 build makes confirm (`receivedOn`), manual entry (`receivedOn`) and the refund correction (`refundedOn`) follow that order, as the money-out writes do.

## 11. Audit

| Event | Recorded |
|---|---|
| Rate set | Currency, previous and new `xofPerUnit`, actor |
| Gift confirmed or entered | As in DL 13, plus `currency`, `counted` and `rate` for a gift in another currency |

## 12. Not in this milestone

- Payment-method screens (milestone 7, with re-checking of the password and code, and an email to every super administrator on each change).
- Fetching rates from another service: the super administrator sets them.
- A currency per case: there is one kept currency.
