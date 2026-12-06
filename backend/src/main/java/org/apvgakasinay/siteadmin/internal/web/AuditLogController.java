package org.apvgakasinay.siteadmin.internal.web;

import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import java.util.Set;
import org.apvgakasinay.donations.StaffBudget;
import org.apvgakasinay.shared.ApiCaller;
import org.apvgakasinay.shared.ApiException;
import org.apvgakasinay.shared.ApiOperation;
import org.apvgakasinay.shared.ApiOperation.Access;
import org.apvgakasinay.shared.ApiOperation.Body;
import org.apvgakasinay.siteadmin.internal.AuditCursors;
import org.apvgakasinay.siteadmin.internal.AuditLog;
import org.apvgakasinay.siteadmin.internal.SiteAdminViews.AuditEventDetail;
import org.apvgakasinay.siteadmin.internal.SiteAdminViews.AuditEventPage;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * The audit log screen's two operations (contract/site-administration.md 3, 8): a search, a
 * {@code POST} because the person filter is an email address, which never travels in a URL, and
 * one event opened. Both need {@code audit.read}, checked at step 6; each counts as a staff read.
 */
@RestController
@RequestMapping("/api/admin/audit")
class AuditLogController {

    private static final String PERMISSION = "audit.read";

    private final AuditLog log;
    private final AuditCursors cursors;
    private final StaffBudget budget;
    private final JsonMapper json;

    AuditLogController(AuditLog log, AuditCursors cursors, StaffBudget budget, JsonMapper json) {
        this.log = log;
        this.cursors = cursors;
        this.budget = budget;
        this.json = json;
    }

    @PostMapping("/search")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION, body = Body.JSON)
    AuditEventPage search(HttpServletRequest request) {
        SiteAdminRequest body = SiteAdminRequest.read(request, json, Set.of("from", "to", "kind", "person", "outcome", "before"));
        LocalDate from = body.day("from");
        LocalDate to = body.day("to");
        if (from != null && to != null && from.isAfter(to)) {
            throw ApiException.invalid("from", "out_of_range", "from cannot be after to");
        }
        String kind = body.oneOf("kind", AuditLog.kinds(), true);
        String person = AuditLog.lowerCased(body.email("person", true));
        String outcome = body.oneOf("outcome", Set.of("success", "failure", "refused"), true);
        ApiCaller caller = ApiCaller.of(request);
        AuditLog.Search search = new AuditLog.Search(from, to, kind, person, outcome, null);
        String before = body.optionalText("before");
        if (before != null) {
            // Only a cursor this server issued for a recorded search of this account with these filters (3.1).
            if (!SiteAdminRequest.AUDIT_CURSOR.matcher(before).matches()) {
                throw invalidCursor();
            }
            AuditCursors.Position position = cursors.verify(before, caller.accountId(), search.signed()).orElseThrow(AuditLogController::invalidCursor);
            search = new AuditLog.Search(from, to, kind, person, outcome, position);
        }
        budget.read(caller);
        return log.search(caller, search);
    }

    @GetMapping("/events/{eventId}")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION)
    AuditEventDetail one(@PathVariable String eventId, HttpServletRequest request) {
        long id = SiteAdminRequest.eventId(eventId);
        ApiCaller caller = ApiCaller.of(request);
        budget.read(caller);
        return log.one(caller, id);
    }

    private static ApiException invalidCursor() {
        return ApiException.invalid("before", "invalid_value", "before is not the next of a search of yours with these filters");
    }
}
