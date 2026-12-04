package org.apvgakasinay.identity;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

/**
 * Emails about cases (contract/case-administration.md 12), published by the identity module for
 * case administration, which decides when they are sent and gives what they say. The identity
 * module decides to whom among its accounts, in which language, renders them in its frame and
 * writes them to its outbox, one recipient per message. Every method runs in the caller's
 * transaction.
 */
public interface CaseMail {

    /** What every case email shows of the case, as it is when the hold ends (12.9). Texts may lack one language. */
    record CaseCard(long caseId, String code, String titleEn, String titleFr, String summaryEn, String summaryFr, String categoryEn,
                    String categoryFr, Long goalCents, LocalDate deadline, long receivedCents, int confirmedGifts) {

        @Override
        public String toString() {
            return "CaseCard[" + code + "]";
        }
    }

    /** A case picture for an email: its thumbnail and its descriptions (12.5). */
    record Picture(long mediaId, byte[] bytes, String contentType, String altEn, String altFr, int width, int height) {

        @Override
        public String toString() {
            return "Picture[not shown]";
        }
    }

    /**
     * A donor of the case (12.4.1): an account, or a guest's address given with a gift. The guest's
     * gift is the one the opt-out link of the email names. One standing gift: {@code ownCents} is
     * what still stands of it in FCFA; {@code currency} the gift's own and {@code paidMinor} what
     * still stands of what was paid, in that currency's minor unit ("Your gifts"); {@code
     * confirmedAt} when it was confirmed, so that a donor's latest gift gives the currency of their
     * "help delivered" email (contract/currencies.md 8).
     */
    record Donor(Long accountId, String guestAddress, String guestLanguage, Long guestGiftId, long ownCents, String currency, long paidMinor,
                 java.time.Instant confirmedAt) {

        @Override
        public String toString() {
            return "Donor[not shown]";
        }
    }

    /**
     * The new-case email (12.2) to every account with a proved address, not disabled, that turned
     * new-case emails on, except those already sent or waiting one for this case. Returns how many
     * were queued.
     */
    int queueNewCase(CaseCard card, Picture picture);

    /** The "collection ended" email (12.3) to the donors, the same exceptions, a newer ending replacing a waiting one. */
    int queueCollectionEnded(CaseCard card, boolean goalReached, List<Donor> donors);

    /**
     * The "help delivered" email (12.4) to the donors, with the handover update's text and picture,
     * and the amount handed over: what still stands of the case's disbursements when the job runs,
     * said only when there is some (contract/money-out.md 9.1).
     */
    int queueHelpDelivered(CaseCard card, String handoverEn, String handoverFr, Picture picture, List<Donor> donors, long deliveredCents);

    /**
     * The same, with the current rates (currency code to FCFA per unit): the amount handed over,
     * in FCFA, is followed by its value in the currency of the recipient's latest standing gift
     * when that is not FCFA (contract/currencies.md 8).
     */
    int queueHelpDelivered(CaseCard card, String handoverEn, String handoverFr, Picture picture, List<Donor> donors, long deliveredCents,
                           java.util.Map<String, java.math.BigDecimal> rates);

    /** "A case is waiting for your review" to every super administrator but the one who acted (12.8). */
    int queueReviewWaiting(CaseCard card, Long authorAccountId, Long actorAccountId);

    /** "Your case is approved and published" or "Your case was sent back" to the author (12.8). */
    int queueToAuthor(String kind, CaseCard card, long authorAccountId, String comment);

    /**
     * A disbursement as the staff email about it shows it (contract/money-out.md 9.2): the case's
     * code and title as they are now, the amount, the day, the method and who recorded it. Never
     * the note or the proof.
     */
    record DisbursementNotice(long caseId, String code, String titleEn, String titleFr, long ledgerEntryId, long amountCents,
                              LocalDate deliveredOn, String method, String recordedBy) {

        @Override
        public String toString() {
            return "DisbursementNotice[" + code + "]";
        }
    }

    /**
     * "A disbursement was recorded" to every super administrator, at once, in class 2 with the staff
     * review emails (MO 9.2). The caller sends it only for an administrator's disbursement. Returns
     * how many were queued.
     */
    int queueDisbursementRecorded(DisbursementNotice notice);

    /** The same email to these accounts only, still super administrators: one given up by a withdrawal, queued again (MO 9.2). */
    int queueDisbursementRecordedTo(DisbursementNotice notice, Collection<Long> accountIds);

    /**
     * Gives up the waiting staff emails about the case's disbursements (MO 9.2, as CA 6.6 does for
     * gift emails) and returns, by disbursement entry, the accounts they were for, so that they can
     * be queued again with the case's new title.
     */
    java.util.Map<Long, List<Long>> abandonDisbursementNotices(long caseId);

    /**
     * Gives up the waiting outbox rows of the case of one kind, or of every kind when {@code kind}
     * is null: case emails, staff review emails and gift emails (CA 6.6, 12.9). Returns how many, by kind.
     */
    java.util.Map<String, Integer> abandonCaseEmails(long caseId, String kind, String reason);

    /**
     * Gives up the waiting gift emails about the case (CA 6.6, 6) and returns the gifts they were
     * about, so they can be queued again with the case's new title.
     */
    List<Long> abandonGiftEmails(long caseId);

    /** Gives up the waiting case emails that carry one of these pictures (CA 7.3). Returns how many, by kind. */
    java.util.Map<String, Integer> abandonEmailsWithPictures(long caseId, Collection<Long> pictureMediaIds);
}
