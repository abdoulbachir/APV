package org.apvgakasinay.caseadmin.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.Duration;
import org.apvgakasinay.donations.StaffBudget;
import org.apvgakasinay.shared.ApiCaller;
import org.apvgakasinay.shared.ApiOperation;
import org.apvgakasinay.shared.ApiOperation.Access;
import org.apvgakasinay.shared.ApiOperation.Body;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * The 42 operations of case administration (contract/openapi.yaml, tag Case administration;
 * contract/case-administration.md). Steps 1 to 6 of the order of checks ran before any method here:
 * the session, its state and the operation's permission, so a caller without it never learns
 * whether a case exists (CA 13).
 *
 * <p>Each method does step 7, its path parameters and its body, then counts the attempt against
 * the account's staff budget and its own counters (CA 14), the first check of step 8, before the
 * operation's transaction starts. The rest of step 8 is the services'.
 */
@RestController
@RequestMapping("/api/admin")
class CaseAdminController {

    private static final String MANAGE = "cases.manage";
    private static final String REVIEW = "cases.review";
    private static final String POST_UPDATES = "case_updates.post";
    private static final String FUND = "fund.manage";

    /** CA 14: picture uploads, draft creations and updates posted, per account and hour. */
    static final String PICTURE_UPLOADS = "case.picture.account";
    static final int PICTURE_UPLOADS_PER_HOUR = 60;
    static final String DRAFTS = "case.draft.account";
    static final int DRAFTS_PER_HOUR = 30;
    static final String UPDATES = "case.update.account";
    static final int UPDATES_PER_HOUR = 30;

    private final CaseAdminService cases;
    private final CasePictureService pictures;
    private final CaseUpdateService updates;
    private final StaffBudget budget;
    private final JsonMapper json;

    CaseAdminController(CaseAdminService cases, CasePictureService pictures, CaseUpdateService updates, StaffBudget budget, JsonMapper json) {
        this.cases = cases;
        this.pictures = pictures;
        this.updates = updates;
        this.budget = budget;
        this.json = json;
    }

    private ApiCaller read(HttpServletRequest request) {
        ApiCaller caller = ApiCaller.of(request);
        budget.read(caller);
        return caller;
    }

    private ApiCaller write(HttpServletRequest request) {
        ApiCaller caller = ApiCaller.of(request);
        budget.write(caller);
        return caller;
    }

    private ApiCaller upload(HttpServletRequest request) {
        ApiCaller caller = write(request);
        budget.attempt(PICTURE_UPLOADS, Duration.ofHours(1), PICTURE_UPLOADS_PER_HOUR, caller);
        return caller;
    }

    // ------------------------------------------------------------------ cases

    @GetMapping("/cases")
    @ApiOperation(access = Access.SIGNED_IN, permission = MANAGE)
    CaseViews.CaseList list(@RequestParam(required = false) String state, @RequestParam(required = false) String page,
                            @RequestParam(required = false) String pageSize, HttpServletRequest request) {
        String filter = CaseAdminRequest.state(state);
        int number = CaseAdminRequest.page(page);
        int size = CaseAdminRequest.pageSize(pageSize);
        return cases.list(filter, number, size, read(request));
    }

    @PostMapping("/cases")
    @ApiOperation(access = Access.SIGNED_IN, permission = MANAGE, body = Body.JSON)
    ResponseEntity<CaseViews.Detail> create(HttpServletRequest request) {
        var text = CaseAdminRequest.caseText(request, json);
        ApiCaller caller = write(request);
        budget.attempt(DRAFTS, Duration.ofHours(1), DRAFTS_PER_HOUR, caller);
        return ResponseEntity.status(201).body(cases.create(text, caller));
    }

    @GetMapping("/cases/{code}")
    @ApiOperation(access = Access.SIGNED_IN, permission = MANAGE)
    CaseViews.Detail detail(@PathVariable String code, HttpServletRequest request) {
        String c = CaseAdminRequest.code(code);
        return cases.detail(c, read(request));
    }

    @PostMapping("/cases/{code}")
    @ApiOperation(access = Access.SIGNED_IN, permission = MANAGE, body = Body.JSON)
    CaseViews.Detail edit(@PathVariable String code, HttpServletRequest request) {
        String c = CaseAdminRequest.code(code);
        var text = CaseAdminRequest.caseText(request, json);
        return cases.edit(c, text, write(request));
    }

    @PostMapping("/cases/{code}/delete")
    @ApiOperation(access = Access.SIGNED_IN, permission = MANAGE)
    ResponseEntity<Void> delete(@PathVariable String code, HttpServletRequest request) {
        String c = CaseAdminRequest.code(code);
        CaseAdminRequest.requireEmpty(request, json);
        cases.delete(c, write(request));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/cases/{code}/submit")
    @ApiOperation(access = Access.SIGNED_IN, permission = MANAGE)
    CaseViews.Detail submit(@PathVariable String code, HttpServletRequest request) {
        String c = CaseAdminRequest.code(code);
        CaseAdminRequest.requireEmpty(request, json);
        return cases.submit(c, write(request));
    }

    @PostMapping("/cases/{code}/withdraw-submission")
    @ApiOperation(access = Access.SIGNED_IN, permission = MANAGE)
    CaseViews.Detail withdrawSubmission(@PathVariable String code, HttpServletRequest request) {
        String c = CaseAdminRequest.code(code);
        CaseAdminRequest.requireEmpty(request, json);
        return cases.withdrawSubmission(c, write(request));
    }

    @PostMapping("/cases/{code}/send-back")
    @ApiOperation(access = Access.SIGNED_IN, permission = REVIEW, body = Body.JSON)
    CaseViews.Detail sendBack(@PathVariable String code, HttpServletRequest request) {
        String c = CaseAdminRequest.code(code);
        String comment = CaseAdminRequest.comment(request, json);
        return cases.sendBack(c, comment, write(request));
    }

    @PostMapping("/cases/{code}/approve")
    @ApiOperation(access = Access.SIGNED_IN, permission = REVIEW)
    CaseViews.Detail approve(@PathVariable String code, HttpServletRequest request) {
        String c = CaseAdminRequest.code(code);
        CaseAdminRequest.requireEmpty(request, json);
        return cases.approve(c, write(request));
    }

    @PostMapping("/cases/{code}/pause")
    @ApiOperation(access = Access.SIGNED_IN, permission = MANAGE)
    CaseViews.Detail pause(@PathVariable String code, HttpServletRequest request) {
        String c = CaseAdminRequest.code(code);
        CaseAdminRequest.requireEmpty(request, json);
        return cases.pause(c, write(request));
    }

    @PostMapping("/cases/{code}/resume")
    @ApiOperation(access = Access.SIGNED_IN, permission = MANAGE)
    CaseViews.Detail resume(@PathVariable String code, HttpServletRequest request) {
        String c = CaseAdminRequest.code(code);
        CaseAdminRequest.requireEmpty(request, json);
        return cases.resume(c, write(request));
    }

    @PostMapping("/cases/{code}/end-collection")
    @ApiOperation(access = Access.SIGNED_IN, permission = MANAGE)
    CaseViews.Detail endCollection(@PathVariable String code, HttpServletRequest request) {
        String c = CaseAdminRequest.code(code);
        CaseAdminRequest.requireEmpty(request, json);
        return cases.endCollection(c, write(request));
    }

    @PostMapping("/cases/{code}/close")
    @ApiOperation(access = Access.SIGNED_IN, permission = MANAGE)
    CaseViews.Detail close(@PathVariable String code, HttpServletRequest request) {
        String c = CaseAdminRequest.code(code);
        CaseAdminRequest.requireEmpty(request, json);
        return cases.close(c, write(request));
    }

    @PostMapping("/cases/{code}/review-flag/clear")
    @ApiOperation(access = Access.SIGNED_IN, permission = MANAGE)
    CaseViews.Detail clearReviewFlag(@PathVariable String code, HttpServletRequest request) {
        String c = CaseAdminRequest.code(code);
        CaseAdminRequest.requireEmpty(request, json);
        return cases.clearReviewFlag(c, write(request));
    }

    @PostMapping("/cases/{code}/deliver")
    @ApiOperation(access = Access.SIGNED_IN, permission = MANAGE, body = Body.JSON)
    CaseViews.Detail deliver(@PathVariable String code, HttpServletRequest request) {
        String c = CaseAdminRequest.code(code);
        var delivery = CaseAdminRequest.delivery(request, json);
        return cases.deliver(c, delivery, write(request));
    }

    @PostMapping("/cases/{code}/reopen")
    @ApiOperation(access = Access.SIGNED_IN, permission = MANAGE, body = Body.JSON)
    CaseViews.Detail reopen(@PathVariable String code, HttpServletRequest request) {
        String c = CaseAdminRequest.code(code);
        boolean collection = CaseAdminRequest.reopen(request, json);
        return cases.reopen(c, collection, write(request));
    }

    @PostMapping("/cases/{code}/withdraw")
    @ApiOperation(access = Access.SIGNED_IN, permission = MANAGE, body = Body.JSON)
    CaseViews.Detail withdraw(@PathVariable String code, HttpServletRequest request) {
        String c = CaseAdminRequest.code(code);
        CaseAdminRequest.withdraw(request, json);
        return cases.withdraw(c, write(request));
    }

    // ------------------------------------------------------------------ the private record and consent

    @GetMapping("/cases/{code}/private")
    @ApiOperation(access = Access.SIGNED_IN, permission = MANAGE)
    CaseViews.PrivateRecord privateRecord(@PathVariable String code, HttpServletRequest request) {
        String c = CaseAdminRequest.code(code);
        return cases.privateRecord(c, read(request));
    }

    @PostMapping("/cases/{code}/private")
    @ApiOperation(access = Access.SIGNED_IN, permission = MANAGE, body = Body.JSON)
    CaseViews.PrivateRecord setPrivateRecord(@PathVariable String code, HttpServletRequest request) {
        String c = CaseAdminRequest.code(code);
        var record = CaseAdminRequest.privateRecord(request, json);
        return cases.setPrivateRecord(c, record, write(request));
    }

    @GetMapping("/cases/{code}/consent")
    @ApiOperation(access = Access.SIGNED_IN, permission = MANAGE)
    CaseViews.ConsentHistory consentHistory(@PathVariable String code, HttpServletRequest request) {
        String c = CaseAdminRequest.code(code);
        return cases.consentHistory(c, read(request));
    }

    @PostMapping("/cases/{code}/consent")
    @ApiOperation(access = Access.SIGNED_IN, permission = MANAGE, body = Body.JSON)
    CaseViews.Detail attest(@PathVariable String code, HttpServletRequest request) {
        String c = CaseAdminRequest.code(code);
        var attestation = CaseAdminRequest.consent(request, json, cases::today);
        return cases.attest(c, attestation, write(request));
    }

    // ------------------------------------------------------------------ pictures

    @PostMapping("/cases/{code}/cover")
    @ApiOperation(access = Access.SIGNED_IN, permission = MANAGE, body = Body.IMAGE)
    CaseViews.Detail uploadCover(@PathVariable String code, HttpServletRequest request) throws IOException {
        String c = CaseAdminRequest.code(code);
        return pictures.upload(c, CasePictureService.Target.COVER, null, request.getInputStream(), upload(request));
    }

    @PostMapping("/cases/{code}/cover/delete")
    @ApiOperation(access = Access.SIGNED_IN, permission = MANAGE)
    CaseViews.Detail deleteCover(@PathVariable String code, HttpServletRequest request) {
        String c = CaseAdminRequest.code(code);
        CaseAdminRequest.requireEmpty(request, json);
        return pictures.removeCover(c, write(request));
    }

    @PostMapping("/cases/{code}/photos")
    @ApiOperation(access = Access.SIGNED_IN, permission = MANAGE, body = Body.IMAGE)
    CaseViews.Detail addGalleryPicture(@PathVariable String code, HttpServletRequest request) throws IOException {
        String c = CaseAdminRequest.code(code);
        return pictures.upload(c, CasePictureService.Target.GALLERY_NEW, null, request.getInputStream(), upload(request));
    }

    @PostMapping("/cases/{code}/photos/order")
    @ApiOperation(access = Access.SIGNED_IN, permission = MANAGE, body = Body.JSON)
    CaseViews.Detail orderGallery(@PathVariable String code, HttpServletRequest request) {
        String c = CaseAdminRequest.code(code);
        var ids = CaseAdminRequest.order(request, json);
        return pictures.order(c, ids, write(request));
    }

    @PostMapping("/cases/{code}/photos/{pictureId}/replace")
    @ApiOperation(access = Access.SIGNED_IN, permission = MANAGE, body = Body.IMAGE)
    CaseViews.Detail replaceGalleryPicture(@PathVariable String code, @PathVariable String pictureId, HttpServletRequest request) throws IOException {
        String c = CaseAdminRequest.code(code);
        String id = CaseAdminRequest.pictureId(pictureId);
        return pictures.upload(c, CasePictureService.Target.GALLERY_REPLACE, id, request.getInputStream(), upload(request));
    }

    @PostMapping("/cases/{code}/photos/{pictureId}/delete")
    @ApiOperation(access = Access.SIGNED_IN, permission = MANAGE)
    CaseViews.Detail deleteGalleryPicture(@PathVariable String code, @PathVariable String pictureId, HttpServletRequest request) {
        String c = CaseAdminRequest.code(code);
        String id = CaseAdminRequest.pictureId(pictureId);
        CaseAdminRequest.requireEmpty(request, json);
        return pictures.removeGalleryPicture(c, id, write(request));
    }

    @PostMapping("/cases/{code}/pictures/alt")
    @ApiOperation(access = Access.SIGNED_IN, permission = MANAGE, body = Body.JSON)
    CaseViews.Detail describePictures(@PathVariable String code, HttpServletRequest request) {
        String c = CaseAdminRequest.code(code);
        var items = CaseAdminRequest.descriptions(request, json);
        return pictures.describe(c, items, write(request));
    }

    /** The stored picture, with the headers that keep a browser from treating it as anything but a picture (TM 6.5). */
    @GetMapping("/cases/{code}/pictures/{pictureId}")
    @ApiOperation(access = Access.SIGNED_IN, permission = MANAGE)
    ResponseEntity<byte[]> picture(@PathVariable String code, @PathVariable String pictureId, HttpServletRequest request) {
        String c = CaseAdminRequest.code(code);
        String id = CaseAdminRequest.pictureId(pictureId);
        CaseViews.StoredPicture picture = pictures.stored(c, id, read(request));
        return ResponseEntity.ok()
                .contentType(picture.format().equals("jpeg") ? MediaType.IMAGE_JPEG : MediaType.IMAGE_PNG)
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + picture.fileName() + "\"")
                .header("Content-Security-Policy", "default-src 'none'; sandbox")
                .header("X-Content-Type-Options", "nosniff")
                .header("Cross-Origin-Resource-Policy", "same-origin")
                .body(picture.bytes());
    }

    @PostMapping("/cases/{code}/handover-photo")
    @ApiOperation(access = Access.SIGNED_IN, permission = MANAGE, body = Body.IMAGE)
    CaseViews.Detail uploadHandover(@PathVariable String code, HttpServletRequest request) throws IOException {
        String c = CaseAdminRequest.code(code);
        return pictures.upload(c, CasePictureService.Target.HANDOVER, null, request.getInputStream(), upload(request));
    }

    @PostMapping("/cases/{code}/handover-photo/delete")
    @ApiOperation(access = Access.SIGNED_IN, permission = MANAGE)
    CaseViews.Detail deleteHandover(@PathVariable String code, HttpServletRequest request) {
        String c = CaseAdminRequest.code(code);
        CaseAdminRequest.requireEmpty(request, json);
        return pictures.removeHandover(c, write(request));
    }

    // ------------------------------------------------------------------ updates

    @GetMapping("/cases/{code}/updates")
    @ApiOperation(access = Access.SIGNED_IN, permission = MANAGE)
    CaseViews.UpdateList listUpdates(@PathVariable String code, HttpServletRequest request) {
        String c = CaseAdminRequest.code(code);
        return updates.list(c, read(request));
    }

    @PostMapping("/cases/{code}/updates")
    @ApiOperation(access = Access.SIGNED_IN, permission = POST_UPDATES, body = Body.JSON)
    ResponseEntity<CaseViews.Update> postUpdate(@PathVariable String code, HttpServletRequest request) {
        String c = CaseAdminRequest.code(code);
        var body = CaseAdminRequest.updateEdit(request, json);
        ApiCaller caller = write(request);
        budget.attempt(UPDATES, Duration.ofHours(1), UPDATES_PER_HOUR, caller);
        return ResponseEntity.status(201).body(updates.post(c, body.text(), body.photoAltEn(), body.photoAltFr(), caller));
    }

    @PostMapping("/cases/{code}/updates/{updateId}")
    @ApiOperation(access = Access.SIGNED_IN, permission = POST_UPDATES, body = Body.JSON)
    CaseViews.Update editUpdate(@PathVariable String code, @PathVariable String updateId, HttpServletRequest request) {
        String c = CaseAdminRequest.code(code);
        String id = CaseAdminRequest.updateId(updateId);
        var body = CaseAdminRequest.updateEdit(request, json);
        return updates.edit(c, id, body.text(), body.photoAltEn(), body.photoAltFr(), body.photoAltGiven(), write(request));
    }

    @PostMapping("/cases/{code}/updates/{updateId}/translation")
    @ApiOperation(access = Access.SIGNED_IN, permission = MANAGE, body = Body.JSON)
    CaseViews.Update translateUpdate(@PathVariable String code, @PathVariable String updateId, HttpServletRequest request) {
        String c = CaseAdminRequest.code(code);
        String id = CaseAdminRequest.updateId(updateId);
        var body = CaseAdminRequest.translation(request, json);
        return updates.translate(c, id, body.locale(), body.text(), write(request));
    }

    @PostMapping("/cases/{code}/updates/{updateId}/remove")
    @ApiOperation(access = Access.SIGNED_IN, permission = MANAGE)
    CaseViews.Update removeUpdate(@PathVariable String code, @PathVariable String updateId, HttpServletRequest request) {
        String c = CaseAdminRequest.code(code);
        String id = CaseAdminRequest.updateId(updateId);
        CaseAdminRequest.requireEmpty(request, json);
        return updates.remove(c, id, write(request));
    }

    @PostMapping("/cases/{code}/updates/{updateId}/photo")
    @ApiOperation(access = Access.SIGNED_IN, permission = POST_UPDATES, body = Body.IMAGE)
    CaseViews.Update uploadUpdatePicture(@PathVariable String code, @PathVariable String updateId, HttpServletRequest request) throws IOException {
        String c = CaseAdminRequest.code(code);
        String id = CaseAdminRequest.updateId(updateId);
        return pictures.uploadUpdatePhoto(c, id, request.getInputStream(), upload(request));
    }

    @PostMapping("/cases/{code}/updates/{updateId}/photo/delete")
    @ApiOperation(access = Access.SIGNED_IN, permission = POST_UPDATES)
    CaseViews.Update deleteUpdatePicture(@PathVariable String code, @PathVariable String updateId, HttpServletRequest request) {
        String c = CaseAdminRequest.code(code);
        String id = CaseAdminRequest.updateId(updateId);
        CaseAdminRequest.requireEmpty(request, json);
        return pictures.removeUpdatePhoto(c, id, write(request));
    }

    // ------------------------------------------------------------------ featured and the fund

    @GetMapping("/featured")
    @ApiOperation(access = Access.SIGNED_IN, permission = MANAGE)
    CaseViews.Featured featured(HttpServletRequest request) {
        return cases.featured(read(request));
    }

    @PostMapping("/featured")
    @ApiOperation(access = Access.SIGNED_IN, permission = MANAGE, body = Body.JSON)
    CaseViews.Featured setFeatured(HttpServletRequest request) {
        var codes = CaseAdminRequest.featured(request, json);
        return cases.setFeatured(codes, write(request));
    }

    @GetMapping("/fund")
    @ApiOperation(access = Access.SIGNED_IN, permission = FUND)
    CaseViews.FundText fund(HttpServletRequest request) {
        return cases.fund(read(request));
    }

    @PostMapping("/fund")
    @ApiOperation(access = Access.SIGNED_IN, permission = FUND, body = Body.JSON)
    CaseViews.FundText setFund(HttpServletRequest request) {
        var text = CaseAdminRequest.fund(request, json);
        return cases.setFund(text, write(request));
    }
}
