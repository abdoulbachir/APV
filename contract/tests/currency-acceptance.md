# Currencies acceptance tests

The tests the milestone 6B implementation must pass. The rules are in `../currencies.md` ("CU"); the decisions in `../M6A-review.md`. Same conventions as `money-acceptance.md`: **API** over HTTP against real PostgreSQL; **B** a real browser against the real backend; **M** the local mail catcher. "The owner" is a fully signed-in super administrator; "an administrator" one without `exchange_rates.manage`. Unless a test says otherwise, USD is at 600 and EUR at 655.957. Every name and amount is fictional.

## 1. Rates

| # | Test | Expected | B |
|---|---|---|---|
| 1.1 | A fresh database | `GET /currencies`: XOF, USD, EUR in that order; EUR `655.957`; USD and XOF `xofPerUnit` null | |
| 1.2 | The owner sets USD to `600` | 200 with the currency; `GET /currencies` shows it with `setAt`; one audit record with the previous and new rate | B |
| 1.3 | An administrator; a donor; signed out | 403; 403; 401 | |
| 1.4 | `XOF`; `GBP`; `usd` | 404 `currency_not_found`; 404; 400 at step 7 | |
| 1.5 | `"0"`; `"99.9999"`; `"10000.0001"`; `"600.12345"`; `"655,957"`; `600` as a number; `"-600"` | 400 `out_of_range`; `out_of_range`; `out_of_range`; 400; 400; 400; 400 | |
| 1.6 | The screen with 600 → 810 | The summary in words, then the warning "35 % more than the current rate"; nothing sent before "Yes" | B |
| 1.7 | A gift confirmed at 600, then USD set to 650 | The gift keeps `rate` 600 and its `counted`; the public totals do not move | |
| 1.8 | `GET /currencies` 600 times in a minute from one address, then once more; the methods list from the same address | 200 each, then 429 with `Retry-After`; the methods list is unaffected (separate counters); `Cache-Control: no-store` | |
| 1.9 | Set `"600.0000"`, then read; confirm a USD gift with `expectedRate` `"600"` | Written back as `"600"`; accepted (compared as numbers) | |
| 1.10 | `GET /currencies` answers 429 or 503 | Every public page shows FCFA, with no error; the next page read tries again | B |

## 2. Methods and reports

| # | Test | Expected | B |
|---|---|---|---|
| 2.1 | A method created in USD by the operator command; one in FCFA | `GET /giving/methods`: the first has `currency: USD`, the second no `currency` | |
| 2.2 | USD without a rate | The USD method is not listed; a report naming it is 409 `exchange_rate_missing` | |
| 2.3 | A report of 8246 on the USD method | 201; the receipt has `amount` 8246 and `currency: USD`; the tracking page shows $82.46 | B |
| 2.4 | A report of 50000 on the FCFA method | 201; no `currency`; the form takes no decimals; the page shows 50,000 FCFA / 50 000 FCFA | B |
| 2.5 | The giving form on a case needing 300,000 FCFA, with the USD method chosen | The hint shows $500 (converted and rounded) | B |
| 2.6 | `payment-method-currency` on a method no gift names; on one a gift names | The currency changes, audited; refused, nothing changes | |
| 2.7 | The development data | A USD rate of 600, EUR 655.957, at least one active method per currency | |

## 3. Confirmation and manual entry

| # | Test | Expected | B |
|---|---|---|---|
| 3.1 | Confirm the gift of 2.3 at 8246 with `expectedRate` `600` | 200; one `donation` entry of 49476; the gift has `counted` 49476 and `rate` 600 | B |
| 3.2 | The same without `expectedRate`; with `expectedRate` on an FCFA gift | 400 field `expectedRate` `required`; 400 `invalid_value` | |
| 3.3 | The rate changes between the summary and "Yes" | 409 `exchange_rate_changed`, nothing recorded; the screen reads the rate again and shows a new summary | B |
| 3.4 | USD rate removed from the test database, then confirm | 409 `exchange_rate_missing` | |
| 3.5 | A manual entry "cash, in person" with `currency: EUR`, 10000, `expectedRate` `655.957` | 201; `counted` 65596 | |
| 3.6 | A manual entry naming the USD method with `currency: EUR` | 400 field `currency` `invalid_value` | |
| 3.7 | A confirmation whose counted amount passes 10,000,000,000 FCFA | 400 `out_of_range` | |
| 3.8 | Rounding: $0.01 at 600; €0.01 at 655.957; $0.01 at 650 | 6; 7 (6.55957); 7 (6.5, halves go up) | |
| 3.9 | With the account's write counter spent: confirm on a draft case; confirm with a date after tomorrow; a manual entry naming an unknown method; one whose `currency` differs from its method's; one without `expectedRate` in USD; a refund dated after tomorrow | 400 each, never 429 (every step-7 check before the counters, CU 10) | |
| 3.10 | Reverse the gift of 3.1 in full and set USD to 650. Re-enter it (`reentryOf`) in EUR; then in USD with `expectedRate` `"650"`; then with `"600"`; then once more with `"600"` | 400 field `currency`; 400 field `expectedRate`, nothing recorded by either; 201, counted 49476 at 600; 409 `reentry_not_allowed` | |
| 3.11 | Confirm a USD gift without `expectedRate`, the counter spent | 429 (needs the gift's currency, so step 8, after the counters) | |

## 4. Corrections

| # | Test | Expected | B |
|---|---|---|---|
| 4.1 | Refund $20.00 of the gift of 3.1 | 201; a `refund` of 12000 FCFA; `netAmount` 6246, `netCounted` 37476 | |
| 4.2 | Then reverse the remaining $62.46 | A `donation_reversal` of 37476; `netCounted` 0; the donor listing disappears | |
| 4.3 | A gift of €0.03 at 655.957 (counted 20: 19.68 rounded) refunded in three corrections of €0.01 | 7, 6, 7 (running totals 7, 13, 20); exactly 20 | |
| 4.6 | A gift of €0.20 (counted 131) refunded one cent at a time; one of €0.16 (counted 105) the same way | 20 corrections, each at least 1 FCFA, total exactly 131; 16 corrections, total exactly 105; none refused, no 500 | |
| 4.4 | A refund larger than what still stands, in dollars | 409 `correction_exceeds_remaining` | |
| 4.5 | The rate changes before a correction | The correction uses the gift's own rate | |

## 5. What visitors see

| # | Test | Expected | B |
|---|---|---|---|
| 5.1 | Browser time zone Africa/Niamey | Amounts in FCFA; the switch shows FCFA | B |
| 5.2 | Time zone Europe/Paris; America/Chicago | EUR; USD | B |
| 5.3 | Time zone UTC with language `fr-SN`; `de-DE` | FCFA; EUR | B |
| 5.4 | Switch to EUR, reload | Still EUR (`localStorage`); no request carries the choice | B |
| 5.5 | A case with goal 50,000 FCFA, in USD at 606.35; at 606.0606; at 603.8647 | $82 (82.46); $83 (82.50); $83 (82.80) | B |
| 5.6 | Progress of a case at 49,999 of 50,000 FCFA, in USD | The bar and percentage from FCFA (99.998 %), not from rounded dollars | B |
| 5.7 | A ledger amount of 200 FCFA in USD (0.33); of 300 (0.50) | "less than $1"; $1 | B |
| 5.8 | The rate note | Once per page, with the rate and its date, in both languages | B |
| 5.9 | The ledger entry of the gift of 3.1, for a visitor in EUR | The amount converted like any other (€75), and "$82.46, counted as 49,476 FCFA"; `paid` and `rate` present; absent on an FCFA gift and on a disbursement | B |
| 5.10 | USD without a rate, a visitor in USD | Sees FCFA | B |
| 5.11 | Every public answer | Valid against the closed public schemas | |
| 5.12 | Any FCFA amount on any page, in English and French | `60,000 FCFA` / `60 000 FCFA`: one word, after the number; never `F CFA`, never before the number | B |

## 6. Staff and gift views

| # | Test | Expected | B |
|---|---|---|---|
| 6.1 | The money page, the case editor, the review list, whatever the switch says | Case money in FCFA, typed in FCFA | B |
| 6.2 | The staff detail, the tracking page and the account of the gift of 3.1 | $82.46, "counted as 49,476 FCFA (1 $ = 600 FCFA)" | B |
| 6.3 | The confirmation summary of a USD gift | Names the amount, the rate and the FCFA it counts for | B |

## 7. Emails

| # | Test | Expected | B |
|---|---|---|---|
| 7.1 | Confirmation email of the gift of 3.1, in English and French | $82.46 / 82,46 $US, counted as 49,476 FCFA / 49 476 FCFA | M |
| 7.2 | "Help delivered" to a donor who gave in USD | 720,000 FCFA, about $1,200 | M |
| 7.3 | The same to a donor who gave in FCFA | 720,000 FCFA only | M |
| 7.4 | The same to a donor who gave in USD, then later in EUR; then with the EUR gift fully refunded | 720,000 FCFA, about €1,098 (the latest standing gift's currency); about $1,200 | M |
| 7.5 | "Your gifts" in "help delivered" and "collection ended", in English and French: a donor who gave $82.46, then was refunded $20; one who also gave 50,000 FCFA; one who gave only FCFA | "$62.46 (37,476 FCFA)" / "62,46 $US (37 476 FCFA)"; "50,000 FCFA and $62.46 (87,476 FCFA)" / "50 000 FCFA et 62,46 $US (87 476 FCFA)"; "50,000 FCFA" alone | M |
| 7.6 | Every amount in every email, in English and French | FCFA written as in section 1: one word, after the number | M |

## 8. Migration

| # | Test | Expected | B |
|---|---|---|---|
| 8.1 | A database that is not disposable, with one ledger entry; with one reported gift and no ledger entry; with one draft case with a goal | The migration refuses each time, naming what it found | |
| 8.2 | A database that is not disposable, with methods and no gift, entry or goal | Runs; EUR at 655.957; the methods in FCFA | |
| 8.3 | A disposable database with fictional data | Runs | |
