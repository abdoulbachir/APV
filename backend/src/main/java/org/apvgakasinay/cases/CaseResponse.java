package org.apvgakasinay.cases;

/** Public view of a case or of the general fund. Exactly the {@code Case} schema. */
public record CaseResponse(
        String code,
        String kind,
        String status,
        boolean acceptingDonations,
        String category,
        Integer featuredRank,
        String title,
        String titleLanguage,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) String summary,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) String summaryLanguage,
        String publicName,
        String story,
        String storyLanguage,
        String photoUrl,
        String photoThumbnailUrl,
        String photoAlt,
        String photoAltLanguage,
        Long goal,
        long received,
        long delivered,
        String deadline,
        String deadlineTimezone,
        String deadlineEndsAt,
        String createdAt) {

    /** Never its texts: Spring writes answers to the log at TRACE, and a withdrawn case's texts must disappear (F3 of the M4 review). */
    @Override
    public String toString() {
        return "CaseResponse[not shown]";
    }

}
