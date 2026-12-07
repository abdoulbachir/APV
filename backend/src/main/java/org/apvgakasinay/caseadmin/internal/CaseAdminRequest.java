package org.apvgakasinay.caseadmin.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.apvgakasinay.shared.ApiException;
import org.apvgakasinay.shared.ApiOperation;
import org.apvgakasinay.shared.JsonBodies;
import org.apvgakasinay.shared.NameCharacters;
import org.apvgakasinay.shared.TextRules;
import tools.jackson.databind.json.JsonMapper;

/**
 * Step 7 of a case administration operation: its path parameters and its body, as the contract
 * defines them (contract/openapi.yaml, Case administration). A body is a JSON object, closed at
 * every level: a property not in the schema is refused, never ignored, so no body can name a code,
 * a status, a publication instant, a featured rank, an attesting account or an author (CA 3, 7.2).
 *
 * <p>The text rules of CA 2.2 (TM 1.3): Unicode NFC, no surrounding white space, no control
 * character, no character that changes direction or shows as nothing, never a payment card
 * number. A story, an update, a review comment and private notes may also hold line breaks,
 * {@code \n} only, with at most one blank line in a row. Nothing is repaired: the request is refused
 * with the field named as the body names it.
 */
final class CaseAdminRequest {

    static final Pattern CODE = Pattern.compile("^HELP-[0-9]{3,6}$");
    static final Pattern PICTURE_ID = Pattern.compile("^cpic_[A-Za-z0-9]{22}$");
    static final Pattern UPDATE_ID = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");
    static final Pattern CATEGORY = Pattern.compile("^[a-z][a-z0-9-]{1,31}$");
    static final Set<String> STATES = Set.of("draft", "in_review", "active", "funded", "delivered", "closed");

    private final String prefix;
    private final Map<String, Object> values;

    private CaseAdminRequest(String prefix, Map<String, Object> values) {
        this.prefix = prefix;
        this.values = values;
    }

    @SuppressWarnings("unchecked")
    static CaseAdminRequest read(HttpServletRequest request, JsonMapper json, Set<String> allowed) {
        byte[] bytes = request.getAttribute(ApiOperation.BODY_ATTRIBUTE) instanceof byte[] cached ? cached : new byte[0];
        Map<String, Object> parsed;
        try {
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
        return new CaseAdminRequest("", parsed);
    }

    private static void closed(String prefix, Map<String, Object> object, Set<String> allowed) {
        for (String name : object.keySet()) {
            if (!allowed.contains(name)) {
                throw ApiException.invalid(name.length() > 64 ? "body" : prefix + name, "unknown_field", "Unknown property");
            }
        }
    }

    /** For an operation that defines no body, or the body {@code {}}: anything else is refused. */
    static void requireEmpty(HttpServletRequest request, JsonMapper json) {
        if (request.getContentLengthLong() <= 0) {
            return;
        }
        byte[] bytes = request.getAttribute(ApiOperation.BODY_ATTRIBUTE) instanceof byte[] cached ? cached : null;
        if (bytes != null) {
            read(request, json, Set.of());
            return;
        }
        throw ApiException.invalid("body", "invalid_value", "This operation takes no request body");
    }

    // ------------------------------------------------------------------ path and query parameters

    static String code(String value) {
        if (value == null || value.length() > 16 || !CODE.matcher(value).matches()) {
            throw ApiException.invalid("code", "invalid_format", "code has the wrong format");
        }
        return value;
    }

    static String pictureId(String value) {
        if (value == null || value.length() > 64 || !PICTURE_ID.matcher(value).matches()) {
            throw ApiException.invalid("pictureId", "invalid_format", "pictureId has the wrong format");
        }
        return value;
    }

    static String updateId(String value) {
        if (value == null || !UPDATE_ID.matcher(value).matches()) {
            throw ApiException.invalid("updateId", "invalid_format", "updateId has the wrong format");
        }
        return value;
    }

    static String state(String value) {
        if (value == null) {
            return null;
        }
        if (!STATES.contains(value)) {
            throw ApiException.invalid("state", "invalid_value", "state is not a case state");
        }
        return value;
    }

    static int page(String value) {
        return integer("page", value, 1, 1, 100_000);
    }

    static int pageSize(String value) {
        return integer("pageSize", value, 12, 1, 48);
    }

    private static int integer(String name, String value, int fallback, int min, int max) {
        if (value == null) {
            return fallback;
        }
        int number;
        try {
            number = Integer.parseInt(value);
        } catch (NumberFormatException notANumber) {
            throw ApiException.invalid(name, "invalid_type", name + " must be a whole number");
        }
        if (number < min || number > max) {
            throw ApiException.invalid(name, "out_of_range", name + " is out of range");
        }
        return number;
    }

    // ------------------------------------------------------------------ bodies

    /** CaseWriteRequest: the whole text of a case. A title and a story in at least one language (CA 2.1, 4.1). */
    static CaseAdminRepository.Texts caseText(HttpServletRequest request, JsonMapper json) {
        CaseAdminRequest body = read(request, json, Set.of("category", "title", "summary", "story", "publicName", "goal", "deadline"));
        String category = body.pattern("category", CATEGORY);
        CaseAdminRequest title = body.object("title", false);
        CaseAdminRequest summary = body.object("summary", false);
        CaseAdminRequest story = body.object("story", false);
        String titleEn = title.optionalText("en", 4, 90, false);
        String titleFr = title.optionalText("fr", 4, 90, false);
        String summaryEn = summary.optionalText("en", 20, 200, false);
        String summaryFr = summary.optionalText("fr", 20, 200, false);
        String storyEn = story.optionalText("en", 50, 6000, true);
        String storyFr = story.optionalText("fr", 50, 6000, true);
        if (titleEn == null && titleFr == null) {
            throw ApiException.invalid("title", "required", "title is required in at least one language");
        }
        if (storyEn == null && storyFr == null) {
            throw ApiException.invalid("story", "required", "story is required in at least one language");
        }
        String publicName = body.nameOrEmpty("publicName", 2, 60);
        Long goal = body.optionalLong("goal", 1, 100_000_000L);
        LocalDate deadline = body.optionalDate("deadline");
        return new CaseAdminRepository.Texts(category, titleEn, titleFr, summaryEn, summaryFr, storyEn, storyFr, publicName, goal, deadline);
    }

    /** CaseSendBackRequest. */
    static String comment(HttpServletRequest request, JsonMapper json) {
        CaseAdminRequest body = read(request, json, Set.of("comment"));
        return body.text("comment", 10, 2000, true);
    }

    /** CaseConsentRequest. {@code picturesInEmails} only with {@code pictures} (CA 7.2). */
    static CaseAdminService.Attestation consent(HttpServletRequest request, JsonMapper json, java.util.function.Supplier<LocalDate> today) {
        CaseAdminRequest body = read(request, json, Set.of("story", "name", "pictures", "picturesInEmails", "guardian", "consentGivenOn"));
        boolean story = body.bool("story");
        boolean name = body.bool("name");
        boolean pictures = body.bool("pictures");
        boolean emails = body.bool("picturesInEmails");
        boolean guardian = body.bool("guardian");
        LocalDate givenOn = body.optionalDate("consentGivenOn");
        if (givenOn == null) {
            throw ApiException.invalid("consentGivenOn", "required", "consentGivenOn is required");
        }
        if (emails && !pictures) {
            throw ApiException.invalid("picturesInEmails", "invalid_value", "picturesInEmails needs pictures");
        }
        // A day in the future is a malformed body: refused here, before the case or the account is looked at (CA 7.2, 13).
        if (givenOn.isAfter(today.get())) {
            throw ApiException.invalid("consentGivenOn", "invalid_value", "consentGivenOn is in the future");
        }
        return new CaseAdminService.Attestation(story, name, pictures, emails, guardian, givenOn);
    }

    /** CasePrivateRecord. */
    static CaseAdminRepository.PrivateRecord privateRecord(HttpServletRequest request, JsonMapper json) {
        CaseAdminRequest body = read(request, json, Set.of("fullName", "contact", "notes"));
        return new CaseAdminRepository.PrivateRecord(body.freeText("fullName", 120, false), body.freeText("contact", 200, false),
                body.freeText("notes", 2000, true));
    }

    /** CaseReopenRequest. */
    static boolean reopen(HttpServletRequest request, JsonMapper json) {
        return read(request, json, Set.of("reopenCollection")).bool("reopenCollection");
    }

    /** CaseWithdrawRequest: {@code confirm} is {@code true}, and only that. */
    static void withdraw(HttpServletRequest request, JsonMapper json) {
        CaseAdminRequest body = read(request, json, Set.of("confirm"));
        if (!body.bool("confirm")) {
            throw ApiException.invalid("confirm", "invalid_value", "confirm must be true: withdrawal is final");
        }
    }

    /** CaseDeliverRequest. A handover picture needs its update and both its descriptions (CA 6.4). */
    static CaseAdminService.Delivery delivery(HttpServletRequest request, JsonMapper json) {
        CaseAdminRequest body = read(request, json, Set.of("handoverText", "useHandoverPhoto", "handoverPhotoAlt"));
        CaseAdminRequest text = body.object("handoverText", true);
        String en = text == null ? null : text.optionalText("en", 10, 2000, true);
        String fr = text == null ? null : text.optionalText("fr", 10, 2000, true);
        if (text != null && en == null && fr == null) {
            throw ApiException.invalid("handoverText", "required", "handoverText has at least one language, or is null");
        }
        boolean photo = body.bool("useHandoverPhoto");
        CaseAdminRequest alt = body.object("handoverPhotoAlt", true);
        if (photo && text == null) {
            throw ApiException.invalid("handoverText", "required", "a handover picture needs the handover update's text");
        }
        if (photo && alt == null) {
            throw ApiException.invalid("handoverPhotoAlt", "required", "handoverPhotoAlt is required with the handover picture");
        }
        if (!photo && alt != null) {
            throw ApiException.invalid("handoverPhotoAlt", "invalid_value", "handoverPhotoAlt is null without the handover picture");
        }
        return new CaseAdminService.Delivery(en, fr, photo, alt == null ? null : alt.text("en", 2, 160, false),
                alt == null ? null : alt.text("fr", 2, 160, false));
    }

    /** CasePhotoOrderRequest: every gallery picture once. */
    static List<String> order(HttpServletRequest request, JsonMapper json) {
        CaseAdminRequest body = read(request, json, Set.of("pictureIds"));
        List<?> list = body.list("pictureIds", 0, 8);
        List<String> ids = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof String id) || id.length() > 64 || !PICTURE_ID.matcher(id).matches()) {
                throw ApiException.invalid("pictureIds", "invalid_format", "pictureIds holds picture identifiers only");
            }
            ids.add(id);
        }
        if (new HashSet<>(ids).size() != ids.size()) {
            throw ApiException.invalid("pictureIds", "invalid_value", "pictureIds names a picture twice");
        }
        return ids;
    }

    /** CasePictureAltRequest: 1 to 20 pictures, each named once. */
    @SuppressWarnings("unchecked")
    static List<CasePictureService.Description> descriptions(HttpServletRequest request, JsonMapper json) {
        CaseAdminRequest body = read(request, json, Set.of("pictures"));
        List<?> list = body.list("pictures", 1, 20);
        List<CasePictureService.Description> items = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < list.size(); i++) {
            String field = "pictures[" + i + "]";
            if (!(list.get(i) instanceof Map<?, ?> object)) {
                throw ApiException.invalid(field, "invalid_type", field + " must be an object");
            }
            closed(field + ".", (Map<String, Object>) object, Set.of("id", "alt"));
            CaseAdminRequest item = new CaseAdminRequest(field + ".", (Map<String, Object>) object);
            String id = item.pattern("id", PICTURE_ID);
            if (!seen.add(id)) {
                throw ApiException.invalid(field + ".id", "invalid_value", "a picture is named twice");
            }
            CaseAdminRequest alt = item.object("alt", false);
            items.add(new CasePictureService.Description(id, alt.optionalText("en", 2, 160, false), alt.optionalText("fr", 2, 160, false)));
        }
        return items;
    }

    /** CaseUpdateWriteRequest: the text, and the description of the update's picture (kept for the picture when it has none yet). */
    record UpdateEdit(CaseUpdateService.Texts text, String photoAltEn, String photoAltFr, boolean photoAltGiven) {

        @Override
        public String toString() {
            return "UpdateEdit[not shown]";
        }
    }

    static UpdateEdit updateEdit(HttpServletRequest request, JsonMapper json) {
        CaseAdminRequest body = read(request, json, Set.of("text", "photoAlt"));
        CaseUpdateService.Texts text = body.updateTexts();
        CaseAdminRequest alt = body.object("photoAlt", true);
        return new UpdateEdit(text, alt == null ? null : alt.optionalText("en", 2, 160, false), alt == null ? null : alt.optionalText("fr", 2, 160, false),
                alt != null);
    }

    private CaseUpdateService.Texts updateTexts() {
        CaseAdminRequest text = object("text", false);
        String en = text.optionalText("en", 10, 2000, true);
        String fr = text.optionalText("fr", 10, 2000, true);
        if (en == null && fr == null) {
            throw ApiException.invalid("text", "required", "text is required in at least one language");
        }
        return new CaseUpdateService.Texts(en, fr);
    }

    /** CaseTranslationRequest. */
    record Translation(String locale, String text) {

        @Override
        public String toString() {
            return "Translation[" + locale + "]";
        }
    }

    static Translation translation(HttpServletRequest request, JsonMapper json) {
        CaseAdminRequest body = read(request, json, Set.of("locale", "text"));
        Object locale = body.values.get("locale");
        if (locale == null) {
            throw ApiException.invalid("locale", "required", "locale is required");
        }
        if (!(locale instanceof String tag) || !(tag.equals("en") || tag.equals("fr"))) {
            throw ApiException.invalid("locale", "invalid_value", "locale is en or fr");
        }
        return new Translation((String) locale, body.text("text", 10, 2000, true));
    }

    /** FeaturedCasesRequest: up to four codes, none twice. */
    static List<String> featured(HttpServletRequest request, JsonMapper json) {
        CaseAdminRequest body = read(request, json, Set.of("codes"));
        List<?> list = body.list("codes", 0, 4);
        List<String> codes = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof String code) || code.length() > 16 || !CODE.matcher(code).matches()) {
                throw ApiException.invalid("codes", "invalid_format", "codes holds case codes only");
            }
            codes.add(code);
        }
        if (new HashSet<>(codes).size() != codes.size()) {
            throw ApiException.invalid("codes", "invalid_value", "codes names a case twice");
        }
        return codes;
    }

    /** FundTextRequest: both languages of everything (CA 11). */
    static CaseAdminRepository.FundText fund(HttpServletRequest request, JsonMapper json) {
        CaseAdminRequest body = read(request, json, Set.of("title", "summary", "story"));
        CaseAdminRequest title = body.object("title", false);
        CaseAdminRequest summary = body.object("summary", false);
        CaseAdminRequest story = body.object("story", false);
        return new CaseAdminRepository.FundText(title.text("en", 4, 90, false), title.text("fr", 4, 90, false), summary.text("en", 20, 200, false),
                summary.text("fr", 20, 200, false), story.text("en", 50, 6000, true), story.text("fr", 50, 6000, true));
    }

    // ------------------------------------------------------------------ properties

    @SuppressWarnings("unchecked")
    private CaseAdminRequest object(String name, boolean nullable) {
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
        return new CaseAdminRequest(field + ".", (Map<String, Object>) object);
    }

    private List<?> list(String name, int min, int max) {
        String field = prefix + name;
        Object value = values.get(name);
        if (value == null) {
            throw ApiException.invalid(field, "required", field + " is required");
        }
        if (!(value instanceof List<?> list)) {
            throw ApiException.invalid(field, "invalid_type", field + " must be a list");
        }
        if (list.size() < min) {
            throw ApiException.invalid(field, "too_short", field + " has too few items");
        }
        if (list.size() > max) {
            throw ApiException.invalid(field, "too_long", field + " has too many items");
        }
        return list;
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

    private String pattern(String name, Pattern pattern) {
        String field = prefix + name;
        Object value = values.get(name);
        if (value == null) {
            throw ApiException.invalid(field, "required", field + " is required");
        }
        if (!(value instanceof String text)) {
            throw ApiException.invalid(field, "invalid_type", field + " must be text");
        }
        if (text.length() > 64 || !pattern.matcher(text).matches()) {
            throw ApiException.invalid(field, "invalid_format", field + " has the wrong format");
        }
        return text;
    }

    private Long optionalLong(String name, long min, long max) {
        String field = prefix + name;
        if (!values.containsKey(name)) {
            throw ApiException.invalid(field, "required", field + " is required");
        }
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof Integer || value instanceof Long || value instanceof java.math.BigInteger)) {
            throw ApiException.invalid(field, "invalid_type", field + " must be a whole number");
        }
        java.math.BigInteger number = new java.math.BigInteger(value.toString());
        if (number.compareTo(java.math.BigInteger.valueOf(min)) < 0 || number.compareTo(java.math.BigInteger.valueOf(max)) > 0) {
            throw ApiException.invalid(field, "out_of_range", field + " is out of range");
        }
        return number.longValue();
    }

    private LocalDate optionalDate(String name) {
        String field = prefix + name;
        if (!values.containsKey(name)) {
            throw ApiException.invalid(field, "required", field + " is required");
        }
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof String text)) {
            throw ApiException.invalid(field, "invalid_type", field + " must be a date");
        }
        if (!text.matches("^[0-9]{4}-[0-9]{2}-[0-9]{2}$")) {
            throw ApiException.invalid(field, "invalid_format", field + " must be a date, YYYY-MM-DD");
        }
        try {
            return LocalDate.parse(text);
        } catch (DateTimeParseException notADay) {
            throw ApiException.invalid(field, "invalid_format", field + " must be a date, YYYY-MM-DD");
        }
    }

    /** The public name: empty, or 2 to 60 characters under the one-line rule. */
    private String nameOrEmpty(String name, int min, int max) {
        String field = prefix + name;
        Object value = values.get(name);
        if (value == null) {
            throw ApiException.invalid(field, "required", field + " is required");
        }
        if (value instanceof String text && text.isEmpty()) {
            return "";
        }
        return text(name, min, max, false);
    }

    /** A free text of the private record: empty allowed, at most {@code max} characters, the text rules. */
    private String freeText(String name, int max, boolean multiline) {
        String field = prefix + name;
        Object value = values.get(name);
        if (value == null) {
            throw ApiException.invalid(field, "required", field + " is required");
        }
        if (value instanceof String text && text.isEmpty()) {
            return "";
        }
        return text(name, 1, max, multiline);
    }

    /** A text that may be null (a language missing on a draft). */
    private String optionalText(String name, int min, int max, boolean multiline) {
        String field = prefix + name;
        if (!values.containsKey(name)) {
            throw ApiException.invalid(field, "required", field + " is required");
        }
        return values.get(name) == null ? null : text(name, min, max, multiline);
    }

    /** A required text property, under the rules of CA 2.2. Its length is counted in Unicode code points. */
    private String text(String name, int min, int max, boolean multiline) {
        String field = prefix + name;
        Object value = values.get(name);
        if (value == null) {
            throw ApiException.invalid(field, "required", field + " is required");
        }
        if (!(value instanceof String text)) {
            throw ApiException.invalid(field, "invalid_type", field + " must be text");
        }
        if (containsCardNumber(text)) {
            // Named, never echoed: the site never holds a card number.
            throw ApiException.invalid(field, "card_number", field + " looks like a payment card number, which this site never accepts");
        }
        int length = text.codePointCount(0, text.length());
        if (length == 0) {
            throw ApiException.invalid(field, "required", field + " is required");
        }
        if (TextRules.outerWhiteSpace(text) || !Normalizer.isNormalized(text, Normalizer.Form.NFC) || refused(text, multiline)) {
            throw ApiException.invalid(field, "invalid_format", field + " has surrounding white space, a control or direction character, "
                    + "a line break where none is allowed, or is not normalized");
        }
        if (length < min) {
            throw ApiException.invalid(field, "too_short", field + " is too short");
        }
        if (length > max) {
            throw ApiException.invalid(field, "too_long", field + " is too long");
        }
        return text;
    }

    private static boolean refused(String text, boolean multiline) {
        if (NameCharacters.refused(text)) {
            return true;
        }
        if (multiline && (text.contains("\r") || text.contains("\n\n\n"))) {
            return true;
        }
        return text.codePoints().anyMatch(point -> {
            if (multiline && point == '\n') {
                return false;
            }
            int type = Character.getType(point);
            return type == Character.CONTROL || type == Character.LINE_SEPARATOR || type == Character.PARAGRAPH_SEPARATOR
                    || type == Character.SURROGATE || type == Character.UNASSIGNED;
        });
    }

    /** A value that is a payment card number: 13 to 19 digits once spaces and dashes are removed, with a valid check digit (DL 3.3). */
    static boolean containsCardNumber(String text) {
        String digits = text.strip().replace(" ", "").replace("-", "");
        return digits.length() >= 13 && digits.length() <= 19 && digits.chars().allMatch(c -> c >= '0' && c <= '9') && luhn(digits);
    }

    private static boolean luhn(String digits) {
        int sum = 0;
        boolean twice = false;
        for (int i = digits.length() - 1; i >= 0; i--) {
            int digit = digits.charAt(i) - '0';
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
