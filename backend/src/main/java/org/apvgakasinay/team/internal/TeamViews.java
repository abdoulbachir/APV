package org.apvgakasinay.team.internal;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/**
 * The answers of the team's operations, exactly the schemas of contract/openapi.yaml (0.5.0).
 * Each is built by copying named fields, never by serializing a row: the public ones hold only
 * what the contract makes public, and nothing of an account.
 *
 * <p>None of them prints its contents: the web framework writes every answer it sends to the
 * log at TRACE by its {@code toString}, and a title, a short text, a description of a photo,
 * the name of a member that is not published, a member identifier and a photo's public token
 * are never written to any log (contract/team-members.md, section 9). The public answer is no
 * exception: its titles and texts are among them.
 */
public final class TeamViews {

    private TeamViews() {
    }

    /** Text in both languages: a title, a short text, a description of a photo. */
    public record Text(String en, String fr) {

        @Override
        public String toString() {
            return "Text[not shown]";
        }

        static Text of(String en, String fr) {
            return en == null ? null : new Text(en, fr);
        }
    }

    // ------------------------------------------------------------------ public: TeamMemberList

    /** TeamMemberPhoto. */
    public record PublicPhoto(String url, int width, int height, Text alt) {

        @Override
        public String toString() {
            return "PublicPhoto[not shown]";
        }

    }

    /** TeamMember: the four fields that are all that is public about a person. */
    public record PublicMember(String name, Text title, Text bio, PublicPhoto photo) {

        @Override
        public String toString() {
            return "PublicMember[not shown]";
        }

    }

    /** TeamMemberList. */
    public record PublicList(List<PublicMember> members) {

        @Override
        public String toString() {
            return "PublicList[not shown]";
        }

    }

    // ------------------------------------------------------------------ staff: TeamRoster and TeamMemberDetail

    /** StaffActor. */
    public record Actor(String id, String displayName) {

        @Override
        public String toString() {
            return "Actor[not shown]";
        }

    }

    /** TeamConsent. */
    public record Consent(String attestedAt, Actor attestedBy, boolean photo) {

        @Override
        public String toString() {
            return "Consent[not shown]";
        }

    }

    /** TeamPhotoInfo. */
    public record PhotoInfo(String format, int width, int height, long bytes, String uploadedAt, @JsonProperty("public") boolean isPublic,
                            String url) {

        @Override
        public String toString() {
            return "PhotoInfo[not shown]";
        }

    }

    /** TeamMemberDetail. */
    public record Detail(String id, String name, Text title, Text bio, Text photoAlt, PhotoInfo photo, int position, boolean published,
                         String publishedAt, Consent consent, String createdAt, String updatedAt) {

        @Override
        public String toString() {
            return "Detail[not shown]";
        }

    }

    /** TeamRoster. */
    public record Roster(List<Detail> members) {

        @Override
        public String toString() {
            return "Roster[not shown]";
        }

    }

    /** The stored photo of a member, for the staff route: the bytes the server wrote, and how to name them. */
    public record StoredPhoto(byte[] bytes, String format, String fileName) {

        @Override
        public String toString() {
            return "StoredPhoto[not shown]";
        }

    }
}
