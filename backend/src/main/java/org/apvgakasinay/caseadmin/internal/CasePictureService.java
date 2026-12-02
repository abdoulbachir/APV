package org.apvgakasinay.caseadmin.internal;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.apvgakasinay.caseadmin.internal.CaseAdminRepository.StaffCase;
import org.apvgakasinay.caseadmin.internal.CasePictureRepository.Files;
import org.apvgakasinay.caseadmin.internal.CasePictureRepository.Picture;
import org.apvgakasinay.caseadmin.internal.CaseRules.Operation;
import org.apvgakasinay.caseadmin.internal.CaseUpdateRepository.Update;
import org.apvgakasinay.identity.StaffAccess;
import org.apvgakasinay.media.PictureDecoder;
import org.apvgakasinay.media.PictureEncoding;
import org.apvgakasinay.media.StoredFiles;
import org.apvgakasinay.shared.ApiCaller;
import org.apvgakasinay.shared.ApiException;
import org.apvgakasinay.shared.ApiOperation;
import org.apvgakasinay.shared.DatabaseUnavailable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The pictures of a case (contract/case-administration.md 8, 9.2, 9.4): the cover, the gallery,
 * the picture of an update and the pending handover picture.
 *
 * <p>An upload is decided first in a snapshot that holds no lock (the case, its state, this
 * account's authority, the operation's rules), so nothing is read or decoded for a refused upload.
 * Then the picture is read, decoded and written at its two sizes while no transaction is open, and
 * only then is the transaction opened that attaches it, deciding everything again under the case's
 * lock. A new picture is stored without a description and is not public until both are set; a
 * replacement keeps the description of the picture it replaces (8.3).
 */
@Service
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class CasePictureService {

    private static final Logger LOG = LoggerFactory.getLogger(CasePictureService.class);

    /** The stored sizes and the least the shorter side of a picture as sent may be (CA 8.2, decision 6). */
    static final int DISPLAY_SIDE = 1600;
    static final int THUMB_SIDE = 480;
    static final int MIN_SIDE = 400;
    static final int GALLERY_LIMIT = 8;

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String ALPHANUMERIC = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";

    /** Which picture an upload is for. */
    enum Target {
        COVER, GALLERY_NEW, GALLERY_REPLACE, HANDOVER, UPDATE
    }

    private final CaseAdminService service;
    private final CaseAdminRepository cases;
    private final CasePictureRepository pictures;
    private final CaseUpdateRepository updates;
    private final CasePublicity publicity;
    private final CaseViewBuilder views;
    private final CaseAdminAudit audit;
    private final StaffAccess staff;
    private final CasePictureStore store;
    private final PictureDecoder decoder;
    private final CaseClock clock;
    private final TransactionTemplate transaction;
    private final TransactionTemplate reading;

    CasePictureService(CaseAdminService service, CaseAdminRepository cases, CasePictureRepository pictures, CaseUpdateRepository updates,
                       CasePublicity publicity, CaseViewBuilder views, CaseAdminAudit audit, StaffAccess staff, CasePictureStore store,
                       PictureDecoder decoder, CaseClock clock, PlatformTransactionManager transactions) {
        this.service = service;
        this.cases = cases;
        this.pictures = pictures;
        this.updates = updates;
        this.publicity = publicity;
        this.views = views;
        this.audit = audit;
        this.staff = staff;
        this.store = store;
        this.decoder = decoder;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactions);
        this.reading = new TransactionTemplate(transactions);
        this.reading.setReadOnly(true);
    }

    static ApiException pictureNotFound() {
        return ApiException.of(HttpStatus.NOT_FOUND, "case_photo_not_found", "Picture not found");
    }

    private static ApiException pictureInvalid() {
        return ApiException.of(HttpStatus.BAD_REQUEST, "case_photo_invalid", "The picture is not a JPEG or PNG that can be used");
    }

    private static ApiException limit() {
        return ApiException.of(HttpStatus.CONFLICT, "case_photo_limit", "There are already " + GALLERY_LIMIT + " gallery pictures");
    }

    private static ApiException unavailable(long retryAfterSeconds) {
        return ApiException.of(HttpStatus.SERVICE_UNAVAILABLE, "unavailable", "Temporarily unavailable").header("Retry-After", String.valueOf(retryAfterSeconds));
    }

    // ------------------------------------------------------------------ reads

    public CaseViews.StoredPicture stored(String code, String pictureId, ApiCaller caller) {
        Picture picture = transaction.execute(status -> {
            staff.require(caller, CaseRules.MANAGE);
            StaffCase c = cases.byCode(code).orElseThrow(CaseAdminService::notFound);
            return pictures.byPublicId(c.id(), pictureId).orElseThrow(CasePictureService::pictureNotFound);
        });
        byte[] bytes = store.available() ? store.read(picture.displayKey()).orElse(null) : null;
        if (bytes == null) {
            throw pictureNotFound();
        }
        return new CaseViews.StoredPicture(bytes, picture.format(), "case-picture." + (picture.format().equals("jpeg") ? "jpg" : "png"));
    }

    // ------------------------------------------------------------------ uploads

    /** The case's detail after a cover, gallery or handover upload. */
    public CaseViews.Detail upload(String code, Target target, String pictureId, InputStream body, ApiCaller caller) throws IOException {
        Long caseId = uploadInto(code, target, pictureId, null, body, caller);
        return reading.execute(status -> views.detail(caseId, clock.now()));
    }

    /** The update after an upload of its picture. */
    public CaseViews.Update uploadUpdatePhoto(String code, String updateId, InputStream body, ApiCaller caller) throws IOException {
        Long caseId = uploadInto(code, Target.UPDATE, null, updateId, body, caller);
        return reading.execute(status -> {
            StaffCase c = cases.byId(caseId).orElseThrow();
            return views.update(c, updates.byPublicId(caseId, updateId).orElseThrow().id());
        });
    }

    private Long uploadInto(String code, Target target, String pictureId, String updateId, InputStream body, ApiCaller caller) throws IOException {
        String operation = "upload_" + target.name().toLowerCase();
        // Step 8, in the contract's order, before anything is read or decoded: a refused upload costs no decoding.
        // (Not read-only: the account is read again under its shared lock, I&S 6.3.)
        try {
            transaction.execute(status -> {
                StaffAccess.Staff account = staff.requireStaff(caller, target == Target.UPDATE ? CaseRules.POST_UPDATES : CaseRules.MANAGE);
                StaffCase c = cases.byCode(code).orElseThrow(CaseAdminService::notFound);
                decide(target, c, account, pictureId, updateId);
                return null;
            });
        } catch (ApiException refused) {
            if (refused.status() == HttpStatus.FORBIDDEN || refused.status() == HttpStatus.CONFLICT) {
                audit.refused("case.change_refused", caller, CaseAdminAudit.details().code(code).put("operation", operation).put("rule", refused.code()));
            }
            throw refused;
        }
        if (!store.available()) {
            throw unavailable(600);
        }
        // Only now is the body read, and never past the limit.
        byte[] sent = body.readNBytes(ApiOperation.IMAGE_MAX_BYTES + 1);
        if (sent.length > ApiOperation.IMAGE_MAX_BYTES) {
            throw ApiException.of(HttpStatus.PAYLOAD_TOO_LARGE, "payload_too_large", "Picture too large");
        }
        PictureEncoding.Encoded display;
        PictureEncoding.Encoded thumb;
        try {
            display = decoder.reencode(sent, DISPLAY_SIDE, MIN_SIDE);
            thumb = decoder.reencode(display.bytes(), THUMB_SIDE, 1);
        } catch (PictureDecoder.Busy busy) {
            throw unavailable(5);
        } catch (PictureEncoding.Invalid invalid) {
            audit.refused("case.picture_refused", caller, CaseAdminAudit.details().code(code).put("kind", kindOf(target)).put("reason", "content"));
            throw pictureInvalid();
        }
        String displayKey = StoredFiles.newKey(display.format());
        String thumbKey = StoredFiles.newKey(thumb.format());
        store.attaching(displayKey);
        store.attaching(thumbKey);
        try {
            store.write(displayKey, display.bytes());
            store.write(thumbKey, thumb.bytes());
            byte[] sha256 = sha256(display.bytes());
            Files files = new Files(displayKey, thumbKey, display.format(), display.width(), display.height(), display.bytes().length, sha256);
            Attached attached;
            try {
                attached = service.change(caller, operation, code, status -> attach(code, target, pictureId, updateId, files, caller));
            } catch (RuntimeException failure) {
                if (!DatabaseUnavailable.commitOutcomeUnknown(failure)) {
                    store.delete(displayKey);
                    store.delete(thumbKey);
                }
                throw failure;
            }
            attached.discarded().forEach(this::removeFile);
            return attached.caseId();
        } finally {
            store.attached(displayKey);
            store.attached(thumbKey);
        }
    }

    private record Attached(Long caseId, List<String> discarded) {
    }

    /** The upload's transaction: everything decided again under the case's lock, then the picture attached. */
    private Attached attach(String code, Target target, String pictureId, String updateId, Files files, ApiCaller caller) {
        StaffAccess.Staff account = staff.requireStaff(caller, target == Target.UPDATE ? CaseRules.POST_UPDATES : CaseRules.MANAGE);
        StaffCase c = cases.lock(code).orElseThrow(CaseAdminService::notFound);
        Decided decided = decide(target, c, account, pictureId, updateId);
        Instant now = clock.now();
        String publicId = newPictureId();
        long mediaId = pictures.insert(c.id(), publicId, kindOf(target), files, now);
        Picture previous = decided.previous();
        List<String> discarded = new ArrayList<>();
        switch (target) {
            case COVER -> pictures.setCover(c.id(), mediaId, previous == null ? null : previous.altEn(), previous == null ? null : previous.altFr());
            case GALLERY_NEW -> pictures.addToGallery(c.id(), newGalleryId(), mediaId, pictures.galleryCount(c.id()) + 1);
            case GALLERY_REPLACE -> pictures.replaceInGallery(previous.mediaId(), mediaId);
            // A replacement keeps the description of the picture it replaces; a first picture takes the one written with the update.
            case UPDATE -> pictures.setUpdatePhoto(decided.update().id(), mediaId,
                    previous == null ? decided.update().photoAltEn() : previous.altEn(), previous == null ? decided.update().photoAltFr() : previous.altFr());
            case HANDOVER -> {
                // One pending handover picture: a new one replaces it.
            }
        }
        if (previous != null) {
            if (previous.token() != null) {
                pictures.retire(previous.mediaId(), previous.token(), now);
            }
            pictures.remove(previous, now);
            discarded.add(previous.displayKey());
            discarded.add(previous.thumbKey());
        }
        publicity.refresh(c.id(), now);
        cases.touch(c.id(), now);
        audit.changed(previous == null ? "case.picture_uploaded" : "case.picture_replaced", caller, account.actor().id(),
                CaseAdminAudit.details().code(code).put("picture", publicId).put("kind", kindOf(target)).put("format", files.format())
                        .put("width", files.width()).put("height", files.height()).put("bytes", files.bytes())
                        .put("sha256", HexFormat.of().formatHex(files.sha256())).put("update", updateId));
        return new Attached(c.id(), discarded);
    }

    private record Decided(Picture previous, Update update) {
    }

    /** Step 8 of an upload, after the case was found: its state, this account, the operation's rules. */
    private Decided decide(Target target, StaffCase c, StaffAccess.Staff account, String pictureId, String updateId) {
        boolean author = c.authoredBy(account.actor().id());
        switch (target) {
            case COVER -> {
                CaseRules.check(Operation.EDIT, c.state(), account, author);
                Picture previous = c.coverMediaId() == null ? null : pictures.byMediaId(c.coverMediaId()).orElse(null);
                return new Decided(previous, null);
            }
            case GALLERY_NEW -> {
                CaseRules.check(Operation.EDIT, c.state(), account, author);
                if (pictures.galleryCount(c.id()) >= GALLERY_LIMIT) {
                    throw limit();
                }
                return new Decided(null, null);
            }
            case GALLERY_REPLACE -> {
                CaseRules.check(Operation.EDIT, c.state(), account, author);
                Picture previous = pictures.byPublicId(c.id(), pictureId).filter(p -> p.kind().equals("gallery") && p.position() != null)
                        .orElseThrow(CasePictureService::pictureNotFound);
                return new Decided(previous, null);
            }
            case HANDOVER -> {
                CaseRules.check(Operation.LIFECYCLE, c.state(), account, author);
                if (!c.status().equals("active") && !c.status().equals("funded")) {
                    throw CaseRules.stateConflict();
                }
                Picture previous = pictures.ofCase(c.id()).stream().filter(p -> p.kind().equals("handover")).findFirst().orElse(null);
                return new Decided(previous, null);
            }
            case UPDATE -> {
                Update update = updateFor(target, c, account, updateId);
                Picture previous = update.photoMediaId() == null ? null : pictures.byMediaId(update.photoMediaId()).orElse(null);
                return new Decided(previous, update);
            }
            default -> throw new IllegalStateException();
        }
    }

    /** An update's picture is its author's, or the super administrator's, to set (CA 9.2). */
    private Update updateFor(Target target, StaffCase c, StaffAccess.Staff account, String updateId) {
        CaseRules.check(Operation.POST_UPDATE, c.state(), account, false);
        Update update = updates.byPublicId(c.id(), updateId).orElseThrow(CaseUpdateService::updateNotFound);
        if (update.removedAt() != null) {
            throw CaseRules.stateConflict();
        }
        boolean own = update.authorAccountId() != null && update.authorAccountId() == account.actor().id();
        if (!own && !account.holds(CaseRules.REVIEW)) {
            throw CaseRules.forbidden();
        }
        return update;
    }

    // ------------------------------------------------------------------ removals

    public CaseViews.Detail removeCover(String code, ApiCaller caller) {
        return removal(code, "remove_cover", caller, c -> c.coverMediaId() == null ? null : pictures.byMediaId(c.coverMediaId()).orElse(null),
                (c, picture) -> pictures.setCover(c.id(), null, null, null), Operation.REMOVE_PICTURE);
    }

    public CaseViews.Detail removeGalleryPicture(String code, String pictureId, ApiCaller caller) {
        return removal(code, "remove_gallery_picture", caller,
                c -> pictures.byPublicId(c.id(), pictureId).filter(p -> p.kind().equals("gallery")).orElse(null),
                (c, picture) -> pictures.removeFromGallery(c.id(), picture.mediaId()), Operation.REMOVE_PICTURE);
    }

    public CaseViews.Detail removeHandover(String code, ApiCaller caller) {
        return removal(code, "remove_handover_picture", caller,
                c -> pictures.ofCase(c.id()).stream().filter(p -> p.kind().equals("handover")).findFirst().orElse(null),
                (c, picture) -> { }, Operation.LIFECYCLE);
    }

    public CaseViews.Update removeUpdatePhoto(String code, String updateId, ApiCaller caller) {
        Long[] updateRow = new Long[1];
        CaseViews.Detail ignored = removal(code, "remove_update_picture", caller, c -> {
            Update update = updates.byPublicId(c.id(), updateId).orElseThrow(CaseUpdateService::updateNotFound);
            updateRow[0] = update.id();
            return update.photoMediaId() == null ? null : pictures.byMediaId(update.photoMediaId()).orElse(null);
        }, (c, picture) -> pictures.setUpdatePhoto(updateRow[0], null, null, null), Operation.REMOVE_PICTURE);
        return reading.execute(status -> {
            StaffCase c = cases.byCode(code).orElseThrow();
            return views.update(c, updateRow[0]);
        });
    }

    private interface Finder {
        Picture find(StaffCase c);
    }

    private interface Detacher {
        void detach(StaffCase c, Picture picture);
    }

    private CaseViews.Detail removal(String code, String operation, ApiCaller caller, Finder finder, Detacher detacher, Operation rule) {
        Removed removed = service.change(caller, operation, code, status -> {
            CaseAdminService.Locked locked = service.locked(caller, code, rule, operation.equals("remove_update_picture")
                    ? CaseRules.POST_UPDATES : CaseRules.MANAGE);
            StaffCase c = locked.aidCase();
            Picture picture = finder.find(c);
            if (picture == null) {
                throw pictureNotFound();
            }
            Instant now = clock.now();
            if (picture.token() != null) {
                pictures.retire(picture.mediaId(), picture.token(), now);
            }
            detacher.detach(c, picture);
            pictures.remove(picture, now);
            publicity.refresh(c.id(), now);
            cases.touch(c.id(), now);
            audit.changed("case.picture_removed", caller, locked.actor(), CaseAdminAudit.details().code(code).put("picture", picture.publicId())
                    .put("kind", picture.kind()).put("was_public", picture.token() != null));
            return new Removed(views.detail(c.id(), now), List.of(picture.displayKey(), picture.thumbKey()));
        });
        removed.files().forEach(this::removeFile);
        return removed.detail();
    }

    private record Removed(CaseViews.Detail detail, List<String> files) {
    }

    // ------------------------------------------------------------------ order and descriptions

    public CaseViews.Detail order(String code, List<String> pictureIds, ApiCaller caller) {
        return service.change(caller, "order_gallery", code, status -> {
            CaseAdminService.Locked locked = service.locked(caller, code, Operation.EDIT, CaseRules.MANAGE);
            StaffCase c = locked.aidCase();
            List<Picture> gallery = pictures.ofCase(c.id()).stream().filter(p -> p.kind().equals("gallery") && p.position() != null).toList();
            Map<String, Long> media = new java.util.HashMap<>();
            gallery.forEach(p -> media.put(p.publicId(), p.mediaId()));
            if (pictureIds.size() != gallery.size() || !media.keySet().equals(new HashSet<>(pictureIds))) {
                // A picture was added or removed meanwhile: the screen reads the gallery again.
                throw CaseRules.stateConflict();
            }
            Instant now = clock.now();
            pictures.orderGallery(c.id(), pictureIds.stream().map(media::get).toList());
            cases.touch(c.id(), now);
            audit.changed("case.gallery_order_set", caller, locked.actor(), CaseAdminAudit.details().code(code).put("kind", "gallery")
                    .put("order", String.join(",", pictureIds)));
            return views.detail(c.id(), now);
        });
    }

    record Description(String pictureId, String en, String fr) {

        @Override
        public String toString() {
            return "Description[" + pictureId + "]";
        }
    }

    /**
     * Sets descriptions (CA 8.3): of the cover and the gallery under the rule for editing the case,
     * of update pictures by any holder of {@code cases.manage}. One item the account may not change
     * refuses the whole request, 403, and nothing changes.
     */
    public CaseViews.Detail describe(String code, List<Description> items, ApiCaller caller) {
        return service.change(caller, "describe_pictures", code, status -> {
            StaffAccess.Staff account = staff.requireStaff(caller, CaseRules.MANAGE);
            StaffCase c = cases.lock(code).orElseThrow(CaseAdminService::notFound);
            boolean author = c.authoredBy(account.actor().id());
            // The case's state and the account's authority come before any picture is looked up (CA 13; F5 of the review):
            // a withdrawn case answers 409, and on a draft or a case in review, where every picture is the case's own,
            // an account that may not edit it answers 403, whatever pictures are named.
            if (c.state() == CaseRules.State.WITHDRAWN) {
                throw CaseRules.stateConflict();
            }
            if (c.state() != CaseRules.State.PUBLISHED && !CaseRules.allowed(Operation.EDIT, c.state(), account, author)) {
                throw CaseRules.forbidden();
            }
            List<Picture> found = new ArrayList<>();
            for (Description item : items) {
                Picture picture = pictures.byPublicId(c.id(), item.pictureId()).orElseThrow(CasePictureService::pictureNotFound);
                found.add(picture);
            }
            // The state first, for every item, then the account's authority over every item.
            for (Picture picture : found) {
                Operation rule = picture.kind().equals("update") || picture.kind().equals("handover") ? Operation.MANAGE_UPDATE : Operation.EDIT;
                if (!CaseRules.possible(rule, c.state())) {
                    throw CaseRules.stateConflict();
                }
            }
            for (Picture picture : found) {
                Operation rule = picture.kind().equals("update") || picture.kind().equals("handover") ? Operation.MANAGE_UPDATE : Operation.EDIT;
                if (!CaseRules.allowed(rule, c.state(), account, author)) {
                    throw CaseRules.forbidden();
                }
            }
            Instant now = clock.now();
            for (int i = 0; i < items.size(); i++) {
                Description item = items.get(i);
                Picture picture = found.get(i);
                if (c.published() && (item.en() == null || item.fr() == null) && Objects.equals(picture.token() != null, true)) {
                    // A public picture keeps both its descriptions (CA 8.3).
                    throw CaseAdminService.incomplete(List.of("pictures[" + i + "].alt." + (item.en() == null ? "en" : "fr")));
                }
                switch (picture.kind()) {
                    case "cover" -> pictures.setCoverAlt(c.id(), item.en(), item.fr());
                    case "gallery" -> pictures.setGalleryAlt(picture.mediaId(), item.en(), item.fr());
                    case "update" -> pictures.setUpdatePhotoAlt(picture.updateId(), item.en(), item.fr());
                    default -> throw CaseRules.stateConflict();
                }
            }
            publicity.refresh(c.id(), now);
            cases.touch(c.id(), now);
            audit.changed("case.picture_descriptions_set", caller, account.actor().id(), CaseAdminAudit.details().code(code)
                    .put("pictures", String.join(",", items.stream().map(Description::pictureId).toList()))
                    .put("kinds", String.join(",", found.stream().map(Picture::kind).toList())));
            return views.detail(c.id(), now);
        });
    }

    // ------------------------------------------------------------------ the rest

    private static String kindOf(Target target) {
        return switch (target) {
            case COVER -> "cover";
            case GALLERY_NEW, GALLERY_REPLACE -> "gallery";
            case HANDOVER -> "handover";
            case UPDATE -> "update";
        };
    }

    /** Removes a file whose row is gone, once that has committed. If it cannot be now, the case sweep does (CA 16). */
    void removeFile(String storageKey) {
        if (storageKey == null || !store.available()) {
            return;
        }
        try {
            store.delete(storageKey);
            transaction.executeWithoutResult(status -> pictures.forgetDiscarded(storageKey));
        } catch (RuntimeException failure) {
            LOG.warn("A case picture file that is no longer used could not be removed now; the case sweep removes it: {}",
                    failure.getClass().getSimpleName());
        }
    }

    private static String newPictureId() {
        return "cpic_" + random(22);
    }

    private static String newGalleryId() {
        return "pho_" + random(22);
    }

    private static String random(int length) {
        StringBuilder id = new StringBuilder();
        for (int i = 0; i < length; i++) {
            id.append(ALPHANUMERIC.charAt(RANDOM.nextInt(ALPHANUMERIC.length())));
        }
        return id.toString();
    }

    private static byte[] sha256(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
