package org.apvgakasinay.identity.internal.web;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.apvgakasinay.shared.ApiException;
import org.apvgakasinay.shared.EmailAddresses;
import org.apvgakasinay.shared.JsonBodies;
import org.apvgakasinay.shared.TextRules;
import tools.jackson.databind.json.JsonMapper;

/**
 * A request body as the contract defines it: a JSON object, closed. A property that is not in
 * the schema is refused, never ignored, which is what stops a request from smuggling in a
 * role or a permission.
 */
final class JsonBody {

    static final Pattern TOTP_CODE = Pattern.compile("^[0-9]{6}$");
    static final Pattern RECOVERY_CODE = Pattern.compile("^[A-Z2-7]{4}(-?[A-Z2-7]{4}){3}$");

    private final Map<String, Object> values;

    private JsonBody(Map<String, Object> values) {
        this.values = values;
    }

    @SuppressWarnings("unchecked")
    static JsonBody read(HttpServletRequest request, JsonMapper json, Set<String> allowed) {
        // Later filters wrap the request again, so the bytes are handed over as a request attribute.
        byte[] bytes = request.getAttribute(BeforeCsrfFilter.BODY) instanceof byte[] cached ? cached : new byte[0];
        Map<String, Object> parsed;
        try {
            // A key named twice is refused here, naming it (shared/JsonBodies).
            Object value = JsonBodies.read(json, bytes);
            if (!(value instanceof Map<?, ?> object)) {
                throw new IllegalArgumentException();
            }
            parsed = (Map<String, Object>) object;
        } catch (ApiException keyNamedTwice) {
            throw keyNamedTwice;
        } catch (RuntimeException notAnObject) {
            throw ApiException.invalid("body", "invalid_type", "The request body must be a JSON object");
        }
        for (String name : parsed.keySet()) {
            if (!allowed.contains(name)) {
                throw ApiException.invalid(name.length() > 64 ? "body" : name, "unknown_field", "Unknown property");
            }
        }
        return new JsonBody(parsed);
    }

    /** For an operation that defines no body: anything sent is refused. */
    static void requireEmpty(HttpServletRequest request) {
        if (request.getContentLengthLong() > 0) {
            throw ApiException.invalid("body", "invalid_value", "This operation takes no request body");
        }
    }

    boolean has(String name) {
        return values.get(name) != null;
    }

    /** A required text property, with its length counted in Unicode code points. */
    String text(String name, int min, int max) {
        Object value = values.get(name);
        if (value == null) {
            throw ApiException.invalid(name, "required", name + " is required");
        }
        if (!(value instanceof String text)) {
            throw ApiException.invalid(name, "invalid_type", name + " must be text");
        }
        int length = text.codePointCount(0, text.length());
        if (length < min) {
            throw ApiException.invalid(name, length == 0 ? "required" : "too_short", name + " is too short");
        }
        if (length > max) {
            throw ApiException.invalid(name, "too_long", name + " is too long");
        }
        return text;
    }

    /**
     * A display name or an identity check (contract 0.12.1: identity-and-security.md 2.1,
     * super-administration.md 4.7): {@link #text}, then {@link TextRules#plainLine}. A value that
     * breaks the rule is 400 {@code invalid_format} on the field, never repaired.
     */
    String plainLine(String name, int min, int max) {
        String text = text(name, min, max);
        if (!TextRules.plainLine(text)) {
            throw ApiException.invalid(name, "invalid_format", name + " has white space at either end, a control character, or a character "
                    + "that changes the direction of text or shows as nothing");
        }
        return text;
    }

    String matching(String name, int min, int max, Pattern pattern) {
        String text = text(name, min, max);
        if (!pattern.matcher(text).matches()) {
            throw ApiException.invalid(name, "invalid_format", name + " has the wrong format");
        }
        return text;
    }

    /**
     * An address (I&S 2.1): present and not empty ({@code required}), then {@link
     * EmailAddresses#refusal}: 6 to 254 code points ({@code too_short}, {@code too_long}), then the
     * address rule ({@code invalid_format}). The server does not trim: an address with surrounding
     * white space breaks the rule.
     */
    String email(String name) {
        String text = text(name, 1, Integer.MAX_VALUE);
        Optional<EmailAddresses.Refusal> refusal = EmailAddresses.refusal(text);
        if (refusal.isPresent()) {
            throw ApiException.invalid(name, refusal.get().code(), name + switch (refusal.get()) {
                case TOO_SHORT -> " is too short";
                case TOO_LONG -> " is too long";
                case INVALID_FORMAT -> " has the wrong format";
            });
        }
        return text;
    }

    /** A boolean property; absent is {@code fallback} when it is optional, refused with {@code required} when it is not. */
    boolean bool(String name, Boolean fallback) {
        Object value = values.get(name);
        if (value == null) {
            if (fallback == null) {
                throw ApiException.invalid(name, "required", name + " is required");
            }
            return fallback;
        }
        if (!(value instanceof Boolean bool)) {
            throw ApiException.invalid(name, "invalid_type", name + " must be true or false");
        }
        return bool;
    }

    /** The raw value of a property, for a reader that checks it itself; null when absent or null. */
    Object raw(String name) {
        return values.get(name);
    }

    /** True when the property is present in the body, even as null. */
    boolean present(String name) {
        return values.containsKey(name);
    }

    String oneOf(String name, Set<String> choices) {
        String text = text(name, 1, 64);
        if (!choices.contains(text)) {
            throw ApiException.invalid(name, "invalid_value", name + " is not an accepted value");
        }
        return text;
    }
}
