package org.apvgakasinay.identity;

import java.util.Collection;
import java.util.List;

/**
 * Emails about cases (contract/case-administration.md 12), published by the identity module for
 * case administration, which decides when they are sent and gives what they say. The identity
 * module renders them in its frame, decides the language and writes them to its outbox. Every
 * method runs in the caller's transaction.
 */
public interface CaseMail {

    /** Gives up every waiting outbox row of the case: case emails, staff review emails and gift emails (CA 6.6, 12.9). Returns how many. */
    int abandonCaseEmails(long caseId, String reason);

    /**
     * Gives up the waiting gift emails about the case (CA 6.6, 6) and returns the gifts they were
     * about, so they can be queued again with the case's new title.
     */
    List<Long> abandonGiftEmails(long caseId);

    /** Gives up the waiting case emails that carry one of these pictures (CA 7.3). Returns how many. */
    int abandonEmailsWithPictures(long caseId, Collection<Long> pictureMediaIds);
}
