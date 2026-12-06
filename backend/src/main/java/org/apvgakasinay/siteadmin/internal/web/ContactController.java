package org.apvgakasinay.siteadmin.internal.web;

import jakarta.servlet.http.HttpServletRequest;
import java.text.Normalizer;
import java.util.Set;
import java.util.regex.Pattern;
import org.apvgakasinay.shared.ApiCaller;
import org.apvgakasinay.shared.ApiException;
import org.apvgakasinay.shared.ApiOperation;
import org.apvgakasinay.shared.ApiOperation.Access;
import org.apvgakasinay.shared.ApiOperation.Body;
import org.apvgakasinay.shared.Language;
import org.apvgakasinay.shared.TextRules;
import org.apvgakasinay.siteadmin.internal.ContactForm;
import org.apvgakasinay.siteadmin.internal.ContactLimiter;
import org.apvgakasinay.siteadmin.internal.ContactMessages;
import org.apvgakasinay.siteadmin.internal.ContactText;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * The contact form (contract/site-administration.md 4): {@code POST /contact}, in any session
 * state, with the CSRF token as every {@code POST}. Step 5 counts the attempt against the
 * per-address counters before the body is read ({@link ContactLimiter}); step 7 checks the body
 * (4.1); step 8 drops a request whose hidden field holds anything (4.4: 202, nothing stored,
 * emailed or audited), then stores the message under the site bound ({@link ContactForm}).
 * Nothing is ever sent to the address given (4.6).
 */
@RestController
class ContactController {

    private static final Set<String> TOPICS = Set.of("gift", "case", "giving", "other");
    private static final Pattern REFERENCE = Pattern.compile("^[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}$");
    /** What the page tells the sender of a refused message (4.2); the error's message says it too. */
    private static final String LONG_NUMBER = "If it is not a card number, put a dot or a slash between groups of digits, or give only the last four.";

    private final ContactForm form;
    private final JsonMapper json;

    ContactController(ContactForm form, JsonMapper json) {
        this.form = form;
        this.json = json;
    }

    @PostMapping("/api/contact")
    @ApiOperation(access = Access.ANY, limit = ContactLimiter.LIMIT, body = Body.JSON)
    ResponseEntity<Void> send(HttpServletRequest request) {
        SiteAdminRequest body = SiteAdminRequest.read(request, json, Set.of("name", "email", "topic", "giftReference", "message", "website"));
        String name = body.name("name", 1, 80);
        String email = body.email("email", false);
        String topic = body.oneOf("topic", TOPICS, false);
        String giftReference = giftReference(body);
        String message = message(body);
        String website = body.optionalText("website");
        String locale = Language.negotiate(request.getHeader("Accept-Language")).tag();
        if (website != null && !website.isEmpty()) {
            // The hidden field (4.4): answered as a real message, and nothing more.
            return ResponseEntity.accepted().build();
        }
        form.send(new ContactMessages.Sent(name, email, topic, giftReference, message, locale), ApiCaller.of(request));
        return ResponseEntity.accepted().build();
    }

    /** Optional; a gift's reference, the first two groups of its tracking code. A whole tracking code is {@code tracking_code} (D10). */
    private static String giftReference(SiteAdminRequest body) {
        String value = body.optionalText("giftReference");
        if (value == null) {
            return null;
        }
        if (ContactText.holdsTrackingCode(value)) {
            // Named, never echoed: it is the secret that shows a gift's status (DL 5).
            throw ApiException.invalid("giftReference", "tracking_code", "giftReference is a whole tracking code; give only its first two groups");
        }
        if (!REFERENCE.matcher(value).matches()) {
            throw ApiException.invalid("giftReference", "invalid_format", "giftReference is two groups of four characters, such as ABCD-2345");
        }
        return value;
    }

    /**
     * 10 to 2,000 characters in Unicode NFC, the text rule of DL 3.3 with line breaks allowed
     * (U+000A only); never a payment card number or a whole tracking code anywhere inside (D11),
     * refused first and never echoed.
     */
    private static String message(SiteAdminRequest body) {
        String text = body.requiredText("message");
        if (ContactText.holdsCardNumber(text)) {
            throw ApiException.invalid("message", "card_number", "message holds what looks like a payment card number. " + LONG_NUMBER);
        }
        if (ContactText.holdsTrackingCode(text)) {
            throw ApiException.invalid("message", "tracking_code", "message holds a whole tracking code. " + LONG_NUMBER);
        }
        int length = text.codePointCount(0, text.length());
        if (length == 0) {
            throw ApiException.invalid("message", "required", "message is required");
        }
        if (TextRules.outerWhiteSpace(text) || !Normalizer.isNormalized(text, Normalizer.Form.NFC) || TextRules.hasControl(text, true)) {
            throw ApiException.invalid("message", "invalid_format",
                    "message has white space at either end, a control character other than a line break (U+000A), or is not normalized");
        }
        if (length < 10) {
            throw ApiException.invalid("message", "too_short", "message has at least 10 characters");
        }
        if (length > 2000) {
            throw ApiException.invalid("message", "too_long", "message has at most 2000 characters");
        }
        return text;
    }
}
