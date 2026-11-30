package org.apvgakasinay.donations;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.apvgakasinay.identity.Browser;
import org.apvgakasinay.ledger.DonorListing;
import org.apvgakasinay.ledger.LedgerWriteService;
import org.apvgakasinay.support.Json;
import org.apvgakasinay.support.Repo;
import org.junit.jupiter.api.Test;

/**
 * {@code GET /donors/recent} (contract 0.6.0, media-and-privacy.md 6.1): the recent donors of
 * all cases, for the home page. It is exactly what the case donor lists show, joined and cut,
 * and nothing more. The central test compares it with the union of those lists, read as a
 * client reads them, after every kind of change that decides what a list shows.
 */
class RecentDonorsIT extends DonationIntegration {

    private static final String RECENT = "/api/donors/recent";

    @org.springframework.beans.factory.annotation.Autowired
    private LedgerWriteService ledgerWrites;

    private Browser.Answer recent(String query, String language) {
        Browser browser = browser();
        if (language != null) {
            browser.extraHeaders.put("Accept-Language", language);
        }
        return browser.get(RECENT + (query == null ? "" : "?" + query));
    }

    private JsonNode items(String query, String language) {
        Browser.Answer answer = recent(query, language);
        assertThat(answer.status()).as(answer.body()).isEqualTo(200);
        assertValid("RecentDonorList", answer);
        return answer.json().get("items");
    }

    /**
     * The union of {@code GET /cases/{code}/donors} over every case code there is, every page,
     * newest first, as the recent read writes each one. A draft answers 404 and lists nothing.
     */
    private List<String> unionOfTheCaseLists(String language) {
        List<JsonNode> union = new ArrayList<>();
        for (String code : jdbc.sql("select code from aid_case order by code").query(String.class).list()) {
            Browser browser = browser();
            browser.extraHeaders.put("Accept-Language", language);
            Browser.Answer detail = browser.get("/api/cases/" + code);
            if (detail.status() == 404) {
                assertThat(browser.get("/api/cases/" + code + "/donors").status()).isEqualTo(404);
                continue;
            }
            String title = detail.json().at("/case/title").asText();
            for (int page = 1, pages = 1; page <= pages; page++) {
                JsonNode donors = browser.get("/api/cases/" + code + "/donors?pageSize=48&page=" + page).json();
                pages = donors.get("totalPages").asInt();
                for (JsonNode donor : donors.get("items")) {
                    union.add(Json.parse(Json.canonical(map("id", donor.get("id").asText(), "name", donor.get("name").isNull() ? null : donor.get("name").asText(),
                            "caseCode", code, "caseTitle", title, "date", donor.get("date").asText()))));
                }
            }
        }
        union.sort(Comparator.comparing((JsonNode d) -> d.get("date").asText()).thenComparing(d -> d.get("id").asText()).reversed());
        return union.stream().map(Json::canonical).toList();
    }

    private void assertTheSameAsTheCaseLists() {
        for (String language : List.of("en", "fr")) {
            List<String> union = unionOfTheCaseLists(language);
            List<String> recent = new ArrayList<>();
            items("limit=20", language).forEach(item -> recent.add(Json.canonical(item)));
            assertThat(recent).as(language).isEqualTo(union.subList(0, Math.min(20, union.size())));
        }
    }

    private Reported reportShown(String caseCode, long amount, String details, String mode, String publicName) {
        Map<String, Object> report = reportOf(caseCode, amount, details);
        report.put("payerName", "Payer Quillmore");
        report.put("paymentReference", "REF-PRIVATE-77");
        report.put("contact", "quillmore.payer@example.org");
        report.put("display", publicName == null ? map("mode", mode) : map("mode", mode, "publicName", publicName));
        return reported(post(visitor(), "/api/donations", body(report), key()));
    }

    // ------------------------------------------------------------------ what it shows

    @Test
    void theExampleListsExactlyWhatTheCaseListsShowAndNothingPrivate() {
        Browser.Answer answer = recent(null, null);
        assertThat(answer.status()).isEqualTo(200);
        assertValid("RecentDonorList", answer);
        // D4 is hidden; D3 is anonymous, so its name is null. The contract's example, exactly.
        assertThat(Json.canonical(answer.json())).isEqualTo(Json.canonical(contract.example("listRecentDonors")));
        assertThat(answer.body()).doesNotContain("PRIVATE-ANONYMOUS-DONOR").doesNotContain("PRIVATE-HIDDEN-DONOR").doesNotContain("D4")
                .doesNotContain("DRAFT-TITLE-902").doesNotContain("amount").doesNotContain("avatar").doesNotContain("/media/");
        // A public read: cached as the others are, never dependent on who asks.
        assertThat(answer.header("Cache-Control")).isEqualTo("no-cache");
        assertThat(answer.header("ETag")).isNotBlank();
        assertThat(answer.header("Content-Language")).isEqualTo("en");
        assertThat(answer.header("Vary")).contains("Accept-Language");
        assertThat(answer.headers().allValues("Set-Cookie")).isEmpty();
        assertTheSameAsTheCaseLists();
    }

    @Test
    void afterEveryKindOfChangeItIsTheUnionOfTheCaseLists() {
        String details = zelle();
        Staff owner = owner();
        advance(Duration.ofMinutes(1));
        String named = giftId(reportShown("HELP-904", 5000, details, "named", "Sample Wrenfield").reference());
        confirm(owner, reportFor(named), "HELP-904", 5000);
        assertTheSameAsTheCaseLists();

        advance(Duration.ofMinutes(1));
        Reported toFund = reportShown("FUND", 2500, details, "anonymous", null);
        confirm(owner, toFund, "FUND", 2500);
        advance(Duration.ofMinutes(1));
        Reported hidden = reportShown("HELP-901", 3000, details, "hidden", null);
        confirm(owner, hidden, "HELP-901", 3000);
        assertTheSameAsTheCaseLists();
        assertThat(items(null, null).toString()).doesNotContain(giftListing(hidden));

        // A reported gift that is not confirmed is in no list.
        advance(Duration.ofMinutes(1));
        Reported waiting = reportShown("HELP-904", 4000, details, "named", "Sample Unconfirmed");
        assertThat(items(null, null).toString()).doesNotContain("Sample Unconfirmed");

        // Show less (8.4): named to anonymous, then to hidden, applies at the next request.
        Browser.Answer less = owner.browser().post("/api/admin/donations/" + named + "/listing", body(map("listing", "anonymous")));
        assertThat(less.status()).as(less.body()).isEqualTo(200);
        assertThat(items(null, null).toString()).doesNotContain("Sample Wrenfield");
        assertTheSameAsTheCaseLists();
        owner.browser().post("/api/admin/donations/" + named + "/listing", body(map("listing", "hidden")));
        assertTheSameAsTheCaseLists();

        // A partial refund leaves the gift listed; a full reversal removes it, in both reads.
        advance(Duration.ofMinutes(1));
        Reported partly = reportShown("HELP-901", 6000, details, "named", "Sample Partly");
        String partlyId = confirm(owner, partly, "HELP-901", 6000).get("id").asText();
        advance(Duration.ofMinutes(1));
        Reported reversed = reportShown("HELP-901", 7000, details, "named", "Sample Reversed");
        String reversedId = confirm(owner, reversed, "HELP-901", 7000).get("id").asText();
        assertThat(post(owner.browser(), "/api/admin/donations/" + partlyId + "/refunds",
                body(map("amount", 1000, "refundedOn", TODAY, "note", "The donor asked for part of it back.")), key()).status()).isEqualTo(200);
        assertThat(post(owner.browser(), "/api/admin/donations/" + reversedId + "/reversals",
                body(map("amount", 7000, "reason", "not_received", "note", "Never arrived.")), key()).status()).isEqualTo(200);
        String now = items(null, null).toString();
        assertThat(now).contains("Sample Partly").doesNotContain("Sample Reversed");
        assertTheSameAsTheCaseLists();

        // Nothing private, ever: no payer name, contact, reference, account or amount.
        assertThat(now).doesNotContain("Quillmore").doesNotContain("REF-PRIVATE-77").doesNotContain("example.org")
                .doesNotContain("amount").doesNotContain("6000").doesNotContain("5000").doesNotContain("don_");
        assertThat(waiting).isNotNull();
    }

    @Test
    void aGiftOnADraftCaseIsListedNeitherThereNorHere() {
        // No operation confirms a gift for a draft, a published case never returns to draft, and
        // the database refuses a ledger entry on a draft even when the ledger is written directly.
        // The read still filters drafts out itself, as the case list answers 404 for one.
        long draft = jdbc.sql("select id from aid_case where code = 'HELP-902'").query(Long.class).single();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> ledgerWrites.recordDonation(draft, 5000, clock.now(), DonorListing.named("Sample Behindthedraft")))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(count("select count(*) from donation_listing where donor_name = 'Sample Behindthedraft'")).isZero();
        String shown = recent(null, null).body();
        assertThat(shown).doesNotContain("Sample Behindthedraft").doesNotContain("HELP-902").doesNotContain("DRAFT-TITLE-902");
        assertThat(recent(null, "fr").body()).doesNotContain("BROUILLON-TITRE-902");
        assertTheSameAsTheCaseLists();
    }

    // ------------------------------------------------------------------ order, limit, languages

    @Test
    void newestConfirmationFirstAndTheLimitCuts() {
        String details = zelle();
        Staff owner = owner();
        List<String> names = new ArrayList<>();
        for (int i = 1; i <= 14; i++) {
            advance(Duration.ofMinutes(1));
            String name = "Sample Order" + (char) ('A' + i - 1);
            names.add(0, name);
            // Reported in one order, confirmed in another: the order is that of confirmation.
            confirm(owner, reportShown(i % 2 == 0 ? "HELP-901" : "FUND", 1000 + i, details, "named", name), i % 2 == 0 ? "HELP-901" : "FUND", 1000 + i);
        }
        JsonNode standard = items(null, null);
        assertThat(standard).hasSize(12);
        List<String> shown = new ArrayList<>();
        standard.forEach(item -> shown.add(item.get("name").asText()));
        assertThat(shown).isEqualTo(names.subList(0, 12));
        List<String> dates = new ArrayList<>();
        standard.forEach(item -> dates.add(item.get("date").asText()));
        assertThat(dates).isSortedAccordingTo(Comparator.reverseOrder());
        assertThat(items("limit=1", null)).hasSize(1);
        assertThat(items("limit=1", null).get(0).get("name").asText()).isEqualTo(names.get(0));
        // 14 new and 4 from the example: 18, all of them under 20.
        assertThat(items("limit=20", null)).hasSize(18);
        assertTheSameAsTheCaseLists();
    }

    @Test
    void aLimitOutsideOneToTwentyOrNotAnIntegerIsRefusedAsPageSizeIs() {
        for (String limit : List.of("0", "21", "-1", "100000000000")) {
            Browser.Answer answer = recent("limit=" + limit, null);
            assertThat(answer.status()).as(limit).isEqualTo(400);
            assertThat(answer.code()).isEqualTo("validation_error");
            assertValid("Error", answer);
            assertThat(answer.json().at("/error/fields/0/name").asText()).isEqualTo("limit");
            assertThat(answer.fieldCode()).as(limit).isEqualTo("out_of_range");
        }
        for (String limit : List.of("abc", "1.5", "", "12a")) {
            Browser.Answer answer = recent("limit=" + limit, null);
            assertThat(answer.status()).as(limit).isEqualTo(400);
            assertThat(answer.code()).isEqualTo("validation_error");
            assertValid("Error", answer);
            assertThat(answer.fieldCode()).as(limit).isEqualTo("invalid_type");
        }
        // The same answers as the case list gives for pageSize.
        Browser.Answer pageSize = browser().get("/api/cases/HELP-901/donors?pageSize=abc");
        assertThat(pageSize.fieldCode()).isEqualTo("invalid_type");
        assertThat(recent("limit=abc", null).header("Cache-Control")).isEqualTo(pageSize.header("Cache-Control"));
        assertThat(items("limit=20", null)).hasSize(4);
    }

    @Test
    void titlesAreInTheLanguageAskedForAndTheFundHasItsOwn() {
        Browser.Answer fr = recent(null, "fr");
        assertThat(fr.header("Content-Language")).isEqualTo("fr");
        List<String> titles = new ArrayList<>();
        fr.json().get("items").forEach(item -> titles.add(item.get("caseCode").asText() + ": " + item.get("caseTitle").asText()));
        assertThat(titles).containsExactly("HELP-901: Des fournitures pour la rentrée", "HELP-901: Des fournitures pour la rentrée",
                "FUND: Fonds général", "HELP-903: Un abonnement de bus pour aller travailler");
        Browser.Answer en = recent(null, "en-US,en;q=0.9");
        assertThat(en.header("Content-Language")).isEqualTo("en");
        assertThat(en.json().at("/items/2/caseTitle").asText()).isEqualTo("General fund");
        // An unsupported language falls back as on every localized read.
        assertThat(recent(null, "de").header("Content-Language")).isEqualTo(browser().get("/api/cases/HELP-901").header("Content-Language"));
        // Different languages, different answers: the ETag differs too.
        assertThat(fr.header("ETag")).isNotEqualTo(en.header("ETag"));
    }

    @Test
    void anEmptyListWhenNoGiftIsConfirmedAnywhere() {
        Map<String, Object> fixture = Json.readMap(Repo.contract("fixtures/example.json"));
        fixture.put("ledger", List.of());
        importer.replaceAllData(fixture);
        Browser.Answer answer = recent(null, null);
        assertThat(answer.status()).isEqualTo(200);
        assertValid("RecentDonorList", answer);
        assertThat(answer.json().get("items")).isEmpty();
        assertThat(answer.json().size()).isEqualTo(1);
        // A reported gift waiting for review is not confirmed: still empty.
        reportShown("HELP-901", 5000, zelle(), "named", "Sample Waiting");
        assertThat(items(null, null)).isEmpty();
    }

    @Test
    void onlyGetAndHead() {
        Browser browser = browser();
        browser.csrf();
        Browser.Answer post = browser.post(RECENT, "{}");
        assertThat(post.status()).isEqualTo(405);
        assertThat(post.header("Allow")).contains("GET");
        assertThat(browser().send("HEAD", RECENT, null, null, null).status()).isEqualTo(200);
    }

    // ------------------------------------------------------------------ helpers

    private Reported reportFor(String giftId) {
        String reference = jdbc.sql("select reference from donation where public_id = :id").param("id", giftId).query(String.class).single();
        return new Reported(reference, null, null, null);
    }

    private String giftListing(Reported gift) {
        return jdbc.sql("""
                        select l.public_id from donation_listing l join donation d on d.ledger_entry_id = l.ledger_entry_id
                         where d.reference = :reference
                        """).param("reference", gift.reference()).query(String.class).single();
    }
}
