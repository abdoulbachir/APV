package org.apvgakasinay.cases;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import org.apvgakasinay.ledger.CaseFinancials;
import org.apvgakasinay.ledger.LedgerEntryResponse;
import org.apvgakasinay.ledger.PublicDonorResponse;

/** One case with its money breakdown and previews of its history, all from one snapshot. */
public record CaseDetailResponse(
        @JsonProperty("case") CaseResponse caseView,
        CaseFinancials financials,
        List<CasePhotoResponse> photos,
        List<CaseUpdateResponse> updates,
        List<PublicDonorResponse> donors,
        List<LedgerEntryResponse> ledger,
        Counts counts,
        String asOf) {

    /** Never its texts: Spring writes answers to the log at TRACE, and a withdrawn case's texts must disappear (F3 of the M4 review). */
    @Override
    public String toString() {
        return "CaseDetailResponse[not shown]";
    }


    public record Counts(long updates, long donors, long ledger, long photos) {
    }
}
