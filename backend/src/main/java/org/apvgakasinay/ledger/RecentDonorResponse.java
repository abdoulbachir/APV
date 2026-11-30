package org.apvgakasinay.ledger;

/**
 * Public view of one gift in {@code GET /donors/recent} (contract 0.6.0,
 * media-and-privacy.md 6.1): a listing of a case's donor list with the case it went to. No
 * amount and no picture, by the owner's choice.
 */
public record RecentDonorResponse(String id, String name, String caseCode, String caseTitle, String date) {
}
