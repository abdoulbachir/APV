package org.apvgakasinay.identity.internal.web;

import static org.apvgakasinay.identity.internal.SessionState.ANONYMOUS;
import static org.apvgakasinay.identity.internal.SessionState.AUTHENTICATED;
import static org.apvgakasinay.identity.internal.SessionState.MFA_ENROLLMENT_REQUIRED;
import static org.apvgakasinay.identity.internal.SessionState.MFA_REQUIRED;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Set;
import org.apvgakasinay.identity.OwnDataBudget;
import org.apvgakasinay.identity.internal.EmailFlows;
import org.apvgakasinay.identity.internal.IdentityService;
import org.apvgakasinay.identity.internal.Sessions;
import org.apvgakasinay.identity.internal.Throttle;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * The nine operations of contract 0.8.0 tagged Email (contract/email.md). As for every identity
 * operation, the pipeline has done steps 1 to 6 from the {@link IdentityOperation} declaration,
 * email_unavailable included; here are step 7, the body, and step 8, the operation.
 */
@RestController
class EmailController {

    private final EmailFlows email;
    private final IdentityService identity;
    private final AccountViews views;
    private final Throttle throttle;
    private final JsonMapper json;

    EmailController(EmailFlows email, IdentityService identity, AccountViews views, Throttle throttle, JsonMapper json) {
        this.email = email;
        this.identity = identity;
        this.views = views;
        this.throttle = throttle;
        this.json = json;
    }

    record Accepted(String status) {
    }

    record Preferences(boolean giftEmails, boolean newCaseEmails) {
    }

    private static ResponseEntity<Accepted> accepted() {
        return ResponseEntity.accepted().body(new Accepted("accepted"));
    }

    /** The answer of the link check: the address the link was sent to. Never in a log (2.6, E1 of the email review). */
    record LinkCheck(String email) {

        @Override
        public String toString() {
            return "LinkCheck[not shown]";
        }
    }

    /**
     * Checks a sign-up link when its page opens (4.4, contract 0.8.1): the address it was sent to.
     * Uses nothing up, changes no session; counts toward the link-use limit at step 5.
     */
    @PostMapping("/api/auth/verify-email/check")
    @IdentityOperation(states = {ANONYMOUS, MFA_REQUIRED, MFA_ENROLLMENT_REQUIRED}, limit = "credential", body = true)
    LinkCheck checkSignUp(HttpServletRequest request) {
        JsonBody body = JsonBody.read(request, json, Set.of("token"));
        String token = body.text("token", 1, 128);
        return new LinkCheck(email.checkSignUp(token));
    }

    /** Finishes a sign-up with the link's token, a display name and a new password (4.4, contract 0.8.1). */
    @PostMapping("/api/auth/verify-email")
    @IdentityOperation(states = {ANONYMOUS, MFA_REQUIRED, MFA_ENROLLMENT_REQUIRED}, limit = "credential", body = true)
    Responses.SignedIn confirmSignUp(HttpServletRequest request, HttpServletResponse response) {
        Current current = Current.of(request);
        JsonBody body = JsonBody.read(request, json, Set.of("token", "displayName", "password", "staySignedIn", "newCaseEmails"));
        // Any text is a syntactically valid token: a wrong one is answered credential_invalid, whatever its shape.
        String token = body.text("token", 1, 128);
        String displayName = body.plainLine("displayName", 1, 80);
        String password = body.text("password", 1, 128);
        boolean staySignedIn = body.bool("staySignedIn", false);
        // Contract 0.9.0: the unticked box; absent means false (case-administration.md 12.1).
        boolean newCaseEmails = body.bool("newCaseEmails", false);
        if (current.state().pending()) {
            Sessions.end(request);
        }
        IdentityService.SignIn result = email.confirmSignUp(token, displayName, password, staySignedIn, newCaseEmails, request, response,
                current.caller());
        Responses.SignedIn answer = new Responses.SignedIn("authenticated", views.of(result.account(), request.getSession(false)));
        identity.confirmSignUpSession(result, request, response, current.caller());
        return answer;
    }

    @PostMapping("/api/auth/verify-email/resend")
    @IdentityOperation(states = {ANONYMOUS, MFA_REQUIRED, MFA_ENROLLMENT_REQUIRED}, limit = "email", body = true, needsEmail = true)
    ResponseEntity<Accepted> resend(HttpServletRequest request) {
        Current current = Current.of(request);
        JsonBody body = JsonBody.read(request, json, Set.of("email"));
        String address = body.email("email");
        email.resend(address, current.caller());
        return accepted();
    }

    @PostMapping("/api/auth/password-reset")
    @IdentityOperation(states = {ANONYMOUS, MFA_REQUIRED, MFA_ENROLLMENT_REQUIRED}, limit = "email", body = true, needsEmail = true)
    ResponseEntity<Accepted> passwordReset(HttpServletRequest request) {
        Current current = Current.of(request);
        JsonBody body = JsonBody.read(request, json, Set.of("email"));
        String address = body.email("email");
        email.requestReset(address, current.caller());
        return accepted();
    }

    /** Confirms a new address, or proves the current one, with the link's token. Any session state, any browser (7.2). */
    @PostMapping("/api/auth/email-change/confirm")
    @IdentityOperation(states = {ANONYMOUS, MFA_REQUIRED, MFA_ENROLLMENT_REQUIRED, AUTHENTICATED}, limit = "credential", body = true)
    ResponseEntity<Void> confirmAddress(HttpServletRequest request) {
        Current current = Current.of(request);
        JsonBody body = JsonBody.read(request, json, Set.of("token"));
        String token = body.text("token", 1, 128);
        email.confirmAddress(token, request, current.caller());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/api/me/email/change")
    @IdentityOperation(states = {AUTHENTICATED}, limit = "protected", body = true, permission = "account.change_email", needsEmail = true)
    ResponseEntity<Accepted> change(HttpServletRequest request) {
        Current current = Current.of(request);
        JsonBody body = JsonBody.read(request, json, Set.of("currentPassword", "newEmail"));
        String currentPassword = body.text("currentPassword", 1, 128);
        String newEmail = body.email("newEmail");
        email.requestChange(current.account(), currentPassword, newEmail, current.caller());
        return accepted();
    }

    @PostMapping("/api/me/email/verify")
    @IdentityOperation(states = {AUTHENTICATED}, permission = "account.change_email", needsEmail = true)
    ResponseEntity<Accepted> prove(HttpServletRequest request) {
        JsonBody.requireEmpty(request);
        Current current = Current.of(request);
        email.requestProof(current.account(), current.caller());
        return accepted();
    }

    @GetMapping("/api/me/email-preferences")
    @IdentityOperation(states = {AUTHENTICATED}, permission = "donations.read_own")
    Preferences preferences(HttpServletRequest request) {
        Current current = Current.of(request);
        throttle.attempt(OwnDataBudget.READS, String.valueOf(current.account().id()));
        return new Preferences(email.giftEmails(current.account().id()), email.newCaseEmails(current.account().id()));
    }

    @PostMapping("/api/me/email-preferences")
    @IdentityOperation(states = {AUTHENTICATED}, body = true, permission = "donations.read_own")
    Preferences setPreferences(HttpServletRequest request) {
        Current current = Current.of(request);
        JsonBody body = JsonBody.read(request, json, Set.of("giftEmails", "newCaseEmails"));
        boolean on = body.bool("giftEmails", null);
        // Absent leaves the new-case switch as it is (contract 0.9.0).
        Boolean newCases = body.has("newCaseEmails") ? body.bool("newCaseEmails", null) : null;
        throttle.attempt(OwnDataBudget.WRITES, String.valueOf(current.account().id()));
        boolean gifts = email.setGiftEmails(current.account().id(), on, current.caller());
        boolean cases = newCases == null ? email.newCaseEmails(current.account().id())
                : email.setNewCaseEmails(current.account().id(), newCases, current.caller());
        return new Preferences(gifts, cases);
    }

    /** A guest's opt-out with the token of the link at the bottom of a gift email (6.3). Any session state. */
    @PostMapping("/api/email/opt-out")
    @IdentityOperation(states = {ANONYMOUS, MFA_REQUIRED, MFA_ENROLLMENT_REQUIRED, AUTHENTICATED}, limit = "credential", body = true)
    ResponseEntity<Void> optOut(HttpServletRequest request) {
        Current current = Current.of(request);
        JsonBody body = JsonBody.read(request, json, Set.of("token"));
        String token = body.text("token", 1, 128);
        email.optOut(token, current.caller());
        return ResponseEntity.noContent().build();
    }
}
