package org.apvgakasinay.identity;

import java.time.Instant;

/**
 * What the email worker asks case administration about a case email (contract/case-administration.md
 * 12.9, 3 and 5), in its own short transactions: whether a waiting row may still be handed over, and,
 * once the mail server accepted it, that the person has had this email of this case.
 */
public interface CaseMailChecks {

    /**
     * Null when the row may be handed to the mail server; otherwise why it is abandoned instead:
     * {@code case_withdrawn}, {@code picture_not_covered}, {@code collection_reopened} or {@code already_sent}.
     */
    String refusal(long caseId, String kind, Long pictureMediaId, Long accountId, byte[] recipientHash);

    /** Records that the mail server accepted this email: once per case and person (12.9, 5). */
    void sent(long caseId, String kind, Long accountId, byte[] recipientHash, Instant at);
}
