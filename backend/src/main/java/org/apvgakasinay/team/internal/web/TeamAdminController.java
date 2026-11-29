package org.apvgakasinay.team.internal.web;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.Duration;
import org.apvgakasinay.donations.StaffBudget;
import org.apvgakasinay.shared.ApiCaller;
import org.apvgakasinay.shared.ApiOperation;
import org.apvgakasinay.shared.ApiOperation.Access;
import org.apvgakasinay.shared.ApiOperation.Body;
import org.apvgakasinay.team.internal.TeamService;
import org.apvgakasinay.team.internal.TeamViews;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * The ten operations under {@code /admin/team} (contract/team-members.md, section 3). Every one
 * needs a fully signed-in session holding {@code team.manage}; both were checked at step 6,
 * before anything here ran, so a caller without the permission never learns whether a member
 * exists.
 *
 * <p>Each method does step 7, the path parameter, the headers and the body, then counts the
 * attempt against the account's staff budget, the first check of step 8, before the operation's
 * transaction starts.
 */
@RestController
@RequestMapping("/api/admin/team")
class TeamAdminController {

    private static final String PERMISSION = "team.manage";
    /** Photo uploads, per account: 20 in 1 hour (contract/team-members.md, 8; decision 6). */
    static final String PHOTO_UPLOADS = "team.photo.account";
    static final int PHOTO_UPLOADS_PER_HOUR = 20;

    private final TeamService team;
    private final StaffBudget budget;
    private final JsonMapper json;

    TeamAdminController(TeamService team, StaffBudget budget, JsonMapper json) {
        this.team = team;
        this.budget = budget;
        this.json = json;
    }

    @GetMapping("/members")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION)
    TeamViews.Roster roster(HttpServletRequest request) {
        ApiCaller caller = ApiCaller.of(request);
        budget.read(caller);
        return team.roster(caller);
    }

    @PostMapping("/members")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION, body = Body.JSON)
    ResponseEntity<TeamViews.Detail> create(HttpServletRequest request) {
        var text = TeamRequest.memberText(request, json);
        ApiCaller caller = ApiCaller.of(request);
        budget.write(caller);
        return ResponseEntity.status(201).body(team.create(text, caller));
    }

    @PostMapping("/order")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION, body = Body.JSON)
    TeamViews.Roster order(HttpServletRequest request) {
        var ids = TeamRequest.order(request, json);
        ApiCaller caller = ApiCaller.of(request);
        budget.write(caller);
        return team.order(ids, caller);
    }

    @PostMapping("/members/{memberId}")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION, body = Body.JSON)
    TeamViews.Detail edit(@PathVariable String memberId, HttpServletRequest request) {
        String id = TeamRequest.memberId(memberId);
        var text = TeamRequest.memberText(request, json);
        ApiCaller caller = ApiCaller.of(request);
        budget.write(caller);
        return team.edit(id, text, caller);
    }

    @PostMapping("/members/{memberId}/publish")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION, body = Body.JSON)
    TeamViews.Detail publish(@PathVariable String memberId, HttpServletRequest request) {
        String id = TeamRequest.memberId(memberId);
        boolean coversPhoto = TeamRequest.publication(request, json);
        ApiCaller caller = ApiCaller.of(request);
        budget.write(caller);
        return team.publish(id, coversPhoto, caller);
    }

    @PostMapping("/members/{memberId}/unpublish")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION)
    TeamViews.Detail unpublish(@PathVariable String memberId, HttpServletRequest request) {
        String id = TeamRequest.memberId(memberId);
        TeamRequest.requireEmpty(request);
        ApiCaller caller = ApiCaller.of(request);
        budget.write(caller);
        return team.unpublish(id, caller);
    }

    @PostMapping("/members/{memberId}/delete")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION)
    ResponseEntity<Void> delete(@PathVariable String memberId, HttpServletRequest request) {
        String id = TeamRequest.memberId(memberId);
        TeamRequest.requireEmpty(request);
        ApiCaller caller = ApiCaller.of(request);
        budget.write(caller);
        team.delete(id, caller);
        return ResponseEntity.noContent().build();
    }

    /** The stored photo, with the headers that keep a browser from treating it as anything but a picture (6.5). */
    @GetMapping("/members/{memberId}/photo")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION)
    ResponseEntity<byte[]> photo(@PathVariable String memberId, HttpServletRequest request) {
        String id = TeamRequest.memberId(memberId);
        ApiCaller caller = ApiCaller.of(request);
        budget.read(caller);
        TeamViews.StoredPhoto photo = team.photo(id, caller);
        return ResponseEntity.ok()
                .contentType(photo.format().equals("jpeg") ? MediaType.IMAGE_JPEG : MediaType.IMAGE_PNG)
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + photo.fileName() + "\"")
                .header("Content-Security-Policy", "default-src 'none'; sandbox")
                .header("X-Content-Type-Options", "nosniff")
                .header("Cross-Origin-Resource-Policy", "same-origin")
                .body(photo.bytes());
    }

    /** The picture is the body; for a published member the attestation travels in a header (5.4). */
    @PostMapping("/members/{memberId}/photo")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION, body = Body.IMAGE)
    TeamViews.Detail upload(@PathVariable String memberId, HttpServletRequest request) throws IOException {
        String id = TeamRequest.memberId(memberId);
        boolean attested = TeamRequest.attested(request);
        ApiCaller caller = ApiCaller.of(request);
        // An upload counts as a write, and against its own counter (8).
        budget.write(caller);
        budget.attempt(PHOTO_UPLOADS, Duration.ofHours(1), PHOTO_UPLOADS_PER_HOUR, caller);
        return team.upload(id, attested, request.getInputStream(), caller);
    }

    @PostMapping("/members/{memberId}/photo/delete")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION)
    TeamViews.Detail removePhoto(@PathVariable String memberId, HttpServletRequest request) {
        String id = TeamRequest.memberId(memberId);
        TeamRequest.requireEmpty(request);
        ApiCaller caller = ApiCaller.of(request);
        budget.write(caller);
        return team.removePhoto(id, caller);
    }
}
