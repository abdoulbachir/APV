package org.apvgakasinay.ledger;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * Public view of one ledger entry. {@code reason} and {@code reasonLanguage} (0.10.0) are present
 * on a transfer entry whose transfer or undoing has a reason, and absent everywhere else
 * (contract/money-out.md 8).
 */
public record LedgerEntryResponse(
        String id,
        String kind,
        long amount,
        long allocatedDelta,
        long deliveredDelta,
        String date,
        String label,
        String corrects,
        List<String> correctedBy,
        long correctedAmount,
        long netAmount,
        String counterpartCaseCode,
        @JsonInclude(JsonInclude.Include.NON_NULL) String reason,
        @JsonInclude(JsonInclude.Include.NON_NULL) String reasonLanguage) {

    /** Never its texts: Spring writes answers to the log at TRACE, and a withdrawn case's texts must disappear (F3 of the M4 review). */
    @Override
    public String toString() {
        return "LedgerEntryResponse[not shown]";
    }

}
