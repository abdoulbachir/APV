package org.apvgakasinay.identity.internal.web;

import static org.apvgakasinay.identity.internal.SessionState.AUTHENTICATED;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
import org.apvgakasinay.identity.internal.IdentityService;
import org.apvgakasinay.identity.internal.PictureService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * GET /api/me: the signed-in person's own account, and POST /api/me/delete: a donor deleting it
 * (contract/donor-accounts.md 5). Neither takes an identifier: it is always the session's account.
 */
@RestController
@RequestMapping("/api")
class AccountController {

    private final AccountViews views;
    private final IdentityService identity;
    private final PictureService pictures;
    private final JsonMapper json;

    AccountController(AccountViews views, IdentityService identity, PictureService pictures, JsonMapper json) {
        this.views = views;
        this.identity = identity;
        this.pictures = pictures;
        this.json = json;
    }

    @GetMapping("/me")
    @IdentityOperation(states = {AUTHENTICATED})
    Responses.AccountView me(HttpServletRequest request) {
        return views.of(Current.of(request).account(), request.getSession(false));
    }

    /**
     * Staff hold no {@code account.delete_own} and are refused at step 6. The password is checked
     * at step 8 after its counters; a wrong one changes nothing and keeps the session.
     */
    @PostMapping("/me/delete")
    @IdentityOperation(states = {AUTHENTICATED}, limit = "protected", body = true, permission = "account.delete_own")
    ResponseEntity<Void> delete(HttpServletRequest request) {
        Current current = Current.of(request);
        JsonBody body = JsonBody.read(request, json, Set.of("currentPassword", "hideNameOnGifts"));
        String currentPassword = body.text("currentPassword", 1, 128);
        // Required, with no default: the donor chooses (owner question 4, approved).
        boolean hideNameOnGifts = body.bool("hideNameOnGifts", null);
        String pictureKey = identity.deleteAccount(current.account(), currentPassword, hideNameOnGifts, request, current.caller());
        pictures.removeFile(pictureKey);
        return ResponseEntity.noContent().build();
    }
}
