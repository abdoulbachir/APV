package org.apvgakasinay.siteadmin;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apvgakasinay.identity.Browser;
import org.junit.jupiter.api.Test;

/**
 * The M8 review's F4, as the owner decided on 2026-12-06: every "no white space at either end"
 * check refuses every Unicode white space, the no-break spaces U+00A0, U+2007 and U+202F included,
 * with 400 {@code invalid_format} on the field, as display names already were (TextRules.plainLine).
 * Inside a text they stay accepted. Over HTTP, field by field: a category's labels, the contact
 * form's name and message, a payment method's names, a recipient field's label and value, a case's
 * title. The team's texts are in team/TeamTextAndAuditIT; the operator commands and the
 * definition file in superadmin/SuperAdminOperatorTextIT.
 */
class OuterWhiteSpaceIT extends SiteAdminIntegration {

    private static final List<String> NO_BREAK = List.of("\u00A0", "\u2007", "\u202F");

    /** The value with each no-break space before it, then after it. */
    private static List<String> around(String value) {
        List<String> values = new ArrayList<>();
        for (String space : NO_BREAK) {
            values.add(space + value);
            values.add(value + space);
        }
        return values;
    }

    @Test
    void f4_aCategoryLabelInEnglishOrFrench() {
        Staff owner = owner();
        for (String wrong : around("Housing")) {
            assertFieldError(category(owner, "new-housing", wrong, "Logement neuf"), "labels.en", "invalid_format");
            assertFieldError(rename(owner, "food", wrong, "Alimentation"), "labels.en", "invalid_format");
        }
        for (String wrong : around("Logement")) {
            assertFieldError(category(owner, "new-housing", "New housing", wrong), "labels.fr", "invalid_format");
            assertFieldError(rename(owner, "food", "Food", wrong), "labels.fr", "invalid_format");
        }
        assertThat(count("select count(*) from category")).isEqualTo(9);
        assertThat(count("select count(*) from audit_event where event_type like 'category.%'")).isZero();
        // Inside a label: accepted, and kept as typed.
        Browser.Answer created = category(owner, "clean-water", "Clean\u00A0water", "Eau\u202Fpotable");
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        assertThat(rename(owner, "food", "Food\u2007aid", "Aide\u00A0alimentaire").status()).isEqualTo(200);
        assertThat(jdbc.sql("select label_en || '|' || label_fr from category where id = 'clean-water'").query(String.class).single())
                .isEqualTo("Clean\u00A0water|Eau\u202Fpotable");
    }

    @Test
    void f4_aLabelAlreadyStoredWithSuchASpaceIsLeftAsItIs() {
        Staff owner = owner();
        jdbc.sql("update category set label_en = 'Food\u00A0' where id = 'food'").update();
        assertThat(owner.browser().get("/api/admin/categories").body()).contains("\"Food\u00A0\"");
        assertThat(deactivate(owner, "food").status()).isEqualTo(200);
        assertThat(activate(owner, "food").status()).isEqualTo(200);
        assertThat(jdbc.sql("select label_en from category where id = 'food'").query(String.class).single()).isEqualTo("Food\u00A0");
    }

    @Test
    void f4_theContactFormsNameAndMessage() {
        // Each attempt from an address of its own: every attempt counts against its address (D12).
        for (String wrong : around("Sample Sender")) {
            assertFieldError(contact(sender(), message("name", wrong)), "name", "invalid_format");
        }
        for (String wrong : around("How are the cases on the site chosen?")) {
            assertFieldError(contact(sender(), message("message", wrong)), "message", "invalid_format");
        }
        assertThat(storedMessages()).isZero();
        sent(sender(), "name", "Sample\u00A0Sender", "message", "How are the cases\u202Fon the site chosen?");
        assertThat(jdbc.sql("select name from contact_message").query(String.class).single()).isEqualTo("Sample\u00A0Sender");
    }

    @Test
    void f4_aPaymentMethodsNamesAndARecipientFieldsLabelAndValue() {
        Staff owner = owner();
        for (String wrong : around("Wave")) {
            assertFieldError(change(owner, "/api/admin/payment-methods", "id", "wave_money", "labels", map("en", wrong, "fr", "Wave"),
                    "currency", "XOF"), "labels.en", "invalid_format");
        }
        assertThat(count("select count(*) from payment_method")).isZero();
        String detailsId = waveWithDetails(owner);
        for (String wrong : around("Wave")) {
            assertFieldError(change(owner, "/api/admin/payment-methods/wave_money", "labels", map("en", "Wave", "fr", wrong)), "labels.fr",
                    "invalid_format");
        }
        for (String wrong : around("Send to")) {
            assertFieldError(publish(owner, detailsId, wrong, "+227 90 00 00 02"), "recipient[0].labels.en", "invalid_format");
        }
        for (String wrong : around("+227 90 00 00 02")) {
            assertFieldError(publish(owner, detailsId, "Send to", wrong), "recipient[0].value", "invalid_format");
        }
        assertThat(currentDetails("wave_money")).as("the old details still shown").isEqualTo(detailsId);
        assertThat(jdbc.sql("select name_fr from payment_method where id = 'wave_money'").query(String.class).single()).isEqualTo("Wave");
        // Inside: accepted.
        assertThat(change(owner, "/api/admin/payment-methods/wave_money", "labels", map("en", "Wave\u00A0Money", "fr", "Wave\u202FMoney"))
                .status()).isEqualTo(200);
        Browser.Answer published = publish(owner, detailsId, "Send\u00A0to", "+227\u202F90 00 00 02");
        assertThat(published.status()).as(published.body()).isBetween(200, 201);
        assertThat(currentDetails("wave_money")).isNotEqualTo(detailsId);
    }

    private Browser.Answer publish(Staff owner, String replaces, String label, String value) {
        return change(owner, "/api/admin/payment-methods/wave_money/details", "replaces", replaces,
                "instructions", map("en", "Send your gift, then report it.", "fr", "Envoyez votre don, puis déclarez-le."),
                "recipient", List.of(map("labels", map("en", label, "fr", "Envoyer à"), "value", value, "format", "text")));
    }

    @Test
    void f4_aCasesTitle() {
        Staff owner = owner();
        long cases = count("select count(*) from aid_case");
        for (String wrong : around("School fees for a family")) {
            Map<String, Object> body = caseIn("food");
            body.put("title", map("en", wrong, "fr", null));
            assertFieldError(owner.browser().post("/api/admin/cases", body(body)), "title.en", "invalid_format");
        }
        assertThat(count("select count(*) from aid_case")).isEqualTo(cases);
        Map<String, Object> body = caseIn("food");
        body.put("title", map("en", "School\u00A0fees for a family", "fr", null));
        Browser.Answer draft = owner.browser().post("/api/admin/cases", body(body));
        assertThat(draft.status()).as(draft.body()).isEqualTo(201);
        assertThat(draft.json().at("/title/en").asText()).isEqualTo("School\u00A0fees for a family");
    }
}
