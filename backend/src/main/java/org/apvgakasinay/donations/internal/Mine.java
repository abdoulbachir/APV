package org.apvgakasinay.donations.internal;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.util.List;

/** The answers of the signed-in person's own gifts, exactly the contract's schemas (contract/donor-accounts.md 2). */
public final class Mine {

    private Mine() {
    }

    /** {@code MyDonation}. */
    public record Gift(@JsonUnwrapped Views.Foreign foreign, String reference, String state, String linkedBy, String caseCode, String caseTitle,
                       Long reportedAmount,
                       String recordedAt, String decidedAt, Long confirmedAmount, String confirmedCaseCode, String confirmedCaseTitle,
                       Long netAmount, List<Correction> corrections, String rejectionReason, String listing, String reentryOf,
                       boolean evidenceAttached) {

        /** Never the contents: frameworks print the object they are about to write when logging at TRACE. */
        @Override
        public String toString() {
            return "MyDonation[not shown]";
        }
    }

    /** {@code MyDonationCorrection}. */
    /** {@code counted} is the F CFA it removed, present only for a gift in another currency (contract/currencies.md 4.4). */
    public record Correction(@JsonInclude(JsonInclude.Include.NON_NULL) Long counted, String kind, long amount, String at) {
    }

    /** {@code MyDonationPage}. */
    public record GiftPage(List<Gift> items, int page, int pageSize, long totalItems, long totalPages) {

        @Override
        public String toString() {
            return "MyDonationPage[not shown]";
        }
    }
}
