# Currencies

Rules behind contract 0.11.0 (milestone 6): which currencies exist, the kept currency, exchange rates, how a gift paid in another currency is counted, and how amounts are shown to visitors. Tags: **[Approved]** is an owner decision (2026-12-03, `docs/decisions.md`); **[M6 design]** is a design choice of `M6A-review.md` (D1 to D16), accepted by the owner on 2026-12-03; neither tag means a rule carried over from an earlier contract.

Abbreviations: FT `financial-terms.md`, DL `donation-lifecycle.md`, MO `money-out.md`, CA `case-administration.md`, I&S `identity-and-security.md`, EM `email.md`.

## 1. The three currencies

**[Approved]** Donors give in one of three currencies. The list is fixed by this contract; adding one is a contract change.

| Code (ISO 4217) | Name | Minor unit | Shown as (en / fr) |
|---|---|---|---|
| `XOF` | West African CFA franc (FCFA) | none: whole francs | `60,000 FCFA` / `60 000 FCFA` |
| `USD` | US dollar | cents (2 decimals) | `$100.00` / `100,00 $US` |
| `EUR` | Euro | cents (2 decimals) | `€91.50` / `91,50 €` |

An amount in a currency is an integer in its minor unit: `60000` is 60,000 FCFA (no minor unit), `10000` is $100.00 or €100.00. Every client formats with the platform's number formatting for the page's language (`Intl.NumberFormat`). **[Owner, 0.11.1]** The currency of FCFA amounts is written **FCFA**, in one word, **after the number**, in every language: the number with the language's grouping (`Intl.NumberFormat` without a currency), a no-break space, then `FCFA` (`49,476 FCFA`, `49 476 FCFA`); never `F CFA`, never before the number. Dollars and euros are formatted by `Intl.NumberFormat` as currencies (`$82.46`, `82,46 $US`, `€100.00`, `100,00 €`).

## 2. The kept currency: FCFA

**[Approved]** All case money is kept in whole FCFA (`XOF`): goals, every ledger entry, every total, the platform statistics, disbursements, transfers and the general fund. Staff enter goals, disbursements and transfers in FCFA. This replaces "integer US cents" in FT: every amount FT defines is in whole FCFA, and its bounds (FT 5) keep their numbers.

A gift keeps the amount and the currency the donor actually paid (4). What it counts for, in FCFA, is fixed once, when it is confirmed.

**[M6 design] FCFA is implicit; any other currency is explicit.** In the API an amount of case money never carries a currency: it is FCFA. A gift paid in FCFA carries no currency field either. Only a gift paid in another currency says so (`currency`), with what it was counted for (`counted`) and at which rate (`rate`). The same holds in the public ledger (7).

**[M6 design]** `Site.currency` (`GET /site`) is `XOF` from 0.11.0. Until the milestone 6 build merges, the schema also accepts `USD`, which the current backend and the frontend's mock still send; the builds change both, with the fixtures and the example. Once both the backend and the frontend builds have merged, a small contract PR narrows the schema to `XOF` alone.

## 3. Exchange rates

### 3.1 What a rate is

A rate says how many FCFA one unit of another currency counts for: `xofPerUnit`, written as a decimal string with at most 7 digits before the point and at most 4 after it (`"600"`, `"655.957"`). Rates are never floating-point numbers: the backend uses exact decimals and the frontend integer arithmetic on the string.

- **[M6 design] Bounds:** from 100 to 10,000 inclusive, otherwise 400 `out_of_range`. One cent then always counts at least one franc, so no counted amount and no correction is ever 0 FCFA (4.3, 4.4), and a missing or extra digit is refused.
- **Comparing:** two rates are compared as numbers: `"600"` equals `"600.0000"`.
- **Writing:** the server always writes a rate in its shortest form, with no trailing zero after the point and no point without decimals (`"655.957"`, `"600"`), so a screen sends back exactly the string it read.

### 3.2 Who sets it

**[Approved]** The super administrator sets the rates. New permission `exchange_rates.manage`, super administrator only (I&S table).

`POST /admin/exchange-rates/{currency}` (`USD` or `EUR`; `XOF`, which has no rate, and any other code of three capital letters are 404 `currency_not_found`; a malformed code such as `usd` is 400 at step 7) with `{ "xofPerUnit": "600" }`:

- Sets the rate from this instant. The previous rate is kept in the history with its period; a rate is never edited or deleted.
- Gifts already confirmed keep the rate they were counted at (4.3). Only what is shown to visitors (6) and gifts confirmed afterwards change.
- Answers the currency as `GET /currencies` shows it.
- Audited (11). Not emailed.
- **[M6 design]** The screen asks twice, as money screens do (MO 7.1): a summary in words ("From now on, 1 $ counts as 600 FCFA. Gifts already confirmed keep their rate."), and when the new rate is more than 10 % away from the current one, a warning that names the difference ("This is 35 % more than the current rate. Check it."). A typo in a rate miscounts every gift confirmed after it.

**[Approved]** The euro's rate is in practice fixed (the FCFA is pegged to the euro). The migration sets `EUR` to `655.957`; the super administrator can still change it. `USD` has no rate until the super administrator sets one.

### 3.3 Public read

`GET /currencies`, no account or session. **[M6 design]** It has its own counter, larger than the methods list's because every public page needs it and visitors in Niger often share one address: **600 in 1 minute per client address**, 429 until the minute ends (DL 12.2 gains this line). `Cache-Control: no-store`, like every answer of this group: a stale rate would show visitors wrong amounts. The frontend reads it once per visit and keeps it in memory. When the read fails (429, 503, no answer), the page shows FCFA and the frontend reads it again on the next page it opens.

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
- Visitors who chose it see FCFA (6.2).

## 4. A gift paid in another currency

### 4.1 Its currency

**[M6 design]** A payment method has one currency, chosen when it is created. It can be changed only while no gift refers to the method, so a gift's currency never changes: operator command `payment-method-currency <method> <XOF|USD|EUR>`, refused once a gift names the method. Mobile money (Orange Money, Moov Money, Airtel Money) are ordinary method records in FCFA. `PaymentMethod.currency` is present only when it is not FCFA (2). Until the payment-method screens of milestone 7, the operator command `payment-method-create` (DL 2.5) asks for the currency.

A reported gift is in its method's currency: the report carries no currency. A manual entry (DL 7) whose `method` is a description gives `currency` when it is not FCFA; one that names a method uses that method's currency, and a `currency` that differs answers 400, field `currency`, `invalid_value`.

### 4.2 Its amounts

`amount` (report), `confirmedAmount` (confirm), `amount` (manual entry, corrections) are in the minor unit of the gift's currency: cents for USD and EUR, whole francs for FCFA. Bounds of DL 3.3 unchanged: 1 to 10,000,000,000. The confirmation screen formats them in that currency.

### 4.3 Counting it at confirmation

**[Approved]** When a gift in another currency is confirmed (DL 6.3) or entered by hand (DL 7), it is counted in FCFA at the current rate of its currency:

`counted = confirmedAmount ÷ 10^minorUnit × xofPerUnit`, rounded to the nearest whole franc, halves up.

Example: $82.46 at 600 counts 49,476 FCFA. The ledger entry (DL 9.1) is written for `counted`; the gift keeps `confirmedAmount`, `currency`, `counted` and `rate` (the `xofPerUnit` used), and never changes them.

**[M6 design] The screen names the rate it showed.** The confirm and manual-entry requests of a gift in another currency carry `expectedRate`: the `xofPerUnit` the summary used. If the current rate differs, 409 `exchange_rate_changed` and nothing is recorded; the screen reads the rate again and shows a new summary. `expectedRate` is required for a gift in another currency (400, field `expectedRate`, `required`) and refused for a gift in FCFA (400, `invalid_value`).

The counted amount is checked against the movement bound of FT 5 like any amount (400, field `confirmedAmount` or `amount`, `out_of_range`). Where each check sits: section 10.

### 4.4 Correcting it

A reversal or a refund (DL 8) of a gift in another currency is typed in the gift's currency, up to what still stands of it in that currency. Its FCFA effect uses the gift's own rate, never the current one.

**[M6 design] Rounded on the running total, not on each correction.** After a correction, the FCFA removed from the gift so far is `round(corrected so far ÷ 10^minorUnit × rate)`, rounded as in 4.3, where `corrected so far` is the sum of the gift's corrections in its own currency, this one included. The correction removes the difference between that and what the earlier ones removed. So:

- the FCFA removed never exceeds `counted`, whatever the number of corrections;
- the correction that leaves nothing standing removes exactly what remains of `counted`;
- with the bounds of 3.1, every correction removes at least 1 FCFA.

Example: €0.03 at 655.957 counts 20 FCFA. Corrected one cent at a time, the running totals are 7, 13 and 20, so the corrections remove 7, 6 and 7.

### 4.5 What the gift views show

The tracking page, the donor's account, the staff list and detail (DL 5, 6.2; donor accounts) show the gift's own amounts in its currency, and, once confirmed, "counted as 49,476 FCFA (1 $ = 600 FCFA)". In the API: `currency`, `counted` and `rate` beside the gift's amounts, present only for a gift in another currency; `netAmount` is in the gift's currency, `netCounted` in FCFA.

### 4.6 Re-entering it

**[M6 design]** A manual entry that re-enters a gift in another currency (`reentryOf`, DL 8.3) is in the same currency (otherwise 400, field `currency`, `invalid_value`) and is counted at the replaced gift's own rate, not the current one: it is the same payment, so a rate change in between does not change what the case received. Its `expectedRate` is that rate, which the re-entry screen takes from the replaced gift's staff detail, never from `GET /currencies`; a different one is 400, field `expectedRate`, `invalid_value`. `exchange_rate_missing` and `exchange_rate_changed` do not apply.

## 5. Disbursements and transfers

Recorded in FCFA (2), as the help is handed over in Niger. **[Approved]** This answers the owner's wish to show the amount actually handed over in local money (M6A question 4): it is the recorded amount. MO is otherwise unchanged; its examples are read in FCFA.

## 6. Showing amounts to visitors

### 6.1 The visitor's currency

**[Approved]** Every visitor sees case money in their own currency: USD, FCFA or EUR.

- **Default, from the browser's own settings** (time zone, then the region of the browser's languages), never from the visitor's address and never through another service. **[M6 design]** A time zone or region in a country of the West African monetary union (Benin, Burkina Faso, Côte d'Ivoire, Guinea-Bissau, Mali, Niger, Senegal, Togo) gives FCFA; one in a euro-area country gives EUR; anything else gives USD.
- **A switch next to the language switch** changes it. The choice is kept in the browser (`localStorage` key `apv-currency`) and is never sent to the server.

### 6.2 Converting

**[Approved]** Case money (goals, totals, statistics, ledger amounts, money out) is converted from FCFA and **rounded to the nearest whole unit**, halves up (82.46 → 82, 82.50 → 83): `round(xof ÷ xofPerUnit)`. A converted amount has no decimals. A visitor whose currency has no rate sees FCFA.

- Ratios (progress bars, "funded" percentages, sorting by how close a case is to its goal) are computed in FCFA, exactly, never from rounded amounts.
- A converted amount that rounds to 0 is shown as "less than $1" (or €1).
- **[M6 design]** Every page that shows converted amounts says once, near them: "Amounts in dollars are converted from FCFA at 1 $ = 600 FCFA (rate of December 3, 2026) and rounded."

### 6.3 What is never converted

- **What a donor paid** is shown exactly as paid, in its currency, with its decimals: the receipt, the tracking page, the account, emails, and the ledger line of a gift in another currency ("$82.46, counted as 49,476 FCFA").
- **Staff screens** show case money in FCFA, exactly, and staff type it in FCFA.

### 6.4 Giving

The giving form shows each method with its currency. The amount is typed in the chosen method's currency, with that currency's decimals (none for FCFA). **[M6 design]** Under it, as a hint, what the case still needs converted into that currency (6.2).

## 7. The public ledger

A `donation`, `donation_reversal` or `refund` entry of a gift in another currency carries `paid` (the gift's own amount of that movement, in its currency) and `rate`; `amount` stays the FCFA effect. Entries of gifts in FCFA, and all other kinds, carry neither. Donor lists show FCFA amounts like every total.

## 8. Emails

**[M6 design]** EM 2.5 stands: a gift's own amount in its own currency. Once confirmed, a gift in another currency adds "counted as 49,476 FCFA". Case money in an email (the amount handed over in "help delivered", MO 9) is shown in FCFA, followed, when the recipient's gift was in another currency, by the converted amount in that currency at the current rate ("60,000 FCFA, about $100"). **[M6 design]** A recipient with several gifts to the case gets the currency of their latest confirmed gift that still stands (a gift fully refunded or reversed does not count); when that one is in FCFA, nothing is added.

**[Owner, 0.11.1]** Where a case email shows the recipient's own gifts to the case ("Your gifts" in "help delivered" and "collection ended"), it shows what they paid that still stands, in each currency they paid in, exactly (6.3), in the order of section 1, then the FCFA it counts for in brackets: "Your gifts: $62.46 (37,476 FCFA)"; "Your gifts: 50,000 FCFA and $62.46 (87,476 FCFA)"; in French "Vos dons : 62,46 $US (37 476 FCFA)", joined by "et". What stands is the amount paid less what was refunded or reversed of it, in the gift's own currency; a currency where nothing stands is left out. A recipient who gave only in FCFA sees the FCFA amount alone: "Your gifts: 50,000 FCFA".

## 9. On a real database

**[M6 design]** The unit changes from US cents to whole FCFA without changing any stored number. On a database that is not disposable (I&S 10.2: no disposable marker, or the operator command already used), the migration refuses to run while anything holds an amount in the old unit: any ledger entry, any gift in any state (a reported gift has no ledger entry), or any case with a goal, drafts included. Its error names what it found. No real money has been recorded yet, and none may be re-read in another unit by accident.

It sets the euro's rate (3.2). Methods that already exist become FCFA methods; the operator sets another currency with `payment-method-currency` (4.1) before any gift names them.

## 10. Order of checks and permissions

The steps of I&S 4.3 and DL 11.2 apply unchanged; this section only places the new checks. **[M6 design]**

| Operation | Permission | Step 7 (400) | Step 8, in this order |
|---|---|---|---|
| `GET /currencies` | None | | Its own counter (3.3) |
| `POST /admin/exchange-rates/{currency}` | `exchange_rates.manage` | The path's form (`usd` is 400); `xofPerUnit` present, its form and its bounds (`out_of_range`) | The account's write counter (429); the currency (404 `currency_not_found`) |
| Report (`POST /donations`) | None | As DL 3.3 | As DL 11.2; `exchange_rate_missing` (409) right after `payment_details_changed`, before the brakes of DL 12.3 |
| Confirm (`POST /admin/donations/{id}/confirm`) | `donations.confirm` | As DL 6.3, the case and the date included | Counters (429); the key; the gift (404); its state (409); `expectedRate` required or refused for the gift's currency (400); `exchange_rate_missing`; `exchange_rate_changed`; the counted amount's bound (400); the note required for another case (400); `duplicate_payment_reference`; `platform_limit_reached` |
| Manual entry (`POST /admin/donations`) | `donations.confirm` | As DL 7: the case, the named method, `currency` against the method, `expectedRate` required or refused for the currency, and the date | Counters (429); the key; the re-entry (`reentry_not_allowed`; then 4.6: its currency, then its `expectedRate`, 400 each; a re-entry skips the two rate checks that follow); `exchange_rate_missing`; `exchange_rate_changed`; the counted amount's bound (400); `duplicate_payment_reference`; `platform_limit_reached` |
| Reversal and refund | `donations.confirm` | As DL 8, the date included | As DL 11.2 |

**Implementation fix folded into milestone 6 (found during M5; no rule changes):** every step-7 check, database lookups included (the case, the named method, the currency against the method, the date), comes before the account's counters of step 8. The milestone 6 build makes confirm, manual entry and the refund correction follow that order, as the money-out writes do since M5 (N6). A request that is invalid at step 7 is answered 400 even when the account's write counter is spent.

## 11. Audit

| Event | Recorded |
|---|---|
| Rate set | Currency, previous and new `xofPerUnit`, actor |
| Gift confirmed or entered | As in DL 13, plus `currency`, `counted` and `rate` for a gift in another currency |
| Correction of a gift in another currency | As in DL 13, plus its amount in the gift's currency, the FCFA it removed (4.4) and the gift's rate |
| Method currency set | Method, previous and new currency, operator (4.1) |

## 12. Development data

**[M6 design]** The development data includes a USD rate of 600 besides the euro's 655.957, and at least one active payment method in each currency, so a joint run exercises all three. They come from the backend's development data, not from the contract fixtures; the frontend's mock uses the same rates and methods.

## 13. Not in this milestone

- Payment-method screens (milestone 7, with re-checking of the password and code, and an email to every super administrator on each change).
- Fetching rates from another service: the super administrator sets them.
- A currency per case: there is one kept currency.
