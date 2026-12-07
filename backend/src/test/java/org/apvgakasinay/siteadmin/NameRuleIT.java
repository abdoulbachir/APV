package org.apvgakasinay.siteadmin;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.apvgakasinay.identity.Browser;
import org.junit.jupiter.api.Test;

/**
 * Section 6 of contract/tests/site-admin-acceptance.md over HTTP: the name rule of SI 6.1 (no
 * character that changes the direction of text or shows as nothing) in display names, identity
 * checks, payment method names and recipient labels and values. The operator commands and the
 * definition file are in superadmin/SuperAdminOperatorTextIT.
 */
class NameRuleIT extends SiteAdminIntegration {

    /** A right-to-left override, a zero-width space, a soft hyphen. */
    private static final List<String> REFUSED = List.of("‮", "​", "­");

    @Test
    void a6_1_aDisplayNameWithSuchACharacterIsRefusedOnTheStaffScreenAndAtSignUp() {
        Staff owner = owner();
        for (String c : REFUSED) {
            assertFieldError(change(owner, "/api/admin/staff", "email", "sample.helper@example.org", "displayName", "Sample" + c + "Helper",
                    "canDisburse", false, "locale", "en"), "displayName", "invalid_format");
        }
        assertThat(count("select count(*) from account where email = 'sample.helper@example.org'")).isZero();
        // Joiners stay allowed.
        assertThat(change(owner, "/api/admin/staff", "email", "sample.helper@example.org", "displayName", "Sample‌Helper‍",
                "canDisburse", false, "locale", "en").status()).isEqualTo(201);

        // Sign-up: finishing it with such a name.
        signUpRequest(visitor(), "sample.donor@example.org");
        String token = mailTo("sample.donor@example.org").token("/auth/verify-email");
        for (String c : REFUSED) {
            Browser confirming = visitor();
            assertFieldError(confirming.post("/api/auth/verify-email", json("token", token, "displayName", "Sample" + c + "Person", "password", PASSWORD)),
                    "displayName", "invalid_format");
        }
        assertThat(count("select count(*) from account where email = 'sample.donor@example.org'")).isZero();
        Browser confirming = visitor();
        assertThat(confirming.post("/api/auth/verify-email", json("token", token, "displayName", "Sample‍Person", "password", PASSWORD)).status())
                .isEqualTo(200);
    }

    @Test
    void a6_2_anIdentityCheckWithSuchACharacterIsRefused() {
        Staff owner = owner();
        staff("sample.admin@example.org", "admin");
        String admin = accountId("sample.admin@example.org");
        long issued = audited("credential.issued");
        for (String c : REFUSED) {
            for (String action : List.of("password-reset", "recovery")) {
                assertFieldError(change(owner, "/api/admin/staff/" + admin + "/" + action, "identityCheck", "met" + c + " in person"),
                        "identityCheck", "invalid_format");
            }
        }
        assertThat(audited("credential.issued")).as("no link issued").isEqualTo(issued);
        assertThat(count("select count(*) from audit_event where event_type = 'account.staff_recovery'")).isZero();
    }

    @Test
    void a6_3_paymentMethodNamesAndRecipientsWithSuchACharacterAreRefused() {
        Staff owner = owner();
        for (String c : REFUSED) {
            assertFieldError(change(owner, "/api/admin/payment-methods", "id", "wave_money", "labels", map("en", "Wa" + c + "ve", "fr", "Wave"),
                    "currency", "XOF"), "labels.en", "invalid_format");
        }
        String detailsId = waveWithDetails(owner);
        for (String c : REFUSED) {
            assertFieldError(change(owner, "/api/admin/payment-methods/wave_money", "labels", map("en", "Wave", "fr", "Wa" + c + "ve")),
                    "labels.fr", "invalid_format");
        }
        // 6.3b and 6.5: a recipient label or value with such a character, a card number, a value not in NFC.
        Object[][] wrong = {
                {"Send" + "‮" + " to", "+227 90 00 00 02", "recipient[0].labels.en", "invalid_format"},
                {"Send to", "+227 90​00 00 02", "recipient[0].value", "invalid_format"},
                {"Send to", "4111 1111 1111 1111", "recipient[0].value", "card_number"},
                {"Send to", "Café Wave", "recipient[0].value", "invalid_format"}};
        for (Object[] one : wrong) {
            Map<String, Object> body = map("replaces", detailsId,
                    "instructions", map("en", "Send your gift, then report it.", "fr", "Envoyez votre don, puis déclarez-le."),
                    "recipient", List.of(map("labels", map("en", one[0], "fr", "Envoyer à"), "value", one[1], "format", "text")));
            Browser.Answer refused = owner.browser().post("/api/admin/payment-methods/wave_money/details", body(with(owner, flat(body))));
            nextCode();
            assertThat(refused.status()).as(refused.body()).isEqualTo(400);
            assertThat(refused.fieldCode()).as(refused.body()).isEqualTo(one[3]);
            assertThat(refused.json().at("/error/fields/0/name").asText()).as(refused.body()).isEqualTo(one[2]);
        }
        assertThat(currentDetails("wave_money")).as("the old details still shown").isEqualTo(detailsId);
    }

    @Test
    void a6_5_aCardNumberAsARecipientLabelOrTheInstructionsIsRefused() {
        // Test 6.5 as worded after M8 (SI 6.2, SA 3.5): a recipient label and the instructions that are a payment card
        // number are refused with card_number on that field, like a value, each in turn; nothing is published.
        Staff owner = owner();
        String detailsId = waveWithDetails(owner);
        String card = "4111 1111 1111 1111";
        for (String field : List.of("recipient[0].labels.en", "recipient[0].labels.fr", "instructions.en", "instructions.fr")) {
            Map<String, Object> labels = map("en", "Send to", "fr", "Envoyer à");
            Map<String, Object> instructions = map("en", "Send your gift, then report it.", "fr", "Envoyez votre don, puis déclarez-le.");
            String language = field.substring(field.length() - 2);
            (field.startsWith("instructions") ? instructions : labels).put(language, card);
            Map<String, Object> body = map("replaces", detailsId, "instructions", instructions,
                    "recipient", List.of(map("labels", labels, "value", "+227 90 00 00 02", "format", "text")));
            Browser.Answer refused = change(owner, "/api/admin/payment-methods/wave_money/details", flat(body));
            assertFieldError(refused, field, "card_number");
            assertThat(refused.body().contains("4111")).as("the number echoed").isFalse();
        }
        assertThat(currentDetails("wave_money")).as("nothing published").isEqualTo(detailsId);
        assertThat(count("select count(*) from payment_method_details where method_id = 'wave_money'")).isEqualTo(1);
    }

    @Test
    void a6_4_anAccountWhoseStoredNameHasSuchACharacterStillWorks() {
        Staff owner = owner();
        Staff admin = staff("sample.admin@example.org", "admin");
        jdbc.sql("update account set display_name = 'Sample‮Admin' where email = 'sample.admin@example.org'").update();
        Browser again = signedInAgain(admin);
        assertThat(again.get("/api/me").json().get("displayName").asText()).isEqualTo("Sample‮Admin");
        assertThat(owner.browser().get("/api/admin/staff").body()).contains("Sample\u202EAdmin");
        String id = accountId(admin.email());
        assertThat(change(owner, "/api/admin/staff/" + id + "/can-disburse", "canDisburse", true).status()).isEqualTo(200);
        assertThat(jdbc.sql("select display_name from account where email = 'sample.admin@example.org'").query(String.class).single())
                .isEqualTo("Sample‮Admin");
    }

    private static Object[] flat(Map<String, Object> values) {
        Object[] pairs = new Object[values.size() * 2];
        int i = 0;
        for (Map.Entry<String, Object> entry : values.entrySet()) {
            pairs[i++] = entry.getKey();
            pairs[i++] = entry.getValue();
        }
        return pairs;
    }
}
