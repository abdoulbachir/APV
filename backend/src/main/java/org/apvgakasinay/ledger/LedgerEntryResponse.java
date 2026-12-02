package org.apvgakasinay.ledger;

import java.util.List;

/** Public view of one ledger entry. */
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
        String counterpartCaseCode) {

    /** Never its texts: Spring writes answers to the log at TRACE, and a withdrawn case's texts must disappear (F3 of the M4 review). */
    @Override
    public String toString() {
        return "LedgerEntryResponse[not shown]";
    }

}
