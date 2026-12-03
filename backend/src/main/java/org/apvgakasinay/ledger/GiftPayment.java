package org.apvgakasinay.ledger;

import java.math.BigDecimal;

/**
 * What a movement of a gift in another currency was in that currency, and the gift's rate
 * (contract/currencies.md 7). The entry itself is written for its F CFA effect. Null for a gift
 * in F CFA, which carries neither.
 *
 * @param currency  {@code USD} or {@code EUR}
 * @param paidMinor the movement in that currency's minor unit
 * @param rate      the rate the gift was counted at
 */
public record GiftPayment(String currency, long paidMinor, BigDecimal rate) {
}
