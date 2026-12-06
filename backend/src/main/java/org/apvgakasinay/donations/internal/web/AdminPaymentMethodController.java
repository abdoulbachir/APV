package org.apvgakasinay.donations.internal.web;

import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.apvgakasinay.donations.internal.OperationBoundary;
import org.apvgakasinay.donations.internal.PaymentMethodAdministration.Attestation;
import org.apvgakasinay.donations.internal.PaymentMethodAdministration.Definition;
import org.apvgakasinay.donations.internal.PaymentMethodRepository.Localized;
import org.apvgakasinay.donations.internal.PaymentMethodRepository.RecipientField;
import org.apvgakasinay.donations.internal.PaymentMethodScreens;
import org.apvgakasinay.donations.internal.Views;
import org.apvgakasinay.identity.Reauthentication;
import org.apvgakasinay.shared.ApiCaller;
import org.apvgakasinay.shared.ApiException;
import org.apvgakasinay.shared.ApiOperation;
import org.apvgakasinay.shared.ApiOperation.Access;
import org.apvgakasinay.shared.ApiOperation.Body;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * The payment-method screens of contract/super-administration.md 3: two reads and seven changes.
 * Every one needs a fully signed-in session holding {@code payment_methods.manage}, checked at
 * step 6 before the path's identifier is looked at; every change also takes the per-address
 * counter of protected password operations at step 5, and is refused with 403
 * {@code email_unavailable} at step 6 when this server does not send email (5.4).
 *
 * <p>Each method does step 7, the path and the body, {@code reauth} included, then counts the
 * attempt against the account's staff budget (DL 12.2), the first check of step 8.
 */
@RestController
@RequestMapping("/api/admin")
class AdminPaymentMethodController {

    private static final String PERMISSION = "payment_methods.manage";
    private static final Set<String> CURRENCIES = Set.of("XOF", "USD", "EUR");
    private static final Set<String> BOTH = Set.of("en", "fr");

    private final PaymentMethodScreens screens;
    private final OperationBoundary boundary;
    private final JsonMapper json;

    AdminPaymentMethodController(PaymentMethodScreens screens, OperationBoundary boundary, JsonMapper json) {
        this.screens = screens;
        this.boundary = boundary;
        this.json = json;
    }

    @GetMapping("/payment-methods")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION)
    Views.AdminPaymentMethodList list(HttpServletRequest request) {
        ApiCaller caller = ApiCaller.of(request);
        return boundary.staffRead(caller, () -> screens.list(caller));
    }

    @GetMapping("/payment-methods/{methodId}")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION)
    Views.AdminPaymentMethod one(@PathVariable String methodId, HttpServletRequest request) {
        String id = methodId(methodId);
        ApiCaller caller = ApiCaller.of(request);
        return boundary.staffRead(caller, () -> screens.one(caller, id));
    }

    @PostMapping("/payment-methods")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION, limit = "protected", body = Body.JSON, needsEmail = true)
    ResponseEntity<Views.AdminPaymentMethod> create(HttpServletRequest request) {
        JsonRequest body = JsonRequest.read(request, json, Set.of("id", "labels", "currency", "reauth"));
        String id = body.matching("id", JsonRequest.METHOD_ID, true);
        Localized labels = names(body);
        String currency = body.oneOf("currency", CURRENCIES);
        Reauthentication.Secrets secrets = Reauthentication.secrets(body.raw("reauth"));
        ApiCaller caller = ApiCaller.of(request);
        return ResponseEntity.status(201).body(boundary.staffWrite(caller,
                () -> screens.create(caller, id, labels.en(), labels.fr(), currency, secrets)));
    }

    @PostMapping("/payment-methods/{methodId}")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION, limit = "protected", body = Body.JSON, needsEmail = true)
    Views.AdminPaymentMethod rename(@PathVariable String methodId, HttpServletRequest request) {
        String id = methodId(methodId);
        JsonRequest body = JsonRequest.read(request, json, Set.of("labels", "reauth"));
        Localized labels = names(body);
        Reauthentication.Secrets secrets = Reauthentication.secrets(body.raw("reauth"));
        ApiCaller caller = ApiCaller.of(request);
        return boundary.staffWrite(caller, () -> screens.rename(caller, id, labels.en(), labels.fr(), secrets));
    }

    /** Not under /payment-methods/: {@code order} is a valid method identifier (3.3). */
    @PostMapping("/payment-method-order")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION, limit = "protected", body = Body.JSON, needsEmail = true)
    Views.AdminPaymentMethodList order(HttpServletRequest request) {
        JsonRequest body = JsonRequest.read(request, json, Set.of("methodIds", "reauth"));
        List<String> ids = body.distinctMatching("methodIds", JsonRequest.METHOD_ID, 1, 100);
        Reauthentication.Secrets secrets = Reauthentication.secrets(body.raw("reauth"));
        ApiCaller caller = ApiCaller.of(request);
        return boundary.staffWrite(caller, () -> screens.order(caller, ids, secrets));
    }

    @PostMapping("/payment-methods/{methodId}/currency")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION, limit = "protected", body = Body.JSON, needsEmail = true)
    Views.AdminPaymentMethod currency(@PathVariable String methodId, HttpServletRequest request) {
        String id = methodId(methodId);
        JsonRequest body = JsonRequest.read(request, json, Set.of("currency", "reauth"));
        String currency = body.oneOf("currency", CURRENCIES);
        Reauthentication.Secrets secrets = Reauthentication.secrets(body.raw("reauth"));
        ApiCaller caller = ApiCaller.of(request);
        return boundary.staffWrite(caller, () -> screens.currency(caller, id, currency, secrets));
    }

    @PostMapping("/payment-methods/{methodId}/details")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION, limit = "protected", body = Body.JSON, needsEmail = true)
    ResponseEntity<Views.AdminPaymentMethod> publish(@PathVariable String methodId, HttpServletRequest request) {
        String id = methodId(methodId);
        JsonRequest body = JsonRequest.read(request, json, Set.of("replaces", "instructions", "recipient", "reauth"));
        if (!body.present("replaces")) {
            throw ApiException.invalid("replaces", "required", "replaces is required: the current version's detailsId, or null");
        }
        String replaces = body.matching("replaces", JsonRequest.DETAILS_ID, false);
        JsonRequest instructions = body.object("instructions", BOTH, true);
        Localized text = new Localized(instructions.text("en", 1, 2000, true, true), instructions.text("fr", 1, 2000, true, true));
        List<RecipientField> recipient = new ArrayList<>();
        for (JsonRequest field : body.objects("recipient", Set.of("labels", "value", "format"), 1, 6)) {
            JsonRequest labels = field.object("labels", BOTH, true);
            // The name rule (site-administration.md 6.1, owner answer B3).
            Localized label = new Localized(labels.name("en", 1, 60, true), labels.name("fr", 1, 60, true));
            String value = field.name("value", 1, 200, true);
            String format = field.oneOf("format", Set.of("text", "link"));
            if (format.equals("link")) {
                link(field, value);
            }
            recipient.add(new RecipientField(label, value, format));
        }
        Reauthentication.Secrets secrets = Reauthentication.secrets(body.raw("reauth"));
        Definition definition = new Definition(text, recipient);
        ApiCaller caller = ApiCaller.of(request);
        return ResponseEntity.status(201).body(boundary.staffWrite(caller, () -> screens.publish(caller, id, replaces, definition, secrets)));
    }

    @PostMapping("/payment-methods/{methodId}/activate")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION, limit = "protected", body = Body.JSON, needsEmail = true)
    Views.AdminPaymentMethod activate(@PathVariable String methodId, HttpServletRequest request) {
        String id = methodId(methodId);
        JsonRequest body = JsonRequest.read(request, json, Set.of("attestation", "reauth"));
        Attestation attestation = attestation(body);
        Reauthentication.Secrets secrets = Reauthentication.secrets(body.raw("reauth"));
        ApiCaller caller = ApiCaller.of(request);
        return boundary.staffWrite(caller, () -> screens.activate(caller, id, attestation, secrets));
    }

    @PostMapping("/payment-methods/{methodId}/deactivate")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION, limit = "protected", body = Body.JSON, needsEmail = true)
    Views.AdminPaymentMethod deactivate(@PathVariable String methodId, HttpServletRequest request) {
        String id = methodId(methodId);
        JsonRequest body = JsonRequest.read(request, json, Set.of("reauth"));
        Reauthentication.Secrets secrets = Reauthentication.secrets(body.raw("reauth"));
        ApiCaller caller = ApiCaller.of(request);
        return boundary.staffWrite(caller, () -> screens.deactivate(caller, id, secrets));
    }

    // ------------------------------------------------------------------ step 7

    private static String methodId(String value) {
        if (value.length() > 64 || !JsonRequest.METHOD_ID.matcher(value).matches()) {
            throw ApiException.invalid("methodId", "invalid_format", "methodId has the wrong format");
        }
        return value;
    }

    /**
     * A method's names (3.2): 1 to 40 characters each, no white space at either end, no control
     * character, and from 0.13.0 the name rule (site-administration.md 6.1).
     */
    private static Localized names(JsonRequest body) {
        JsonRequest labels = body.object("labels", BOTH, true);
        return new Localized(labels.name("en", 1, 40, true), labels.name("fr", 1, 40, true));
    }

    /** A link value is an https address without a user name or a password (DL 2.1). */
    private static void link(JsonRequest field, String value) {
        URI uri;
        try {
            uri = new URI(value);
        } catch (java.net.URISyntaxException invalid) {
            uri = null;
        }
        if (uri == null || !"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getHost().isBlank() || uri.getRawUserInfo() != null) {
            throw ApiException.invalid(field.fieldName("value"), "invalid_format", "a link is an https address without a user name or a password");
        }
    }

    /**
     * The attestation (3.6): required outside dev and test; its form; a date not after today in
     * the organization's time zone. Null when left out where it may be.
     */
    private Attestation attestation(JsonRequest body) {
        JsonRequest given = body.object("attestation", Set.of("checkedBy", "checkedOn", "notes"), screens.attestationRequired());
        if (given == null) {
            return null;
        }
        String checkedBy = given.text("checkedBy", 1, 120, true);
        LocalDate checkedOn = given.date("checkedOn");
        String notes = given.text("notes", 1, 1000, true, true);
        if (checkedOn.isAfter(screens.today())) {
            throw ApiException.invalid("attestation.checkedOn", "out_of_range", "attestation.checkedOn cannot be after today in the organization's time zone");
        }
        return new Attestation(checkedBy, checkedOn, notes);
    }
}
