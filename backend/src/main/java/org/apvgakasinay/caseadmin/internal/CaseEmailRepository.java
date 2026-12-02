package org.apvgakasinay.caseadmin.internal;

import static org.apvgakasinay.caseadmin.internal.CaseAdminRepository.instant;
import static org.apvgakasinay.caseadmin.internal.CaseAdminRepository.ts;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The first step of a case email (contract/case-administration.md 12.9): its job. */
@Repository
class CaseEmailRepository {

    record Job(long id, long caseId, String kind, Long actorAccountId, Long reviewCommentId, Instant createdAt, Instant dueAt, Long updateId) {
    }

    private final JdbcClient jdbc;

    CaseEmailRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    long queue(long caseId, String kind, Long actor, Long reviewCommentId, Instant now, Instant due) {
        return queue(caseId, kind, actor, reviewCommentId, null, now, due);
    }

    /** A job; a "help delivered" job names its handover update (note 9 of the review). */
    long queue(long caseId, String kind, Long actor, Long reviewCommentId, Long updateId, Instant now, Instant due) {
        return jdbc.sql("""
                        insert into case_email_job (case_id, kind, actor_account_id, review_comment_id, update_id, created_at, due_at)
                        values (:caseId, :kind, :actor, :comment, :update, :now, :due) returning id
                        """)
                .param("caseId", caseId).param("kind", kind).param("actor", actor).param("comment", reviewCommentId).param("update", updateId)
                .param("now", ts(now)).param("due", ts(due)).query(Long.class).single();
    }

    /** Jobs of the case still waiting (of one kind, or all when kind is null) are given up. Returns how many, by kind. */
    java.util.Map<String, Integer> abandonWaiting(long caseId, String kind, String outcome, Instant now) {
        java.util.Map<String, Integer> byKind = new java.util.TreeMap<>();
        jdbc.sql("""
                        update case_email_job set abandoned_at = :now, outcome = :outcome
                         where case_id = :caseId and (cast(:kind as text) is null or kind = :kind) and handled_at is null and abandoned_at is null
                        returning kind
                        """)
                .param("now", ts(now)).param("outcome", outcome).param("caseId", caseId).param("kind", kind)
                .query(String.class).list().forEach(k -> byKind.merge(k, 1, Integer::sum));
        return byKind;
    }

    /** The next job due, locked so two email workers never handle it twice. */
    Optional<Job> nextDue(Instant now) {
        return jdbc.sql("""
                        select id, case_id, kind, actor_account_id, review_comment_id, created_at, due_at, update_id from case_email_job
                         where handled_at is null and abandoned_at is null and due_at <= :now
                         order by due_at, id limit 1 for update skip locked
                        """)
                .param("now", ts(now))
                .query((rs, n) -> new Job(rs.getLong("id"), rs.getLong("case_id"), rs.getString("kind"),
                        rs.getObject("actor_account_id", Long.class), rs.getObject("review_comment_id", Long.class),
                        instant(rs, "created_at"), instant(rs, "due_at"), rs.getObject("update_id", Long.class)))
                .optional();
    }

    void handled(long id, String outcome, int recipients, Instant now) {
        jdbc.sql("update case_email_job set handled_at = :now, outcome = :outcome, recipients = :recipients where id = :id")
                .param("now", ts(now)).param("outcome", outcome).param("recipients", recipients).param("id", id).update();
    }

    void abandoned(long id, String outcome, Instant now) {
        jdbc.sql("update case_email_job set abandoned_at = :now, outcome = :outcome where id = :id")
                .param("now", ts(now)).param("outcome", outcome).param("id", id).update();
    }

    List<Long> waitingIds(long caseId) {
        return jdbc.sql("select id from case_email_job where case_id = :caseId and handled_at is null and abandoned_at is null")
                .param("caseId", caseId).query(Long.class).list();
    }
}
