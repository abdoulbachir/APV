package org.apvgakasinay.caseadmin.internal;

import java.util.List;

/**
 * The answers of the case administration operations, exactly the schemas of contract/openapi.yaml
 * (tag Case administration). Every field is always present; null where the schema allows it.
 * Staff answers only: none of these is ever part of a public response.
 */
public final class CaseViews {

    private CaseViews() {
    }

    public record Actor(String id, String displayName) {
    }

    /** Both languages of a text; either may be null on a draft. */
    public record Text(String en, String fr) {
    }

    public record Picture(String id, String kind, Integer position, Text alt, String format, int width, int height, int bytes, String uploadedAt,
                          @com.fasterxml.jackson.annotation.JsonProperty("public") boolean isPublic, String url, String thumbnailUrl) {
    }

    public record Consent(boolean story, boolean name, boolean pictures, boolean picturesInEmails, boolean guardian, String consentGivenOn,
                          String attestedAt, Actor attestedBy) {
    }

    public record ConsentHistory(List<Consent> attestations) {
    }

    public record ReviewComment(String comment, Actor by, String at) {
    }

    public record Detail(String code, String state, Actor author, String category, Text title, Text summary, Text story, String publicName,
                         Long goal, String deadline, String deadlineTimezone, boolean paused, boolean acceptingDonations,
                         String collectionEndedAt, Boolean collectionGoalReached, String withdrawnAt, boolean reviewFlag, Integer featuredRank,
                         String publishedAt, Picture cover, List<Picture> gallery, Consent consent, List<ReviewComment> reviewComments,
                         long received, long delivered, String createdAt, String updatedAt) {
    }

    public record Summary(String code, String state, Actor author, Text title, String category, boolean acceptingDonations, boolean paused,
                          long received, Long goal, boolean reviewFlag, Integer featuredRank, boolean withdrawn, String updatedAt) {
    }

    public record CaseList(List<Summary> items, int page, int pageSize, long totalItems) {
    }

    public record PrivateRecord(String fullName, String contact, String notes) {

        @Override
        public String toString() {
            return "PrivateRecord[not shown]";
        }
    }

    public record Update(String id, String caseCode, Text text, String writtenIn, String postedAt, String editedAt, String removedAt,
                         Actor author, Picture photo, Text photoAlt) {
    }

    public record UpdateList(List<Update> updates) {
    }

    public record Featured(List<String> codes) {
    }

    public record FundText(Text title, Text summary, Text story) {
    }

    /** The stored picture of the staff route, with what its headers need. */
    public record StoredPicture(byte[] bytes, String format, String fileName) {

        @Override
        public String toString() {
            return "StoredPicture[not shown]";
        }
    }
}
