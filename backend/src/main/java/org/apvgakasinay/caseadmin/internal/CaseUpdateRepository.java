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

/** The updates of cases, as staff see them (contract/case-administration.md 9). */
@Repository
class CaseUpdateRepository {

    record Update(long id, String publicId, long caseId, String textEn, String textFr, String writtenIn, Instant postedAt, Instant editedAt,
                  Instant removedAt, Long authorAccountId, String authorName, Long photoMediaId, String photoAltEn, String photoAltFr) {

        @Override
        public String toString() {
            return "Update[" + publicId + "]";
        }
    }

    private static final String UPDATES = """
            select id, public_id, case_id, text_en, text_fr, written_in, posted_at, edited_at, removed_at, author_account_id, author_name,
                   photo_media_id, photo_alt_en, photo_alt_fr
              from case_update
            """;

    private final JdbcClient jdbc;

    CaseUpdateRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    List<Update> ofCase(long caseId) {
        return jdbc.sql(UPDATES + " where case_id = :caseId order by posted_at desc, public_id desc").param("caseId", caseId)
                .query(CaseUpdateRepository::update).list();
    }

    Optional<Update> byPublicId(long caseId, String publicId) {
        return jdbc.sql(UPDATES + " where case_id = :caseId and public_id = :publicId").param("caseId", caseId).param("publicId", publicId)
                .query(CaseUpdateRepository::update).optional();
    }

    Optional<Update> byId(long id) {
        return jdbc.sql(UPDATES + " where id = :id").param("id", id).query(CaseUpdateRepository::update).optional();
    }

    long insert(String publicId, long caseId, String textEn, String textFr, String writtenIn, long author, String authorName,
                Long photoMediaId, String photoAltEn, String photoAltFr, Instant now) {
        return jdbc.sql("""
                        insert into case_update (public_id, case_id, text_en, text_fr, written_in, posted_at, author_account_id, author_name,
                                                 author_avatar_consent, photo_media_id, photo_alt_en, photo_alt_fr)
                        values (:publicId, :caseId, :textEn, :textFr, :writtenIn, :now, :author, :authorName, false, :photo, :altEn, :altFr)
                        returning id
                        """)
                .param("publicId", publicId).param("caseId", caseId).param("textEn", textEn).param("textFr", textFr)
                .param("writtenIn", writtenIn).param("now", ts(now)).param("author", author).param("authorName", authorName)
                .param("photo", photoMediaId).param("altEn", photoAltEn).param("altFr", photoAltFr)
                .query(Long.class).single();
    }

    void setTexts(long id, String textEn, String textFr, Instant editedAt) {
        jdbc.sql("update case_update set text_en = :textEn, text_fr = :textFr, edited_at = coalesce(:editedAt, edited_at) where id = :id")
                .param("textEn", textEn).param("textFr", textFr).param("editedAt", ts(editedAt)).param("id", id).update();
    }

    void remove(long id, long actor, Instant now) {
        jdbc.sql("update case_update set removed_at = :now, removed_by_account_id = :actor where id = :id")
                .param("now", ts(now)).param("actor", actor).param("id", id).update();
    }

    /** Withdrawal (CA 6.6, 2): every update's text overwritten with the notice, in the languages it had. */
    void overwriteTexts(long caseId, String noticeEn, String noticeFr) {
        jdbc.sql("""
                        update case_update set text_en = case when text_en is null then null else :en end,
                                               text_fr = case when text_fr is null then null else :fr end,
                                               photo_alt_en = null, photo_alt_fr = null
                         where case_id = :caseId
                        """)
                .param("en", noticeEn).param("fr", noticeFr).param("caseId", caseId).update();
    }

    private static Update update(ResultSet rs, int row) throws SQLException {
        return new Update(rs.getLong("id"), rs.getString("public_id"), rs.getLong("case_id"), rs.getString("text_en"), rs.getString("text_fr"),
                rs.getString("written_in"), instant(rs, "posted_at"), instant(rs, "edited_at"), instant(rs, "removed_at"),
                rs.getObject("author_account_id", Long.class), rs.getString("author_name"), rs.getObject("photo_media_id", Long.class),
                rs.getString("photo_alt_en"), rs.getString("photo_alt_fr"));
    }
}
