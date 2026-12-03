package org.apvgakasinay.donations.internal.web;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.apvgakasinay.donations.internal.OperationBoundary;
import org.apvgakasinay.donations.internal.ReviewService;
import org.apvgakasinay.donations.internal.Views;
import org.apvgakasinay.shared.ApiCaller;
import org.apvgakasinay.shared.ApiException;
import org.apvgakasinay.shared.ApiOperation;
import org.apvgakasinay.shared.ApiOperation.Access;
import org.apvgakasinay.shared.ApiOperation.Body;
import org.apvgakasinay.shared.PageRequest;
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
 * The eleven donation review operations (contract/donation-lifecycle.md, sections 6 to 8). Every
 * one needs a fully signed-in session holding {@code donations.confirm}; both were checked at
 * step 6, before anything here ran, so a caller without the permission never learns whether a
 * gift exists.
 *
 * <p>Each method does step 7: the gift identifier, the query, the headers of the operation and
 * the body. A malformed gift identifier is a known path with a bad parameter: 400, not 404.
 */
@RestController
@RequestMapping("/api/admin/donations")
class ReviewController {

    private static final String PERMISSION = "donations.confirm";
    private static final Pattern REFERENCE = Pattern.compile("^[0-9A-HJKMNP-TV-Z]{4}-?[0-9A-HJKMNP-TV-Z]{4}$");
    private static final Set<String> STATES = Set.of("reported", "confirmed", "rejected", "all");
    private static final Set<String> CONFIRM = Set.of("caseCode", "confirmedAmount", "receivedOn", "providerReference", "listing", "note",
            "expectedRate");
    private static final Set<String> ENTRY = Set.of("caseCode", "amount", "receivedOn", "providerReference", "method", "payerName", "display",
            "note", "reentryOf", "currency", "expectedRate");

    private final ReviewService review;
    private final OperationBoundary boundary;
    private final JsonMapper json;

    private final org.apvgakasinay.identity.ProfilePictures pictures;

    ReviewController(ReviewService review, OperationBoundary boundary, JsonMapper json, org.apvgakasinay.identity.ProfilePictures pictures) {
        this.pictures = pictures;
        this.review = review;
        this.boundary = boundary;
        this.json = json;
    }

    @GetMapping
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION)
    Views.DonationPage list(@RequestParam Map<String, String> query, HttpServletRequest request) {
        String status = query.getOrDefault("status", "reported");
        if (!STATES.contains(status)) {
            throw ApiException.invalid("status", "invalid_value", "status is not an accepted value");
        }
        String caseCode = query.get("caseCode");
        if (caseCode != null) {
            if (caseCode.length() > 16 || !JsonRequest.CASE_CODE.matcher(caseCode).matches()) {
                throw ApiException.invalid("caseCode", "invalid_format", "caseCode has the wrong format");
            }
            caseCode = caseCode.toUpperCase(Locale.ROOT);
        }
        String reference = query.get("reference");
        if (reference != null) {
            if (!REFERENCE.matcher(reference).matches()) {
                throw ApiException.invalid("reference", "invalid_format", "reference has the wrong format");
            }
            String bare = reference.replace("-", "");
            reference = bare.substring(0, 4) + "-" + bare.substring(4);
        }
        String statusFilter = status;
        String caseFilter = caseCode;
        String referenceFilter = reference;
        PageRequest page = PageRequest.from(query);
        ApiCaller caller = ApiCaller.of(request);
        return boundary.staffRead(caller, () -> review.list(statusFilter, caseFilter, referenceFilter, page, caller));
    }

    @PostMapping
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION, body = Body.JSON)
    ResponseEntity<Views.Detail> enter(HttpServletRequest request) {
        String key = JsonRequest.idempotencyKey(request);
        JsonRequest body = JsonRequest.read(request, json, ENTRY);
        String caseCode = body.matching("caseCode", JsonRequest.CASE_CODE, true);
        long amount = body.amount("amount");
        java.time.LocalDate receivedOn = body.date("receivedOn");
        String providerReference = body.text("providerReference", 1, 64, false);
        // Exactly one of a method record or a free description of a way that is not a record.
        JsonRequest method = body.object("method", Set.of("id", "description"), true);
        String methodId = method.matching("id", JsonRequest.METHOD_ID, false);
        String methodDescription = method.text("description", 2, 80, false);
        if ((methodId == null) == (methodDescription == null)) {
            throw ApiException.invalid("method", "invalid_value", "method takes exactly one of id and description");
        }
        String payerName = body.name("payerName", 2, 80, true);
        GivingController.Display display = GivingController.display(body);
        String note = body.text("note", 1, 500, true, true);
        String reentryOf = body.matching("reentryOf", JsonRequest.DONATION_ID, false);
        // F CFA is implicit: only USD or EUR is named (contract/currencies.md 2, 4.1).
        String currency = body.foreignCurrency("currency");
        java.math.BigDecimal expectedRate = body.rate("expectedRate", false);
        ReviewService.Entry entry = new ReviewService.Entry(caseCode, amount, receivedOn, providerReference, methodId, methodDescription,
                payerName, display.mode(), display.publicName(), note, reentryOf, currency, expectedRate);
        // Still step 7, before the counters (contract/currencies.md 10): the case, the method, the currency, the rate, the day.
        review.checkEntry(entry);
        ApiCaller caller = ApiCaller.of(request);
        return ResponseEntity.status(201).body(boundary.staffWrite(caller, () -> review.enter(entry, key, body.bytes(), caller)));
    }

    @GetMapping("/{donationId}")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION)
    Views.Detail detail(@PathVariable String donationId, HttpServletRequest request) {
        String id = id(donationId);
        ApiCaller caller = ApiCaller.of(request);
        return boundary.staffRead(caller, () -> review.detail(id, caller));
    }

    /** The stored screenshot, with the headers that keep a browser from treating it as anything but a picture (4.4). */
    @GetMapping("/{donationId}/evidence")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION)
    ResponseEntity<byte[]> evidence(@PathVariable String donationId, HttpServletRequest request) {
        String id = id(donationId);
        ApiCaller caller = ApiCaller.of(request);
        // Answered only once the read is in the audit log, which is written when the read's transaction has ended.
        ReviewService.Screenshot screenshot = boundary.staffRead(caller, () -> review.evidence(id, caller));
        return ResponseEntity.ok()
                .contentType(screenshot.format().equals("jpeg") ? MediaType.IMAGE_JPEG : MediaType.IMAGE_PNG)
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + screenshot.fileName() + "\"")
                .header("Content-Security-Policy", "default-src 'none'; sandbox")
                .header("X-Content-Type-Options", "nosniff")
                .header("Cross-Origin-Resource-Policy", "same-origin")
                .body(screenshot.bytes());
    }

    @PostMapping("/{donationId}/evidence/delete")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION)
    Views.Detail deleteEvidence(@PathVariable String donationId, HttpServletRequest request) {
        String id = id(donationId);
        JsonRequest.requireEmpty(request);
        ApiCaller caller = ApiCaller.of(request);
        return boundary.staffWrite(caller, () -> review.deleteEvidence(id, caller));
    }

    @PostMapping("/{donationId}/confirm")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION, body = Body.JSON)
    Views.Detail confirm(@PathVariable String donationId, HttpServletRequest request) {
        String id = id(donationId);
        String key = JsonRequest.idempotencyKey(request);
        JsonRequest body = JsonRequest.read(request, json, CONFIRM);
        // The case and the amount are always stated: nothing is taken from the report (6.3).
        ReviewService.Confirm confirm = new ReviewService.Confirm(
                body.matching("caseCode", JsonRequest.CASE_CODE, true),
                body.amount("confirmedAmount"),
                body.date("receivedOn"),
                body.text("providerReference", 1, 64, false),
                body.oneOf("listing", Set.of("as_requested", "anonymous", "hidden")),
                body.text("note", 1, 500, false, true),
                body.rate("expectedRate", false));
        // Still step 7, before the counters (contract/currencies.md 10): the case and the day. Whether the
        // rate is required needs the gift's currency, so that is step 8.
        review.checkConfirmation(confirm);
        ApiCaller caller = ApiCaller.of(request);
        return boundary.staffWrite(caller, () -> review.confirm(id, confirm, key, body.bytes(), caller));
    }

    @PostMapping("/{donationId}/reject")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION, body = Body.JSON)
    Views.Detail reject(@PathVariable String donationId, HttpServletRequest request) {
        String id = id(donationId);
        JsonRequest body = JsonRequest.read(request, json, Set.of("reason", "note", "notifyDonor"));
        String reason = body.oneOf("reason", Set.of("not_received", "duplicate", "other"));
        String note = body.text("note", 1, 500, reason.equals("other"), true);
        // Absent means true: the donor is told, unless the super administrator says not to (contract/email.md 6.2).
        boolean notifyDonor = body.bool("notifyDonor", true);
        ApiCaller caller = ApiCaller.of(request);
        return boundary.staffWrite(caller, () -> review.reject(id, new ReviewService.Reject(reason, note, notifyDonor), caller));
    }

    @PostMapping("/{donationId}/reopen")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION)
    Views.Detail reopen(@PathVariable String donationId, HttpServletRequest request) {
        String id = id(donationId);
        JsonRequest.requireEmpty(request);
        ApiCaller caller = ApiCaller.of(request);
        return boundary.staffWrite(caller, () -> review.reopen(id, caller));
    }

    /** A record that was wrong: no money moved. Its required fields are not those of a refund (8.1). */
    @PostMapping("/{donationId}/reversals")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION, body = Body.JSON)
    Views.Detail reverse(@PathVariable String donationId, HttpServletRequest request) {
        String id = id(donationId);
        String key = JsonRequest.idempotencyKey(request);
        JsonRequest body = JsonRequest.read(request, json, Set.of("amount", "reason", "note"));
        ReviewService.Reversal reversal = new ReviewService.Reversal(
                body.amount("amount"),
                body.oneOf("reason", Set.of("duplicate_confirmation", "wrong_amount", "wrong_case", "not_received", "other")),
                body.text("note", 1, 500, true, true));
        ApiCaller caller = ApiCaller.of(request);
        return boundary.staffWrite(caller, () -> review.reverse(id, reversal, key, body.bytes(), caller));
    }

    /** Money that really went back to the donor. Its required fields are not those of a reversal (8.1). */
    @PostMapping("/{donationId}/refunds")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION, body = Body.JSON)
    Views.Detail refund(@PathVariable String donationId, HttpServletRequest request) {
        String id = id(donationId);
        String key = JsonRequest.idempotencyKey(request);
        JsonRequest body = JsonRequest.read(request, json, Set.of("amount", "refundedOn", "providerReference", "note"));
        ReviewService.Refund refund = new ReviewService.Refund(
                body.amount("amount"),
                body.date("refundedOn"),
                body.text("providerReference", 1, 64, false),
                body.text("note", 1, 500, true, true));
        // Still step 7, before the counters (contract/currencies.md 10): the day.
        review.checkRefund(refund);
        ApiCaller caller = ApiCaller.of(request);
        return boundary.staffWrite(caller, () -> review.refund(id, refund, key, body.bytes(), caller));
    }

    @PostMapping("/{donationId}/listing")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION, body = Body.JSON)
    Views.Detail restrictListing(@PathVariable String donationId, HttpServletRequest request) {
        String id = id(donationId);
        JsonRequest body = JsonRequest.read(request, json, Set.of("listing"));
        String listing = body.oneOf("listing", Set.of("anonymous", "hidden"));
        ApiCaller caller = ApiCaller.of(request);
        return boundary.staffWrite(caller, () -> review.restrictListing(id, listing, caller));
    }

    /** Removes the profile picture shown beside a gift (contract/donor-accounts.md 6.5, owner question 5b, approved). */
    @PostMapping("/{donationId}/picture/delete")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION, body = Body.JSON)
    ResponseEntity<Void> removePicture(@PathVariable String donationId, HttpServletRequest request) {
        String id = id(donationId);
        JsonRequest body = JsonRequest.read(request, json, Set.of("reason"));
        String reason = body.oneOf("reason", Set.of("offensive", "impersonation", "other"));
        ApiCaller caller = ApiCaller.of(request);
        String removed = boundary.staffWrite(caller, () -> review.removePicture(id, reason, caller));
        // The file goes once the removal has committed; if it cannot go now, the daily sweep removes it.
        pictures.removeFile(removed);
        return ResponseEntity.noContent().build();
    }

    private static String id(String donationId) {
        if (!JsonRequest.DONATION_ID.matcher(donationId).matches()) {
            throw ApiException.invalid("donationId", "invalid_format", "donationId has the wrong format");
        }
        return donationId;
    }
}
