package org.apvgakasinay.ledger;

import java.util.List;

/** The answer of {@code GET /donors/recent}: at most 20 items, newest first. */
public record RecentDonors(List<RecentDonorResponse> items) {
}
