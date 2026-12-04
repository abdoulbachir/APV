package org.apvgakasinay.donations.internal;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.util.List;
import org.apvgakasinay.donations.internal.PaymentMethodRepository.Localized;
import org.apvgakasinay.donations.internal.PaymentMethodRepository.RecipientField;

/**
 * The responses of the giving and donation review operations, exactly as the contract's schemas
 * define them. Each is built field by field from named values; none is a serialized row.
 *
 * <p>The ones that carry a secret or a donor's private details print nothing of their contents:
 * frameworks print the object they are about to write when logging at DEBUG.
 */
public final class Views {

    private Views() {
    }

    /** {@code currency} is absent for a method in FCFA (contract/currencies.md 4.1). */
    public record PaymentMethod(@JsonInclude(JsonInclude.Include.NON_NULL) String currency, String id, Localized labels, int position,
                                String detailsId, Localized instructions, List<RecipientField> recipient) {
    }

    /** One currency and its current rate (contract/currencies.md 3.3). */
    public record Currency(String code, int minorUnit, String xofPerUnit, String setAt) {
    }

    /** The kept currency and the three currencies, in the order XOF, USD, EUR. */
    public record CurrencyList(String kept, List<Currency> currencies) {
    }

    /**
     * What a gift in another currency adds to its views (contract/currencies.md 4.5): its currency,
     * and once confirmed what it counted for, at which rate, and what of that still stands. A gift
     * in FCFA has none of these: its views carry this as null, and it is then left out entirely.
     * Before confirmation the three amounts are present and null.
     */
    public record Foreign(String currency, Long counted, String rate, Long netCounted) {

        /** The part of a gift's views about its currency; null for a gift in FCFA. */
        static Foreign of(String currency, Long counted, java.math.BigDecimal rate, Long netCounted) {
            return currency == null || currency.equals(org.apvgakasinay.shared.Rates.KEPT) ? null
                    : new Foreign(currency, counted, org.apvgakasinay.shared.Rates.written(rate), netCounted);
        }
    }

    public record PaymentMethodList(List<PaymentMethod> methods) {
    }

    /**
     * A payment method as the super administrator sees it (contract/super-administration.md 3.1).
     * {@code currency} is always present; {@code history} is absent from the list, present in the
     * single read and in the answers to changes.
     */
    public record AdminPaymentMethod(String id, Localized labels, int position, String currency, boolean currencyChangeable, boolean active,
                                     Attestation attestation, DetailsVersion current,
                                     @JsonInclude(JsonInclude.Include.NON_NULL) List<DetailsVersion> history, String createdAt) {
    }

    public record AdminPaymentMethodList(List<AdminPaymentMethod> methods) {
    }

    /** The eligibility attestation of the last activation (DL 2.5). */
    public record Attestation(String checkedBy, String checkedOn, String notes) {
    }

    /** One published version of a method's recipient details; {@code publishedBy} null when the operator command published it. */
    public record DetailsVersion(String detailsId, int revision, String publishedAt, String publishedBy, String supersededAt,
                                 Localized instructions, List<RecipientField> recipient) {
    }

    public record EvidenceUpload(String token, String expiresAt, int maxBytes, List<String> formats) {

        @Override
        public String toString() {
            return "EvidenceUpload[not shown]";
        }
    }

    /** {@code currency} is absent for a gift in FCFA (contract/currencies.md 4.1). */
    public record Receipt(@JsonInclude(JsonInclude.Include.NON_NULL) String currency, String reference, String trackingCode, String state,
                          String caseCode, long amount, String reportedAt, EvidenceUpload evidenceUpload) {

        @Override
        public String toString() {
            return "Receipt[not shown]";
        }
    }

    public record Status(@JsonUnwrapped Foreign foreign, String reference, String state, String caseCode, long reportedAmount, String reportedAt,
                         String decidedAt, Long confirmedAmount, String confirmedCaseCode, Long netAmount, String rejectionReason,
                         boolean evidenceAttached) {
    }

    public record StaffActor(String id, String displayName) {
    }

    public record ShownDetails(String detailsId, int revision, boolean current, String supersededAt, List<RecipientField> recipient) {
    }

    public record MethodRef(String id, String description) {
    }

    public record Reported(String caseCode, long amount, String paidOn, String at) {
    }

    public record Decision(String state, String at, StaffActor by, String caseCode, Long amount, String receivedOn,
                           String providerReference, String listing, String rejectionReason, String note) {

        @Override
        public String toString() {
            return "Decision[not shown]";
        }
    }

    /** {@code counted} is the FCFA it removed, present only for a gift in another currency (contract/currencies.md 4.4). */
    public record Correction(@JsonInclude(JsonInclude.Include.NON_NULL) Long counted, String ledgerEntryId, String kind, long amount, String at,
                             String reason, String providerReference) {
    }

    public record HistoryEntry(String at, String action, StaffActor by) {
    }

    public record DuplicateHint(@JsonInclude(JsonInclude.Include.NON_NULL) String currency, String id, String reference, String state, long amount,
                                String reportedAt) {
    }

    public record DisplayState(String mode, String publicName) {

        @Override
        public String toString() {
            return "DisplayState[not shown]";
        }
    }

    public record ListItem(@JsonUnwrapped Foreign foreign, String id, String reference, String origin, String state, String caseCode, Long reportedAmount,
                           Long confirmedAmount, Long netAmount, String methodId, String payerName, String reportedAt, String decidedAt,
                           String evidence, List<String> flags) {

        @Override
        public String toString() {
            return "ListItem[not shown]";
        }
    }

    public record DonationPage(List<ListItem> items, int page, int pageSize, long totalItems, long totalPages, long pendingCount) {

        @Override
        public String toString() {
            return "DonationPage[not shown]";
        }
    }

    public record Detail(@JsonUnwrapped Foreign foreign, String id, String reference, String origin, String state, Reported reported, MethodRef method,
                         ShownDetails shownDetails, String payerName, String paymentReference, String contact,
                         // Contract 0.8.1 (email.md 6.1): the guest's opt-in address for gift emails, present only when set.
                         @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) String updatesEmail,
                         DisplayState display,
                         boolean linkedAccount, String evidence, List<String> flags, Decision decision, String ledgerEntryId,
                         Long netAmount, List<Correction> corrections, String reentryOf, String reenteredAs,
                         List<DuplicateHint> possibleDuplicates, List<HistoryEntry> history, String privateDetailsErasedAt) {

        @Override
        public String toString() {
            return "Detail[not shown]";
        }
    }
}
