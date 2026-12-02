package org.apvgakasinay.caseadmin.internal;

import static org.apvgakasinay.caseadmin.internal.CaseAdminRepository.instant;
import static org.apvgakasinay.caseadmin.internal.CaseAdminRepository.ts;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The pictures of cases stored by the server (contract/case-administration.md 8, 16): their record,
 * where each is attached (the cover, a gallery place, an update, a pending handover picture), their
 * public tokens and the files to delete. Every method runs in its caller's transaction.
 */
@Repository
class CasePictureRepository {

    /** A stored picture and where it is attached. Never logs its keys or descriptions. */
    record Picture(long id, String publicId, long caseId, String kind, long mediaId, String displayKey, String thumbKey, String format,
                   int width, int height, int bytes, byte[] sha256, Instant uploadedAt, String token, boolean published, Integer position,
                   String altEn, String altFr, Long updateId, boolean updateRemoved) {

        boolean described() {
            return altEn != null && altFr != null;
        }

        @Override
        public String toString() {
            return "Picture[" + publicId + ", " + kind + "]";
        }
    }

    /** The stored files of a picture once written: display and thumbnail. */
    record Files(String displayKey, String thumbKey, String format, int width, int height, int bytes, byte[] sha256) {

        @Override
        public String toString() {
            return "Files[not shown]";
        }
    }

    private static final String PICTURES = """
            select p.id, p.public_id, p.case_id, p.kind, p.media_id, m.storage_key, p.thumb_storage_key, p.format, p.width, p.height,
                   p.bytes, p.sha256, p.uploaded_at, m.token, m.published, g.position, u.id as update_id, (u.removed_at is not null) as update_removed,
                   case p.kind when 'cover' then c.cover_alt_en when 'gallery' then g.alt_en when 'update' then u.photo_alt_en end as alt_en,
                   case p.kind when 'cover' then c.cover_alt_fr when 'gallery' then g.alt_fr when 'update' then u.photo_alt_fr end as alt_fr
              from case_picture p
              join media_asset m on m.id = p.media_id
              left join aid_case c on c.cover_media_id = p.media_id
              left join case_photo g on g.media_id = p.media_id
              left join case_update u on u.photo_media_id = p.media_id
            """;

    private final JdbcClient jdbc;

    CasePictureRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    List<Picture> ofCase(long caseId) {
        return jdbc.sql(PICTURES + " where p.case_id = :caseId order by p.kind, g.position nulls last, p.id").param("caseId", caseId)
                .query(CasePictureRepository::picture).list();
    }

    Optional<Picture> byPublicId(long caseId, String publicId) {
        return jdbc.sql(PICTURES + " where p.case_id = :caseId and p.public_id = :publicId").param("caseId", caseId).param("publicId", publicId)
                .query(CasePictureRepository::picture).optional();
    }

    Optional<Picture> byMediaId(long mediaId) {
        return jdbc.sql(PICTURES + " where p.media_id = :mediaId").param("mediaId", mediaId).query(CasePictureRepository::picture).optional();
    }

    /** The picture public under this token, for the public route. */
    Optional<Picture> publicByToken(String token) {
        return jdbc.sql(PICTURES + " where m.token = :token and m.published").param("token", token).query(CasePictureRepository::picture)
                .optional();
    }

    /** Stores the record of a new picture, not public, not attached. Returns its media identifier. */
    long insert(long caseId, String publicId, String kind, Files files, Instant now) {
        String mediaKind = switch (kind) {
            case "cover" -> "case_cover";
            case "gallery" -> "case_gallery";
            default -> "update_photo";
        };
        long mediaId = jdbc.sql("""
                        insert into media_asset (token, kind, format, storage_key, published)
                        values (null, :kind, :format, :key, false) returning id
                        """)
                .param("kind", mediaKind).param("format", files.format().equals("jpeg") ? "jpg" : "png").param("key", files.displayKey())
                .query(Long.class).single();
        jdbc.sql("""
                        insert into case_picture (public_id, case_id, kind, media_id, thumb_storage_key, format, width, height, bytes, sha256, uploaded_at)
                        values (:publicId, :caseId, :kind, :mediaId, :thumb, :format, :width, :height, :bytes, :sha256, :now)
                        """)
                .param("publicId", publicId).param("caseId", caseId).param("kind", kind).param("mediaId", mediaId)
                .param("thumb", files.thumbKey()).param("format", files.format()).param("width", files.width()).param("height", files.height())
                .param("bytes", files.bytes()).param("sha256", files.sha256()).param("now", ts(now)).update();
        return mediaId;
    }

    void setKind(long mediaId, String kind) {
        jdbc.sql("update case_picture set kind = :kind where media_id = :mediaId").param("kind", kind).param("mediaId", mediaId).update();
    }

    /** Forgets a picture: its rows go and its two files are listed for deletion. Its token must have been retired. */
    void remove(Picture picture, Instant now) {
        discard(picture.displayKey(), now);
        discard(picture.thumbKey(), now);
        jdbc.sql("delete from case_picture where id = :id").param("id", picture.id()).update();
        jdbc.sql("delete from media_asset where id = :id").param("id", picture.mediaId()).update();
    }

    void discard(String storageKey, Instant now) {
        jdbc.sql("insert into case_picture_discarded (storage_key, discarded_at) values (:key, :now) on conflict do nothing")
                .param("key", storageKey).param("now", ts(now)).update();
    }

    // ------------------------------------------------------------------ attaching

    void setCover(long caseId, Long mediaId, String altEn, String altFr) {
        jdbc.sql("update aid_case set cover_media_id = :mediaId, cover_alt_en = :altEn, cover_alt_fr = :altFr where id = :caseId")
                .param("mediaId", mediaId).param("altEn", altEn).param("altFr", altFr).param("caseId", caseId).update();
    }

    void setCoverAlt(long caseId, String altEn, String altFr) {
        jdbc.sql("update aid_case set cover_alt_en = :altEn, cover_alt_fr = :altFr where id = :caseId")
                .param("altEn", altEn).param("altFr", altFr).param("caseId", caseId).update();
    }

    int galleryCount(long caseId) {
        return jdbc.sql("select count(*) from case_photo where case_id = :caseId").param("caseId", caseId).query(Integer.class).single();
    }

    void addToGallery(long caseId, String publicId, long mediaId, int position) {
        jdbc.sql("insert into case_photo (case_id, public_id, media_id, alt_en, alt_fr, position) values (:caseId, :publicId, :mediaId, null, null, :position)")
                .param("caseId", caseId).param("publicId", publicId).param("mediaId", mediaId).param("position", position).update();
    }

    /** The gallery place of a picture now holds another picture, with the description it had. */
    void replaceInGallery(long oldMediaId, long newMediaId) {
        jdbc.sql("update case_photo set media_id = :newMediaId where media_id = :oldMediaId")
                .param("newMediaId", newMediaId).param("oldMediaId", oldMediaId).update();
    }

    void setGalleryAlt(long mediaId, String altEn, String altFr) {
        jdbc.sql("update case_photo set alt_en = :altEn, alt_fr = :altFr where media_id = :mediaId")
                .param("altEn", altEn).param("altFr", altFr).param("mediaId", mediaId).update();
    }

    /** Removes a picture's gallery place; the pictures after it move up one place. */
    void removeFromGallery(long caseId, long mediaId) {
        Integer position = jdbc.sql("delete from case_photo where media_id = :mediaId returning position").param("mediaId", mediaId)
                .query(Integer.class).optional().orElse(null);
        if (position == null) {
            return;
        }
        // Positions are unique and not deferrable: move each one up in order.
        List<Long> after = jdbc.sql("select id from case_photo where case_id = :caseId and position > :position order by position")
                .param("caseId", caseId).param("position", position).query(Long.class).list();
        for (Long id : after) {
            jdbc.sql("update case_photo set position = position - 1 where id = :id").param("id", id).update();
        }
    }

    /** Sets the order of the whole gallery: the media identifiers in the order wanted. */
    void orderGallery(long caseId, List<Long> mediaIds) {
        // Places are unique when the transaction commits (V12), so each is set in turn.
        for (int i = 0; i < mediaIds.size(); i++) {
            jdbc.sql("update case_photo set position = :position where media_id = :mediaId")
                    .param("position", i + 1).param("mediaId", mediaIds.get(i)).update();
        }
    }

    void setUpdatePhoto(long updateId, Long mediaId, String altEn, String altFr) {
        jdbc.sql("update case_update set photo_media_id = :mediaId, photo_alt_en = :altEn, photo_alt_fr = :altFr where id = :updateId")
                .param("mediaId", mediaId).param("altEn", altEn).param("altFr", altFr).param("updateId", updateId).update();
    }

    void setUpdatePhotoAlt(long updateId, String altEn, String altFr) {
        jdbc.sql("update case_update set photo_alt_en = :altEn, photo_alt_fr = :altFr where id = :updateId")
                .param("altEn", altEn).param("altFr", altFr).param("updateId", updateId).update();
    }

    // ------------------------------------------------------------------ public tokens

    boolean tokenEverIssued(String token) {
        return jdbc.sql("""
                        select exists (select 1 from case_picture_token where token = :token)
                            or exists (select 1 from media_asset where token = :token)
                        """)
                .param("token", token).query(Boolean.class).single();
    }

    void makePublic(long mediaId, String token, Instant now) {
        jdbc.sql("insert into case_picture_token (token, issued_at) values (:token, :now)").param("token", token).param("now", ts(now)).update();
        jdbc.sql("update media_asset set token = :token, published = true where id = :mediaId").param("token", token).param("mediaId", mediaId)
                .update();
    }

    void retire(long mediaId, String token, Instant now) {
        jdbc.sql("update media_asset set token = null, published = false where id = :mediaId").param("mediaId", mediaId).update();
        jdbc.sql("update case_picture_token set retired_at = :now where token = :token and retired_at is null")
                .param("now", ts(now)).param("token", token).update();
    }

    /**
     * Pictures of a case imported before 0.9.0 (no stored record): they follow the case's consent
     * and withdrawal too, by their published flag. Their addresses are the fixture's own.
     */
    void setImportedPicturesPublished(long caseId, boolean published) {
        jdbc.sql("""
                        update media_asset m set published = :published
                         where not exists (select 1 from case_picture p where p.media_id = m.id)
                           and (m.id in (select cover_media_id from aid_case where id = :caseId)
                                or m.id in (select media_id from case_photo where case_id = :caseId)
                                or m.id in (select photo_media_id from case_update where case_id = :caseId and removed_at is null))
                        """)
                .param("published", published).param("caseId", caseId).update();
        // The picture of a removed update stays unpublished, whatever the consent (F6 of the review).
        jdbc.sql("""
                        update media_asset m set published = false
                         where not exists (select 1 from case_picture p where p.media_id = m.id)
                           and m.id in (select photo_media_id from case_update where case_id = :caseId and removed_at is not null)
                        """)
                .param("caseId", caseId).update();
    }

    // ------------------------------------------------------------------ housekeeping

    List<String> discarded(int limit) {
        return jdbc.sql("select storage_key from case_picture_discarded order by discarded_at, storage_key limit :limit").param("limit", limit)
                .query(String.class).list();
    }

    void forgetDiscarded(String storageKey) {
        jdbc.sql("delete from case_picture_discarded where storage_key = :key").param("key", storageKey).update();
    }

    /** Pending handover pictures uploaded before this instant (CA 9.4: discarded after 24 hours). */
    List<Picture> staleHandovers(Instant before, int limit) {
        return jdbc.sql(PICTURES + " where p.kind = 'handover' and p.uploaded_at < :before order by p.uploaded_at limit :limit")
                .param("before", ts(before)).param("limit", limit).query(CasePictureRepository::picture).list();
    }

    private static Picture picture(ResultSet rs, int row) throws SQLException {
        return new Picture(rs.getLong("id"), rs.getString("public_id"), rs.getLong("case_id"), rs.getString("kind"), rs.getLong("media_id"),
                rs.getString("storage_key"), rs.getString("thumb_storage_key"), rs.getString("format"), rs.getInt("width"), rs.getInt("height"),
                rs.getInt("bytes"), rs.getBytes("sha256"), instant(rs, "uploaded_at"), rs.getString("token"), rs.getBoolean("published"),
                rs.getObject("position", Integer.class), rs.getString("alt_en"), rs.getString("alt_fr"), rs.getObject("update_id", Long.class),
                rs.getBoolean("update_removed"));
    }
}
