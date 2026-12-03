package org.apvgakasinay.caseadmin.internal;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.apvgakasinay.caseadmin.internal.CaseAdminRepository.Consent;
import org.apvgakasinay.caseadmin.internal.CaseAdminRepository.FundText;
import org.apvgakasinay.caseadmin.internal.CaseAdminRepository.PrivateRecord;
import org.apvgakasinay.caseadmin.internal.CaseAdminRepository.StaffCase;
import org.apvgakasinay.caseadmin.internal.CaseAdminRepository.Texts;
import org.apvgakasinay.caseadmin.internal.CasePictureRepository.Picture;
import org.apvgakasinay.caseadmin.internal.CaseRules.Operation;
import org.apvgakasinay.cases.CaseStatusService;
import org.apvgakasinay.donations.GiftEmailsAgain;
import org.apvgakasinay.donations.MoneyOnWithdrawal;
import org.apvgakasinay.identity.CaseMail;
import org.apvgakasinay.identity.StaffAccess;
import org.apvgakasinay.shared.ApiCaller;
import org.apvgakasinay.shared.ApiException;
import org.apvgakasinay.shared.Deadlines;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Cases as staff look after them (contract/case-administration.md 3 to 7, 10, 11): drafts, review
 * and publication, consent and the private record, the life of a published case, withdrawal,
 * featured cases and the fund's text. Pictures and updates have services of their own.
 *
 * <p>Each operation is one transaction that does all of its work, its audit record and its email
 * jobs included, and reads the caller's account again under a lock first (I&S 6.3). It then locks
 * the case and decides, in the order of CA 13: the case exists (404), the state allows the
 * operation for anyone (409), this account may (403), the operation's own rules (409). A refusal
 * is recorded once the transaction has rolled back, in one of its own.
 */
@Service
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class CaseAdminService {

    static final Duration HOLD = Duration.ofMinutes(30);

    private final CaseAdminRepository cases;
    private final CasePictureRepository pictures;
    private final CaseUpdateRepository updates;
    private final CaseEmailRepository emails;
    private final CasePublicity publicity;
    private final CaseViewBuilder views;
    private final CaseAdminAudit audit;
    private final StaffAccess staff;
    private final CaseStatusService statuses;
    private final CaseMail caseMail;
    private final GiftEmailsAgain giftEmails;
    private final MoneyOnWithdrawal moneyOnWithdrawal;
    private final CaseClock clock;
    /**
     * The clock of the public reads, which decides whether a collection is still open (CA 6.2,
     * 6.3). The same real time as {@link #clock} in production; the fixture's instant with
     * development data, so the sweep never ends a fixture collection the public reads show open.
     */
    private final org.apvgakasinay.shared.AppClock readClock;
    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;

    CaseAdminService(CaseAdminRepository cases, CasePictureRepository pictures, CaseUpdateRepository updates, CaseEmailRepository emails,
                     CasePublicity publicity, CaseViewBuilder views, CaseAdminAudit audit, StaffAccess staff, CaseStatusService statuses,
                     CaseMail caseMail, GiftEmailsAgain giftEmails, MoneyOnWithdrawal moneyOnWithdrawal, CaseClock clock,
                     org.apvgakasinay.shared.AppClock readClock, JdbcClient jdbc, PlatformTransactionManager transactions) {
        this.moneyOnWithdrawal = moneyOnWithdrawal;
        this.readClock = readClock;
        this.cases = cases;
        this.pictures = pictures;
        this.updates = updates;
        this.emails = emails;
        this.publicity = publicity;
        this.views = views;
        this.audit = audit;
        this.staff = staff;
        this.statuses = statuses;
        this.caseMail = caseMail;
        this.giftEmails = giftEmails;
        this.clock = clock;
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactions);
    }

    // ------------------------------------------------------------------ answers

    static ApiException notFound() {
        return ApiException.of(HttpStatus.NOT_FOUND, "case_not_found", "Case not found");
    }

    static ApiException incomplete(List<String> fields) {
        ApiException answer = ApiException.of(HttpStatus.CONFLICT, "case_incomplete", "Fields needed to publish are missing");
        fields.forEach(field -> answer.field(field, "required"));
        return answer;
    }

    static ApiException consentMissing(List<String> fields) {
        ApiException answer = ApiException.of(HttpStatus.CONFLICT, "case_consent_missing", "The consent in force does not cover what would be shown");
        fields.forEach(field -> answer.field(field, "invalid_value"));
        return answer;
    }

    /** Runs one change in its transaction; a refusal is recorded once it has rolled back (CA 15, "Refused"). */
    <T> T change(ApiCaller caller, String operation, String code, TransactionCallback<T> work) {
        try {
            return transaction.execute(work);
        } catch (ApiException refused) {
            if (refused.status() == HttpStatus.FORBIDDEN || refused.status() == HttpStatus.CONFLICT) {
                audit.refused("case.change_refused", caller, CaseAdminAudit.details().code(code).put("operation", operation)
                        .put("rule", refused.code()));
            }
            throw refused;
        }
    }

    /** The case under its lock, and the account checked against the table of CA 13. Runs in the caller's transaction. */
    @Transactional(propagation = Propagation.SUPPORTS)
    Locked locked(ApiCaller caller, String code, Operation operation, String permission) {
        StaffAccess.Staff account = staff.requireStaff(caller, permission);
        StaffCase aidCase = cases.lock(code).orElseThrow(CaseAdminService::notFound);
        CaseRules.check(operation, aidCase.state(), account, aidCase.authoredBy(account.actor().id()));
        return new Locked(account, aidCase);
    }

    record Locked(StaffAccess.Staff account, StaffCase aidCase) {

        long actor() {
            return account.actor().id();
        }
    }

    // ------------------------------------------------------------------ reads

    public CaseViews.CaseList list(String state, int page, int pageSize, ApiCaller caller) {
        return transaction.execute(status -> {
            staff.require(caller, CaseRules.MANAGE);
            Instant now = clock.now();
            List<StaffCase> list = cases.list(state, pageSize, (page - 1) * pageSize);
            Map<Long, StaffAccess.Actor> authors = views.authors(list);
            return new CaseViews.CaseList(list.stream().map(c -> views.summary(c, authors, now)).toList(), page, pageSize, cases.count(state));
        });
    }

    public CaseViews.Detail detail(String code, ApiCaller caller) {
        return transaction.execute(status -> {
            staff.require(caller, CaseRules.MANAGE);
            StaffCase c = cases.byCode(code).orElseThrow(CaseAdminService::notFound);
            return views.detail(c.id(), clock.now());
        });
    }

    public CaseViews.ConsentHistory consentHistory(String code, ApiCaller caller) {
        return transaction.execute(status -> {
            staff.require(caller, CaseRules.MANAGE);
            StaffCase c = cases.byCode(code).orElseThrow(CaseAdminService::notFound);
            return views.consentHistory(c.id());
        });
    }

    public CaseViews.PrivateRecord privateRecord(String code, ApiCaller caller) {
        return transaction.execute(status -> {
            staff.require(caller, CaseRules.MANAGE);
            StaffCase c = cases.byCode(code).orElseThrow(CaseAdminService::notFound);
            PrivateRecord record = cases.privateRecord(c.id());
            return new CaseViews.PrivateRecord(record.fullName(), record.contact(), record.notes());
        });
    }

    public CaseViews.Featured featured(ApiCaller caller) {
        return transaction.execute(status -> {
            staff.require(caller, CaseRules.MANAGE);
            return new CaseViews.Featured(cases.featured());
        });
    }

    public CaseViews.FundText fund(ApiCaller caller) {
        return transaction.execute(status -> {
            staff.require(caller, "fund.manage");
            return fundView(cases.fund());
        });
    }

    // ------------------------------------------------------------------ drafts (CA 4)

    public CaseViews.Detail create(Texts texts, ApiCaller caller) {
        return change(caller, "create", null, status -> {
            StaffAccess.Actor actor = staff.require(caller, CaseRules.MANAGE);
            Instant now = clock.now();
            checkCategory(texts.categoryId(), null);
            checkDeadline(texts.deadline(), null, now);
            String code = cases.nextCode();
            long id = cases.insertDraft(code, texts, actor.id(), now);
            if (texts.deadline() != null) {
                ZoneId zone = organizationZone();
                cases.updateTexts(id, texts, zone.getId(), Deadlines.cutoff(texts.deadline(), zone), now);
            }
            audit.changed("case.draft_created", caller, actor.id(), CaseAdminAudit.details().code(code).put("fields", presentFields(texts)));
            return views.detail(id, now);
        });
    }

    public CaseViews.Detail edit(String code, Texts texts, ApiCaller caller) {
        return change(caller, "edit", code, status -> {
            Locked locked = locked(caller, code, Operation.EDIT, CaseRules.MANAGE);
            StaffCase c = locked.aidCase();
            Instant now = clock.now();
            checkCategory(texts.categoryId(), c.categoryId());
            boolean deadlineChanged = !Objects.equals(texts.deadline(), c.deadlineDate());
            if (deadlineChanged) {
                checkDeadline(texts.deadline(), c, now);
            }
            if (c.published()) {
                // A published case stays complete (CA 2.1) and shows a name only with its consent (7.3).
                // A summary in one language is never stored on a published case: one from before 0.9.0 has both or none (F6).
                boolean summaries = c.authorAccountId() != null || c.summaryEn() != null || texts.summaryEn() != null || texts.summaryFr() != null;
                List<String> missing = missingTexts(texts, summaries);
                if (!missing.isEmpty()) {
                    throw incomplete(missing);
                }
                if (!texts.publicName().isEmpty()) {
                    Consent consent = cases.consent(c.id()).orElse(null);
                    if (consent == null || !consent.name()) {
                        throw consentMissing(List.of("publicName"));
                    }
                }
            }
            String zone = c.deadlineTimezone();
            Instant cutoff = c.deadlineEndsAt();
            if (deadlineChanged) {
                // A new deadline takes the organisation's zone at this moment (FT 10).
                ZoneId organization = organizationZone();
                zone = texts.deadline() == null ? null : organization.getId();
                cutoff = texts.deadline() == null ? null : Deadlines.cutoff(texts.deadline(), organization);
            }
            cases.updateTexts(c.id(), texts, zone, cutoff, now);
            CaseAdminAudit.Details details = CaseAdminAudit.details().code(code).put("fields", String.join(",", changedFields(c, texts)))
                    .put("state", c.status());
            if (!Objects.equals(c.goalCents(), texts.goalCents())) {
                details.put("goal_from", c.goalCents()).put("goal_to", texts.goalCents());
                if (c.published()) {
                    // Raising or lowering the goal moves active and funded (FT 9).
                    CaseStatusService.StatusOutcome outcome = statuses.afterGoalChanged(c.id());
                    if (outcome.changed()) {
                        details.put("status_from", outcome.before()).put("status_to", outcome.after());
                    }
                }
            }
            if (deadlineChanged) {
                details.put("deadline_from", c.deadlineDate()).put("deadline_to", texts.deadline());
            }
            audit.changed(c.published() ? "case.edited" : "case.draft_edited", caller, locked.actor(), details);
            return views.detail(c.id(), now);
        });
    }

    public void delete(String code, ApiCaller caller) {
        change(caller, "delete", code, status -> {
            Locked locked = locked(caller, code, Operation.DELETE, CaseRules.MANAGE);
            StaffCase c = locked.aidCase();
            Instant now = clock.now();
            List<Picture> stored = pictures.ofCase(c.id());
            pictures.setCover(c.id(), null, null, null);
            jdbc.sql("delete from case_photo where case_id = :id").param("id", c.id()).update();
            for (Picture picture : stored) {
                pictures.remove(picture, now);
            }
            cases.delete(c.id());
            audit.changed("case.draft_deleted", caller, locked.actor(), CaseAdminAudit.details().code(code).put("pictures", stored.size()));
            return null;
        });
    }

    // ------------------------------------------------------------------ review (CA 5)

    public CaseViews.Detail submit(String code, ApiCaller caller) {
        return change(caller, "submit", code, status -> {
            Locked locked = locked(caller, code, Operation.SUBMIT, CaseRules.MANAGE);
            Instant now = clock.now();
            cases.setStatus(locked.aidCase().id(), "in_review", now);
            // The super administrators are told at once (12.8).
            emails.queue(locked.aidCase().id(), "case_review_waiting", locked.actor(), null, now, now);
            audit.changed("case.submitted", caller, locked.actor(), CaseAdminAudit.details().code(code));
            return views.detail(locked.aidCase().id(), now);
        });
    }

    public CaseViews.Detail withdrawSubmission(String code, ApiCaller caller) {
        return change(caller, "withdraw_submission", code, status -> {
            Locked locked = locked(caller, code, Operation.WITHDRAW_SUBMISSION, CaseRules.MANAGE);
            Instant now = clock.now();
            cases.setStatus(locked.aidCase().id(), "draft", now);
            audit.changed("case.submission_withdrawn", caller, locked.actor(), CaseAdminAudit.details().code(code));
            return views.detail(locked.aidCase().id(), now);
        });
    }

    public CaseViews.Detail sendBack(String code, String comment, ApiCaller caller) {
        return change(caller, "send_back", code, status -> {
            Locked locked = locked(caller, code, Operation.REVIEW, CaseRules.REVIEW);
            Instant now = clock.now();
            StaffCase c = locked.aidCase();
            cases.setStatus(c.id(), "draft", now);
            long commentId = cases.addComment(c.id(), comment, locked.actor(), now);
            if (!c.authoredBy(locked.actor()) && c.authorAccountId() != null) {
                emails.queue(c.id(), "case_review_sent_back", locked.actor(), commentId, now, now);
            }
            // Never the comment (CA 15).
            audit.changed("case.sent_back", caller, locked.actor(), CaseAdminAudit.details().code(code));
            return views.detail(c.id(), now);
        });
    }

    public CaseViews.Detail approve(String code, ApiCaller caller) {
        return change(caller, "approve", code, status -> {
            Locked locked = locked(caller, code, Operation.REVIEW, CaseRules.REVIEW);
            StaffCase c = locked.aidCase();
            Instant now = clock.now();
            // 1. Complete, and covered by the consent in force (CA 5.5, 2.1, 7.3).
            Consent consent = cases.consent(c.id()).orElse(null);
            List<String> missing = missingTexts(new Texts(c.categoryId(), c.titleEn(), c.titleFr(), c.summaryEn(), c.summaryFr(), c.storyEn(),
                    c.storyFr(), c.publicName(), c.goalCents(), c.deadlineDate()), true);
            // Every picture of the case is described or removed before approval, even one the consent would keep
            // private (owner, 2026-12-02): nothing undescribed sits on a published case.
            {
                for (Picture picture : pictures.ofCase(c.id())) {
                    boolean shown = picture.kind().equals("cover") ? Objects.equals(c.coverMediaId(), picture.mediaId())
                            : picture.kind().equals("gallery") && picture.position() != null;
                    if (shown && picture.altEn() == null) {
                        missing.add(pictureField(picture, "en"));
                    }
                    if (shown && picture.altFr() == null) {
                        missing.add(pictureField(picture, "fr"));
                    }
                }
            }
            if (!missing.isEmpty()) {
                throw incomplete(missing);
            }
            List<String> uncovered = new ArrayList<>();
            if (consent == null || !consent.story()) {
                uncovered.add("consent");
            }
            if (!c.publicName().isEmpty() && (consent == null || !consent.name())) {
                uncovered.add("publicName");
            }
            if (!uncovered.isEmpty()) {
                throw consentMissing(uncovered);
            }
            // 2. Published; 3. covered pictures get public addresses.
            cases.publish(c.id(), now);
            publicity.refresh(c.id(), now);
            // 4. The new-case email after its hold, and the author's email unless the author approved it (12.2, 12.8).
            emails.queue(c.id(), "case_new", locked.actor(), null, now, now.plus(HOLD));
            if (!c.authoredBy(locked.actor()) && c.authorAccountId() != null) {
                emails.queue(c.id(), "case_review_approved", locked.actor(), null, now, now);
            }
            // 5. The audit record.
            StaffAccess.Actor author = c.authorAccountId() == null ? null : staff.actors(List.of(c.authorAccountId())).get(c.authorAccountId());
            audit.changed("case.approved", caller, locked.actor(), CaseAdminAudit.details().code(code)
                    .put("author", author == null ? null : author.publicId()).put("scopes", scopes(consent)));
            return views.detail(c.id(), now);
        });
    }

    // ------------------------------------------------------------------ consent and the private record (CA 7)

    record Attestation(boolean story, boolean name, boolean pictures, boolean picturesInEmails, boolean guardian, LocalDate givenOn) {
    }

    public CaseViews.Detail attest(String code, Attestation next, ApiCaller caller) {
        return change(caller, "consent", code, status -> {
            StaffAccess.Staff account = staff.requireStaff(caller, CaseRules.MANAGE);
            StaffCase c = cases.lock(code).orElseThrow(CaseAdminService::notFound);
            Consent current = cases.consent(c.id()).orElse(null);
            boolean widens = current == null || (next.story() && !current.story()) || (next.name() && !current.name())
                    || (next.pictures() && !current.pictures()) || (next.picturesInEmails() && !current.picturesInEmails());
            Operation operation = widens ? Operation.CONSENT_WIDEN : Operation.CONSENT_NARROW;
            if (!CaseRules.possible(operation, c.state())) {
                throw CaseRules.stateConflict();
            }
            if (c.published() && !next.story()) {
                // Taking the story away is withdrawal, which has its own confirmed operation (CA 7.3).
                throw CaseRules.stateConflict();
            }
            if (!CaseRules.allowed(operation, c.state(), account, c.authoredBy(account.actor().id()))) {
                throw CaseRules.forbidden();
            }
            Instant now = clock.now();
            // Narrowing: the name consent taken away while a public name is set (a first attestation without it narrows nothing).
            if (current != null && current.name() && !next.name() && !c.publicName().isEmpty()) {
                if (c.published()) {
                    // The screen clears the public name first (CA 7.3).
                    throw ApiException.of(HttpStatus.CONFLICT, "case_consent_missing", "Clear the public name before taking away the name consent")
                            .field("publicName", "invalid_value");
                }
                jdbc.sql("update aid_case set public_name = '', search_public_name = '' where id = :id").param("id", c.id()).update();
            }
            cases.attest(c.id(), next.story(), next.name(), next.pictures(), next.picturesInEmails(), next.guardian(), next.givenOn(),
                    account.actor().id(), now);
            cases.touch(c.id(), now);
            publicity.refresh(c.id(), now);
            if (current != null && (current.picturesInEmails() && !next.picturesInEmails() || current.pictures() && !next.pictures())) {
                // Narrowing takes effect at once: no waiting email carries a picture the consent no longer covers.
                Set<Long> media = new HashSet<>();
                pictures.ofCase(c.id()).forEach(picture -> media.add(picture.mediaId()));
                if (!media.isEmpty()) {
                    auditAbandoned(code, caseMail.abandonEmailsWithPictures(c.id(), media), "picture_not_covered", caller, account.actor().id());
                }
            }
            audit.changed("case.consent_attested", caller, account.actor().id(), CaseAdminAudit.details().code(code)
                    .put("story", next.story()).put("name", next.name()).put("pictures", next.pictures())
                    .put("pictures_in_emails", next.picturesInEmails()).put("guardian", next.guardian()).put("given_on", next.givenOn())
                    .put("widens", widens));
            return views.detail(c.id(), now);
        });
    }

    public CaseViews.PrivateRecord setPrivateRecord(String code, PrivateRecord record, ApiCaller caller) {
        return change(caller, "private_record", code, status -> {
            Locked locked = locked(caller, code, Operation.EDIT, CaseRules.MANAGE);
            PrivateRecord before = cases.privateRecord(locked.aidCase().id());
            cases.setPrivateRecord(locked.aidCase().id(), record);
            cases.touch(locked.aidCase().id(), clock.now());
            List<String> fields = new ArrayList<>();
            if (!before.fullName().equals(record.fullName())) {
                fields.add("fullName");
            }
            if (!before.contact().equals(record.contact())) {
                fields.add("contact");
            }
            if (!before.notes().equals(record.notes())) {
                fields.add("notes");
            }
            audit.changed("case.private_changed", caller, locked.actor(), CaseAdminAudit.details().code(code).put("fields", String.join(",", fields)));
            return new CaseViews.PrivateRecord(record.fullName(), record.contact(), record.notes());
        });
    }

    // ------------------------------------------------------------------ after publication (CA 6)

    public CaseViews.Detail pause(String code, ApiCaller caller) {
        return lifecycle(caller, "pause", code, (locked, now) -> {
            StaffCase c = locked.aidCase();
            if (!c.acceptsDonations() || !open(c) || c.collectionEndedAt() != null) {
                throw CaseRules.stateConflict();
            }
            cases.setPaused(c.id(), true, now);
            // A case that stops accepting gifts leaves the featured list at once (CA 10).
            cases.clearFeatured(c.id());
            return "case.paused";
        });
    }

    public CaseViews.Detail resume(String code, ApiCaller caller) {
        return lifecycle(caller, "resume", code, (locked, now) -> {
            StaffCase c = locked.aidCase();
            if (c.acceptsDonations() || !open(c) || c.collectionEndedAt() != null) {
                throw CaseRules.stateConflict();
            }
            cases.setPaused(c.id(), false, now);
            return "case.resumed";
        });
    }

    public CaseViews.Detail endCollection(String code, ApiCaller caller) {
        return lifecycle(caller, "end_collection", code, (locked, now) -> {
            StaffCase c = locked.aidCase();
            if (!open(c) || c.collectionEndedAt() != null) {
                throw CaseRules.stateConflict();
            }
            endCollectionNow(c, now, now, locked.actor(), true, caller);
            return "case.collection_ended";
        });
    }

    /**
     * Records the end of a collection at {@code at}, and queues its email unless told not to (CA 6.3,
     * 12.3). A newer ending replaces a waiting one (12.9, 3): every "collection ended" job and outbox
     * row of an earlier ending still waiting is abandoned here, in the transaction of this ending, so
     * no donor is sent an earlier ending's version or amounts (F1 of the review).
     */
    void endCollectionNow(StaffCase c, Instant at, Instant now, Long actor, boolean email, ApiCaller caller) {
        boolean goalReached = c.goalCents() != null && c.received() >= c.goalCents();
        cases.endCollection(c.id(), at, goalReached, now);
        abandonCollectionEmails(c, "superseded", now, caller, actor);
        if (email) {
            emails.queue(c.id(), "case_collection_ended", actor, null, now, now.plus(HOLD));
        }
    }

    /** Gives up the waiting "collection ended" jobs and outbox rows of the case, audited by kind (CA 15). */
    private void abandonCollectionEmails(StaffCase c, String reason, Instant now, ApiCaller caller, Long actor) {
        auditAbandonedJobs(c.code(), emails.abandonWaiting(c.id(), "case_collection_ended", reason, now), reason, caller, actor);
        auditAbandoned(c.code(), caseMail.abandonCaseEmails(c.id(), "case_collection_ended", reason.equals("superseded") ? "superseded"
                : "collection_reopened"), reason, caller, actor);
    }

    /**
     * One {@code case.email_abandoned} record per kind (CA 15: code, kind, number), never an address;
     * by the account that acted, or by the site when a task did it.
     */
    void auditAbandoned(String code, java.util.Map<String, Integer> byKind, String reason, ApiCaller caller, Long actor) {
        auditAbandoned(code, byKind, "recipients", reason, caller, actor);
    }

    /** Jobs are counted as jobs, never as recipients: a job given up during its hold had none yet (nit of the re-check). */
    void auditAbandonedJobs(String code, java.util.Map<String, Integer> byKind, String reason, ApiCaller caller, Long actor) {
        auditAbandoned(code, byKind, "jobs", reason, caller, actor);
    }

    private void auditAbandoned(String code, java.util.Map<String, Integer> byKind, String counted, String reason, ApiCaller caller, Long actor) {
        byKind.forEach((kind, count) -> {
            if (count == 0) {
                return;
            }
            CaseAdminAudit.Details details = CaseAdminAudit.details().code(code).put("kind", kind).put(counted, count).put("reason", reason);
            if (caller != null && actor != null) {
                audit.changed("case.email_abandoned", caller, actor, details);
            } else {
                audit.byTheSite("case.email_abandoned", CaseSweep.TASK, details);
            }
        });
    }

    record Delivery(String textEn, String textFr, boolean useHandoverPhoto, String altEn, String altFr) {

        @Override
        public String toString() {
            return "Delivery[not shown]";
        }
    }

    public CaseViews.Detail deliver(String code, Delivery delivery, ApiCaller caller) {
        return lifecycle(caller, "deliver", code, (locked, now) -> {
            StaffCase c = locked.aidCase();
            if (!open(c)) {
                throw CaseRules.stateConflict();
            }
            Picture handover = null;
            if (delivery.useHandoverPhoto()) {
                handover = pictures.ofCase(c.id()).stream().filter(p -> p.kind().equals("handover")).findFirst()
                        .orElseThrow(() -> ApiException.of(HttpStatus.CONFLICT, "case_state_conflict", "There is no handover picture"));
            }
            cases.setStatus(c.id(), "delivered", now);
            if (c.collectionEndedAt() == null) {
                // Marking delivered ends the collection, without a "collection ended" email (CA 6.3).
                endCollectionNow(c, now, now, locked.actor(), false, caller);
            }
            cases.clearFeatured(c.id());
            Long handoverUpdate = null;
            if (delivery.textEn() != null || delivery.textFr() != null) {
                String writtenIn = delivery.textEn() != null ? "en" : "fr";
                StaffAccess.Actor actor = locked.account().actor();
                long updateId = updates.insert(CaseUpdateService.newUpdateId(), c.id(), delivery.textEn(), delivery.textFr(), writtenIn, actor.id(),
                        actor.displayName() == null ? "" : actor.displayName(), null, null, null, now);
                if (handover != null) {
                    pictures.setKind(handover.mediaId(), "update");
                    pictures.setUpdatePhoto(updateId, handover.mediaId(), delivery.altEn(), delivery.altFr());
                }
                handoverUpdate = updateId;
            }
            publicity.refresh(c.id(), now);
            // The job names its handover update (note 9 of the review).
            emails.queue(c.id(), "case_help_delivered", locked.actor(), null, handoverUpdate, now, now.plus(HOLD));
            return "case.delivered";
        });
    }

    public CaseViews.Detail close(String code, ApiCaller caller) {
        return lifecycle(caller, "close", code, (locked, now) -> {
            StaffCase c = locked.aidCase();
            boolean delivered = c.status().equals("delivered");
            // An active case whose collection ended with nothing received can be closed directly (CA 6.5, FT 9).
            boolean endedEmpty = c.status().equals("active") && c.collectionEndedAt() != null && c.received() <= 0;
            if (!delivered && !endedEmpty) {
                throw CaseRules.stateConflict();
            }
            cases.setStatus(c.id(), "closed", now);
            cases.clearFeatured(c.id());
            return "case.closed";
        });
    }

    public CaseViews.Detail reopen(String code, boolean reopenCollection, ApiCaller caller) {
        return lifecycle(caller, "reopen", code, (locked, now) -> {
            StaffCase c = locked.aidCase();
            if (!c.status().equals("delivered") && !c.status().equals("closed")) {
                throw CaseRules.stateConflict();
            }
            if (reopenCollection && c.deadlineEndsAt() != null && !now.isBefore(c.deadlineEndsAt())) {
                // The deadline must be moved to the future first (CA 6.3).
                throw CaseRules.stateConflict();
            }
            boolean reached = c.goalCents() != null && c.received() >= c.goalCents();
            cases.setStatus(c.id(), reached ? "funded" : "active", now);
            if (reopenCollection) {
                cases.reopenCollection(c.id(), now);
                // An earlier ending's email still waiting would tell donors gifts are no longer accepted (F1 of the review).
                abandonCollectionEmails(c, "collection_reopened", now, caller, locked.actor());
            }
            return "case.reopened";
        });
    }

    public CaseViews.Detail clearReviewFlag(String code, ApiCaller caller) {
        return lifecycle(caller, "clear_review_flag", code, (locked, now) -> {
            if (!locked.aidCase().reviewFlag()) {
                throw CaseRules.stateConflict();
            }
            cases.clearReviewFlag(locked.aidCase().id(), now);
            return "case.review_flag_cleared";
        });
    }

    private interface Step {
        String apply(Locked locked, Instant now);
    }

    private CaseViews.Detail lifecycle(ApiCaller caller, String operation, String code, Step step) {
        return change(caller, operation, code, status -> {
            // Before any case row is locked: an operation here may move the other featured cases' ranks (N1 of the re-check).
            cases.lockFeaturedChanges();
            Locked locked = locked(caller, code, Operation.LIFECYCLE, CaseRules.MANAGE);
            Instant now = clock.now();
            String event = step.apply(locked, now);
            StaffCase after = cases.byId(locked.aidCase().id()).orElseThrow();
            CaseAdminAudit.Details details = CaseAdminAudit.details().code(code).put("from", locked.aidCase().status()).put("to", after.status());
            if (event.equals("case.collection_ended") || (event.equals("case.delivered") && locked.aidCase().collectionEndedAt() == null)) {
                details.put("how", event.equals("case.delivered") ? "delivered" : "staff").put("goal_reached", after.collectionGoalReached());
            }
            audit.changed(event, caller, locked.actor(), details);
            return views.detail(locked.aidCase().id(), now);
        });
    }

    private static boolean open(StaffCase c) {
        return c.status().equals("active") || c.status().equals("funded");
    }

    /**
     * The deadline sweep (CA 6.3): a published case whose deadline's cutoff has passed gets its
     * collection recorded as ended at the cutoff, leaves the featured list, and its "collection
     * ended" email is queued. One case per transaction. Returns how many.
     */
    int sweepCollections(int limit) {
        Instant now = clock.now();
        // The deadline is judged by the clock of the public reads: what they show open stays open.
        Instant reads = readClock.now();
        int ended = 0;
        for (Long id : transaction.execute(status -> cases.collectionsPastCutoff(reads, limit))) {
            Boolean done = transaction.execute(status -> {
                cases.lockFeaturedChanges();
                StaffCase c = cases.lockById(id).orElse(null);
                if (c == null || c.collectionEndedAt() != null || c.withdrawn() || c.deadlineEndsAt() == null || reads.isBefore(c.deadlineEndsAt())) {
                    return false;
                }
                endCollectionNow(c, c.deadlineEndsAt(), now, null, true, null);
                StaffCase after = cases.byId(id).orElseThrow();
                audit.byTheSite("case.collection_ended", CaseSweep.TASK, CaseAdminAudit.details().code(c.code()).put("from", c.status())
                        .put("to", after.status()).put("how", "deadline").put("goal_reached", after.collectionGoalReached()));
                return true;
            });
            if (Boolean.TRUE.equals(done)) {
                ended++;
            }
        }
        return ended;
    }

    // ------------------------------------------------------------------ withdrawal (CA 6.6)

    public CaseViews.Detail withdraw(String code, ApiCaller caller) {
        return change(caller, "withdraw", code, status -> {
            cases.lockFeaturedChanges();
            Locked locked = locked(caller, code, Operation.WITHDRAW, CaseRules.MANAGE);
            StaffCase c = locked.aidCase();
            Instant now = clock.now();
            // 3. Every picture stops being served: tokens retired, rows removed, files listed for deletion.
            List<Picture> stored = pictures.ofCase(c.id());
            for (Picture picture : stored) {
                if (picture.token() != null) {
                    pictures.retire(picture.mediaId(), picture.token(), now);
                }
            }
            // Imported pictures (before 0.9.0) stop being served too, found while the case still points at them (F6).
            pictures.setImportedPicturesPublished(c.id(), false);
            pictures.setCover(c.id(), null, null, null);
            jdbc.sql("delete from case_photo where case_id = :id").param("id", c.id()).update();
            jdbc.sql("""
                    update case_update u set photo_media_id = null, photo_alt_en = null, photo_alt_fr = null
                     where u.case_id = :id and exists (select 1 from case_picture p where p.media_id = u.photo_media_id)
                    """).param("id", c.id()).update();
            for (Picture picture : stored) {
                pictures.remove(picture, now);
            }
            // 5. The collection ends without email.
            if (c.collectionEndedAt() == null) {
                endCollectionNow(c, now, now, locked.actor(), false, caller);
            }
            // 1, 2, 7. Texts overwritten with the notice, search cleared, out of the featured list.
            cases.withdraw(c.id(), CaseNotice.TITLE_EN, CaseNotice.TITLE_FR, CaseNotice.TEXT_EN, CaseNotice.TEXT_FR, now);
            updates.overwriteTexts(c.id(), CaseNotice.TEXT_EN, CaseNotice.TEXT_FR);
            // 4. The private record erased; the consent history stays.
            cases.setPrivateRecord(c.id(), new PrivateRecord("", "", ""));
            // Money out (MO 3.4): notes erased, proofs deleted, transfer reasons overwritten; its waiting staff emails given up.
            MoneyOnWithdrawal.Withdrawn money = moneyOnWithdrawal.withdrawing(c.id());
            // 5. Every case email job and outbox row of the case still waiting is abandoned.
            java.util.Map<String, Integer> jobs = emails.abandonWaiting(c.id(), null, "withdrawn", now);
            auditAbandonedJobs(code, jobs, "case_withdrawn", caller, locked.actor());
            // 6. Gift emails about the case still waiting: given up, and queued again with the notice as the title.
            List<Long> gifts = caseMail.abandonGiftEmails(c.id());
            if (!gifts.isEmpty()) {
                auditAbandoned(code, java.util.Map.of("gift", gifts.size()), "case_withdrawn_queued_again", caller, locked.actor());
            }
            java.util.Map<String, Integer> rows = caseMail.abandonCaseEmails(c.id(), null, "case_withdrawn");
            auditAbandoned(code, rows, "case_withdrawn", caller, locked.actor());
            giftEmails.again(gifts, now);
            // The staff emails about its disbursements are about staff work: queued again with the neutral title (MO 9.2).
            int notices = moneyOnWithdrawal.queueAgain(c.id(), money);
            audit.changed("case.withdrawn", caller, locked.actor(), CaseAdminAudit.details().code(code).put("status", c.status())
                    .put("pictures_retired", stored.size()).put("jobs_abandoned", jobs.values().stream().mapToInt(Integer::intValue).sum())
                    .put("emails_abandoned", rows.values().stream().mapToInt(Integer::intValue).sum()).put("gift_emails_requeued", gifts.size())
                    .put("money_notes_erased", money.notesErased()).put("proofs_deleted", money.proofsDeleted())
                    .put("transfer_reasons_overwritten", money.reasonsOverwritten()).put("staff_emails_requeued", notices));
            return views.detail(c.id(), now);
        });
    }

    // ------------------------------------------------------------------ featured (CA 10) and the fund (CA 11)

    public CaseViews.Featured setFeatured(List<String> codes, ApiCaller caller) {
        return change(caller, "featured", null, status -> {
            cases.lockFeaturedChanges();
            StaffAccess.Actor actor = staff.require(caller, CaseRules.MANAGE);
            Instant now = clock.now();
            // Every case whose row this writes, the listed ones and those featured now, locked in code
            // order first, as a transfer locks its two (money-out.md 13): neither can wait for the other.
            java.util.TreeSet<String> written = new java.util.TreeSet<>(codes);
            written.addAll(cases.featured());
            written.forEach(cases::lock);
            List<Long> ids = new ArrayList<>();
            for (int i = 0; i < codes.size(); i++) {
                StaffCase c = cases.lock(codes.get(i)).orElse(null);
                if (c == null || !c.published() || c.withdrawn() || !c.accepting(readClock.now())) {
                    throw CaseRules.stateConflict().field("codes[" + i + "]", "invalid_value");
                }
                ids.add(c.id());
            }
            cases.setFeatured(ids);
            audit.changed("case.featured_set", caller, actor.id(), CaseAdminAudit.details().put("codes", String.join(",", codes)));
            return new CaseViews.Featured(cases.featured());
        });
    }

    public CaseViews.FundText setFund(FundText text, ApiCaller caller) {
        return change(caller, "fund", "FUND", status -> {
            StaffAccess.Actor actor = staff.require(caller, "fund.manage");
            cases.lockFund();
            FundText before = cases.fund();
            cases.setFund(text, clock.now());
            List<String> fields = new ArrayList<>();
            if (!Objects.equals(before.titleEn(), text.titleEn()) || !Objects.equals(before.titleFr(), text.titleFr())) {
                fields.add("title");
            }
            if (!Objects.equals(before.summaryEn(), text.summaryEn()) || !Objects.equals(before.summaryFr(), text.summaryFr())) {
                fields.add("summary");
            }
            if (!Objects.equals(before.storyEn(), text.storyEn()) || !Objects.equals(before.storyFr(), text.storyFr())) {
                fields.add("story");
            }
            audit.changed("fund.text_changed", caller, actor.id(), CaseAdminAudit.details().put("fields", String.join(",", fields)));
            return fundView(cases.fund());
        });
    }

    private static CaseViews.FundText fundView(FundText text) {
        return new CaseViews.FundText(new CaseViews.Text(text.titleEn(), text.titleFr()), new CaseViews.Text(text.summaryEn(), text.summaryFr()),
                new CaseViews.Text(text.storyEn(), text.storyFr()));
    }

    // ------------------------------------------------------------------ the rules

    /** An active category, or the inactive one the case already has (CA 2.1). */
    private void checkCategory(String category, String current) {
        if (!cases.categoryUsable(category, current)) {
            throw ApiException.invalid("category", "invalid_value", "category is not an active category");
        }
    }

    /** Not in the past, in the organisation's zone, when set (CA 2.1, 6.1). */
    private void checkDeadline(LocalDate deadline, StaffCase c, Instant now) {
        if (deadline != null && deadline.isBefore(LocalDate.ofInstant(now, organizationZone()))) {
            throw ApiException.invalid("deadline", "out_of_range", "deadline is in the past");
        }
    }

    /** Today in the organisation's zone: step 7 of a consent refuses a day after it (CA 7.2, 13). */
    public LocalDate today() {
        return transaction.execute(status -> LocalDate.ofInstant(clock.now(), organizationZone()));
    }

    ZoneId organizationZone() {
        return ZoneId.of(jdbc.sql("select timezone from organization_settings").query(String.class).single());
    }

    /** The fields a published case needs in both languages (CA 2.1), each named with its language. */
    private static List<String> missingTexts(Texts texts, boolean summaries) {
        List<String> missing = new ArrayList<>();
        if (texts.categoryId() == null) {
            missing.add("category");
        }
        both(missing, "title", texts.titleEn(), texts.titleFr());
        if (summaries) {
            both(missing, "summary", texts.summaryEn(), texts.summaryFr());
        }
        both(missing, "story", texts.storyEn(), texts.storyFr());
        return missing;
    }

    private static void both(List<String> missing, String field, String en, String fr) {
        if (en == null) {
            missing.add(field + ".en");
        }
        if (fr == null) {
            missing.add(field + ".fr");
        }
    }

    private static String pictureField(Picture picture, String language) {
        return (picture.kind().equals("cover") ? "cover" : "gallery." + picture.publicId()) + ".alt." + language;
    }

    private static List<String> changedFields(StaffCase c, Texts t) {
        List<String> changed = new ArrayList<>();
        if (!Objects.equals(c.categoryId(), t.categoryId())) {
            changed.add("category");
        }
        if (!Objects.equals(c.titleEn(), t.titleEn()) || !Objects.equals(c.titleFr(), t.titleFr())) {
            changed.add("title");
        }
        if (!Objects.equals(c.summaryEn(), t.summaryEn()) || !Objects.equals(c.summaryFr(), t.summaryFr())) {
            changed.add("summary");
        }
        if (!Objects.equals(c.storyEn(), t.storyEn()) || !Objects.equals(c.storyFr(), t.storyFr())) {
            changed.add("story");
        }
        if (!Objects.equals(c.publicName(), t.publicName())) {
            changed.add("publicName");
        }
        if (!Objects.equals(c.goalCents(), t.goalCents())) {
            changed.add("goal");
        }
        if (!Objects.equals(c.deadlineDate(), t.deadline())) {
            changed.add("deadline");
        }
        return changed;
    }

    private static String presentFields(Texts t) {
        List<String> present = new ArrayList<>();
        present.add("category");
        if (t.titleEn() != null) {
            present.add("title.en");
        }
        if (t.titleFr() != null) {
            present.add("title.fr");
        }
        if (t.summaryEn() != null) {
            present.add("summary.en");
        }
        if (t.summaryFr() != null) {
            present.add("summary.fr");
        }
        if (t.storyEn() != null) {
            present.add("story.en");
        }
        if (t.storyFr() != null) {
            present.add("story.fr");
        }
        if (!t.publicName().isEmpty()) {
            present.add("publicName");
        }
        if (t.goalCents() != null) {
            present.add("goal");
        }
        if (t.deadline() != null) {
            present.add("deadline");
        }
        return String.join(",", present);
    }

    private static String scopes(Consent consent) {
        List<String> scopes = new ArrayList<>();
        if (consent.story()) {
            scopes.add("story");
        }
        if (consent.name()) {
            scopes.add("name");
        }
        if (consent.pictures()) {
            scopes.add("pictures");
        }
        if (consent.picturesInEmails()) {
            scopes.add("picturesInEmails");
        }
        if (consent.guardian()) {
            scopes.add("guardian");
        }
        return String.join(",", scopes);
    }
}
