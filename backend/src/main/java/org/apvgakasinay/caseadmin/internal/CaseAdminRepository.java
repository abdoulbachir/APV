package org.apvgakasinay.caseadmin.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.apvgakasinay.shared.SearchText;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The rows of case administration: cases as staff see them, the code counter, review comments,
 * consent attestations, the private record, featured ranks and the fund's text
 * (contract/case-administration.md 16). Every method runs in its caller's transaction.
 */
@Repository
class CaseAdminRepository {

    /** A case as staff see it, with its totals. Texts are never logged: see {@link #toString()}. */
    record StaffCase(long id, String code, String kind, String status, boolean acceptsDonations, String categoryId, Integer featuredRank,
                     String publicName, String titleEn, String titleFr, String summaryEn, String summaryFr, String storyEn, String storyFr,
                     Long goalCents, LocalDate deadlineDate, String deadlineTimezone, Instant deadlineEndsAt, Instant publishedAt,
                     Instant collectionEndedAt, Boolean collectionGoalReached, Instant withdrawnAt, boolean reviewFlag, Long authorAccountId,
                     Long coverMediaId, String coverAltEn, String coverAltFr, Instant createdAt, Instant updatedAt, long received,
                     long delivered) {

        boolean published() {
            return !status.equals("draft") && !status.equals("in_review");
        }

        boolean withdrawn() {
            return withdrawnAt != null;
        }

        CaseRules.State state() {
            return CaseRules.State.of(status, withdrawn());
        }

        boolean authoredBy(long accountId) {
            return authorAccountId != null && authorAccountId == accountId;
        }

        /** Whether it accepts gifts now (CA 6.2), the rule of the public read. */
        boolean accepting(Instant now) {
            boolean open = status.equals("active") || status.equals("funded");
            boolean beforeCutoff = deadlineEndsAt == null || now.isBefore(deadlineEndsAt);
            return acceptsDonations && open && beforeCutoff && collectionEndedAt == null && withdrawnAt == null;
        }

        @Override
        public String toString() {
            return "StaffCase[" + code + ", " + status + "]";
        }
    }

    /** The texts and settings of a case, as a write request gives them (CaseWriteRequest). */
    record Texts(String categoryId, String titleEn, String titleFr, String summaryEn, String summaryFr, String storyEn, String storyFr,
                 String publicName, Long goalCents, LocalDate deadline) {

        @Override
        public String toString() {
            return "Texts[not shown]";
        }
    }

    record Consent(long id, boolean story, boolean name, boolean pictures, boolean picturesInEmails, boolean guardian, LocalDate givenOn,
                   Long attestedBy, Instant attestedAt) {
    }

    record Comment(long id, String comment, long reviewer, Instant createdAt) {

        @Override
        public String toString() {
            return "Comment[not shown]";
        }
    }

    record PrivateRecord(String fullName, String contact, String notes) {

        @Override
        public String toString() {
            return "PrivateRecord[not shown]";
        }
    }

    private static final String CASE_COLUMNS = """
            select c.id, c.code, c.kind, c.status, c.accepts_donations, c.category_id,
                   case when c.featured_rank is null then null
                        else (select count(*) from aid_case f where f.featured_rank <= c.featured_rank)::int end as featured_rank,
                   c.public_name,
                   c.title_en, c.title_fr, c.summary_en, c.summary_fr, c.story_en, c.story_fr, c.goal_cents,
                   c.deadline_date, c.deadline_timezone, c.deadline_ends_at, c.published_at, c.collection_ended_at,
                   c.collection_goal_reached, c.withdrawn_at, c.review_flag, c.author_account_id, c.cover_media_id,
                   c.cover_alt_en, c.cover_alt_fr, c.created_at, c.updated_at,
                   coalesce(b.allocated, 0) as received, coalesce(b.delivered, 0) as delivered
              from aid_case c
              left join case_balance b on b.case_id = c.id
            """;

    private final JdbcClient jdbc;

    CaseAdminRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // ------------------------------------------------------------------ cases

    Optional<StaffCase> byCode(String code) {
        return jdbc.sql(CASE_COLUMNS + " where c.code = :code and c.kind = 'case'").param("code", code).query(CaseAdminRepository::staffCase)
                .optional();
    }

    /** The case's row, locked for the rest of the transaction: every change of a case takes this lock first. */
    Optional<StaffCase> lock(String code) {
        Optional<Long> id = jdbc.sql("select id from aid_case where code = :code and kind = 'case' for update").param("code", code)
                .query(Long.class).optional();
        return id.flatMap(this::byId);
    }

    Optional<StaffCase> byId(long id) {
        return jdbc.sql(CASE_COLUMNS + " where c.id = :id").param("id", id).query(CaseAdminRepository::staffCase).optional();
    }

    Optional<StaffCase> lockById(long id) {
        jdbc.sql("select id from aid_case where id = :id for update").param("id", id).query(Long.class).optional();
        return byId(id);
    }

    List<StaffCase> list(String state, int limit, int offset) {
        return jdbc.sql(CASE_COLUMNS + " where c.kind = 'case' and (cast(:state as text) is null or c.status = :state)"
                        + " order by c.updated_at desc, c.id desc limit :limit offset :offset")
                .param("state", state).param("limit", limit).param("offset", offset)
                .query(CaseAdminRepository::staffCase).list();
    }

    long count(String state) {
        return jdbc.sql("select count(*) from aid_case c where c.kind = 'case' and (cast(:state as text) is null or c.status = :state)")
                .param("state", state).query(Long.class).single();
    }

    /** The next code (CA 3): one more than the highest ever assigned. The counter row is locked until the transaction ends. */
    String nextCode() {
        int number = jdbc.sql("update case_code_counter set last_number = last_number + 1 returning last_number").query(Integer.class).single();
        return "HELP-" + String.format("%03d", number);
    }

    long insertDraft(String code, Texts texts, long author, Instant now) {
        return jdbc.sql("""
                        insert into aid_case (code, kind, status, accepts_donations, category_id, public_name, title_en, title_fr,
                                              summary_en, summary_fr, story_en, story_fr, goal_cents, author_account_id,
                                              search_title_en, search_title_fr, search_public_name, search_code, created_at, updated_at)
                        values (:code, 'case', 'draft', true, :category, :publicName, :titleEn, :titleFr, :summaryEn, :summaryFr,
                                :storyEn, :storyFr, :goal, :author, :searchTitleEn, :searchTitleFr, :searchName, :searchCode, :now, :now)
                        returning id
                        """)
                .param("code", code).param("category", texts.categoryId()).param("publicName", texts.publicName())
                .param("titleEn", texts.titleEn()).param("titleFr", texts.titleFr()).param("summaryEn", texts.summaryEn())
                .param("summaryFr", texts.summaryFr()).param("storyEn", texts.storyEn()).param("storyFr", texts.storyFr())
                .param("goal", texts.goalCents()).param("author", author)
                .param("searchTitleEn", SearchText.normalize(texts.titleEn() == null ? "" : texts.titleEn()))
                .param("searchTitleFr", SearchText.normalize(texts.titleFr() == null ? "" : texts.titleFr()))
                .param("searchName", SearchText.normalize(texts.publicName())).param("searchCode", SearchText.normalize(code))
                .param("now", ts(now))
                .query(Long.class).single();
    }

    /** Replaces the texts and settings; the deadline with its zone and cutoff as the caller computed them. */
    void updateTexts(long id, Texts texts, String deadlineZone, Instant cutoff, Instant now) {
        jdbc.sql("""
                        update aid_case
                           set category_id = :category, public_name = :publicName, title_en = :titleEn, title_fr = :titleFr,
                               summary_en = :summaryEn, summary_fr = :summaryFr, story_en = :storyEn, story_fr = :storyFr,
                               goal_cents = :goal, deadline_date = :deadline, deadline_timezone = :zone, deadline_ends_at = :cutoff,
                               search_title_en = :searchTitleEn, search_title_fr = :searchTitleFr, search_public_name = :searchName,
                               updated_at = :now
                         where id = :id
                        """)
                .param("category", texts.categoryId()).param("publicName", texts.publicName())
                .param("titleEn", texts.titleEn()).param("titleFr", texts.titleFr()).param("summaryEn", texts.summaryEn())
                .param("summaryFr", texts.summaryFr()).param("storyEn", texts.storyEn()).param("storyFr", texts.storyFr())
                .param("goal", texts.goalCents()).param("deadline", texts.deadline()).param("zone", deadlineZone).param("cutoff", ts(cutoff))
                .param("searchTitleEn", SearchText.normalize(texts.titleEn() == null ? "" : texts.titleEn()))
                .param("searchTitleFr", SearchText.normalize(texts.titleFr() == null ? "" : texts.titleFr()))
                .param("searchName", SearchText.normalize(texts.publicName()))
                .param("now", ts(now)).param("id", id).update();
    }

    void touch(long id, Instant now) {
        jdbc.sql("update aid_case set updated_at = :now where id = :id").param("now", ts(now)).param("id", id).update();
    }

    void setStatus(long id, String status, Instant now) {
        jdbc.sql("update aid_case set status = :status, updated_at = :now where id = :id")
                .param("status", status).param("now", ts(now)).param("id", id).update();
    }

    void publish(long id, Instant now) {
        jdbc.sql("update aid_case set status = 'active', published_at = :now, updated_at = :now where id = :id")
                .param("now", ts(now)).param("id", id).update();
    }

    void setPaused(long id, boolean paused, Instant now) {
        jdbc.sql("update aid_case set accepts_donations = :accepts, updated_at = :now where id = :id")
                .param("accepts", !paused).param("now", ts(now)).param("id", id).update();
    }

    void endCollection(long id, Instant at, boolean goalReached, Instant now) {
        jdbc.sql("""
                        update aid_case set collection_ended_at = :at, collection_goal_reached = :reached, updated_at = :now
                         where id = :id
                        """)
                .param("at", ts(at)).param("reached", goalReached).param("now", ts(now)).param("id", id).update();
        clearFeatured(id);
    }

    void reopenCollection(long id, Instant now) {
        jdbc.sql("""
                        update aid_case set collection_ended_at = null, collection_goal_reached = null, accepts_donations = true, updated_at = :now
                         where id = :id
                        """)
                .param("now", ts(now)).param("id", id).update();
    }

    void clearReviewFlag(long id, Instant now) {
        jdbc.sql("update aid_case set review_flag = false, updated_at = :now where id = :id").param("now", ts(now)).param("id", id).update();
    }

    /**
     * Every change that can move featured ranks takes this lock first, before any case row: the
     * changes then run one after the other, and two of them can never wait on each other's case
     * rows (N1 of the re-check: two featured cases paused at once). Held until the transaction ends.
     */
    void lockFeaturedChanges() {
        jdbc.sql("select pg_advisory_xact_lock(:key)").param("key", FEATURED_LOCK).query().singleRow();
    }

    /** The advisory lock of featured changes: a fixed number of this application's own. */
    static final long FEATURED_LOCK = 0x4150_5646_4541_5455L;

    /**
     * A case leaves the featured list. Only its own row changes: the stored ranks of the others are
     * a sort key, and every read numbers them 1, 2, 3… without a gap (CASE_COLUMNS, note 8).
     * Writing the others' rows here would lock cases this operation does not otherwise touch, and a
     * transfer holding one of them could then wait for this case while this waits for it (money-out.md
     * 13; test 4.10).
     */
    void clearFeatured(long id) {
        jdbc.sql("update aid_case set featured_rank = null where id = :id and featured_rank is not null").param("id", id).update();
    }


    /** Withdrawal (CA 6.6, 1): the texts overwritten with the notice, the public name and the search text cleared but the code's. */
    void withdraw(long id, String noticeTitleEn, String noticeTitleFr, String noticeStoryEn, String noticeStoryFr, Instant now) {
        clearFeatured(id);
        jdbc.sql("""
                        update aid_case
                           set title_en = :titleEn, title_fr = :titleFr, summary_en = case when summary_en is null then null else :storyEn end,
                               summary_fr = case when summary_fr is null then null else :storyFr end,
                               story_en = :storyEn, story_fr = :storyFr, public_name = '', cover_alt_en = null, cover_alt_fr = null,
                               search_title_en = '', search_title_fr = '', search_public_name = '',
                               withdrawn_at = :now, updated_at = :now
                         where id = :id
                        """)
                .param("titleEn", noticeTitleEn).param("titleFr", noticeTitleFr).param("storyEn", noticeStoryEn).param("storyFr", noticeStoryFr)
                .param("now", ts(now)).param("id", id).update();
    }

    void delete(long id) {
        jdbc.sql("delete from case_private where case_id = :id").param("id", id).update();
        jdbc.sql("delete from case_photo where case_id = :id").param("id", id).update();
        jdbc.sql("delete from aid_case where id = :id").param("id", id).update();
    }

    /**
     * An active category, or the one the case already has, which it keeps (CA 2.1). A case that
     * takes a category, new or changed to it, reads its row {@code FOR SHARE}
     * (contract/site-administration.md 8.1): a deactivation running at the same instant holds it
     * {@code FOR NO KEY UPDATE}, so one waits for the other and the case never takes a category
     * that is being deactivated.
     */
    boolean categoryUsable(String id, String current) {
        if (id.equals(current)) {
            return true;
        }
        return jdbc.sql("select active from category where id = :id for share").param("id", id).query(Boolean.class).optional().orElse(false);
    }

    // ------------------------------------------------------------------ review comments

    long addComment(long caseId, String comment, long reviewer, Instant now) {
        return jdbc.sql("""
                        insert into case_review_comment (case_id, comment, reviewer_account_id, created_at)
                        values (:caseId, :comment, :reviewer, :now) returning id
                        """)
                .param("caseId", caseId).param("comment", comment).param("reviewer", reviewer).param("now", ts(now))
                .query(Long.class).single();
    }

    List<Comment> comments(long caseId) {
        return jdbc.sql("""
                        select id, comment, reviewer_account_id, created_at from case_review_comment
                         where case_id = :caseId order by created_at desc, id desc
                        """)
                .param("caseId", caseId)
                .query((rs, n) -> new Comment(rs.getLong("id"), rs.getString("comment"), rs.getLong("reviewer_account_id"), instant(rs, "created_at")))
                .list();
    }

    Optional<Comment> comment(long id) {
        return jdbc.sql("select id, comment, reviewer_account_id, created_at from case_review_comment where id = :id").param("id", id)
                .query((rs, n) -> new Comment(rs.getLong("id"), rs.getString("comment"), rs.getLong("reviewer_account_id"), instant(rs, "created_at")))
                .optional();
    }

    // ------------------------------------------------------------------ consent

    void attest(long caseId, boolean story, boolean name, boolean pictures, boolean picturesInEmails, boolean guardian, LocalDate givenOn,
                long actor, Instant now) {
        jdbc.sql("""
                        insert into case_consent (case_id, story, name, pictures, pictures_in_emails, guardian, given_on,
                                                  attested_by_account_id, attested_at)
                        values (:caseId, :story, :name, :pictures, :emails, :guardian, :givenOn, :actor, :now)
                        """)
                .param("caseId", caseId).param("story", story).param("name", name).param("pictures", pictures)
                .param("emails", picturesInEmails).param("guardian", guardian).param("givenOn", givenOn).param("actor", actor)
                .param("now", ts(now)).update();
    }

    /** The attestation in force: the newest. */
    Optional<Consent> consent(long caseId) {
        return consents(caseId).stream().findFirst();
    }

    List<Consent> consents(long caseId) {
        return jdbc.sql("""
                        select id, story, name, pictures, pictures_in_emails, guardian, given_on, attested_by_account_id, attested_at
                          from case_consent where case_id = :caseId order by attested_at desc, id desc
                        """)
                .param("caseId", caseId)
                .query((rs, n) -> new Consent(rs.getLong("id"), rs.getBoolean("story"), rs.getBoolean("name"), rs.getBoolean("pictures"),
                        rs.getBoolean("pictures_in_emails"), rs.getBoolean("guardian"), rs.getObject("given_on", LocalDate.class),
                        rs.getObject("attested_by_account_id", Long.class), instant(rs, "attested_at")))
                .list();
    }

    // ------------------------------------------------------------------ the private record

    PrivateRecord privateRecord(long caseId) {
        return jdbc.sql("select real_name, contact, notes from case_private where case_id = :caseId").param("caseId", caseId)
                .query((rs, n) -> new PrivateRecord(rs.getString("real_name"), rs.getString("contact"), rs.getString("notes")))
                .optional().orElse(new PrivateRecord("", "", ""));
    }

    void setPrivateRecord(long caseId, PrivateRecord record) {
        jdbc.sql("""
                        insert into case_private (case_id, real_name, contact, notes) values (:caseId, :name, :contact, :notes)
                        on conflict (case_id) do update set real_name = excluded.real_name, contact = excluded.contact, notes = excluded.notes
                        """)
                .param("caseId", caseId).param("name", record.fullName()).param("contact", record.contact()).param("notes", record.notes())
                .update();
    }

    // ------------------------------------------------------------------ featured

    List<String> featured() {
        return jdbc.sql("select code from aid_case where featured_rank is not null order by featured_rank").query(String.class).list();
    }

    void setFeatured(List<Long> ids) {
        // Every rank is cleared first: the uniqueness of ranks is not deferrable (CA 10).
        jdbc.sql("update aid_case set featured_rank = null where featured_rank is not null").update();
        for (int i = 0; i < ids.size(); i++) {
            jdbc.sql("update aid_case set featured_rank = :rank where id = :id").param("rank", i + 1).param("id", ids.get(i)).update();
        }
    }

    // ------------------------------------------------------------------ the fund

    record FundText(String titleEn, String titleFr, String summaryEn, String summaryFr, String storyEn, String storyFr) {

        @Override
        public String toString() {
            return "FundText[not shown]";
        }
    }

    FundText fund() {
        return jdbc.sql("select title_en, title_fr, summary_en, summary_fr, story_en, story_fr from aid_case where kind = 'fund'")
                .query((rs, n) -> new FundText(rs.getString("title_en"), rs.getString("title_fr"), rs.getString("summary_en"),
                        rs.getString("summary_fr"), rs.getString("story_en"), rs.getString("story_fr")))
                .single();
    }

    void setFund(FundText text, Instant now) {
        jdbc.sql("""
                        update aid_case set title_en = :titleEn, title_fr = :titleFr, summary_en = :summaryEn, summary_fr = :summaryFr,
                                            story_en = :storyEn, story_fr = :storyFr,
                                            search_title_en = :searchEn, search_title_fr = :searchFr, updated_at = :now
                         where kind = 'fund'
                        """)
                .param("titleEn", text.titleEn()).param("titleFr", text.titleFr()).param("summaryEn", text.summaryEn())
                .param("summaryFr", text.summaryFr()).param("storyEn", text.storyEn()).param("storyFr", text.storyFr())
                .param("searchEn", SearchText.normalize(text.titleEn())).param("searchFr", SearchText.normalize(text.titleFr()))
                .param("now", ts(now)).update();
    }

    void lockFund() {
        jdbc.sql("select id from aid_case where kind = 'fund' for update").query(Long.class).single();
    }

    // ------------------------------------------------------------------ the sweep

    /** Published cases whose deadline's cutoff has passed and whose collection has not been recorded as ended (CA 6.3). */
    List<Long> collectionsPastCutoff(Instant now, int limit) {
        return jdbc.sql("""
                        select id from aid_case
                         where kind = 'case' and status in ('active', 'funded', 'delivered', 'closed') and withdrawn_at is null
                           and collection_ended_at is null and deadline_ends_at is not null and deadline_ends_at <= :now
                         order by deadline_ends_at, id limit :limit
                        """)
                .param("now", ts(now)).param("limit", limit).query(Long.class).list();
    }

    // ------------------------------------------------------------------ helpers

    private static StaffCase staffCase(ResultSet rs, int row) throws SQLException {
        return new StaffCase(rs.getLong("id"), rs.getString("code"), rs.getString("kind"), rs.getString("status"),
                rs.getBoolean("accepts_donations"), rs.getString("category_id"), rs.getObject("featured_rank", Integer.class),
                rs.getString("public_name"), rs.getString("title_en"), rs.getString("title_fr"), rs.getString("summary_en"),
                rs.getString("summary_fr"), rs.getString("story_en"), rs.getString("story_fr"), rs.getObject("goal_cents", Long.class),
                rs.getObject("deadline_date", LocalDate.class), rs.getString("deadline_timezone"), instant(rs, "deadline_ends_at"),
                instant(rs, "published_at"), instant(rs, "collection_ended_at"), rs.getObject("collection_goal_reached", Boolean.class),
                instant(rs, "withdrawn_at"), rs.getBoolean("review_flag"), rs.getObject("author_account_id", Long.class),
                rs.getObject("cover_media_id", Long.class), rs.getString("cover_alt_en"), rs.getString("cover_alt_fr"),
                instant(rs, "created_at"), instant(rs, "updated_at"), rs.getBigDecimal("received").longValueExact(),
                rs.getBigDecimal("delivered").longValueExact());
    }

    static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    static Timestamp ts(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }
}
