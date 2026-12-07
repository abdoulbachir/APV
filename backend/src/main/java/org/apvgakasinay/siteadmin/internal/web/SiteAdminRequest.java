package org.apvgakasinay.siteadmin.internal.web;

import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.apvgakasinay.shared.ApiException;
import org.apvgakasinay.shared.ApiOperation;
import org.apvgakasinay.shared.EmailAddresses;
import org.apvgakasinay.shared.JsonBodies;
import org.apvgakasinay.shared.TextRules;
import tools.jackson.databind.json.JsonMapper;

/**
 * Step 7 of a site administration operation: its path parameter and its body, as
 * contract/site-administration.md and the OpenAPI schemas of 0.13.0 define them. A body is a JSON
 * object, closed at every level: a property that is not in the schema is refused with
 * {@code unknown_field}, never ignored ({@code reauth} included: no operation here asks for the
 * re-check, C1). Nothing is repaired.
 */
final class SiteAdminRequest {

    static final Pattern CATEGORY_ID = Pattern.compile("^[a-z][a-z0-9-]{1,31}$");
    static final Pattern MESSAGE_ID = Pattern.compile("^cmsg_[A-Za-z0-9]{22}$");
    static final Pattern EVENT_ID = Pattern.compile("^[1-9][0-9]{0,17}$");
    static final Set<String> BOTH = Set.of("en", "fr");
    static final Pattern DAY = Pattern.compile("^[0-9]{4}-(0[1-9]|1[0-2])-(0[1-9]|[12][0-9]|3[01])$");
    static final Pattern AUDIT_CURSOR = Pattern.compile("^[A-Za-z0-9._-]{1,256}$");

    private final String prefix;
    private final Map<String, Object> values;

    private SiteAdminRequest(String prefix, Map<String, Object> values) {
        this.prefix = prefix;
        this.values = values;
    }

    @SuppressWarnings("unchecked")
    static SiteAdminRequest read(HttpServletRequest request, JsonMapper json, Set<String> allowed) {
        // The pipeline read the body once, at step 3, and handed its bytes over.
        byte[] bytes = request.getAttribute(ApiOperation.BODY_ATTRIBUTE) instanceof byte[] cached ? cached : new byte[0];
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
        closed("", parsed, allowed);
        return new SiteAdminRequest("", parsed);
    }

    private static void closed(String prefix, Map<String, Object> object, Set<String> allowed) {
        for (String name : object.keySet()) {
            if (!allowed.contains(name)) {
                throw ApiException.invalid(name.length() > 64 ? "body" : prefix + name, "unknown_field", "Unknown property");
            }
        }
    }

    /** For an operation that defines no body: anything sent is refused (I&S 9.3). */
    static void requireEmpty(HttpServletRequest request) {
        if (request.getContentLengthLong() > 0) {
            throw ApiException.invalid("body", "invalid_value", "This operation takes no request body");
        }
    }

    // ------------------------------------------------------------------ path parameters

    /** A category identifier in the path: well formed, or 400 naming the parameter. */
    static String categoryId(String value) {
        if (value.length() > 64 || !CATEGORY_ID.matcher(value).matches()) {
            throw ApiException.invalid("categoryId", "invalid_format", "categoryId has the wrong format");
        }
        return value;
    }

    static String messageId(String value) {
        if (value.length() > 64 || !MESSAGE_ID.matcher(value).matches()) {
            throw ApiException.invalid("messageId", "invalid_format", "messageId has the wrong format");
        }
        return value;
    }

    static long eventId(String value) {
        if (value.length() > 64 || !EVENT_ID.matcher(value).matches()) {
            throw ApiException.invalid("eventId", "invalid_format", "eventId is a positive whole number");
        }
        return Long.parseLong(value);
    }

    // ------------------------------------------------------------------ properties

    String field(String name) {
        return prefix + name;
    }

    boolean present(String name) {
        return values.get(name) != null;
    }

    Object raw(String name) {
        return values.get(name);
    }

    /** A category identifier in the body (CategoryId): 2 to 32 lower-case letters, digits or hyphens, starting with a letter. */
    String categoryIdProperty(String name) {
        String field = prefix + name;
        Object value = values.get(name);
        if (value == null) {
            throw ApiException.invalid(field, "required", field + " is required");
        }
        if (!(value instanceof String text)) {
            throw ApiException.invalid(field, "invalid_type", field + " must be text");
        }
        if (text.length() < 2) {
            throw ApiException.invalid(field, "too_short", field + " has 2 to 32 characters");
        }
        if (text.length() > 32) {
            throw ApiException.invalid(field, "too_long", field + " has 2 to 32 characters");
        }
        if (!CATEGORY_ID.matcher(text).matches()) {
            throw ApiException.invalid(field, "invalid_format", field + " is lower-case letters, digits or hyphens, starting with a letter");
        }
        return text;
    }

    /** A nested object of both languages, closed like the body. */
    @SuppressWarnings("unchecked")
    SiteAdminRequest both(String name) {
        String field = prefix + name;
        Object value = values.get(name);
        if (value == null) {
            throw ApiException.invalid(field, "required", field + " is required");
        }
        if (!(value instanceof Map<?, ?> object)) {
            throw ApiException.invalid(field, "invalid_type", field + " must be an object");
        }
        closed(field + ".", (Map<String, Object>) object, BOTH);
        return new SiteAdminRequest(field + ".", (Map<String, Object>) object);
    }

    /**
     * A name under the name rule (site-administration.md 6.1): Unicode NFC, no white space at
     * either end, no control character, U+2028 or U+2029, no character that changes the direction
     * of text or shows as nothing, never a payment card number (refused first, never echoed).
     */
    String name(String name, int min, int max) {
        return TextRules.name(prefix + name, values.get(name), min, max);
    }

    /** The list of every category, in the order wanted (CategoryOrderRequest): 1 to 100 identifiers, none twice. */
    List<String> categoryIds(String name) {
        String field = prefix + name;
        Object value = values.get(name);
        if (value == null) {
            throw ApiException.invalid(field, "required", field + " is required");
        }
        if (!(value instanceof List<?> list)) {
            throw ApiException.invalid(field, "invalid_type", field + " must be a list");
        }
        if (list.isEmpty()) {
            throw ApiException.invalid(field, "too_short", field + " names every category");
        }
        if (list.size() > 100) {
            throw ApiException.invalid(field, "too_long", field + " has at most 100 categories");
        }
        List<String> ids = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof String id) || id.length() > 64 || !CATEGORY_ID.matcher(id).matches()) {
                throw ApiException.invalid(field, "invalid_format", field + " holds category identifiers only");
            }
            ids.add(id);
        }
        if (new HashSet<>(ids).size() != ids.size()) {
            throw ApiException.invalid(field, "invalid_value", field + " names a category twice");
        }
        return ids;
    }

    /**
     * An email address (EmailAddress): 6 to 254 code points and the address rule ({@link
     * EmailAddresses#refusal}); null when absent and {@code optional}. Empty is {@code required}
     * where the address is required and {@code too_short} where it is optional (I&S 2.1, 0.13.2).
     */
    String email(String name, boolean optional) {
        String field = prefix + name;
        Object value = values.get(name);
        if (value == null) {
            if (optional) {
                return null;
            }
            throw ApiException.invalid(field, "required", field + " is required");
        }
        if (!(value instanceof String text)) {
            throw ApiException.invalid(field, "invalid_type", field + " must be text");
        }
        if (text.isEmpty() && !optional) {
            throw ApiException.invalid(field, "required", field + " is required");
        }
        Optional<EmailAddresses.Refusal> refusal = EmailAddresses.refusal(text);
        if (refusal.isPresent()) {
            throw ApiException.invalid(field, refusal.get().code(), field + switch (refusal.get()) {
                case TOO_SHORT -> " is too short";
                case TOO_LONG -> " is too long";
                case INVALID_FORMAT -> " is not an email address this site accepts";
            });
        }
        return text;
    }

    /** A calendar day (AuditDay), or null when absent. */
    java.time.LocalDate day(String name) {
        String field = prefix + name;
        String text = optionalText(name);
        if (text == null) {
            return null;
        }
        if (!DAY.matcher(text).matches()) {
            throw ApiException.invalid(field, "invalid_format", field + " is a day written YYYY-MM-DD");
        }
        try {
            return java.time.LocalDate.parse(text);
        } catch (java.time.format.DateTimeParseException notADay) {
            throw ApiException.invalid(field, "invalid_format", field + " is not a day of the calendar");
        }
    }

    /** A boolean property, required. */
    boolean bool(String name) {
        String field = prefix + name;
        Object value = values.get(name);
        if (value == null) {
            throw ApiException.invalid(field, "required", field + " is required");
        }
        if (!(value instanceof Boolean yes)) {
            throw ApiException.invalid(field, "invalid_type", field + " must be true or false");
        }
        return yes;
    }

    /** An optional text property; null when absent or null. */
    String optionalText(String name) {
        String field = prefix + name;
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof String text)) {
            throw ApiException.invalid(field, "invalid_type", field + " must be text");
        }
        return text;
    }

    /** A required text property, unchecked beyond its type: the caller applies its rule. */
    String requiredText(String name) {
        String field = prefix + name;
        Object value = values.get(name);
        if (value == null) {
            throw ApiException.invalid(field, "required", field + " is required");
        }
        if (!(value instanceof String text)) {
            throw ApiException.invalid(field, "invalid_type", field + " must be text");
        }
        return text;
    }

    /** One of the values given, or 400 {@code invalid_value}; null when absent and {@code optional}. */
    String oneOf(String name, Set<String> allowed, boolean optional) {
        String field = prefix + name;
        Object value = values.get(name);
        if (value == null) {
            if (optional) {
                return null;
            }
            throw ApiException.invalid(field, "required", field + " is required");
        }
        if (!(value instanceof String text)) {
            throw ApiException.invalid(field, "invalid_type", field + " must be text");
        }
        if (!allowed.contains(text)) {
            throw ApiException.invalid(field, "invalid_value", field + " is not one of the values allowed");
        }
        return text;
    }
}
