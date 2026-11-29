package org.apvgakasinay.team.internal.web;

import jakarta.servlet.http.HttpServletRequest;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.apvgakasinay.shared.ApiException;
import org.apvgakasinay.shared.JsonBodies;
import org.apvgakasinay.shared.ApiOperation;
import org.apvgakasinay.team.internal.TeamText;
import tools.jackson.databind.json.JsonMapper;

/**
 * Step 7 of a team operation: its path parameter, its headers and its body, as the contract
 * defines them. A body is a JSON object, closed at every level: a property that is not in the
 * schema is refused, never ignored, so a body cannot set a place, publish, attach a picture
 * address, name who attests or name an account (contract/team-members.md, 3.2 and 5.2).
 *
 * <p>Text follows one rule everywhere (1.3): Unicode NFC, no surrounding white space, no control
 * character (a line break and a tab included), no character that changes the direction of text
 * or hides it, no character that shows as nothing, and never a payment card number. Nothing is repaired: what is stored is what was
 * typed, or the request is refused with the field named as it is written in the body.
 */
final class TeamRequest {

    static final Pattern MEMBER_ID = Pattern.compile("^mem_[A-Za-z0-9]{22}$");
    static final String ATTESTATION_HEADER = "X-Photo-Consent-Attested";

    /** U+061C, U+200E, U+200F, U+202A to U+202E, U+2066 to U+2069. */
    private static final Set<Integer> DIRECTION = directionCharacters();

    /**
     * Characters that show as nothing and make one name look like another (owner decision of
     * 2026-11-29): U+200B, U+FEFF, U+00AD, U+2060 to U+2064, U+180E, U+034F, and the Hangul
     * fillers U+115F, U+1160, U+3164, U+FFA0, which count as letters. ZWNJ and ZWJ (U+200C,
     * U+200D) and the variation selectors stay allowed: names in Persian or Indic scripts and
     * emoji need them.
     */
    private static final Set<Integer> INVISIBLE = Set.of(0x200B, 0xFEFF, 0x00AD, 0x2060, 0x2061, 0x2062, 0x2063, 0x2064, 0x180E, 0x034F,
            0x115F, 0x1160, 0x3164, 0xFFA0);

    private final String prefix;
    private final Map<String, Object> values;

    private TeamRequest(String prefix, Map<String, Object> values) {
        this.prefix = prefix;
        this.values = values;
    }

    private static Set<Integer> directionCharacters() {
        Set<Integer> points = new HashSet<>(List.of(0x061C, 0x200E, 0x200F));
        for (int point = 0x202A; point <= 0x202E; point++) {
            points.add(point);
        }
        for (int point = 0x2066; point <= 0x2069; point++) {
            points.add(point);
        }
        return Collections.unmodifiableSet(points);
    }

    @SuppressWarnings("unchecked")
    static TeamRequest read(HttpServletRequest request, JsonMapper json, Set<String> allowed) {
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
        return new TeamRequest("", parsed);
    }

    private static void closed(String prefix, Map<String, Object> object, Set<String> allowed) {
        for (String name : object.keySet()) {
            if (!allowed.contains(name)) {
                throw ApiException.invalid(name.length() > 64 ? "body" : prefix + name, "unknown_field", "Unknown property");
            }
        }
    }

    /** For an operation that defines no body: anything sent is refused. */
    static void requireEmpty(HttpServletRequest request) {
        if (request.getContentLengthLong() > 0) {
            throw ApiException.invalid("body", "invalid_value", "This operation takes no request body");
        }
    }

    /** A member identifier in the path: well formed, or 400 naming the parameter. A known path with a bad parameter is never 404. */
    static String memberId(String value) {
        if (value == null || value.length() > 64 || !MEMBER_ID.matcher(value).matches()) {
            throw ApiException.invalid("memberId", "invalid_format", "memberId has the wrong format");
        }
        return value;
    }

    /**
     * The attestation header of an upload (5.4): absent, or present once with the value
     * {@code true}. Whether it is needed depends on the member, which is decided at step 8.
     */
    static boolean attested(HttpServletRequest request) {
        List<String> sent = Collections.list(request.getHeaders(ATTESTATION_HEADER));
        if (sent.isEmpty()) {
            return false;
        }
        if (sent.size() != 1 || !sent.get(0).equals("true")) {
            throw ApiException.invalid(ATTESTATION_HEADER, "invalid_value", ATTESTATION_HEADER + " has one value, true");
        }
        return true;
    }

    /** The whole text of a member (TeamMemberWriteRequest): the four properties, each required, the last two nullable. */
    static TeamText memberText(HttpServletRequest request, JsonMapper json) {
        TeamRequest body = read(request, json, Set.of("name", "title", "bio", "photoAlt"));
        String name = body.text("name", 2, 80);
        TeamRequest title = body.object("title", false);
        TeamRequest bio = body.object("bio", true);
        TeamRequest alt = body.object("photoAlt", true);
        return new TeamText(name, title.text("en", 2, 60), title.text("fr", 2, 60),
                bio == null ? null : bio.text("en", 2, 400), bio == null ? null : bio.text("fr", 2, 400),
                alt == null ? null : alt.text("en", 2, 160), alt == null ? null : alt.text("fr", 2, 160));
    }

    /** The attestation of a publication (TeamPublishRequest). Returns whether it covers the photo. */
    static boolean publication(HttpServletRequest request, JsonMapper json) {
        TeamRequest body = read(request, json, Set.of("consentAttested", "photoConsentAttested"));
        if (!body.bool("consentAttested")) {
            throw ApiException.invalid("consentAttested", "invalid_value", "consentAttested must be true: a member is published only with it");
        }
        return body.bool("photoConsentAttested");
    }

    /** The order of every member (TeamOrderRequest): 1 to 24 member identifiers, none twice. */
    static List<String> order(HttpServletRequest request, JsonMapper json) {
        TeamRequest body = read(request, json, Set.of("memberIds"));
        Object value = body.values.get("memberIds");
        if (value == null) {
            throw ApiException.invalid("memberIds", "required", "memberIds is required");
        }
        if (!(value instanceof List<?> list)) {
            throw ApiException.invalid("memberIds", "invalid_type", "memberIds must be a list");
        }
        if (list.isEmpty()) {
            throw ApiException.invalid("memberIds", "too_short", "memberIds names every member");
        }
        if (list.size() > 24) {
            throw ApiException.invalid("memberIds", "too_long", "memberIds has at most 24 members");
        }
        List<String> ids = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof String id) || id.length() > 64 || !MEMBER_ID.matcher(id).matches()) {
                throw ApiException.invalid("memberIds", "invalid_format", "memberIds holds member identifiers only");
            }
            ids.add(id);
        }
        if (new HashSet<>(ids).size() != ids.size()) {
            throw ApiException.invalid("memberIds", "invalid_value", "memberIds names a member twice");
        }
        return ids;
    }

    // ------------------------------------------------------------------ properties

    /** A nested object of both languages, closed like the body. Null when it is null and may be. */
    @SuppressWarnings("unchecked")
    private TeamRequest object(String name, boolean nullable) {
        String field = prefix + name;
        if (!values.containsKey(name) || (values.get(name) == null && !nullable)) {
            throw ApiException.invalid(field, "required", field + " is required");
        }
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof Map<?, ?> object)) {
            throw ApiException.invalid(field, "invalid_type", field + " must be an object");
        }
        closed(field + ".", (Map<String, Object>) object, Set.of("en", "fr"));
        return new TeamRequest(field + ".", (Map<String, Object>) object);
    }

    private boolean bool(String name) {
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

    /** A required text property, under the rule of 1.3. Its length is counted in Unicode code points. */
    private String text(String name, int min, int max) {
        String field = prefix + name;
        Object value = values.get(name);
        if (value == null) {
            throw ApiException.invalid(field, "required", field + " is required");
        }
        if (!(value instanceof String text)) {
            throw ApiException.invalid(field, "invalid_type", field + " must be text");
        }
        if (isCardNumber(text.strip())) {
            // Named, never echoed: the site never holds a card number.
            throw ApiException.invalid(field, "card_number", field + " looks like a payment card number, which this site never accepts");
        }
        int length = text.codePointCount(0, text.length());
        if (length == 0) {
            throw ApiException.invalid(field, "required", field + " is required");
        }
        if (!text.equals(text.strip()) || !Normalizer.isNormalized(text, Normalizer.Form.NFC) || refusedCharacter(text)) {
            throw ApiException.invalid(field, "invalid_format", field + " has surrounding white space, a control or direction character, or is not normalized");
        }
        if (length < min) {
            throw ApiException.invalid(field, "too_short", field + " is too short");
        }
        if (length > max) {
            throw ApiException.invalid(field, "too_long", field + " is too long");
        }
        return text;
    }

    private static boolean refusedCharacter(String text) {
        return text.codePoints().anyMatch(point -> {
            if (DIRECTION.contains(point) || INVISIBLE.contains(point)) {
                return true;
            }
            int type = Character.getType(point);
            return type == Character.CONTROL || type == Character.LINE_SEPARATOR || type == Character.PARAGRAPH_SEPARATOR
                    || type == Character.SURROGATE || type == Character.UNASSIGNED;
        });
    }

    /** 13 to 19 digits once spaces and dashes are removed, with a valid check digit (DL 3.3). */
    static boolean isCardNumber(String text) {
        String digits = text.replace(" ", "").replace("-", "");
        if (digits.length() < 13 || digits.length() > 19) {
            return false;
        }
        int sum = 0;
        boolean twice = false;
        for (int i = digits.length() - 1; i >= 0; i--) {
            char c = digits.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
            int digit = c - '0';
            if (twice) {
                digit *= 2;
                if (digit > 9) {
                    digit -= 9;
                }
            }
            sum += digit;
            twice = !twice;
        }
        return sum % 10 == 0;
    }
}
