package org.apvgakasinay.cases.internal;

import java.time.Instant;
import java.time.LocalDate;

/** One public case as read from the database, before it is turned into a public response. */
public record CaseRow(
        long id,
        String code,
        String kind,
        String status,
        boolean acceptsDonations,
        String categoryId,
        Integer featuredRank,
        String publicName,
        String titleEn,
        String titleFr,
        String summaryEn,
        String summaryFr,
        String storyEn,
        String storyFr,
        Long goalCents,
        LocalDate deadlineDate,
        String deadlineTimezone,
        Instant deadlineEndsAt,
        Instant publishedAt,
        Instant collectionEndedAt,
        String coverToken,
        String coverFormat,
        String coverAltEn,
        String coverAltFr,
        long allocated,
        long delivered) {

    /** Never its texts: Spring writes answers to the log at TRACE, and a withdrawn case's texts must disappear (F3 of the M4 review). */
    @Override
    public String toString() {
        return "CaseRow[not shown]";
    }


    /**
     * Whether the case accepts gifts now (CA 6.2): not paused, {@code active} or {@code funded},
     * before the deadline's cutoff, and its collection not ended (6.3). A withdrawn case's
     * collection has ended.
     */
    public boolean accepting(Instant now) {
        boolean open = status.equals("active") || status.equals("funded");
        boolean beforeCutoff = deadlineEndsAt == null || now.isBefore(deadlineEndsAt);
        return acceptsDonations && open && beforeCutoff && collectionEndedAt == null;
    }
}
