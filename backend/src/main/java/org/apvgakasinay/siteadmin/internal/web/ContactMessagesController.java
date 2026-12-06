package org.apvgakasinay.siteadmin.internal.web;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
import org.apvgakasinay.donations.StaffBudget;
import org.apvgakasinay.shared.ApiCaller;
import org.apvgakasinay.shared.ApiException;
import org.apvgakasinay.shared.ApiOperation;
import org.apvgakasinay.shared.ApiOperation.Access;
import org.apvgakasinay.shared.ApiOperation.Body;
import org.apvgakasinay.siteadmin.internal.ContactMessages;
import org.apvgakasinay.siteadmin.internal.SiteAdminViews.ContactMessage;
import org.apvgakasinay.siteadmin.internal.SiteAdminViews.ContactMessagePage;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * The messages screen (contract/site-administration.md 5, 8): the list, marking a message
 * answered or open again, deleting it. {@code contact_messages.read} covers all three (D14),
 * checked at step 6 before the path's identifier is looked at.
 */
@RestController
@RequestMapping("/api/admin/contact-messages")
class ContactMessagesController {

    private static final String PERMISSION = "contact_messages.read";

    private final ContactMessages messages;
    private final StaffBudget budget;
    private final JsonMapper json;

    ContactMessagesController(ContactMessages messages, StaffBudget budget, JsonMapper json) {
        this.messages = messages;
        this.budget = budget;
        this.json = json;
    }

    @GetMapping
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION)
    ContactMessagePage list(HttpServletRequest request) {
        String state = single(request, "state");
        if (state == null) {
            state = "open";
        } else if (!Set.of("open", "answered", "all").contains(state)) {
            throw ApiException.invalid("state", "invalid_value", "state is open, answered or all");
        }
        String before = single(request, "before");
        if (before != null) {
            if (before.isEmpty() || before.length() > 128 || !before.matches("^[A-Za-z0-9_-]+$")) {
                throw ApiException.invalid("before", "invalid_value", "before is not the next of an earlier page");
            }
            ContactMessages.checkCursor(before);
        }
        ApiCaller caller = ApiCaller.of(request);
        budget.read(caller);
        return messages.list(caller, state, before);
    }

    @PostMapping("/{messageId}/answered")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION, body = Body.JSON)
    ContactMessage answered(@PathVariable String messageId, HttpServletRequest request) {
        String id = SiteAdminRequest.messageId(messageId);
        boolean answered = SiteAdminRequest.read(request, json, Set.of("answered")).bool("answered");
        ApiCaller caller = ApiCaller.of(request);
        budget.write(caller);
        return messages.answered(caller, id, answered);
    }

    @PostMapping("/{messageId}/delete")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION)
    ResponseEntity<Void> delete(@PathVariable String messageId, HttpServletRequest request) {
        String id = SiteAdminRequest.messageId(messageId);
        SiteAdminRequest.requireEmpty(request);
        ApiCaller caller = ApiCaller.of(request);
        budget.write(caller);
        messages.delete(caller, id);
        return ResponseEntity.noContent().build();
    }

    /** A query parameter given at most once; given twice is 400. */
    private static String single(HttpServletRequest request, String name) {
        String[] values = request.getParameterValues(name);
        if (values == null) {
            return null;
        }
        if (values.length > 1) {
            throw ApiException.invalid(name, "invalid_value", name + " is given once");
        }
        return values[0];
    }
}
