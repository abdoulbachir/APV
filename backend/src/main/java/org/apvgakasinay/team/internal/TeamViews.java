package org.apvgakasinay.team.internal;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/**
 * The answers of the team's operations, exactly the schemas of contract/openapi.yaml (0.5.0).
 * Each is built by copying named fields, never by serializing a row: the public ones hold only
 * what the contract makes public, and nothing of an account.
 */
public final class TeamViews {

    private TeamViews() {
    }

    /** Text in both languages: a title, a short text, a description of a photo. */
    public record Text(String en, String fr) {

        static Text of(String en, String fr) {
            return en == null ? null : new Text(en, fr);
        }
    }

    // ------------------------------------------------------------------ public: TeamMemberList

    /** TeamMemberPhoto. */
    public record PublicPhoto(String url, int width, int height, Text alt) {
    }

    /** TeamMember: the four fields that are all that is public about a person. */
    public record PublicMember(String name, Text title, Text bio, PublicPhoto photo) {
    }

    /** TeamMemberList. */
    public record PublicList(List<PublicMember> members) {
    }

    // ------------------------------------------------------------------ staff: TeamRoster and TeamMemberDetail

    /** StaffActor. */
    public record Actor(String id, String displayName) {
    }

    /** TeamConsent. */
    public record Consent(String attestedAt, Actor attestedBy, boolean photo) {
    }

    /** TeamPhotoInfo. */
    public record PhotoInfo(String format, int width, int height, long bytes, String uploadedAt, @JsonProperty("public") boolean isPublic,
                            String url) {
    }

    /** TeamMemberDetail. */
    public record Detail(String id, String name, Text title, Text bio, Text photoAlt, PhotoInfo photo, int position, boolean published,
                         String publishedAt, Consent consent, String createdAt, String updatedAt) {
    }

    /** TeamRoster. */
    public record Roster(List<Detail> members) {
    }

    /** The stored photo of a member, for the staff route: the bytes the server wrote, and how to name them. */
    public record StoredPhoto(byte[] bytes, String format, String fileName) {
    }
}
