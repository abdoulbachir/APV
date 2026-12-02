package org.apvgakasinay.caseadmin.internal;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import org.apvgakasinay.caseadmin.internal.CaseAdminRepository.StaffCase;
import org.apvgakasinay.caseadmin.internal.CaseRules.Operation;
import org.apvgakasinay.caseadmin.internal.CaseUpdateRepository.Update;
import org.apvgakasinay.identity.StaffAccess;
import org.apvgakasinay.shared.ApiCaller;
import org.apvgakasinay.shared.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The updates of a published case (contract/case-administration.md 9): posted by any holder of
 * {@code case_updates.post} in one language or both, edited by their author for 24 hours,
 * translated or removed by any holder of {@code cases.manage} at any time.
 */
@Service
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class CaseUpdateService {

    static final Duration EDIT_WINDOW = Duration.ofHours(24);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String ALPHANUMERIC = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";

    private final CaseAdminService service;
    private final CaseAdminRepository cases;
    private final CaseUpdateRepository updates;
    private final CasePictureRepository pictures;
    private final CasePublicity publicity;
    private final CaseViewBuilder views;
    private final CaseAdminAudit audit;
    private final StaffAccess staff;
    private final CaseClock clock;
    private final TransactionTemplate transaction;

    CaseUpdateService(CaseAdminService service, CaseAdminRepository cases, CaseUpdateRepository updates, CasePictureRepository pictures,
                      CasePublicity publicity,
                      CaseViewBuilder views, CaseAdminAudit audit, StaffAccess staff, CaseClock clock, PlatformTransactionManager transactions) {
        this.service = service;
        this.cases = cases;
        this.updates = updates;
        this.pictures = pictures;
        this.publicity = publicity;
        this.views = views;
        this.audit = audit;
        this.staff = staff;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactions);
    }

    static ApiException updateNotFound() {
        return ApiException.of(HttpStatus.NOT_FOUND, "case_update_not_found", "Update not found");
    }

    static String newUpdateId() {
        StringBuilder id = new StringBuilder("upd_");
        for (int i = 0; i < 22; i++) {
            id.append(ALPHANUMERIC.charAt(RANDOM.nextInt(ALPHANUMERIC.length())));
        }
        return id.toString();
    }

    /** The text of an update, one language or both. */
    record Texts(String en, String fr) {

        @Override
        public String toString() {
            return "Texts[not shown]";
        }
    }

    public CaseViews.UpdateList list(String code, ApiCaller caller) {
        return transaction.execute(status -> {
            staff.require(caller, CaseRules.MANAGE);
            StaffCase c = cases.byCode(code).orElseThrow(CaseAdminService::notFound);
            return views.updates(c);
        });
    }

    public CaseViews.Update post(String code, Texts text, String photoAltEn, String photoAltFr, ApiCaller caller) {
        return service.change(caller, "post_update", code, status -> {
            CaseAdminService.Locked locked = service.locked(caller, code, Operation.POST_UPDATE, CaseRules.POST_UPDATES);
            StaffAccess.Actor actor = locked.account().actor();
            Instant now = clock.now();
            String writtenIn = text.en() != null ? "en" : "fr";
            String publicId = newUpdateId();
            // The description of a picture to come can be written with the update (CA 9.2); it is public only with the picture.
            long id = updates.insert(publicId, locked.aidCase().id(), text.en(), text.fr(), writtenIn, actor.id(),
                    actor.displayName() == null ? "" : actor.displayName(), null, photoAltEn, photoAltFr, now);
            cases.touch(locked.aidCase().id(), now);
            audit.changed("case.update_posted", caller, actor.id(), CaseAdminAudit.details().code(code).put("update", publicId)
                    .put("languages", languages(text.en(), text.fr())));
            return views.update(cases.byId(locked.aidCase().id()).orElseThrow(), id);
        });
    }

    /** The author edits their own update's text and picture description, for 24 hours after posting (CA 9.3). */
    public CaseViews.Update edit(String code, String updateId, Texts text, String photoAltEn, String photoAltFr, boolean photoAltGiven,
                                 ApiCaller caller) {
        return service.change(caller, "edit_update", code, status -> {
            CaseAdminService.Locked locked = service.locked(caller, code, Operation.POST_UPDATE, CaseRules.POST_UPDATES);
            Update update = updates.byPublicId(locked.aidCase().id(), updateId).orElseThrow(CaseUpdateService::updateNotFound);
            if (update.removedAt() != null) {
                throw CaseRules.stateConflict();
            }
            if (update.authorAccountId() == null || update.authorAccountId() != locked.actor()) {
                throw CaseRules.forbidden();
            }
            Instant now = clock.now();
            if (!now.isBefore(update.postedAt().plus(EDIT_WINDOW))) {
                throw ApiException.of(HttpStatus.CONFLICT, "case_update_locked", "An update can be edited by its author for 24 hours");
            }
            String written = update.writtenIn() == null ? "en" : update.writtenIn();
            if ((written.equals("en") ? text.en() : text.fr()) == null) {
                // The language the author wrote in stays (CA 9.3).
                throw ApiException.invalid("text." + written, "required", "text." + written + " is required: it is the language the update was written in");
            }
            updates.setTexts(update.id(), text.en(), text.fr(), now);
            if (photoAltGiven) {
                pictures.setUpdatePhotoAlt(update.id(), photoAltEn, photoAltFr);
            }
            publicity.refresh(locked.aidCase().id(), now);
            cases.touch(locked.aidCase().id(), now);
            audit.changed("case.update_edited", caller, locked.actor(), CaseAdminAudit.details().code(code).put("update", updateId)
                    .put("languages", languages(text.en(), text.fr())));
            return views.update(cases.byId(locked.aidCase().id()).orElseThrow(), update.id());
        });
    }

    /** Adds or corrects the language the author did not write in; any holder, at any time (CA 9.3). */
    public CaseViews.Update translate(String code, String updateId, String locale, String text, ApiCaller caller) {
        return service.change(caller, "translate_update", code, status -> {
            CaseAdminService.Locked locked = service.locked(caller, code, Operation.MANAGE_UPDATE, CaseRules.MANAGE);
            Update update = updates.byPublicId(locked.aidCase().id(), updateId).orElseThrow(CaseUpdateService::updateNotFound);
            if (update.removedAt() != null) {
                throw CaseRules.stateConflict();
            }
            String written = update.writtenIn() == null ? (update.textEn() != null ? "en" : "fr") : update.writtenIn();
            if (written.equals(locale)) {
                throw ApiException.invalid("locale", "invalid_value", "locale is the language the update was written in");
            }
            Instant now = clock.now();
            updates.setTexts(update.id(), locale.equals("en") ? text : update.textEn(), locale.equals("fr") ? text : update.textFr(), null);
            cases.touch(locked.aidCase().id(), now);
            audit.changed("case.update_translated", caller, locked.actor(), CaseAdminAudit.details().code(code).put("update", updateId)
                    .put("languages", languages(locale.equals("en") ? text : update.textEn(), locale.equals("fr") ? text : update.textFr())));
            return views.update(cases.byId(locked.aidCase().id()).orElseThrow(), update.id());
        });
    }

    public CaseViews.Update remove(String code, String updateId, ApiCaller caller) {
        return service.change(caller, "remove_update", code, status -> {
            CaseAdminService.Locked locked = service.locked(caller, code, Operation.MANAGE_UPDATE, CaseRules.MANAGE);
            Update update = updates.byPublicId(locked.aidCase().id(), updateId).orElseThrow(CaseUpdateService::updateNotFound);
            if (update.removedAt() != null) {
                throw CaseRules.stateConflict();
            }
            Instant now = clock.now();
            updates.remove(update.id(), locked.actor(), now);
            // Its picture's address answers 404 from the next request.
            publicity.refresh(locked.aidCase().id(), now);
            cases.touch(locked.aidCase().id(), now);
            audit.changed("case.update_removed", caller, locked.actor(), CaseAdminAudit.details().code(code).put("update", updateId)
                    .put("languages", languages(update.textEn(), update.textFr())));
            return views.update(cases.byId(locked.aidCase().id()).orElseThrow(), update.id());
        });
    }

    static String languages(String en, String fr) {
        return en != null && fr != null ? "en,fr" : en != null ? "en" : "fr";
    }
}
