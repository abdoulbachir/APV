package org.apvgakasinay.donations.internal.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import java.util.regex.Pattern;
import org.apvgakasinay.donations.internal.MoneyService;
import org.apvgakasinay.donations.internal.MoneyViews;
import org.apvgakasinay.donations.internal.OperationBoundary;
import org.apvgakasinay.donations.internal.ProofService;
import org.apvgakasinay.shared.ApiCaller;
import org.apvgakasinay.shared.ApiException;
import org.apvgakasinay.shared.ApiOperation;
import org.apvgakasinay.shared.ApiOperation.Access;
import org.apvgakasinay.shared.ApiOperation.Body;
import org.apvgakasinay.shared.ErrorWriter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * The eight money administration operations (contract/money-out.md; openapi.yaml, Money
 * administration). Each declares one permission, checked at step 6 with a fully signed-in
 * session before anything here runs (MO 11). Each method does step 7: the path parameters, the
 * headers of the operation and the body, a date in the future included, all before the account's
 * counters of step 8. A malformed code or identifier is a known path with a bad parameter: 400, not
 * 404.
 */
@RestController
@RequestMapping("/api/admin")
class MoneyController {

    private static final String RECORD = "disbursements.record";
    private static final String CORRECT = "disbursements.correct";
    private static final String TRANSFER = "funds.transfer";

    static final Pattern MONEY_CASE_CODE = Pattern.compile("^(HELP-[0-9]{3,6}|FUND)$");
    private static final Pattern ENTRY_ID = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");
    private static final Set<String> METHODS = Set.of("cash", "mobile_money", "bank_transfer", "in_kind", "other");
    private static final Set<String> CORRECTION_REASONS = Set.of("recorded_in_error", "wrong_amount", "wrong_case", "money_returned", "other");

    private final MoneyService money;
    private final ProofService proofs;
    private final OperationBoundary boundary;
    private final JsonMapper json;

    MoneyController(MoneyService money, ProofService proofs, OperationBoundary boundary, JsonMapper json) {
        this.money = money;
        this.proofs = proofs;
        this.boundary = boundary;
        this.json = json;
    }

    // ------------------------------------------------------------------ a case's money (MO 6)

    @GetMapping("/cases/{code}/money")
    @ApiOperation(access = Access.SIGNED_IN, permission = RECORD)
    MoneyViews.CaseMoney caseMoney(@PathVariable String code, HttpServletRequest request) {
        String c = code(code);
        ApiCaller caller = ApiCaller.of(request);
        return boundary.staffRead(caller, () -> money.caseMoney(c, caller));
    }

    // ------------------------------------------------------------------ disbursements (MO 3.1, 3.3)

    @PostMapping("/cases/{code}/disbursements")
    @ApiOperation(access = Access.SIGNED_IN, permission = RECORD, body = Body.JSON)
    ResponseEntity<MoneyViews.StaffDisbursement> recordDisbursement(@PathVariable String code, HttpServletRequest request) {
        String c = code(code);
        String key = JsonRequest.idempotencyKey(request);
        JsonRequest body = JsonRequest.read(request, json, Set.of("amount", "deliveredOn", "method", "note"));
        // Who recorded it and when are the server's: neither can be sent (MO 3.1).
        MoneyService.Disbursing disbursing = new MoneyService.Disbursing(body.amount("amount"), body.date("deliveredOn"),
                body.oneOf("method", METHODS), body.caseText("note", 1, 500, true, true));
        // Still step 7, before the counters (MO 11): a day in the future uses up no write.
        money.dayNotInTheFuture(disbursing.deliveredOn(), "deliveredOn");
        ApiCaller caller = ApiCaller.of(request);
        return ResponseEntity.status(201).body(boundary.staffWrite(caller, () -> money.recordDisbursement(c, disbursing, key, body.bytes(), caller)));
    }

    @PostMapping("/disbursements/{entryId}/reversals")
    @ApiOperation(access = Access.SIGNED_IN, permission = CORRECT, body = Body.JSON)
    MoneyViews.StaffDisbursement correctDisbursement(@PathVariable String entryId, HttpServletRequest request) {
        String id = id("entryId", entryId);
        String key = JsonRequest.idempotencyKey(request);
        JsonRequest body = JsonRequest.read(request, json, Set.of("amount", "reason", "note"));
        MoneyService.Correcting correcting = new MoneyService.Correcting(body.amount("amount"), body.oneOf("reason", CORRECTION_REASONS),
                body.caseText("note", 1, 500, false, true));
        ApiCaller caller = ApiCaller.of(request);
        return boundary.staffWrite(caller, () -> money.correctDisbursement(id, correcting, key, body.bytes(), caller));
    }

    // ------------------------------------------------------------------ proof (MO 3.2)

    /** The stored proof, with the headers that keep a browser from treating it as anything but a picture (DL 4.4). */
    @GetMapping("/disbursements/{entryId}/proof")
    @ApiOperation(access = Access.SIGNED_IN, permission = RECORD)
    ResponseEntity<byte[]> proof(@PathVariable String entryId, HttpServletRequest request) {
        String id = id("entryId", entryId);
        ApiCaller caller = ApiCaller.of(request);
        // Answered only once the read is in the audit log, which is written when the read's transaction has ended.
        MoneyViews.ProofFile file = boundary.staffRead(caller, () -> money.proof(id, caller));
        return ResponseEntity.ok()
                .contentType(file.format().equals("jpeg") ? MediaType.IMAGE_JPEG : MediaType.IMAGE_PNG)
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + file.fileName() + "\"")
                .header("Content-Security-Policy", "default-src 'none'; sandbox")
                .header("X-Content-Type-Options", "nosniff")
                .header("Cross-Origin-Resource-Policy", "same-origin")
                .body(file.bytes());
    }

    @PostMapping("/disbursements/{entryId}/proof")
    @ApiOperation(access = Access.SIGNED_IN, permission = RECORD, body = Body.IMAGE)
    MoneyViews.StaffDisbursement uploadProof(@PathVariable String entryId, HttpServletRequest request, HttpServletResponse response) throws IOException {
        String id = id("entryId", entryId);
        ApiCaller caller = ApiCaller.of(request);
        try {
            // The body is handed over unread: it is read only once the disbursement and its case are known to allow it.
            return boundary.staffWrite(caller, () -> {
                try {
                    return proofs.upload(id, request.getInputStream(), caller);
                } catch (IOException unreadable) {
                    throw new java.io.UncheckedIOException(unreadable);
                }
            });
        } catch (ApiException refused) {
            if (refused.status() != HttpStatus.PAYLOAD_TOO_LARGE) {
                throw refused;
            }
            // More bytes arrived than a picture may have. The answer is sent now, before the server
            // gives up on the rest of the body: left in its buffer, it would never reach the client.
            ErrorWriter.write(request, response, 413, refused.code(), refused.getMessage());
            response.flushBuffer();
            return null;
        } catch (java.io.UncheckedIOException unreadable) {
            throw unreadable.getCause();
        }
    }

    @PostMapping("/disbursements/{entryId}/proof/delete")
    @ApiOperation(access = Access.SIGNED_IN, permission = RECORD)
    MoneyViews.StaffDisbursement deleteProof(@PathVariable String entryId, HttpServletRequest request) {
        String id = id("entryId", entryId);
        JsonRequest.requireEmpty(request);
        ApiCaller caller = ApiCaller.of(request);
        return boundary.staffWrite(caller, () -> money.deleteProof(id, caller));
    }

    // ------------------------------------------------------------------ transfers (MO 5)

    @PostMapping("/transfers")
    @ApiOperation(access = Access.SIGNED_IN, permission = TRANSFER, body = Body.JSON)
    ResponseEntity<MoneyViews.StaffTransfer> recordTransfer(HttpServletRequest request) {
        String key = JsonRequest.idempotencyKey(request);
        JsonRequest body = JsonRequest.read(request, json, Set.of("fromCode", "toCode", "amount", "transferredOn", "reason"));
        String from = body.matching("fromCode", MONEY_CASE_CODE, true);
        String to = body.matching("toCode", MONEY_CASE_CODE, true);
        if (from.equals(to)) {
            throw ApiException.invalid("toCode", "invalid_value", "toCode must differ from fromCode");
        }
        long amount = body.amount("amount");
        java.time.LocalDate transferredOn = body.date("transferredOn");
        String[] reason = reason(body);
        MoneyService.Transferring transferring = new MoneyService.Transferring(from, to, amount, transferredOn, reason[0], reason[1]);
        // Still step 7, before the counters (MO 11): a day in the future uses up no write.
        money.dayNotInTheFuture(transferredOn, "transferredOn");
        ApiCaller caller = ApiCaller.of(request);
        return ResponseEntity.status(201).body(boundary.staffWrite(caller, () -> money.recordTransfer(transferring, key, body.bytes(), caller)));
    }

    @PostMapping("/transfers/{transferId}/reversals")
    @ApiOperation(access = Access.SIGNED_IN, permission = TRANSFER, body = Body.JSON)
    MoneyViews.StaffTransfer undoTransfer(@PathVariable String transferId, HttpServletRequest request) {
        String id = id("transferId", transferId);
        String key = JsonRequest.idempotencyKey(request);
        JsonRequest body = JsonRequest.read(request, json, Set.of("amount", "reason"));
        long amount = body.amount("amount");
        String[] reason = reason(body);
        MoneyService.Undoing undoing = new MoneyService.Undoing(amount, reason[0], reason[1]);
        ApiCaller caller = ApiCaller.of(request);
        return boundary.staffWrite(caller, () -> money.undoTransfer(id, undoing, key, body.bytes(), caller));
    }

    /** A public reason (MO 5, 8): both languages sent, at least one of them a text of 10 to 300 characters, one paragraph. */
    private static String[] reason(JsonRequest body) {
        JsonRequest reason = body.object("reason", Set.of("en", "fr"), true);
        String en = reason.caseText("en", 10, 300, true, false);
        String fr = reason.caseText("fr", 10, 300, true, false);
        if (en == null && fr == null) {
            throw ApiException.invalid("reason", "required", "reason is required in at least one language");
        }
        return new String[] {en, fr};
    }

    private static String code(String value) {
        if (value == null || value.length() > 16 || !MONEY_CASE_CODE.matcher(value).matches()) {
            throw ApiException.invalid("code", "invalid_format", "code has the wrong format");
        }
        return value;
    }

    private static String id(String name, String value) {
        if (value == null || value.length() > 64 || !ENTRY_ID.matcher(value).matches()) {
            throw ApiException.invalid(name, "invalid_format", name + " has the wrong format");
        }
        return value;
    }
}
