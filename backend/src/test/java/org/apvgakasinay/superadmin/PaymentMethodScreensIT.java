package org.apvgakasinay.superadmin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import org.apvgakasinay.donations.internal.PaymentMethodAdministration;
import org.apvgakasinay.identity.Browser;
import org.junit.jupiter.api.Test;
import com.fasterxml.jackson.databind.JsonNode;

/** Section 3 of contract/tests/super-admin-acceptance.md, with 6.1 for its changes: payment methods in the browser (SA 3). */
class PaymentMethodScreensIT extends SuperAdminIntegration {

    private long ownerId(Staff owner) {
        return count("select id from account where email = '" + owner.email() + "'");
    }

    private List<String> publicOrder() {
        List<String> ids = new ArrayList<>();
        browser().get("/api/giving/methods").json().get("methods").forEach(method -> ids.add(method.get("id").asText()));
        return ids;
    }

    @Test
    void a3_1_theListShowsEveryMethodByPositionWithoutHistory() {
        String details = zelle();
        paymentMethods.create("wave_money", "Wave", "Wave", 2, "USD", "test-operator");
        report("FUND", 5000, details);
        Staff owner = owner();
        Browser.Answer list = owner.browser().get("/api/admin/payment-methods");
        assertThat(list.status()).isEqualTo(200);
        JsonNode methods = list.json().get("methods");
        assertThat(methods).hasSize(2);
        assertThat(methods.get(0).get("id").asText()).isEqualTo("zelle");
        assertThat(methods.get(0).get("active").asBoolean()).isTrue();
        assertThat(methods.get(0).get("currency").asText()).isEqualTo("XOF");
        assertThat(methods.get(0).get("currencyChangeable").asBoolean()).isFalse();
        assertThat(methods.get(0).at("/current/detailsId").asText()).isEqualTo(details);
        assertThat(methods.get(0).at("/current/publishedBy").isNull()).as("published by the operator").isTrue();
        assertThat(methods.get(1).get("id").asText()).isEqualTo("wave_money");
        assertThat(methods.get(1).get("active").asBoolean()).isFalse();
        assertThat(methods.get(1).get("currency").asText()).isEqualTo("USD");
        assertThat(methods.get(1).get("currencyChangeable").asBoolean()).isTrue();
        assertThat(methods.get(1).get("current").isNull()).isTrue();
        assertThat(methods.get(0).has("history")).isFalse();
        assertThat(methods.get(1).has("history")).isFalse();
        // The single read has the history.
        JsonNode one = owner.browser().get("/api/admin/payment-methods/zelle").json();
        assertThat(one.get("history")).hasSize(1);
    }

    @Test
    void a3_2_a3_3_aNewMethodIsInactiveAndLastAndAnIdentifierIsNeverReused() {
        zelle();
        Staff owner = owner();
        List<String> before = publicOrder();
        Browser.Answer created = change(owner, "/api/admin/payment-methods", "id", "wave_money", "labels", map("en", "Wave", "fr", "Wave"),
                "currency", "XOF");
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        assertThat(created.json().get("active").asBoolean()).isFalse();
        assertThat(created.json().get("position").asInt()).isEqualTo(2);
        assertThat(created.json().get("current").isNull()).isTrue();
        assertThat(created.json().get("history")).isEmpty();
        assertThat(created.json().get("attestation").isNull()).isTrue();
        assertThat(publicOrder()).isEqualTo(before);
        // 6.1: the owner as actor, with the method, its position and its currency.
        assertThat(count("select count(*) from audit_event where event_type = 'payment_method.created' and actor_account_id = " + ownerId(owner)
                + " and actor_operator is null and details ->> 'method' = 'wave_money' and details ->> 'position' = '2'"
                + " and details ->> 'currency' = 'XOF' and request_id is not null")).isEqualTo(1);

        // 3.3
        paymentMethods.create("old_way", "Old", "Ancien", 3, "XOF", "test-operator");
        assertError(change(owner, "/api/admin/payment-methods", "id", "zelle", "labels", map("en", "Zelle", "fr", "Zelle"), "currency", "XOF"), 409,
                "payment_method_exists");
        assertError(change(owner, "/api/admin/payment-methods", "id", "old_way", "labels", map("en", "Old", "fr", "Ancien"), "currency", "XOF"), 409,
                "payment_method_exists");
        assertFieldError(change(owner, "/api/admin/payment-methods", "id", "Wave", "labels", map("en", "Wave", "fr", "Wave"), "currency", "XOF"), "id",
                "invalid_format");
        assertFieldError(change(owner, "/api/admin/payment-methods", "id", "wave_two", "labels", map("en", "W".repeat(41), "fr", "Wave"), "currency",
                "XOF"), "labels.en", "too_long");
        Browser.Answer trailing = change(owner, "/api/admin/payment-methods", "id", "wave_two", "labels", map("en", "Wave", "fr", "Wave "), "currency",
                "XOF");
        assertThat(trailing.status()).isEqualTo(400);
        assertThat(trailing.json().at("/error/fields/0/name").asText()).isEqualTo("labels.fr");
        assertThat(count("select count(*) from payment_method")).isEqualTo(3);
    }

    @Test
    void a3_2b_creationsAndAnOrderAtTheSameInstantRunOneAfterTheOther() {
        zelle();
        Staff owner = owner();
        Staff second = staff("second.owner@example.org", "super_admin");
        Map<String, Object> first = with(owner, "id", "wave_money", "labels", map("en", "Wave", "fr", "Wave"), "currency", "XOF");
        Map<String, Object> other = with(second, "id", "orange_money", "labels", map("en", "Orange Money", "fr", "Orange Money"), "currency", "XOF");
        List<Browser.Answer> created = together(List.<Callable<Browser.Answer>>of(
                () -> owner.browser().post("/api/admin/payment-methods", body(first)),
                () -> second.browser().post("/api/admin/payment-methods", body(other))));
        nextCode();
        for (Browser.Answer answer : created) {
            assertThat(answer.status()).as(answer.body()).isEqualTo(201);
        }
        assertThat(jdbc.sql("select position from payment_method order by position").query(Integer.class).list()).containsExactly(1, 2, 3);

        // An order and a creation together: one after the other, never a 500.
        List<String> before = jdbc.sql("select id from payment_method order by position").query(String.class).list();
        List<String> reversed = new ArrayList<>(before);
        java.util.Collections.reverse(reversed);
        Map<String, Object> order = with(owner, "methodIds", reversed);
        Map<String, Object> third = with(second, "id", "cash_box", "labels", map("en", "Cash", "fr", "Espèces"), "currency", "XOF");
        List<Browser.Answer> answers = together(List.<Callable<Browser.Answer>>of(
                () -> owner.browser().post("/api/admin/payment-method-order", body(order)),
                () -> second.browser().post("/api/admin/payment-methods", body(third))));
        nextCode();
        assertThat(answers.get(1).status()).as(answers.get(1).body()).isEqualTo(201);
        List<String> after = new ArrayList<>(answers.get(0).status() == 200 ? reversed : before);
        if (answers.get(0).status() != 200) {
            assertError(answers.get(0), 409, "payment_method_state_conflict");
        }
        // Either way the new method is last.
        after.add("cash_box");
        assertThat(jdbc.sql("select id from payment_method order by position").query(String.class).list()).containsExactlyElementsOf(after);
    }

    /**
     * Scenario 3.3b, through the screens (contract 0.12.1, SA 3.2): the checks of a method's name as
     * built since 0.12.0. The definition file of the operator command is in SuperAdminOperatorTextIT.
     */
    @Test
    void a3_3b_aNameWithU2028_notInNfc_orThatIsACardNumber_isRefused() {
        Staff owner = owner();
        assertFieldError(change(owner, "/api/admin/payment-methods", "id", "wave_money", "labels", map("en", "Wave\u2028Mobile", "fr", "Wave"),
                "currency", "XOF"), "labels.en", "invalid_format");
        assertFieldError(change(owner, "/api/admin/payment-methods", "id", "wave_money", "labels", map("en", "Wave", "fr", "Cafe\u0301"),
                "currency", "XOF"), "labels.fr", "invalid_format");
        assertFieldError(change(owner, "/api/admin/payment-methods", "id", "wave_money", "labels", map("en", "4111 1111 1111 1111", "fr", "Wave"),
                "currency", "XOF"), "labels.en", "card_number");
        assertThat(count("select count(*) from payment_method where id = 'wave_money'")).isZero();
        assertThat(audited("payment_method.created")).isZero();
    }

    @Test
    void a3_4_aRenameShowsEverywhereAndTheSameNamesAreAConflict() {
        zelle();
        Staff owner = owner();
        paymentMethods.create("wave_money", "Wave", "Wave", 2, "XOF", "test-operator");
        paymentMethods.publishDetails("wave_money", sampleDetails("+227 90 00 00 01"), "test-operator");
        paymentMethods.activate("wave_money", null, "test-operator");
        Reported gift = report("FUND", 5000, currentDetails("wave_money"));
        Browser.Answer renamed = change(owner, "/api/admin/payment-methods/wave_money", "labels", map("en", "Wave Mobile", "fr", "Wave Mobile"));
        assertThat(renamed.status()).as(renamed.body()).isEqualTo(200);
        assertThat(renamed.json().at("/labels/en").asText()).isEqualTo("Wave Mobile");
        JsonNode shown = browser().get("/api/giving/methods").json().get("methods").get(1);
        assertThat(shown.at("/labels/en").asText()).isEqualTo("Wave Mobile");
        assertThat(shown.at("/labels/fr").asText()).isEqualTo("Wave Mobile");
        // The review names the method by its identifier; its names come from the list, now the new ones.
        assertThat(owner.browser().get("/api/admin/donations/" + giftId(gift.reference())).json().at("/method/id").asText()).isEqualTo("wave_money");
        assertThat(count("select count(*) from audit_event where event_type = 'payment_method.renamed' and details ->> 'previous_en' = 'Wave'"
                + " and details ->> 'new_en' = 'Wave Mobile' and actor_account_id = " + ownerId(owner))).isEqualTo(1);
        long outbox = count("select count(*) from email_outbox where kind = 'sa_method_renamed'");
        assertError(change(owner, "/api/admin/payment-methods/wave_money", "labels", map("en", "Wave Mobile", "fr", "Wave Mobile")), 409,
                "payment_method_state_conflict");
        assertThat(audited("payment_method.renamed")).isEqualTo(1);
        assertThat(count("select count(*) from email_outbox where kind = 'sa_method_renamed'")).isEqualTo(outbox);
    }

    @Test
    void a3_5_a3_6_theOrderIsSetInFullAndOnlyToANewOrder() {
        zelle();
        method("wave_money", 2);
        method("orange_money", 3);
        Staff owner = owner();
        Browser.Answer ordered = change(owner, "/api/admin/payment-method-order", "methodIds", List.of("orange_money", "wave_money", "zelle"));
        assertThat(ordered.status()).as(ordered.body()).isEqualTo(200);
        List<Integer> positions = new ArrayList<>();
        ordered.json().get("methods").forEach(method -> positions.add(method.get("position").asInt()));
        assertThat(positions).containsExactly(1, 2, 3);
        assertThat(publicOrder()).containsExactly("orange_money", "wave_money", "zelle");
        assertThat(count("select count(*) from audit_event where event_type = 'payment_method.order_set'"
                + " and details ->> 'previous' = 'zelle,wave_money,orange_money' and details ->> 'new' = 'orange_money,wave_money,zelle'")).isEqualTo(1);

        assertError(change(owner, "/api/admin/payment-method-order", "methodIds", List.of("orange_money", "wave_money")), 409,
                "payment_method_state_conflict");
        assertFieldError(change(owner, "/api/admin/payment-method-order", "methodIds", List.of("orange_money", "wave_money", "wave_money")),
                "methodIds", "invalid_value");
        assertError(change(owner, "/api/admin/payment-method-order", "methodIds", List.of("orange_money", "wave_money", "no_such")), 409,
                "payment_method_state_conflict");
        assertError(change(owner, "/api/admin/payment-method-order", "methodIds", List.of("orange_money", "wave_money", "zelle")), 409,
                "payment_method_state_conflict");
        assertThat(audited("payment_method.order_set")).isEqualTo(1);
    }

    @Test
    void a3_7_theCurrencyChangesUntilAGiftNamesTheMethod() {
        String details = zelle();
        report("FUND", 5000, details);
        paymentMethods.create("wave_money", "Wave", "Wave", 2, "XOF", "test-operator");
        Staff owner = owner();
        Browser.Answer euro = change(owner, "/api/admin/payment-methods/wave_money/currency", "currency", "EUR");
        assertThat(euro.status()).as(euro.body()).isEqualTo(200);
        assertThat(euro.json().get("currency").asText()).isEqualTo("EUR");
        assertError(change(owner, "/api/admin/payment-methods/zelle/currency", "currency", "EUR"), 409, "payment_method_currency_fixed");
        assertError(change(owner, "/api/admin/payment-methods/wave_money/currency", "currency", "EUR"), 409, "payment_method_state_conflict");
        assertThat(count("select count(*) from audit_event where event_type = 'payment_method.currency_set' and details ->> 'previous' = 'XOF'"
                + " and details ->> 'new' = 'EUR' and actor_account_id is not null")).isEqualTo(1);
    }

    @Test
    void a3_8_to_a3_11_detailsArePublishedOverTheVersionTheScreenShowed() {
        Staff owner = owner();
        Staff second = staff("second.owner@example.org", "super_admin");
        applied(owner, "/api/admin/payment-methods", "id", "wave_money", "labels", map("en", "Wave", "fr", "Wave"), "currency", "XOF");
        Browser.Answer first = change(owner, "/api/admin/payment-methods/wave_money/details", details(null, "+227 90 00 00 01"));
        assertThat(first.status()).as(first.body()).isEqualTo(201);
        String revision1 = first.json().at("/current/detailsId").asText();
        assertThat(first.json().at("/current/revision").asInt()).isEqualTo(1);
        assertThat(first.json().at("/current/publishedBy").asText()).isEqualTo("Sample Staff");
        assertThat(first.json().get("history")).hasSize(1);
        assertThat(count("select count(*) from payment_method_details where published_by_account_id = " + ownerId(owner))).isEqualTo(1);

        // 3.9
        advance(Duration.ofMinutes(5));
        Browser.Answer again = change(owner, "/api/admin/payment-methods/wave_money/details", details(revision1, "+227 90 00 00 02"));
        assertThat(again.status()).as(again.body()).isEqualTo(201);
        assertThat(again.json().at("/current/revision").asInt()).isEqualTo(2);
        JsonNode history = again.json().get("history");
        assertThat(history).hasSize(2);
        assertThat(history.get(0).get("revision").asInt()).isEqualTo(2);
        assertThat(history.get(1).get("supersededAt").asText()).isEqualTo(history.get(0).get("publishedAt").asText());
        String revision2 = again.json().at("/current/detailsId").asText();
        assertThat(count("select count(*) from audit_event where event_type = 'payment_method.details_published' and details ->> 'replaces' = '"
                + revision1 + "' and details ->> 'details' = '" + revision2 + "' and details ->> 'revision' = '2'")).isEqualTo(1);

        // 3.10: the second owner's screen still showed revision 1.
        assertError(change(second, "/api/admin/payment-methods/wave_money/details", details(revision1, "+227 90 00 00 03")), 409,
                "payment_details_stale");
        assertThat(count("select count(*) from payment_method_details")).isEqualTo(2);
        assertThat(second.browser().get("/api/admin/payment-methods/wave_money").json().at("/current/revision").asInt()).isEqualTo(2);

        // 3.11: both owners at the same instant over revision 2.
        Map<String, Object> one = with(owner, details(revision2, "+227 90 00 00 04"));
        Map<String, Object> two = with(second, details(revision2, "+227 90 00 00 05"));
        List<Browser.Answer> answers = together(List.<Callable<Browser.Answer>>of(
                () -> owner.browser().post("/api/admin/payment-methods/wave_money/details", body(one)),
                () -> second.browser().post("/api/admin/payment-methods/wave_money/details", body(two))));
        nextCode();
        assertThat(answers.stream().filter(answer -> answer.status() == 201).count()).as(answers.toString()).isEqualTo(1);
        Browser.Answer refused = answers.stream().filter(answer -> answer.status() != 201).findFirst().orElseThrow();
        assertError(refused, 409, "payment_details_stale");
        assertThat(count("select count(*) from payment_method_details")).isEqualTo(3);
        assertThat(count("select count(*) from payment_method_details where superseded_at is null")).isEqualTo(1);
    }

    @Test
    void a3_12_detailsOutsideTheRulesAreRefusedFieldByField() {
        Staff owner = owner();
        paymentMethods.create("wave_money", "Wave", "Wave", 1, "XOF", "test-operator");
        Map<String, Object> field = map("labels", map("en", "Send to", "fr", "Envoyer à"), "value", "+227 90 00 00 01", "format", "text");
        Map<String, Object> instructions = map("en", "Send it.", "fr", "Envoyez-le.");
        List<Object[]> refused = List.of(
                new Object[] {List.of(field, field, field, field, field, field, field), instructions, "recipient"},
                new Object[] {List.of(), instructions, "recipient"},
                new Object[] {List.of(map("labels", map("en", "Pay", "fr", "Payer"), "value", "http://pay.example/wave", "format", "link")), instructions,
                        "recipient[0].value"},
                new Object[] {List.of(map("labels", map("en", "Pay", "fr", "Payer"), "value", "https://user:pw@pay.example/wave", "format", "link")),
                        instructions, "recipient[0].value"},
                new Object[] {List.of(map("labels", map("en", "Send to", "fr", "Envoyer à"), "value", "9".repeat(201), "format", "text")), instructions,
                        "recipient[0].value"},
                new Object[] {List.of(field), map("en", "x".repeat(2001), "fr", "Envoyez-le."), "instructions.en"},
                new Object[] {List.of(map("labels", map("en", "Send\u0007to", "fr", "Envoyer à"), "value", "+227", "format", "text")), instructions,
                        "recipient[0].labels.en"});
        int address = 0;
        for (Object[] attempt : refused) {
            owner.browser().address = "10.249.0." + ++address;
            Browser.Answer answer = change(owner, "/api/admin/payment-methods/wave_money/details", "replaces", null, "instructions", attempt[1],
                    "recipient", attempt[0]);
            assertThat(answer.status()).as(answer.body()).isEqualTo(400);
            assertThat(answer.json().at("/error/fields/0/name").asText()).as(answer.body()).isEqualTo(attempt[2]);
        }
        assertThat(count("select count(*) from payment_method_details")).isZero();
        // A link that is an https address is accepted.
        Browser.Answer link = change(owner, "/api/admin/payment-methods/wave_money/details", "replaces", null, "instructions", instructions,
                "recipient", List.of(map("labels", map("en", "Pay", "fr", "Payer"), "value", "https://pay.example/wave", "format", "link")));
        assertThat(link.status()).as(link.body()).isEqualTo(201);
    }

    @Test
    void a3_13_a3_14_activationInTheTestProfileAndItsConflicts() {
        Staff owner = owner();
        paymentMethods.create("wave_money", "Wave", "Wave", 1, "XOF", "test-operator");
        // 3.14: no details yet.
        assertError(change(owner, "/api/admin/payment-methods/wave_money/activate"), 409, "payment_details_missing");
        paymentMethods.publishDetails("wave_money", sampleDetails("+227 90 00 00 01"), "test-operator");
        // In the test profile, as in dev, without an attestation.
        Browser.Answer activated = change(owner, "/api/admin/payment-methods/wave_money/activate");
        assertThat(activated.status()).as(activated.body()).isEqualTo(200);
        assertThat(activated.json().get("active").asBoolean()).isTrue();
        assertThat(activated.json().get("attestation").isNull()).isTrue();
        assertError(change(owner, "/api/admin/payment-methods/wave_money/activate"), 409, "payment_method_state_conflict");
        assertThat(change(owner, "/api/admin/payment-methods/wave_money/deactivate").status()).isEqualTo(200);
        assertError(change(owner, "/api/admin/payment-methods/wave_money/deactivate"), 409, "payment_method_state_conflict");

        // An attestation given is checked here too: never dated after today in the organization's time zone (N4).
        String tomorrow = paymentMethods.today().plusDays(1).toString();
        assertFieldError(change(owner, "/api/admin/payment-methods/wave_money/activate", "attestation", attestation(tomorrow)),
                "attestation.checkedOn", "out_of_range");
        assertThatThrownBy(() -> paymentMethods.activate("wave_money",
                new PaymentMethodAdministration.Attestation("Sample Checker", paymentMethods.today().plusDays(1), "Terms read"), "test-operator"))
                .isInstanceOf(PaymentMethodAdministration.Refused.class);
        String today = paymentMethods.today().toString();
        Browser.Answer attested = change(owner, "/api/admin/payment-methods/wave_money/activate", "attestation", attestation(today));
        assertThat(attested.status()).as(attested.body()).isEqualTo(200);
        assertThat(attested.json().at("/attestation/checkedBy").asText()).isEqualTo("Sample Checker");
        assertThat(attested.json().at("/attestation/checkedOn").asText()).isEqualTo(today);
        assertThat(count("select count(*) from audit_event where event_type = 'payment_method.activated' and details ->> 'attested' = 'true'"
                + " and details ->> 'eligibility_checked_on' = '" + today + "' and actor_account_id is not null")).isEqualTo(1);
    }

    @Test
    void a3_15_aGiftOverSupersededDetailsIsAcceptedForADay() {
        Staff owner = owner();
        String revision1 = waveWithDetails(owner);
        applied(owner, "/api/admin/payment-methods/wave_money/activate");
        applied(owner, "/api/admin/payment-methods/wave_money/details", details(revision1, "+227 90 00 00 02"));
        advance(Duration.ofHours(23));
        Map<String, Object> report = reportOf("FUND", 5000, revision1);
        report.put("paidOn", paymentMethods.today().toString());
        Browser guest = visitor();
        Reported gift = reported(post(guest, "/api/donations", body(report), key()));
        // A day later the owner's session has ended: signed in again.
        assertThat(signedInAgain(owner).get("/api/admin/donations/" + giftId(gift.reference())).json().get("flags").toString())
                .contains("superseded_details");
        advance(Duration.ofHours(1).plusMinutes(1));
        report.put("paidOn", paymentMethods.today().toString());
        assertError(post(visitor(), "/api/donations", body(report), key()), 409, "payment_details_changed");
    }

    @Test
    void a3_16_theOperatorSeesTheBrowsersChangesAndTheScreensTheOperators() {
        Staff owner = owner();
        waveWithDetails(owner);
        applied(owner, "/api/admin/payment-methods/wave_money/activate");
        // The operator's API sees the browser's method, and its changes show in the screens.
        assertThat(paymentMethods.exists("wave_money")).isTrue();
        assertThat(paymentMethods.current("wave_money").revision()).isEqualTo(1);
        paymentMethods.deactivate("wave_money", "test-operator");
        paymentMethods.publishDetails("wave_money", sampleDetails("+227 90 00 00 09"), "test-operator");
        JsonNode shown = owner.browser().get("/api/admin/payment-methods/wave_money").json();
        assertThat(shown.get("active").asBoolean()).isFalse();
        assertThat(shown.at("/current/revision").asInt()).isEqualTo(2);
        assertThat(shown.at("/current/publishedBy").isNull()).isTrue();
        assertThat(shown.at("/history/1/publishedBy").asText()).isEqualTo("Sample Staff");
        assertThat(count("select count(*) from audit_event where event_type = 'payment_method.deactivated' and actor_operator = 'test-operator'"
                + " and actor_account_id is null")).isEqualTo(1);
    }

    @Test
    void a3_17_anUnknownMethodIsNotFoundOnEveryOperation() {
        zelle();
        Staff owner = owner();
        assertError(owner.browser().get("/api/admin/payment-methods/no_such"), 404, "payment_method_not_found");
        List<Object[]> changes = List.of(
                new Object[] {"/api/admin/payment-methods/no_such", new Object[] {"labels", map("en", "X", "fr", "X")}},
                new Object[] {"/api/admin/payment-methods/no_such/currency", new Object[] {"currency", "EUR"}},
                new Object[] {"/api/admin/payment-methods/no_such/details", details(null, "+227")},
                new Object[] {"/api/admin/payment-methods/no_such/activate", new Object[] {}},
                new Object[] {"/api/admin/payment-methods/no_such/deactivate", new Object[] {}});
        for (Object[] change : changes) {
            assertError(change(owner, (String) change[0], (Object[]) change[1]), 404, "payment_method_not_found");
        }
        assertThat(audited("reauth.refused")).isZero();
    }
}
