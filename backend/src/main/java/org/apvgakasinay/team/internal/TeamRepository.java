package org.apvgakasinay.team.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The team's tables (migration V8), and nothing else: no other module reads them, and this reads
 * no table of another module. Every statement here runs inside a transaction its caller opened.
 */
@Component
class TeamRepository {

    /** The lock that makes changes to who is a member (create, delete, order) pass one at a time, on every instance. */
    private static final long MEMBERSHIP_LOCK = 0x7465616d5f6d656dL;

    /** What the team stores of one member. */
    record Member(long id, String publicId, String name, String titleEn, String titleFr, String bioEn, String bioFr, String altEn,
                  String altFr, int position, Instant publishedAt, Long attestedBy, Instant attestedAt, Boolean coversPhoto,
                  Instant createdAt, Instant updatedAt, Photo photo) {

        boolean published() {
            return publishedAt != null;
        }

        /** True while the photo is public: the member is published and the attestation covers it. */
        boolean photoPublic() {
            return photo != null && photo.publicToken() != null;
        }

        boolean hasPhotoAlt() {
            return altEn != null;
        }

        @Override
        public String toString() {
            return "Member[not shown]";
        }
    }

    /** The stored photo of a member, and its public token while it is public. */
    record Photo(String storageKey, String format, int width, int height, int bytes, byte[] sha256, Instant uploadedAt, String publicToken) {

        @Override
        public String toString() {
            return "Photo[not shown]";
        }
    }

    private static final String MEMBER = """
            select m.id, m.public_id, m.name, m.title_en, m.title_fr, m.bio_en, m.bio_fr, m.photo_alt_en, m.photo_alt_fr, m.position,
                   m.published_at, m.attested_by_account_id, m.attested_at, m.attestation_covers_photo, m.created_at, m.updated_at,
                   p.storage_key, p.format, p.width, p.height, p.bytes, p.sha256, p.uploaded_at, p.public_token
              from team_member m
              left join team_member_photo p on p.member_id = m.id
            """;

    private final JdbcClient jdbc;

    TeamRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // ------------------------------------------------------------------ reading

    List<Member> all() {
        return jdbc.sql(MEMBER + " order by m.position").query(TeamRepository::member).list();
    }

    Optional<Member> byPublicId(String publicId) {
        return jdbc.sql(MEMBER + " where m.public_id = :id").param("id", publicId).query(TeamRepository::member).optional();
    }

    /**
     * The member, its row locked until the transaction ends: every change to one member passes
     * one at a time. Locked first and read after, by a second statement: a statement that waited
     * for the lock sees the locked row as the transaction before it left it, but would see the
     * photo it joins as it was when the statement began.
     */
    Optional<Member> lock(String publicId) {
        boolean found = !jdbc.sql("select id from team_member where public_id = :id for update").param("id", publicId).query(Long.class).list().isEmpty();
        return found ? byPublicId(publicId) : Optional.empty();
    }

    /** Taken first by every change to who is a member, so the bound of 24 and the places are exact under simultaneous requests. */
    void lockMembership() {
        jdbc.sql("select pg_advisory_xact_lock(:lock)").param("lock", MEMBERSHIP_LOCK).query((rs, row) -> 0).list();
    }

    int count() {
        return jdbc.sql("select count(*) from team_member").query(Integer.class).single();
    }

    /**
     * The published members in display order, with only what the public answer holds: the name,
     * the texts, and for a public photo its token, format, size and description.
     */
    List<Member> published() {
        return jdbc.sql("""
                        select m.name, m.title_en, m.title_fr, m.bio_en, m.bio_fr, m.photo_alt_en, m.photo_alt_fr,
                               p.format, p.width, p.height, p.public_token
                          from team_member m
                          left join team_member_photo p on p.member_id = m.id and p.public_token is not null
                         where m.published_at is not null
                         order by m.position
                        """)
                .query((rs, row) -> new Member(0, null, rs.getString("name"), rs.getString("title_en"), rs.getString("title_fr"),
                        rs.getString("bio_en"), rs.getString("bio_fr"), rs.getString("photo_alt_en"), rs.getString("photo_alt_fr"), 0,
                        null, null, null, null, null, null,
                        rs.getString("public_token") == null ? null : new Photo(null, rs.getString("format"), rs.getInt("width"),
                                rs.getInt("height"), 0, null, null, rs.getString("public_token"))))
                .list();
    }

    /** The storage key and format of the photo that is public under this token now, if there is one. */
    Optional<Photo> publicPhoto(String token) {
        return jdbc.sql("""
                        select p.storage_key, p.format
                          from team_member_photo p
                          join team_member m on m.id = p.member_id
                          join team_photo_token t on t.token = p.public_token
                         where p.public_token = :token and m.published_at is not null and m.attestation_covers_photo and t.retired_at is null
                        """)
                .param("token", token)
                .query((rs, row) -> new Photo(rs.getString("storage_key"), rs.getString("format"), 0, 0, 0, null, null, token))
                .optional();
    }

    // ------------------------------------------------------------------ members

    long insert(String publicId, TeamText text, int position, Instant now) {
        return jdbc.sql("""
                        insert into team_member (public_id, name, title_en, title_fr, bio_en, bio_fr, photo_alt_en, photo_alt_fr, position, created_at, updated_at)
                        values (:id, :name, :titleEn, :titleFr, :bioEn, :bioFr, :altEn, :altFr, :position, :now, :now)
                        returning id
                        """)
                .param("id", publicId).param("name", text.name()).param("titleEn", text.titleEn()).param("titleFr", text.titleFr())
                .param("bioEn", text.bioEn()).param("bioFr", text.bioFr()).param("altEn", text.altEn()).param("altFr", text.altFr())
                .param("position", position).param("now", Timestamp.from(now))
                .query(Long.class).single();
    }

    void updateText(long id, TeamText text, Instant now) {
        jdbc.sql("""
                        update team_member set name = :name, title_en = :titleEn, title_fr = :titleFr, bio_en = :bioEn, bio_fr = :bioFr,
                                               photo_alt_en = :altEn, photo_alt_fr = :altFr, updated_at = :now
                         where id = :id
                        """)
                .param("name", text.name()).param("titleEn", text.titleEn()).param("titleFr", text.titleFr())
                .param("bioEn", text.bioEn()).param("bioFr", text.bioFr()).param("altEn", text.altEn()).param("altFr", text.altFr())
                .param("now", Timestamp.from(now)).param("id", id).update();
    }

    void setPosition(long id, int position, Instant now) {
        jdbc.sql("update team_member set position = :position, updated_at = :now where id = :id")
                .param("position", position).param("now", Timestamp.from(now)).param("id", id).update();
    }

    /** The members after a deleted one move up one place; the uniqueness of places is checked when the transaction commits. */
    void closeGapAfter(int position) {
        jdbc.sql("update team_member set position = position - 1 where position > :position").param("position", position).update();
    }

    void publish(long id, long attestedBy, boolean coversPhoto, Instant now) {
        jdbc.sql("""
                        update team_member set published_at = :now, attested_by_account_id = :by, attested_at = :now,
                                               attestation_covers_photo = :photo, updated_at = :now
                         where id = :id and published_at is null
                        """)
                .param("now", Timestamp.from(now)).param("by", attestedBy).param("photo", coversPhoto).param("id", id).update();
    }

    /** A new attestation for a member that stays published: the account, the instant, and whether it covers the photo. */
    void attestAgain(long id, long attestedBy, boolean coversPhoto, Instant now) {
        jdbc.sql("""
                        update team_member set attested_by_account_id = :by, attested_at = :now, attestation_covers_photo = :photo, updated_at = :now
                         where id = :id and published_at is not null
                        """)
                .param("by", attestedBy).param("now", Timestamp.from(now)).param("photo", coversPhoto).param("id", id).update();
    }

    /** The attestation stays, and covers no photo any more: there is none. */
    void attestationCoversNoPhoto(long id, Instant now) {
        jdbc.sql("update team_member set attestation_covers_photo = false, updated_at = :now where id = :id and published_at is not null")
                .param("now", Timestamp.from(now)).param("id", id).update();
    }

    void unpublish(long id, Instant now) {
        jdbc.sql("""
                        update team_member set published_at = null, attested_by_account_id = null, attested_at = null,
                                               attestation_covers_photo = null, updated_at = :now
                         where id = :id
                        """)
                .param("now", Timestamp.from(now)).param("id", id).update();
    }

    void touch(long id, Instant now) {
        jdbc.sql("update team_member set updated_at = :now where id = :id").param("now", Timestamp.from(now)).param("id", id).update();
    }

    /** Deletes the member for good; its photo row goes with it. */
    void delete(long id) {
        jdbc.sql("delete from team_member where id = :id").param("id", id).update();
    }

    // ------------------------------------------------------------------ photos and tokens

    /** Stores the photo of a member, replacing the one it had. The new photo is private until a token is set. */
    void storePhoto(long memberId, Photo photo) {
        jdbc.sql("""
                        insert into team_member_photo (member_id, storage_key, format, width, height, bytes, sha256, uploaded_at, public_token)
                        values (:member, :key, :format, :width, :height, :bytes, :sha, :at, null)
                        on conflict (member_id) do update set storage_key = excluded.storage_key, format = excluded.format,
                            width = excluded.width, height = excluded.height, bytes = excluded.bytes, sha256 = excluded.sha256,
                            uploaded_at = excluded.uploaded_at, public_token = null
                        """)
                .param("member", memberId).param("key", photo.storageKey()).param("format", photo.format()).param("width", photo.width())
                .param("height", photo.height()).param("bytes", photo.bytes()).param("sha", photo.sha256()).param("at", Timestamp.from(photo.uploadedAt()))
                .update();
    }

    void deletePhoto(long memberId) {
        jdbc.sql("delete from team_member_photo where member_id = :member").param("member", memberId).update();
    }

    /** Records a token as issued and makes the member's photo public under it. */
    void makePublic(long memberId, String token, Instant now) {
        jdbc.sql("insert into team_photo_token (token, issued_at) values (:token, :now)").param("token", token).param("now", Timestamp.from(now)).update();
        jdbc.sql("update team_member_photo set public_token = :token where member_id = :member").param("token", token).param("member", memberId).update();
    }

    /** Retires a token for good: the address answers 404 from the next request and is never issued again. */
    void retire(long memberId, String token, Instant now) {
        jdbc.sql("update team_member_photo set public_token = null where member_id = :member and public_token = :token")
                .param("member", memberId).param("token", token).update();
        jdbc.sql("update team_photo_token set retired_at = :now where token = :token and retired_at is null")
                .param("now", Timestamp.from(now)).param("token", token).update();
    }

    /** True when this token was ever issued, retired or not. */
    boolean tokenEverIssued(String token) {
        return jdbc.sql("select exists (select 1 from team_photo_token where token = :token)").param("token", token).query(Boolean.class).single();
    }

    /** The file under this key is to go: removed right after the commit, or by the sweep if that failed. */
    void discard(String storageKey, Instant now) {
        jdbc.sql("insert into team_photo_discarded (storage_key, discarded_at) values (:key, :now) on conflict (storage_key) do nothing")
                .param("key", storageKey).param("now", Timestamp.from(now)).update();
    }

    // ------------------------------------------------------------------ for the sweep

    long photoRows() {
        return jdbc.sql("select (select count(*) from team_member_photo) + (select count(*) from team_photo_discarded)").query(Long.class).single();
    }

    /** Of these keys, those a row has: false for a stored photo, true for a discarded one. */
    Map<String, Boolean> known(List<String> keys) {
        Map<String, Boolean> known = new HashMap<>();
        for (int from = 0; from < keys.size(); from += 500) {
            List<String> batch = keys.subList(from, Math.min(keys.size(), from + 500));
            jdbc.sql("""
                            select storage_key, false as gone from team_member_photo where storage_key in (:keys)
                            union all
                            select storage_key, true as gone from team_photo_discarded where storage_key in (:keys)
                            """)
                    .param("keys", batch)
                    .query((rs, row) -> known.merge(rs.getString("storage_key"), rs.getBoolean("gone"), (a, b) -> a && b))
                    .list();
        }
        return known;
    }

    List<String> discarded() {
        return jdbc.sql("select storage_key from team_photo_discarded order by storage_key").query(String.class).list();
    }

    void forgetDiscarded(String storageKey) {
        jdbc.sql("delete from team_photo_discarded where storage_key = :key").param("key", storageKey).update();
    }

    // ------------------------------------------------------------------ rows

    private static Member member(ResultSet rs, int row) throws SQLException {
        Photo photo = rs.getString("storage_key") == null ? null : new Photo(rs.getString("storage_key"), rs.getString("format"),
                rs.getInt("width"), rs.getInt("height"), rs.getInt("bytes"), rs.getBytes("sha256"), instant(rs, "uploaded_at"),
                rs.getString("public_token"));
        long attestedBy = rs.getLong("attested_by_account_id");
        boolean noAttestation = rs.wasNull();
        boolean covers = rs.getBoolean("attestation_covers_photo");
        boolean noCover = rs.wasNull();
        return new Member(rs.getLong("id"), rs.getString("public_id"), rs.getString("name"), rs.getString("title_en"), rs.getString("title_fr"),
                rs.getString("bio_en"), rs.getString("bio_fr"), rs.getString("photo_alt_en"), rs.getString("photo_alt_fr"), rs.getInt("position"),
                instant(rs, "published_at"), noAttestation ? null : attestedBy, instant(rs, "attested_at"), noCover ? null : covers,
                instant(rs, "created_at"), instant(rs, "updated_at"), photo);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
