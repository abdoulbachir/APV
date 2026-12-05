package org.apvgakasinay.identity.internal.web;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.apvgakasinay.identity.Reauthentication;
import org.apvgakasinay.identity.internal.StaffScreens;
import org.apvgakasinay.shared.ApiCaller;
import org.apvgakasinay.shared.ApiException;
import org.apvgakasinay.shared.ApiOperation;
import org.apvgakasinay.shared.ApiOperation.Access;
import org.apvgakasinay.shared.ApiOperation.Body;
import org.apvgakasinay.shared.StaffWork;
import org.apvgakasinay.shared.Timestamps;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * The staff screens of contract/super-administration.md 4: {@code GET /admin/staff} and the
 * seven changes. Every one needs a fully signed-in session holding {@code staff.manage}, checked
 * at step 6 before the path's identifier is looked at; every change also takes the per-address
 * counter of protected password operations at step 5, and is refused with 403
 * {@code email_unavailable} at step 6 when this server does not send email (5.4).
 *
 * <p>Each method does step 7, the path and the body, then counts the attempt against the
 * account's staff budget (DL 12.2), the first check of step 8, before anything else.
 */
@RestController
@RequestMapping("/api/admin/staff")
class StaffAdminController {

    private static final String PERMISSION = "staff.manage";
    private static final Pattern ACCOUNT_ID = Pattern.compile("^acc_[A-Za-z0-9]{22}$");

    /** A staff account as the list shows it (StaffAccount). */
    record StaffAccount(String id, String email, String displayName, String role, boolean canDisburse, String state, boolean mfaEnrolled,
                        PendingLink pendingLink, String createdAt) {
    }

    record PendingLink(String purpose, String expiresAt) {
    }

    record StaffList(List<StaffAccount> accounts) {
    }

    /** The one answer that carries a link (StaffLink). Never logged. */
    record StaffLink(String purpose, String link, String expiresAt) {

        @Override
        public String toString() {
            return "StaffLink[" + purpose + "]";
        }
    }

    private final StaffScreens screens;
    private final ObjectProvider<StaffWork> budgets;
    private final JsonMapper json;

    StaffAdminController(StaffScreens screens, ObjectProvider<StaffWork> budgets, JsonMapper json) {
        this.screens = screens;
        this.budgets = budgets;
        this.json = json;
    }

    /** The staff budget is the donations module's, one for every staff screen; a screen without it would be uncounted. */
    private StaffWork budget() {
        StaffWork budget = budgets.getIfAvailable();
        if (budget == null) {
            throw new IllegalStateException("no module provides the staff budget");
        }
        return budget;
    }

    @GetMapping
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION)
    StaffList list(HttpServletRequest request) {
        ApiCaller caller = ApiCaller.of(request);
        budget().read(caller);
        return new StaffList(screens.list(caller).stream().map(StaffAdminController::view).toList());
    }

    @PostMapping
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION, limit = "protected", body = Body.JSON, needsEmail = true)
    ResponseEntity<StaffLink> create(HttpServletRequest request) {
        JsonBody body = JsonBody.read(request, json, Set.of("email", "displayName", "canDisburse", "locale", "reauth"));
        String email = body.email("email");
        String displayName = body.plainLine("displayName", 1, 80);
        boolean canDisburse = body.bool("canDisburse", null);
        String locale = body.oneOf("locale", Set.of("en", "fr"));
        Reauthentication.Secrets secrets = Reauthentication.secrets(body.raw("reauth"));
        ApiCaller caller = ApiCaller.of(request);
        budget().write(caller);
        return ResponseEntity.status(201).body(link(screens.create(caller, email, displayName, canDisburse, locale, secrets)));
    }

    @PostMapping("/{accountId}/activation")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION, limit = "protected", body = Body.JSON, needsEmail = true)
    StaffLink activation(@PathVariable String accountId, HttpServletRequest request) {
        String id = accountId(accountId);
        Reauthentication.Secrets secrets = reauthOnly(request);
        ApiCaller caller = ApiCaller.of(request);
        budget().write(caller);
        return link(screens.activation(caller, id, secrets));
    }

    @PostMapping("/{accountId}/password-reset")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION, limit = "protected", body = Body.JSON, needsEmail = true)
    StaffLink passwordReset(@PathVariable String accountId, HttpServletRequest request) {
        String id = accountId(accountId);
        JsonBody body = JsonBody.read(request, json, Set.of("identityCheck", "reauth"));
        String identityCheck = body.plainLine("identityCheck", 1, 200);
        Reauthentication.Secrets secrets = Reauthentication.secrets(body.raw("reauth"));
        ApiCaller caller = ApiCaller.of(request);
        budget().write(caller);
        return link(screens.passwordReset(caller, id, identityCheck, secrets));
    }

    @PostMapping("/{accountId}/recovery")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION, limit = "protected", body = Body.JSON, needsEmail = true)
    StaffLink recovery(@PathVariable String accountId, HttpServletRequest request) {
        String id = accountId(accountId);
        JsonBody body = JsonBody.read(request, json, Set.of("identityCheck", "reauth"));
        String identityCheck = body.plainLine("identityCheck", 1, 200);
        Reauthentication.Secrets secrets = Reauthentication.secrets(body.raw("reauth"));
        ApiCaller caller = ApiCaller.of(request);
        budget().write(caller);
        return link(screens.recovery(caller, id, identityCheck, secrets));
    }

    @PostMapping("/{accountId}/can-disburse")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION, limit = "protected", body = Body.JSON, needsEmail = true)
    StaffAccount canDisburse(@PathVariable String accountId, HttpServletRequest request) {
        String id = accountId(accountId);
        JsonBody body = JsonBody.read(request, json, Set.of("canDisburse", "reauth"));
        boolean canDisburse = body.bool("canDisburse", null);
        Reauthentication.Secrets secrets = Reauthentication.secrets(body.raw("reauth"));
        ApiCaller caller = ApiCaller.of(request);
        budget().write(caller);
        return view(screens.canDisburse(caller, id, canDisburse, secrets));
    }

    @PostMapping("/{accountId}/disable")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION, limit = "protected", body = Body.JSON, needsEmail = true)
    StaffAccount disable(@PathVariable String accountId, HttpServletRequest request) {
        String id = accountId(accountId);
        Reauthentication.Secrets secrets = reauthOnly(request);
        ApiCaller caller = ApiCaller.of(request);
        budget().write(caller);
        return view(screens.disable(caller, id, secrets));
    }

    @PostMapping("/{accountId}/enable")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION, limit = "protected", body = Body.JSON, needsEmail = true)
    StaffAccount enable(@PathVariable String accountId, HttpServletRequest request) {
        String id = accountId(accountId);
        Reauthentication.Secrets secrets = reauthOnly(request);
        ApiCaller caller = ApiCaller.of(request);
        budget().write(caller);
        return view(screens.enable(caller, id, secrets));
    }

    private Reauthentication.Secrets reauthOnly(HttpServletRequest request) {
        JsonBody body = JsonBody.read(request, json, Set.of("reauth"));
        return Reauthentication.secrets(body.raw("reauth"));
    }

    /** Step 7: the path's form. Whether it names a staff account is step 8. */
    private static String accountId(String value) {
        if (value.length() > 64 || !ACCOUNT_ID.matcher(value).matches()) {
            throw ApiException.invalid("accountId", "invalid_format", "accountId has the wrong format");
        }
        return value;
    }

    private static StaffAccount view(StaffScreens.StaffView view) {
        return new StaffAccount(view.id(), view.email(), view.displayName(), view.role(), view.canDisburse(), view.state(), view.mfaEnrolled(),
                view.pendingLink() == null ? null : new PendingLink(view.pendingLink().purpose(), Timestamps.format(view.pendingLink().expiresAt())),
                Timestamps.format(view.createdAt()));
    }

    private static StaffLink link(StaffScreens.Link link) {
        return new StaffLink(link.purpose(), link.link(), Timestamps.format(link.expiresAt()));
    }
}
