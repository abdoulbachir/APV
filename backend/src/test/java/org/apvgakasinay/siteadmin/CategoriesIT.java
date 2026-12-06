package org.apvgakasinay.siteadmin;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import org.apvgakasinay.identity.Browser;
import org.apvgakasinay.support.MailCatcher;
import org.junit.jupiter.api.Test;

/**
 * Section 2 of contract/tests/site-admin-acceptance.md: the categories (SI 2), on the example
 * fixture's nine categories, seven active. {@code water} is the new one ({@code food} exists).
 */
class CategoriesIT extends SiteAdminIntegration {

    private static final List<String> EXAMPLE = List.of("education", "medical", "housing", "family", "emergency", "other", "food", "transport",
            "retired");

    private List<String> ids(Browser.Answer list) {
        List<String> ids = new ArrayList<>();
        list.json().get("categories").forEach(node -> ids.add(node.get("id").asText()));
        return ids;
    }

    private Browser.Answer list(Staff owner) {
        return owner.browser().get("/api/admin/categories");
    }

    @Test
    void a2_1_theListGivesEveryCategoryByPositionWithItsCases() {
        Staff owner = owner();
        Browser.Answer list = list(owner);
        assertThat(list.status()).isEqualTo(200);
        assertThat(ids(list)).containsExactlyElementsOf(EXAMPLE);
        assertThat(list.json().at("/categories/6/cases").asLong()).as("food: HELP-904").isEqualTo(1);
        assertThat(list.json().at("/categories/7/active").asBoolean()).as("transport").isFalse();
        assertThat(list.json().at("/categories/0/labels/fr").asText()).isEqualTo("Éducation");
        assertThat(list.json().at("/categories/1/cases").asLong()).as("medical").isZero();
    }

    @Test
    void a2_2_aNewCategoryIsActiveLastPublicAndOfferedToTheCaseForm() {
        Staff owner = owner();
        Browser.Answer created = category(owner, "water", "Water", "Eau");
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        assertThat(created.json().get("position").asInt()).isEqualTo(10);
        assertThat(created.json().get("active").asBoolean()).isTrue();
        assertThat(created.json().get("cases").asLong()).isZero();
        assertThat(ids(list(owner))).last().isEqualTo("water");
        assertThat(publicCategories()).contains("water");
        Browser.Answer draft = owner.browser().post("/api/admin/cases", body(caseIn("water")));
        assertThat(draft.status()).as(draft.body()).isEqualTo(201);
        assertThat(list(owner).json().at("/categories/9/cases").asLong()).isEqualTo(1);
    }

    @Test
    void a2_3_anIdentifierIsNeverReusedNorMalformedAndThereAreAtMostAHundred() {
        Staff owner = owner();
        assertThat(category(owner, "water", "Water", "Eau").status()).isEqualTo(201);
        assertError(category(owner, "water", "Drinking water", "Eau potable"), 409, "category_exists");
        assertFieldError(category(owner, "Water", "Drinking water", "Eau potable"), "id", "invalid_format");
        assertFieldError(category(owner, "-water", "Drinking water", "Eau potable"), "id", "invalid_format");
        assertFieldError(category(owner, "a".repeat(33), "Drinking water", "Eau potable"), "id", "too_long");
        // 100 in all, the test's own made directly.
        for (int i = 11; i <= 100; i++) {
            jdbc.sql("insert into category (id, label_en, label_fr, position, active) values (:id, :en, :fr, :position, false)")
                    .param("id", "sample-" + i).param("en", "Sample " + i).param("fr", "Exemple " + i).param("position", i).update();
        }
        assertThat(count("select count(*) from category")).isEqualTo(100);
        assertError(category(owner, "seeds", "Seeds", "Semences"), 409, "category_limit_reached");
        assertThat(count("select count(*) from category")).isEqualTo(100);
    }

    @Test
    void a2_4_aLabelTakenInEitherLanguageIgnoringCaseIsRefused() {
        Staff owner = owner();
        assertError(category(owner, "water", "medical", "Eau"), 409, "category_label_taken");
        assertError(category(owner, "water", "Water", "SANTÉ"), 409, "category_label_taken");
        assertThat(count("select count(*) from category where id = 'water'")).isZero();
        // Another category's label in the other language is not taken (D1 compares within a language).
        assertThat(category(owner, "water", "Transport by water", "Medical").status()).isEqualTo(201);
    }

    @Test
    void a2_5_aLabelOutOfTheNameRuleIsRefusedNeverRepaired() {
        Staff owner = owner();
        for (String label : List.of("Wat‮er", "Wat​er", "Wat­er", "Wat\ter", "Wat er", "Café", " Water")) {
            assertFieldError(category(owner, "water", label, "Eau"), "labels.en", "invalid_format");
            assertFieldError(category(owner, "water", "Water", label), "labels.fr", "invalid_format");
        }
        assertFieldError(category(owner, "water", "W".repeat(41), "Eau"), "labels.en", "too_long");
        assertFieldError(category(owner, "water", "4111 1111 1111 1111", "Eau"), "labels.en", "card_number");
        assertThat(count("select count(*) from category where id = 'water'")).isZero();
        // Joiners stay allowed, as in every name (I&S 9.3).
        assertThat(category(owner, "water", "Water‌s", "Eau").status()).isEqualTo(201);
    }

    @Test
    void a2_6_aRenameShowsAtOnceAndTheSameNamesAgainIsAConflict() {
        Staff owner = owner();
        category(owner, "water", "Water", "Eau");
        Browser.Answer renamed = rename(owner, "water", "Drinking water", "Eau potable");
        assertThat(renamed.status()).as(renamed.body()).isEqualTo(200);
        assertThat(renamed.json().at("/labels/en").asText()).isEqualTo("Drinking water");
        assertError(rename(owner, "water", "Drinking water", "Eau potable"), 409, "category_state_conflict");
        assertThat(browser().get("/api/site").body()).contains("Eau potable");
        // Its own names in another case are not "taken" by itself.
        assertThat(rename(owner, "water", "DRINKING WATER", "Eau potable").status()).isEqualTo(200);
        assertError(rename(owner, "no-such", "Seeds", "Semences"), 404, "category_not_found");
    }

    @Test
    void a2_7_theOrderNamesEveryCategoryOnce() {
        Staff owner = owner();
        category(owner, "water", "Water", "Eau");
        List<String> wanted = new ArrayList<>(List.of("water"));
        wanted.addAll(EXAMPLE);
        Browser.Answer ordered = order(owner, wanted);
        assertThat(ordered.status()).as(ordered.body()).isEqualTo(200);
        assertThat(ids(ordered)).containsExactlyElementsOf(wanted);
        for (int i = 0; i < wanted.size(); i++) {
            assertThat(ordered.json().at("/categories/" + i + "/position").asInt()).isEqualTo(i + 1);
        }
        assertThat(publicCategories().get(0)).isEqualTo("water");
        assertError(order(owner, wanted), 409, "category_state_conflict");
        assertError(order(owner, wanted.subList(1, wanted.size())), 409, "category_state_conflict");
        List<String> twice = new ArrayList<>(wanted);
        twice.set(1, "water");
        assertFieldError(order(owner, twice), "categoryIds", "invalid_value");
    }

    @Test
    void a2_8_aDeactivatedCategoryStaysWithItsCasesButIsOfferedNoMore() {
        Staff owner = owner();
        // A draft in education before; HELP-901, public, is in education too.
        Browser.Answer draft = owner.browser().post("/api/admin/cases", body(caseIn("education")));
        assertThat(draft.status()).as(draft.body()).isEqualTo(201);
        String code = draft.json().get("code").asText();
        Browser.Answer off = deactivate(owner, "education");
        assertThat(off.status()).as(off.body()).isEqualTo(200);
        assertThat(off.json().get("active").asBoolean()).isFalse();
        assertThat(off.json().get("cases").asLong()).isEqualTo(2);
        // Still listed by the site, as inactive, while a public case uses it; the filter by it still works.
        var site = browser().get("/api/site").json().get("categories");
        boolean listedInactive = false;
        for (var node : site) {
            if (node.get("id").asText().equals("education")) {
                listedInactive = !node.get("active").asBoolean();
            }
        }
        assertThat(listedInactive).isTrue();
        assertThat(browser().get("/api/cases?category=education").body()).contains("HELP-901");
        // Not for a new case; kept by the case that has it.
        assertFieldError(owner.browser().post("/api/admin/cases", body(caseIn("education"))), "category", "invalid_value");
        Browser.Answer kept = owner.browser().post("/api/admin/cases/" + code, body(caseIn("education")));
        assertThat(kept.status()).as(kept.body()).isEqualTo(200);
    }

    @Test
    void a2_9_aDeactivatedCategoryNoPublicCaseUsesLeavesTheSite() {
        Staff owner = owner();
        assertThat(publicCategories()).contains("family");
        assertThat(deactivate(owner, "family").status()).isEqualTo(200);
        assertThat(publicCategories()).doesNotContain("family");
        assertThat(activate(owner, "family").status()).isEqualTo(200);
        assertThat(publicCategories()).contains("family");
    }

    @Test
    void a2_10_theLastActiveCategoryStays() {
        Staff owner = owner();
        for (String id : List.of("education", "medical", "housing", "family", "emergency", "other")) {
            assertThat(deactivate(owner, id).status()).as(id).isEqualTo(200);
        }
        assertError(deactivate(owner, "food"), 409, "category_last_active");
        assertThat(count("select count(*) from category where active")).isEqualTo(1);
    }

    @Test
    void a2_11_aChangeToWhatIsAlreadySoIsAConflictAndAnUnknownCategory404() {
        Staff owner = owner();
        assertError(activate(owner, "food"), 409, "category_state_conflict");
        assertError(deactivate(owner, "transport"), 409, "category_state_conflict");
        assertError(activate(owner, "no-such"), 404, "category_not_found");
        assertError(deactivate(owner, "no-such"), 404, "category_not_found");
        assertFieldError(activate(owner, "Not-an-id"), "categoryId", "invalid_format");
    }

    @Test
    void a2_12_changesAtTheSameInstantNeverBreakTheOrder() {
        Staff owner = owner();
        Browser second = sameSession(owner.browser());
        List<Browser.Answer> created = together(List.<Callable<Browser.Answer>>of(
                () -> category(owner, "water", "Water", "Eau"),
                () -> second.post("/api/admin/categories", body(map("id", "seeds", "labels", map("en", "Seeds", "fr", "Semences"))))));
        assertThat(created).allSatisfy(answer -> assertThat(answer.status()).as(answer.body()).isEqualTo(201));
        assertThat(jdbc.sql("select position from category where id in ('water', 'seeds') order by position").query(Integer.class).list())
                .containsExactly(10, 11);
        // A creation and an order read before it: the order applies to what it read, or is a conflict.
        List<String> read = ids(list(owner));
        List<String> reversed = new ArrayList<>(read);
        java.util.Collections.reverse(reversed);
        List<Browser.Answer> both = together(List.<Callable<Browser.Answer>>of(
                () -> category(owner, "tools", "Tools", "Outils"),
                () -> second.post("/api/admin/category-order", body(map("categoryIds", reversed)))));
        assertThat(both.get(0).status()).as(both.get(0).body()).isEqualTo(201);
        assertThat(both.get(1).status()).as(both.get(1).body()).isIn(200, 409);
        assertThat(count("select count(distinct position) from category")).isEqualTo(count("select count(*) from category"));
        assertThat(count("select count(*) from category")).isEqualTo(12);
    }

    @Test
    void a2_13_everyChangeIsAuditedWithItsValuesAndActorAndEmailsNoOne() {
        Staff owner = owner();
        long owners = accountNumber(owner.email());
        category(owner, "water", "Water", "Eau");
        rename(owner, "water", "Drinking water", "Eau potable");
        List<String> wanted = new ArrayList<>(List.of("water"));
        wanted.addAll(EXAMPLE);
        order(owner, wanted);
        deactivate(owner, "water");
        activate(owner, "water");
        String where = " and actor_account_id = " + owners + " and target_account_id is null and outcome = 'success'";
        assertThat(count("select count(*) from audit_event where event_type = 'category.created' and details ->> 'category' = 'water'"
                + " and details ->> 'label_en' = 'Water' and details ->> 'label_fr' = 'Eau' and details ->> 'position' = '10'" + where)).isEqualTo(1);
        assertThat(count("select count(*) from audit_event where event_type = 'category.renamed' and details ->> 'from_en' = 'Water'"
                + " and details ->> 'to_en' = 'Drinking water' and details ->> 'from_fr' = 'Eau' and details ->> 'to_fr' = 'Eau potable'" + where))
                .isEqualTo(1);
        assertThat(count("select count(*) from audit_event where event_type = 'category.order_set' and details ->> 'from' like 'education,%,water'"
                + " and details ->> 'to' like 'water,education,%'" + where)).isEqualTo(1);
        assertThat(count("select count(*) from audit_event where event_type in ('category.deactivated', 'category.activated')"
                + " and details ->> 'category' = 'water'" + where)).isEqualTo(2);
        assertThat(count("select count(*) from audit_event where event_type like 'category.%' and (client_address is null or request_id is null)"))
                .isZero();
        assertThat(count("select count(*) from email_outbox")).isZero();
        deliver();
        assertThat(MailCatcher.all()).isEmpty();
        // A refused change writes no category event.
        assertError(deactivate(owner, "transport"), 409, "category_state_conflict");
        assertThat(count("select count(*) from audit_event where event_type like 'category.%'")).isEqualTo(5);
    }

    @Test
    void a2_14_aCreationSentAgainAfterALostAnswerIsAConflict() {
        Staff owner = owner();
        assertThat(category(owner, "water", "Water", "Eau").status()).isEqualTo(201);
        assertError(category(owner, "water", "Water", "Eau"), 409, "category_exists");
        assertThat(ids(list(owner))).containsOnlyOnce("water");
    }

    @Test
    void a2_15_aCaseThatTakesACategoryAndItsDeactivationWaitForEachOther() {
        Staff owner = owner();
        // The deactivation first: the case waits for it and is refused as for any inactive category.
        Browser.Answer refused = whileLocked(
                () -> jdbc.sql("update category set active = false where id = 'housing'").update(),
                () -> owner.browser().post("/api/admin/cases", body(caseIn("housing"))));
        assertFieldError(refused, "category", "invalid_value");
        jdbc.sql("update category set active = true where id = 'housing'").update();
        // A draft changing to housing, held the same way.
        String code = owner.browser().post("/api/admin/cases", body(caseIn("medical"))).json().get("code").asText();
        Browser.Answer change = whileLocked(
                () -> jdbc.sql("update category set active = false where id = 'housing'").update(),
                () -> owner.browser().post("/api/admin/cases/" + code, body(caseIn("housing"))));
        assertFieldError(change, "category", "invalid_value");
        jdbc.sql("update category set active = true where id = 'housing'").update();
        // The case first: the deactivation waits for the case's transaction, then applies; the case keeps it.
        Browser.Answer off = whileLocked(
                () -> jdbc.sql("select active from category where id = 'housing' for share").query(Boolean.class).single(),
                () -> deactivate(owner, "housing"));
        assertThat(off.status()).as(off.body()).isEqualTo(200);
    }
}
