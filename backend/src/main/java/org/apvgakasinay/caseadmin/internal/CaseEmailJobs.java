package org.apvgakasinay.caseadmin.internal;

import java.time.Instant;
import java.util.List;
import java.util.function.BooleanSupplier;
import org.apvgakasinay.caseadmin.internal.CaseAdminRepository.Consent;
import org.apvgakasinay.caseadmin.internal.CaseAdminRepository.StaffCase;
import org.apvgakasinay.caseadmin.internal.CaseEmailRepository.Job;
import org.apvgakasinay.caseadmin.internal.CasePictureRepository.Picture;
import org.apvgakasinay.donations.CaseDonors;
import org.apvgakasinay.identity.CaseMail;
import org.apvgakasinay.identity.CaseMailChecks;
import org.apvgakasinay.identity.EmailJobs;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The emails about cases, second step (contract/case-administration.md 12.9): when a job is due,
 * the email worker reads the case again, and the identity module computes the recipients and writes
 * one outbox row per recipient, rendered then, in one transaction. That moment is what "when the
 * hold ends" means. A withdrawn case sends nothing; a "collection ended" job whose collection
 * reopened meanwhile sends nothing.
 *
 * <p>Also the checks of a row at hand-over and the record of "once per case and person", for the
 * worker ({@link CaseMailChecks}).
 */
@Component
class CaseEmailJobs implements EmailJobs, CaseMailChecks {

    private static final Logger LOG = LoggerFactory.getLogger(CaseEmailJobs.class);
    /** Who the audit records of the email worker name. */
    static final String TASK = "email-worker";
    static final int JOBS_PER_RUN = 20;

    private final CaseEmailRepository jobs;
    private final CaseAdminRepository cases;
    private final CasePictureRepository pictures;
    private final CasePictureStore store;
    private final CaseMail mail;
    private final CaseDonors donors;
    private final CaseAdminAudit audit;
    private final CaseClock clock;
    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;

    CaseEmailJobs(CaseEmailRepository jobs, CaseAdminRepository cases, CasePictureRepository pictures, CasePictureStore store, CaseMail mail,
                  CaseDonors donors, CaseAdminAudit audit, CaseClock clock, JdbcClient jdbc, PlatformTransactionManager transactions) {
        this.jobs = jobs;
        this.cases = cases;
        this.pictures = pictures;
        this.store = store;
        this.mail = mail;
        this.donors = donors;
        this.audit = audit;
        this.clock = clock;
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactions);
    }

    // ------------------------------------------------------------------ jobs

    @Override
    public int handleDue(BooleanSupplier stopping) {
        int handled = 0;
        for (int i = 0; i < JOBS_PER_RUN && !stopping.getAsBoolean(); i++) {
            Boolean one;
            try {
                one = transaction.execute(status -> handleOne());
            } catch (RuntimeException failure) {
                if (stopping.getAsBoolean()) {
                    return handled;
                }
                // Never the exception's text. The job stays due and is tried again at the next run.
                LOG.error("Email: a case email job could not be handled ({})", failure.getClass().getSimpleName());
                return handled;
            }
            if (!Boolean.TRUE.equals(one)) {
                break;
            }
            handled++;
        }
        return handled;
    }

    private boolean handleOne() {
        Instant now = clock.now();
        Job job = jobs.nextDue(now).orElse(null);
        if (job == null) {
            return false;
        }
        StaffCase c = cases.byId(job.caseId()).orElse(null);
        if (c == null) {
            jobs.abandoned(job.id(), "withdrawn", now);
            return true;
        }
        boolean caseEmail = job.kind().equals("case_new") || job.kind().equals("case_collection_ended") || job.kind().equals("case_help_delivered");
        if (caseEmail && c.withdrawn()) {
            finish(job, c, "withdrawn", 0, now);
            return true;
        }
        if (job.kind().equals("case_collection_ended") && c.collectionEndedAt() == null) {
            // The collection reopened during the hold (12.3).
            finish(job, c, "collection_reopened", 0, now);
            return true;
        }
        CaseMail.CaseCard card = card(c);
        int recipients = switch (job.kind()) {
            case "case_new" -> mail.queueNewCase(card, emailPicture(c, c.coverMediaId()));
            case "case_collection_ended" -> mail.queueCollectionEnded(card, Boolean.TRUE.equals(c.collectionGoalReached()), donors.of(c.id()));
            case "case_help_delivered" -> helpDelivered(job, c, card);
            case "case_review_waiting" -> mail.queueReviewWaiting(card, c.authorAccountId(), job.actorAccountId());
            case "case_review_approved" -> c.authorAccountId() == null ? 0 : mail.queueToAuthor(job.kind(), card, c.authorAccountId(), null);
            case "case_review_sent_back" -> c.authorAccountId() == null || job.reviewCommentId() == null ? 0
                    : mail.queueToAuthor(job.kind(), card, c.authorAccountId(),
                    cases.comment(job.reviewCommentId()).map(CaseAdminRepository.Comment::comment).orElse(""));
            default -> 0;
        };
        finish(job, c, recipients == 0 ? "nothing_to_send" : "queued", recipients, now);
        return true;
    }

    private int helpDelivered(Job job, StaffCase c, CaseMail.CaseCard card) {
        // The handover update is the one the delivery posted, named by the job (CA 6.4; note 9 of the review).
        var update = job.updateId() == null ? java.util.Optional.<String[]>empty() : jdbc.sql("""
                        select text_en, text_fr, photo_media_id from case_update
                         where id = :update and case_id = :caseId and removed_at is null
                        """)
                .param("caseId", c.id()).param("update", job.updateId())
                .query((rs, n) -> new String[] {rs.getString("text_en"), rs.getString("text_fr"),
                        rs.getObject("photo_media_id") == null ? null : String.valueOf(rs.getLong("photo_media_id"))})
                .optional();
        return helpDelivered(c, card, update.orElse(new String[] {null, null, null}));
    }

    private int helpDelivered(StaffCase c, CaseMail.CaseCard card, String[] update) {
        CaseMail.Picture picture = update[2] == null ? null : emailPicture(c, Long.valueOf(update[2]));
        // The amount handed over: what still stands of the case's disbursements now, when the job runs (contract/money-out.md 9.1).
        // In F CFA, and in the currency of each reader's latest standing gift at the current rate (contract/currencies.md 8).
        return mail.queueHelpDelivered(card, update[0], update[1], picture, donors.of(c.id()), Math.max(0, c.delivered()), donors.ratesNow());
    }

    private void finish(Job job, StaffCase c, String outcome, int recipients, Instant now) {
        boolean sent = outcome.equals("queued") || outcome.equals("nothing_to_send");
        if (sent) {
            jobs.handled(job.id(), outcome, recipients, now);
        } else {
            jobs.abandoned(job.id(), outcome, now);
        }
        // CA 15: code, kind, number of recipients; never an address. Staff review emails too (F2 of the review).
        audit.byTheSite(sent ? "case.email_queued" : "case.email_abandoned", TASK, CaseAdminAudit.details().code(c.code())
                .put("kind", job.kind()).put(sent ? "recipients" : "jobs", sent ? recipients : 1).put("reason", sent ? null : outcome));
    }

    private CaseMail.CaseCard card(StaffCase c) {
        String[] category = c.categoryId() == null ? new String[] {null, null}
                : jdbc.sql("select label_en, label_fr from category where id = :id").param("id", c.categoryId())
                .query((rs, n) -> new String[] {rs.getString("label_en"), rs.getString("label_fr")}).optional().orElse(new String[] {null, null});
        return new CaseMail.CaseCard(c.id(), c.code(), c.titleEn(), c.titleFr(), c.summaryEn(), c.summaryFr(), category[0], category[1],
                c.goalCents(), c.deadlineDate(), c.received(), donors.count(c.id()));
    }

    /**
     * A case picture for an email (12.5): only while the consent in force has {@code pictures} and
     * {@code picturesInEmails} and the picture is public; its thumbnail, with its descriptions.
     */
    private CaseMail.Picture emailPicture(StaffCase c, Long mediaId) {
        if (mediaId == null || !store.available()) {
            return null;
        }
        Consent consent = cases.consent(c.id()).orElse(null);
        if (consent == null || !consent.pictures() || !consent.picturesInEmails()) {
            return null;
        }
        Picture picture = pictures.byMediaId(mediaId).orElse(null);
        if (picture == null || picture.token() == null || !picture.described()) {
            return null;
        }
        byte[] bytes = store.read(picture.thumbKey()).orElse(null);
        if (bytes == null) {
            return null;
        }
        java.awt.image.BufferedImage image;
        try {
            image = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(bytes));
        } catch (java.io.IOException unreadable) {
            return null;
        }
        if (image == null) {
            return null;
        }
        return new CaseMail.Picture(mediaId, bytes, picture.format().equals("jpeg") ? "image/jpeg" : "image/png", picture.altEn(), picture.altFr(),
                image.getWidth(), image.getHeight());
    }

    // ------------------------------------------------------------------ hand-over

    @Override
    public String refusal(long caseId, String kind, Long pictureMediaId, Long accountId, byte[] recipientHash) {
        return transaction.execute(status -> {
            StaffCase c = cases.byId(caseId).orElse(null);
            String reason = refusalReason(c, kind, pictureMediaId, accountId, recipientHash);
            if (reason != null && c != null) {
                // Each row refused at hand-over is an abandoned case email (CA 15; F2 of the review).
                audit.byTheSite("case.email_abandoned", TASK, CaseAdminAudit.details().code(c.code()).put("kind", kind)
                        .put("recipients", 1).put("reason", reason));
            }
            return reason;
        });
    }

    /** Why a waiting row may no longer be handed over (CA 12.9, 3), or null. */
    private String refusalReason(StaffCase c, String kind, Long pictureMediaId, Long accountId, byte[] recipientHash) {
        if (c == null || c.withdrawn()) {
            return "case_withdrawn";
        }
        if (pictureMediaId != null) {
            Consent consent = cases.consent(c.id()).orElse(null);
            Picture picture = pictures.byMediaId(pictureMediaId).orElse(null);
            if (consent == null || !consent.pictures() || !consent.picturesInEmails() || picture == null || picture.token() == null) {
                return "picture_not_covered";
            }
        }
        if (kind.equals("case_collection_ended") && c.collectionEndedAt() == null) {
            return "collection_reopened";
        }
        boolean recorded = accountId != null
                ? jdbc.sql("select exists (select 1 from case_email_sent where case_id = :caseId and kind = :kind and account_id = :account)")
                .param("caseId", c.id()).param("kind", kind).param("account", accountId).query(Boolean.class).single()
                : jdbc.sql("select exists (select 1 from case_email_sent where case_id = :caseId and kind = :kind and address_hash = :hash)")
                .param("caseId", c.id()).param("kind", kind).param("hash", recipientHash).query(Boolean.class).single();
        return recorded ? "already_sent" : null;
    }

    @Override
    public void sent(long caseId, String kind, Long accountId, byte[] recipientHash, Instant at) {
        jdbc.sql("""
                        insert into case_email_sent (case_id, kind, account_id, address_hash, sent_at)
                        values (:caseId, :kind, :account, :hash, :at)
                        on conflict do nothing
                        """)
                .param("caseId", caseId).param("kind", kind).param("account", accountId).param("hash", accountId == null ? recipientHash : null)
                .param("at", CaseAdminRepository.ts(at)).update();
    }

    List<Long> waiting(long caseId) {
        return jobs.waitingIds(caseId);
    }
}
