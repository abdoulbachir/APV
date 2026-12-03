package org.apvgakasinay.identity;

import java.time.LocalDate;

/**
 * Gift emails (contract/email.md 6), published by the identity module for the donations module,
 * which decides when a gift is emailed about and gives what the email says. The identity module
 * decides to whom, in which language, and writes the message to its outbox.
 *
 * <p>Every method that queues runs inside the caller's transaction: the email is queued together
 * with what the caller recorded, or not at all.
 */
public interface GiftMail {

    /** What happened to the gift. A re-entry (contract/donation-lifecycle.md 8.3) is a confirmation of the re-entry. */
    enum Kind {
        CONFIRMED,
        REJECTED,
        REFUNDED,
        REVERSED
    }

    /** What became of a request to email about a gift. */
    enum Outcome {
        /** Written to the outbox. */
        QUEUED,
        /** Nobody to send it to: no address, an unproved one, a deleted or disabled account. */
        NO_RECIPIENT,
        /** The recipient turned gift emails off, or the guest address opted out. */
        NOT_WANTED,
        /** The per-address limit of gift emails holds (email.md 9): ask again later. */
        LATER
    }

    /**
     * What a gift email says. Every amount is in the currency's smallest unit; titles are the
     * case's public titles in both languages, or null for the general fund.
     *
     * @param amountMinor    the confirmed amount (confirmed), the confirmed amount (refunded, reversed), or 0 (rejected: never shown)
     * @param refundedMinor  the amount refunded, for a refund; otherwise null
     * @param netMinor       what still stands after the correction, for a refund or a reversal; otherwise null
     * @param rejectionReason {@code not_received}, {@code duplicate} or {@code other}, for a rejection
     * @param day            the day of the event, in the organisation's time zone
     * @param caseId         the case the gift is to, recorded on the outbox row so a withdrawal finds it (CA 12.9, 3b); null for the fund
     * @param countedXof     for the confirmation of a gift in another currency: what it counted for in F CFA
     *                       (contract/currencies.md 8); otherwise null
     */
    record Gift(long giftId, Kind kind, String reference, String caseCode, String titleEn, String titleFr, long amountMinor,
                Long refundedMinor, Long netMinor, String currency, String rejectionReason, LocalDate day, Long caseId, Long countedXof) {

        public Gift(long giftId, Kind kind, String reference, String caseCode, String titleEn, String titleFr, long amountMinor,
                    Long refundedMinor, Long netMinor, String currency, String rejectionReason, LocalDate day, Long caseId) {
            this(giftId, kind, reference, caseCode, titleEn, titleFr, amountMinor, refundedMinor, netMinor, currency, rejectionReason, day, caseId,
                    null);
        }

        /** A gift whose case is not known here (previews and tests of the wording). */
        public Gift(long giftId, Kind kind, String reference, String caseCode, String titleEn, String titleFr, long amountMinor,
                    Long refundedMinor, Long netMinor, String currency, String rejectionReason, LocalDate day) {
            this(giftId, kind, reference, caseCode, titleEn, titleFr, amountMinor, refundedMinor, netMinor, currency, rejectionReason, day, null);
        }

        /** True for a gift to the general fund, which has no case, family or goal. */
        public boolean fund() {
            return "FUND".equals(caseCode);
        }

        /** Never the gift's details. */
        @Override
        public String toString() {
            return "Gift[not shown]";
        }
    }

    /** Queues the email about a gift linked to an account, to its proved address, if it has gift emails on. */
    Outcome toAccount(long accountId, Gift gift);

    /**
     * Queues the email about a guest gift to the address its reporter gave, unless that address
     * opted out, in the language of the report.
     */
    Outcome toGuest(String address, String language, Gift gift);

    /** Ends the opt-out links of a gift whose private details were erased (email.md 6.3). */
    void retireOptOut(long giftId);
}
