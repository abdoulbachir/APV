package org.apvgakasinay.donations.internal.web;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.Set;
import org.apvgakasinay.donations.internal.Mine;
import org.apvgakasinay.donations.internal.MyGiftsService;
import org.apvgakasinay.donations.internal.OperationBoundary;
import org.apvgakasinay.identity.OwnDataBudget;
import org.apvgakasinay.shared.ApiCaller;
import org.apvgakasinay.shared.ApiException;
import org.apvgakasinay.shared.ApiOperation;
import org.apvgakasinay.shared.ApiOperation.Access;
import org.apvgakasinay.shared.ApiOperation.Body;
import org.apvgakasinay.shared.Language;
import org.apvgakasinay.shared.Page;
import org.apvgakasinay.shared.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * The signed-in person's own gifts and the claim of a guest gift (contract/donor-accounts.md 2
 * and 3). Both act on the session's account only; neither takes an account identifier. The claim
 * draws on the status lookups' per-address counter at step 5 ({@code giving.status}).
 */
@RestController
@RequestMapping("/api/me/donations")
class MyGiftsController {

    private static final String PERMISSION = "donations.read_own";

    private final MyGiftsService mine;
    private final OperationBoundary boundary;
    private final OwnDataBudget budget;
    private final JsonMapper json;

    MyGiftsController(MyGiftsService mine, OperationBoundary boundary, OwnDataBudget budget, JsonMapper json) {
        this.mine = mine;
        this.boundary = boundary;
        this.budget = budget;
        this.json = json;
    }

    @GetMapping
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION)
    ResponseEntity<Page<Mine.Gift>> list(@RequestParam Map<String, String> query,
                                         @RequestHeader(value = HttpHeaders.ACCEPT_LANGUAGE, required = false) String acceptLanguage,
                                         HttpServletRequest request) {
        PageRequest page = PageRequest.from(query);
        Language language = Language.negotiate(acceptLanguage);
        ApiCaller caller = ApiCaller.of(request);
        budget.read(caller);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_LANGUAGE, language.tag())
                .header(HttpHeaders.VARY, HttpHeaders.ACCEPT_LANGUAGE)
                .body(boundary.run(() -> mine.list(caller, page, language)));
    }

    @PostMapping("/claim")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION, limit = "giving.status", body = Body.JSON)
    ResponseEntity<Mine.Gift> claim(@RequestHeader(value = HttpHeaders.ACCEPT_LANGUAGE, required = false) String acceptLanguage,
                                    HttpServletRequest request) {
        JsonRequest body = JsonRequest.read(request, json, Set.of("trackingCode"));
        if (!body.has("trackingCode")) {
            throw ApiException.invalid("trackingCode", "required", "trackingCode is required");
        }
        // Anything that is text is looked up: a malformed code is answered like a wrong one, as a status lookup does.
        String typed = body.rawText("trackingCode");
        Language language = Language.negotiate(acceptLanguage);
        ApiCaller caller = ApiCaller.of(request);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_LANGUAGE, language.tag())
                .header(HttpHeaders.VARY, HttpHeaders.ACCEPT_LANGUAGE)
                .body(boundary.run(() -> mine.claim(typed, caller, language)));
    }
}
