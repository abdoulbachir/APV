package org.apvgakasinay.identity.internal.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import org.apvgakasinay.identity.OwnDataBudget;
import org.apvgakasinay.identity.internal.PictureService;
import org.apvgakasinay.shared.ApiCaller;
import org.apvgakasinay.shared.ApiException;
import org.apvgakasinay.shared.ApiOperation;
import org.apvgakasinay.shared.ApiOperation.Access;
import org.apvgakasinay.shared.ApiOperation.Body;
import org.apvgakasinay.shared.ErrorWriter;
import org.apvgakasinay.shared.TextRules;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * The five operations of the signed-in person's profile picture (contract/donor-accounts.md 6).
 * They run through the order of checks of I&S 4.3 as the other modules' operations do: the
 * pipeline does steps 1 to 6 from the {@link ApiOperation} declaration, permission included; here
 * are step 7, the body, and step 8, the per-account counters and the operation.
 */
@RestController
@RequestMapping("/api/me/picture")
class PictureController {

    private static final String PERMISSION = "account.picture";
    private static final Set<String> SETTINGS = Set.of("shown", "description");
    private static final Set<String> DESCRIPTION = Set.of("text", "language");

    private final PictureService pictures;
    private final OwnDataBudget budget;
    private final JsonMapper json;

    PictureController(PictureService pictures, OwnDataBudget budget, JsonMapper json) {
        this.pictures = pictures;
        this.budget = budget;
        this.json = json;
    }

    @GetMapping
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION)
    PictureService.View get(HttpServletRequest request) {
        ApiCaller caller = ApiCaller.of(request);
        budget.read(caller);
        return pictures.get(caller);
    }

    @GetMapping("/file")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION)
    ResponseEntity<byte[]> file(HttpServletRequest request) {
        ApiCaller caller = ApiCaller.of(request);
        budget.read(caller);
        PictureService.Stored stored = pictures.file(caller);
        return ResponseEntity.ok()
                .contentType(stored.format().equals("jpeg") ? MediaType.IMAGE_JPEG : MediaType.IMAGE_PNG)
                .header("Content-Disposition", "inline")
                .header("Content-Security-Policy", "default-src 'none'; sandbox")
                .body(stored.bytes());
    }

    @PostMapping
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION, body = Body.IMAGE)
    ResponseEntity<PictureService.View> upload(HttpServletRequest request, HttpServletResponse response) throws IOException {
        ApiCaller caller = ApiCaller.of(request);
        budget.upload(caller);
        try {
            return ResponseEntity.ok(pictures.upload(request.getInputStream(), caller));
        } catch (ApiException refused) {
            if (refused.status() != HttpStatus.PAYLOAD_TOO_LARGE) {
                throw refused;
            }
            // More bytes arrived than a picture may have. The answer is sent now, before the server
            // gives up on the rest of the body: left in its buffer, it would never reach the client.
            ErrorWriter.write(request, response, 413, refused.code(), refused.getMessage());
            response.flushBuffer();
            return null;
        }
    }

    @PostMapping("/settings")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION, body = Body.JSON)
    PictureService.View settings(HttpServletRequest request) {
        JsonBody body = JsonBody.read(request, json, SETTINGS);
        boolean shown = body.bool("shown", null);
        if (!body.present("description")) {
            throw ApiException.invalid("description", "required", "description is required");
        }
        PictureService.Description description = description(body.raw("description"));
        if (shown && description == null) {
            // The consent to show a picture needs its description (6.2).
            throw ApiException.invalid("description", "required", "A picture that is shown needs a description");
        }
        ApiCaller caller = ApiCaller.of(request);
        budget.write(caller);
        return pictures.settings(shown, description, caller);
    }

    @PostMapping("/delete")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION)
    ResponseEntity<Void> delete(HttpServletRequest request) {
        JsonBody.requireEmpty(request);
        ApiCaller caller = ApiCaller.of(request);
        budget.write(caller);
        pictures.delete(caller);
        return ResponseEntity.noContent().build();
    }

    /** {@code description}: null, or an object of exactly {@code text} and {@code language}. */
    @SuppressWarnings("unchecked")
    private static PictureService.Description description(Object value) {
        if (value == null) {
            return null;
        }
        if (!(value instanceof Map<?, ?> object)) {
            throw ApiException.invalid("description", "invalid_type", "description must be an object or null");
        }
        for (Object name : object.keySet()) {
            if (!DESCRIPTION.contains(name)) {
                String field = String.valueOf(name);
                throw ApiException.invalid(field.length() > 64 ? "description" : "description." + field, "unknown_field", "Unknown property");
            }
        }
        Map<String, Object> fields = (Map<String, Object>) object;
        String text = TextRules.name("description.text", fields.get("text"), 2, 160);
        Object language = fields.get("language");
        if (language == null) {
            throw ApiException.invalid("description.language", "required", "description.language is required");
        }
        if (!(language instanceof String code)) {
            throw ApiException.invalid("description.language", "invalid_type", "description.language must be text");
        }
        if (!code.equals("en") && !code.equals("fr")) {
            throw ApiException.invalid("description.language", "invalid_value", "description.language must be en or fr");
        }
        return new PictureService.Description(text, code);
    }
}
