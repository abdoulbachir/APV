package org.apvgakasinay.donations.internal;

import java.util.List;

/** The answers of the signed-in person's own gifts, exactly the contract's schemas (contract/donor-accounts.md 2). */
public final class Mine {

    private Mine() {
    }

    /** {@code MyDonation}. */
    public record Gift(String reference, String state, String linkedBy, String caseCode, String caseTitle, Long reportedAmount,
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
    public record Correction(String kind, long amount, String at) {
    }

    /** {@code MyDonationPage}. */
    public record GiftPage(List<Gift> items, int page, int pageSize, long totalItems, long totalPages) {

        @Override
        public String toString() {
            return "MyDonationPage[not shown]";
        }
    }
}
