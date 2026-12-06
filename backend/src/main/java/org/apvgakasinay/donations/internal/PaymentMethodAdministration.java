package org.apvgakasinay.donations.internal;

import java.net.URI;
import java.text.Normalizer;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.apvgakasinay.audit.AuditService;
import org.apvgakasinay.audit.AuditService.AuditEvent;
import org.apvgakasinay.audit.AuditService.Outcome;
import org.apvgakasinay.donations.internal.PaymentMethodRepository.Details;
import org.apvgakasinay.donations.internal.PaymentMethodRepository.Localized;
import org.apvgakasinay.donations.internal.PaymentMethodRepository.Method;
import org.apvgakasinay.donations.internal.PaymentMethodRepository.RecipientField;
import org.apvgakasinay.identity.SuperAdminMail;
import org.apvgakasinay.shared.NameCharacters;
import org.apvgakasinay.shared.TextRules;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Managing payment methods (contract/donation-lifecycle.md, 2.5): the operator command's, and from
 * contract 0.12.0 the payment-method screens' too (contract/super-administration.md 3), which reach
 * the changes here through {@link PaymentMethodScreens}. Both follow the same rules: an identifier
 * never changes and is never reused, a method once shown is never deleted, recipient details are
 * versions that are never edited, and activation outside dev and test needs the eligibility
 * attestation. The screens add their own 409s beside the operator's checks.
 *
 * <p>Every change is one transaction with its audit record, which names who made it: the account
 * through the screens, or the operating-system user who ran the command (SA 7). Every change is
 * emailed to every usable super administrator in the same transaction (SA 5.1, D10).
 */
@Service
@Transactional
public class PaymentMethodAdministration {

    private static final Pattern ID = Pattern.compile("^[a-z][a-z0-9_]{1,31}$");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** A refusal the operator must read. */
    public static class Refused extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public Refused(String message) {
            super(message);
        }
    }

    /** Who checked the provider's eligibility rules, when, and what was checked. An attestation, not proof. */
    public record Attestation(String checkedBy, LocalDate checkedOn, String notes) {
    }

    /** The content of a details version before it is published. */
    public record Definition(Localized instructions, List<RecipientField> recipient) {
    }

    /**
     * Who changes a method (SA 7): an account through the screens, with the request it came with,
     * or the operating-system user who ran the operator command. Their changes are announced to the
     * super administrators (SA 5.1); the development data's set-up is recorded the same way but
     * announced to nobody, as it is no one's change.
     */
    public record Actor(Long accountId, String displayName, String operator, String address, String requestId, boolean announced) {

        public static Actor operator(String name) {
            return new Actor(null, null, name, null, null, true);
        }

        public static Actor account(long accountId, String displayName, String address, String requestId) {
            return new Actor(accountId, displayName, null, address, requestId, true);
        }

        /** The development data (DevPaymentMethodSeeder): audited under its own name, never emailed. */
        static Actor developmentData(String name) {
            return new Actor(null, null, name, null, null, false);
        }

        /** As the emails name them: the display name, or null for the operator command. */
        String who() {
            return accountId == null ? null : displayName;
        }

        AuditEvent event(String type, Map<String, String> details) {
            AuditEvent event = AuditEvent.of(type, Outcome.SUCCESS).details(details);
            return accountId == null ? event.operator(operator) : event.account(accountId).request(address, requestId);
        }
    }

    private final PaymentMethodRepository methods;
    private final AuditService audit;
    private final DonationClock clock;
    private final DonationSettings settings;
    private final SuperAdminMail mail;

    public PaymentMethodAdministration(PaymentMethodRepository methods, AuditService audit, DonationClock clock, DonationSettings settings,
                                       SuperAdminMail mail) {
        this.methods = methods;
        this.audit = audit;
        this.clock = clock;
        this.settings = settings;
        this.mail = mail;
    }

    static final java.util.Set<String> CURRENCIES = java.util.Set.of("XOF", "USD", "EUR");

    // ------------------------------------------------------------------ the operator command

    /** Creates a method in FCFA, inactive. */
    public void create(String id, String nameEn, String nameFr, int position, String operator) {
        create(id, nameEn, nameFr, position, "XOF", operator);
    }

    /**
     * Creates a method, inactive, in one of the three currencies (contract/currencies.md 4.1). Its
     * identifier never changes and is never reused.
     */
    public void create(String id, String nameEn, String nameFr, int position, String currency, String operator) {
        if (id == null || !ID.matcher(id).matches()) {
            throw new Refused("the identifier must be 2 to 32 lower-case letters, digits or underscores, starting with a letter");
        }
        name(nameEn, "the English name");
        name(nameFr, "the French name");
        if (position < 1) {
            throw new Refused("the position must be 1 or more");
        }
        currency(currency);
        if (methods.positionTaken(position)) {
            throw new Refused("another method already has position " + position);
        }
        if (!created(Actor.operator(operator), id, nameEn, nameFr, position, currency)) {
            throw new Refused("a method with that identifier already exists; an identifier is never reused");
        }
    }

    /**
     * Sets a method's currency, only while no gift names the method, so that a gift's currency
     * never changes (contract/currencies.md 4.1). Recorded with the previous and the new currency.
     */
    public void setCurrency(String methodId, String currency, String operator) {
        currency(currency);
        Method method = methods.lockMethod(methodId).orElseThrow(() -> new Refused("there is no payment method " + methodId));
        if (method.currency().equals(currency)) {
            throw new Refused(method.id() + " is already in " + currency);
        }
        if (methods.namedByAGift(method.id())) {
            throw new Refused("a gift already names " + method.id() + ": its currency can no longer change");
        }
        currencySet(Actor.operator(operator), method, currency);
    }

    private static void currency(String currency) {
        if (currency == null || !CURRENCIES.contains(currency)) {
            throw new Refused("the currency must be XOF (FCFA), USD or EUR");
        }
    }

    /**
     * Publishes a new version of a method's recipient details. The current version, if any, is
     * superseded at the same instant, so there is exactly one current version at all times.
     *
     * @return the revision number of the new version
     */
    public int publishDetails(String methodId, Definition definition, String operator) {
        Method method = methods.lockMethod(methodId).orElseThrow(() -> new Refused("there is no payment method " + methodId));
        validate(definition);
        return published(Actor.operator(operator), method, definition).revision();
    }

    /**
     * Activates a method that has a details version. Outside the dev and test profiles the
     * eligibility attestation is required: the site cannot check a provider's terms, it records
     * that a person did (decision 4). Its date is not after today in the organization's time zone,
     * the rule of the screens (contract/super-administration.md 3.6, N4).
     */
    public void activate(String methodId, Attestation attestation, String operator) {
        Method method = methods.lockMethod(methodId).orElseThrow(() -> new Refused("there is no payment method " + methodId));
        if (methods.currentDetails(method.id()).isEmpty()) {
            throw new Refused("publish the recipient details of " + method.id() + " before activating it");
        }
        boolean attested = attestation != null && filled(attestation.checkedBy()) && attestation.checkedOn() != null && filled(attestation.notes());
        if (!attested && !settings.development()) {
            throw new Refused("a method cannot be activated without the eligibility attestation: who checked the provider's rules, on which date, and what was checked");
        }
        if (attested) {
            // The checks of attestation.checkedBy and attestation.notes over HTTP (SA 3.6, D6, DL 3.3), so the command
            // never stores, audits or emails what the screens refuse (SA 1). A line is typed, so no line break reaches notes.
            text(attestation.checkedBy(), 120, "the answer to \"Who checked\"", false);
            text(attestation.notes(), 1000, "the answer to \"What was checked\"", true);
        }
        if (attested && attestation.checkedOn().isAfter(today())) {
            throw new Refused("the date of the eligibility check cannot be after today in the organization's time zone");
        }
        activated(Actor.operator(operator), method, attested ? attestation : null);
    }

    /** Deactivates a method. Gifts already reported keep their reference to it. */
    public void deactivate(String methodId, String operator) {
        Method method = methods.lockMethod(methodId).orElseThrow(() -> new Refused("there is no payment method " + methodId));
        if (!method.active()) {
            throw new Refused(method.id() + " is not active");
        }
        deactivated(Actor.operator(operator), method);
    }

    // ------------------------------------------------------------------ the development data

    /**
     * Development only (DevPaymentMethodSeeder): a method created, given its details and activated
     * without an attestation, in one transaction. Audited under the seed's name like an operator
     * change, but not emailed: the set-up of the development data at each start is not an
     * operator's action, and SA 5.1 announces the changes of people (M7 joint run, N1).
     */
    void seedMethod(String id, String nameEn, String nameFr, int position, String currency, Definition definition, String seed) {
        if (!settings.development()) {
            throw new IllegalStateException("the development payment methods exist only in development");
        }
        validate(definition);
        Actor actor = Actor.developmentData(seed);
        if (!created(actor, id, nameEn, nameFr, position, currency)) {
            throw new Refused("a method with that identifier already exists; an identifier is never reused");
        }
        published(actor, methods.lockMethod(id).orElseThrow(), definition);
        activated(actor, methods.lockMethod(id).orElseThrow(), null);
    }

    /** Development only: a method of an older development database given its currency, audited, not emailed. */
    void seedCurrency(String methodId, String currency, String seed) {
        if (!settings.development()) {
            throw new IllegalStateException("the development payment methods exist only in development");
        }
        currency(currency);
        Method method = methods.lockMethod(methodId).orElseThrow(() -> new Refused("there is no payment method " + methodId));
        if (!method.currency().equals(currency) && !methods.namedByAGift(method.id())) {
            currencySet(Actor.developmentData(seed), method, currency);
        }
    }

    @Transactional(readOnly = true)
    public List<Method> list() {
        return methods.methods();
    }

    @Transactional(readOnly = true)
    public List<Details> versions(String methodId) {
        return methods.allDetails(methodId);
    }

    @Transactional(readOnly = true)
    public Details current(String methodId) {
        return methods.currentDetails(methodId).orElse(null);
    }

    @Transactional(readOnly = true)
    public boolean exists(String methodId) {
        return methods.method(methodId).isPresent();
    }

    /** Whether the changes are emailed on this server (SA 5.4): the operator command says so when they are not. */
    @Transactional(readOnly = true)
    public boolean emailing() {
        return mail.sending();
    }

    /** Today in the organization's time zone: the latest day an eligibility check can be dated (SA 3.6). */
    @Transactional(readOnly = true)
    public LocalDate today() {
        return LocalDate.ofInstant(clock.now(), methods.organizationZone());
    }

    // ------------------------------------------------------------------ the changes, for both
    //
    // Each runs in the caller's transaction, which already holds the locks the change needs, and
    // writes its audit record and queues its emails in that transaction.

    /** Inserts a method, inactive, without details. False when the identifier was ever used. */
    boolean created(Actor actor, String id, String nameEn, String nameFr, int position, String currency) {
        if (!methods.insertMethod(id, nameEn, nameFr, position, currency, clock.now())) {
            return false;
        }
        audit.recordWithin(actor.event("payment_method.created", Map.of("method", id, "position", String.valueOf(position), "currency", currency)));
        if (actor.announced()) {
            mail.methodCreated(actor.who(), new SuperAdminMail.Method(id, nameEn, nameFr), currency);
        }
        return true;
    }

    /** Changes a locked method's names. Not versioned; audited with the previous and the new names (SA 3.3). */
    void renamed(Actor actor, Method method, String nameEn, String nameFr) {
        methods.rename(method.id(), nameEn, nameFr);
        Map<String, String> details = new LinkedHashMap<>();
        details.put("method", method.id());
        details.put("previous_en", method.nameEn());
        details.put("previous_fr", method.nameFr());
        details.put("new_en", nameEn);
        details.put("new_fr", nameFr);
        audit.recordWithin(actor.event("payment_method.renamed", details));
        if (actor.announced()) {
            mail.methodRenamed(actor.who(), named(method), new SuperAdminMail.Method(method.id(), nameEn, nameFr));
        }
    }

    /** Sets the order of every method, all locked: positions 1, 2, 3… (SA 3.3). */
    void ordered(Actor actor, List<Method> before, List<String> ids) {
        methods.setPositions(ids);
        audit.recordWithin(actor.event("payment_method.order_set",
                Map.of("previous", String.join(",", before.stream().map(Method::id).toList()), "new", String.join(",", ids))));
        Map<String, Method> byId = new java.util.HashMap<>();
        before.forEach(method -> byId.put(method.id(), method));
        if (actor.announced()) {
            mail.methodsReordered(actor.who(), ids.stream().map(id -> named(byId.get(id))).toList());
        }
    }

    void currencySet(Actor actor, Method method, String currency) {
        methods.setCurrency(method.id(), currency);
        audit.recordWithin(actor.event("payment_method.currency_set", Map.of("method", method.id(), "previous", method.currency(), "new", currency)));
        if (actor.announced()) {
            mail.currencyChanged(actor.who(), named(method), method.currency(), currency);
        }
    }

    /** Publishes a version of a locked method: the current one, if any, is superseded at the same instant (DL 2.1). */
    Details published(Actor actor, Method method, Definition definition) {
        Instant now = clock.now();
        Details current = methods.currentDetails(method.id()).orElse(null);
        int revision = current == null ? 1 : current.revision() + 1;
        if (current != null) {
            methods.supersede(current.id(), now);
        }
        String publicId = Codes.publicId("pmd_");
        methods.insertDetails(publicId, method.id(), revision, definition.instructions(), definition.recipient(), now, actor.accountId());
        audit.recordWithin(actor.event("payment_method.details_published", Map.of("method", method.id(), "details", publicId,
                "revision", String.valueOf(revision), "replaces", current == null ? "none" : current.publicId())));
        if (actor.announced()) {
            mail.detailsPublished(actor.who(), named(method), new SuperAdminMail.Details(revision, fields(definition.recipient())),
                    current == null ? null : new SuperAdminMail.Details(current.revision(), fields(current.recipient())));
        }
        return methods.currentDetails(method.id()).orElseThrow();
    }

    /** Activates a locked method that has details, with the attestation of this activation, or none in dev and test. */
    void activated(Actor actor, Method method, Attestation attestation) {
        boolean attested = attestation != null;
        methods.activate(method.id(), attested ? attestation.checkedBy() : null, attested ? attestation.checkedOn() : null,
                attested ? attestation.notes() : null);
        Map<String, String> details = new LinkedHashMap<>();
        details.put("method", method.id());
        details.put("attested", String.valueOf(attested));
        if (attested) {
            details.put("eligibility_checked_by", attestation.checkedBy());
            details.put("eligibility_checked_on", attestation.checkedOn().toString());
            details.put("eligibility_notes", attestation.notes());
        }
        audit.recordWithin(actor.event("payment_method.activated", details));
        if (actor.announced()) {
            mail.methodActivated(actor.who(), named(method),
                    attested ? new SuperAdminMail.Attestation(attestation.checkedBy(), attestation.checkedOn(), attestation.notes()) : null);
        }
    }

    void deactivated(Actor actor, Method method) {
        methods.deactivate(method.id(), clock.now());
        audit.recordWithin(actor.event("payment_method.deactivated", Map.of("method", method.id())));
        if (actor.announced()) {
            mail.methodDeactivated(actor.who(), named(method));
        }
    }

    private static SuperAdminMail.Method named(Method method) {
        return new SuperAdminMail.Method(method.id(), method.nameEn(), method.nameFr());
    }

    private static List<SuperAdminMail.Field> fields(List<RecipientField> recipient) {
        return recipient.stream().map(field -> new SuperAdminMail.Field(field.labels().en(), field.labels().fr(), field.value())).toList();
    }

    // ------------------------------------------------------------------ the details definition

    /**
     * Reads a details definition: a JSON object with {@code instructions} ({@code en}, {@code fr})
     * and {@code recipient}, one to six fields, each with {@code labels} ({@code en}, {@code fr}),
     * a {@code value} and a {@code format} ({@code text} or {@code link}).
     */
    @SuppressWarnings("unchecked")
    public static Definition parse(String json) {
        Map<String, Object> root;
        try {
            root = JSON.readValue(json, Map.class);
        } catch (RuntimeException unreadable) {
            throw new Refused("the file is not a JSON object");
        }
        if (root == null || !Set.of("instructions", "recipient").equals(root.keySet())) {
            throw new Refused("the definition has exactly two properties: instructions and recipient");
        }
        if (!(root.get("recipient") instanceof List<?> items)) {
            throw new Refused("recipient must be a list of fields");
        }
        List<RecipientField> fields = new ArrayList<>();
        for (Object item : items) {
            if (!(item instanceof Map<?, ?> field) || !Set.of("labels", "value", "format").equals(field.keySet())) {
                throw new Refused("each recipient field has exactly: labels, value and format");
            }
            if (!(field.get("value") instanceof String value) || !(field.get("format") instanceof String format)) {
                throw new Refused("the value and the format of a recipient field are text");
            }
            fields.add(new RecipientField(localized(field.get("labels"), "the labels of a recipient field"), value, format));
        }
        Definition definition = new Definition(localized(root.get("instructions"), "instructions"), fields);
        validate(definition);
        return definition;
    }

    private static Localized localized(Object value, String what) {
        if (!(value instanceof Map<?, ?> both) || !Set.of("en", "fr").equals(both.keySet())
                || !(both.get("en") instanceof String en) || !(both.get("fr") instanceof String fr)) {
            throw new Refused(what + " must give the text in both languages: en and fr");
        }
        return new Localized(en, fr);
    }

    static void validate(Definition definition) {
        text(definition.instructions().en(), 2000, "the English instructions", true);
        text(definition.instructions().fr(), 2000, "the French instructions", true);
        if (definition.recipient().isEmpty() || definition.recipient().size() > 6) {
            throw new Refused("a method shows one to six recipient fields");
        }
        for (RecipientField field : definition.recipient()) {
            // The name rule too (contract 0.13.0, site-administration.md 6.1, owner answer B3).
            text(field.labels().en(), 60, "the English label of a recipient field", false, true);
            text(field.labels().fr(), 60, "the French label of a recipient field", false, true);
            text(field.value(), 200, "the value of a recipient field", false, true);
            if (field.format().equals("link")) {
                link(field.value());
            } else if (!field.format().equals("text")) {
                throw new Refused("the format of a recipient field is text or link");
            }
        }
    }

    /** A link is an https address without user name or password (2.1). */
    private static void link(String value) {
        URI uri;
        try {
            uri = new URI(value);
        } catch (java.net.URISyntaxException invalid) {
            throw new Refused("a link value must be a valid https address");
        }
        if (!"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getHost().isBlank() || uri.getRawUserInfo() != null) {
            throw new Refused("a link value must be an https address without a user name or a password");
        }
    }

    /** A method's name: also the name rule of site-administration.md 6.1 (contract 0.13.0). */
    static void name(String value, String what) {
        text(value, 40, what, false, true);
    }

    /**
     * The checks the screens make of the same text (JsonRequest, DL 3.3, SA 3.2 and 3.5), so the
     * operator command never accepts what the screens refuse (contract 0.12.1): never a card number,
     * no white space at either end, Unicode NFC, and no control character, a line break allowed in
     * the instructions only. {@code aName}: also no character that changes the direction of text
     * or shows as nothing (site-administration.md 6.1).
     */
    private static void text(String value, int max, String what, boolean lines) {
        text(value, max, what, lines, false);
    }

    private static void text(String value, int max, String what, boolean lines, boolean aName) {
        if (value == null || value.isBlank()) {
            throw new Refused(what + " is missing");
        }
        if (TextRules.isCardNumber(value.strip())) {
            throw new Refused(what + " looks like a payment card number, which this site never accepts");
        }
        if (TextRules.outerWhiteSpace(value) || !Normalizer.isNormalized(value, Normalizer.Form.NFC) || TextRules.hasControl(value, lines)) {
            throw new Refused(what + " has white space at either end, " + (lines ? "a control character other than a line break" : "a line break or another control character")
                    + ", or is not in Unicode NFC");
        }
        if (aName && NameCharacters.refused(value)) {
            throw new Refused(what + " has a character that changes the direction of text or shows as nothing");
        }
        if (value.codePointCount(0, value.length()) > max) {
            throw new Refused(what + " is longer than " + max + " characters");
        }
    }

    private static boolean filled(String value) {
        return value != null && !value.isBlank();
    }
}
