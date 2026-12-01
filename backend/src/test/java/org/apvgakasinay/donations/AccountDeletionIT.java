package org.apvgakasinay.donations;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import org.apvgakasinay.identity.Browser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * Section 4 of contract/tests/account-acceptance.md: a donor deleting their own account
 * (contract/donor-accounts.md 5). In the donations tests because what happens to the gifts is the
 * point: they stay counted and listed, unlinked.
 */
@ExtendWith(OutputCaptureExtension.class)
class AccountDeletionIT extends DonationIntegration {

    private static final String EMAIL = "leaving.donor@example.org";

    private static Browser.Answer delete(Browser browser, String password, Boolean hide) {
        Map<String, Object> body = map("currentPassword", password);
        if (hide != null) {
            body.put("hideNameOnGifts", hide);
        }
        return browser.post("/api/me/delete", body(body));
    }

    /** A donor with a named and an anonymous gift, both confirmed, a shown picture and a second session. */
    private record Leaving(Browser browser, Browser second, Reported named, Reported anonymous, String pictureUrl, String accountId) {
    }

    private Leaving leaving(Staff owner, String details) {
        Browser donor = donor(EMAIL);
        Map<String, Object> report = reportOf("HELP-901", 5000, details);
        report.put("display", map("mode", "named", "publicName", "Leaving Named"));
        Reported named = reported(post(donor, "/api/donations", body(report), key()));
        Reported anonymous = reported(post(donor, "/api/donations", body(reportOf("HELP-901", 2000, details)), key()));
        confirm(owner, named, "HELP-901", 5000);
        confirm(owner, anonymous, "HELP-901", 2000);
        assertThat(donor.sendBytes("POST", "/api/me/picture", Pictures.jpeg(300, 300), "image/jpeg", donor.token).status()).isEqualTo(200);
        Browser.Answer shown = donor.post("/api/me/picture/settings", body(map("shown", true, "description", map("text", "A smile", "language", "en"))));
        assertThat(shown.status()).isEqualTo(200);
        Browser second = browser();
        assertThat(second.login(EMAIL, PASSWORD).status()).isEqualTo(200);
        String accountId = donor.get("/api/me").json().get("id").asText();
        return new Leaving(donor, second, named, anonymous, shown.json().get("url").asText(), accountId);
    }

    @Test
    void m4_1_m4_2_m4_4_deletedGiftsStayCountedAndListedAndNothingOfThePersonRemains() {
        String details = zelle();
        Staff owner = owner();
        Leaving leaving = leaving(owner, details);
        JsonNode before = publicCase("HELP-901");
        long platform = browser().get("/api/stats").json().get("received").asLong();

        Browser.Answer deleted = delete(leaving.browser(), PASSWORD, false);
        assertThat(deleted.status()).as(deleted.body()).isEqualTo(204);
        assertThat(deleted.headers().allValues("Set-Cookie").toString()).contains("Max-Age=0");
        assertThat(leaving.browser().sessionId).isNull();
        assertError(leaving.second().get("/api/me"), 401, "unauthenticated");
        assertThat(count("select count(*) from spring_session where principal_name = '" + leaving.accountId() + "'")).isZero();

        // Every total, ledger and donor list as before; the named gift still by name, without a picture.
        JsonNode after = publicCase("HELP-901");
        assertThat(after.at("/case/received").asLong()).isEqualTo(before.at("/case/received").asLong());
        assertThat(after.get("donors").toString()).isEqualTo(before.get("donors").toString().replace(
                "\"avatarUrl\":\"" + leaving.pictureUrl() + "\",\"avatarAlt\":\"A smile\",\"avatarAltLanguage\":\"en\"", "\"avatarUrl\":null"));
        assertThat(after.get("donors").toString()).contains("Leaving Named").doesNotContain("avatarAlt");
        assertThat(browser().get("/api/stats").json().get("received").asLong()).isEqualTo(platform);
        assertThat(count("select count(*) from donation where account_id is not null")).isZero();
        assertThat(browser().get(leaving.pictureUrl()).status()).isEqualTo(404);

        // The tombstone: identifiers and instants only.
        Map<String, Object> row = jdbc.sql("select * from account where public_id = :id").param("id", leaving.accountId()).query().singleRow();
        assertThat(row.get("email")).isNull();
        assertThat(row.get("email_normalized")).isNull();
        assertThat(row.get("display_name")).isNull();
        assertThat(row.get("locale")).isNull();
        assertThat(row.get("enabled")).isEqualTo(false);
        assertThat(row.get("deleted_at")).isNotNull();
        assertThat(count("select count(*) from account_password p join account a on a.id = p.account_id where a.public_id = '"
                + leaving.accountId() + "'")).isZero();
        assertThat(count("select count(*) from account_picture")).isZero();
        assertThat(leaving.second().login(EMAIL, PASSWORD).status()).isEqualTo(401);
    }

    @Test
    void m4_3_withHideNameOnGiftsTheNamedGiftLosesItsName() {
        String details = zelle();
        Staff owner = owner();
        Leaving leaving = leaving(owner, details);
        long received = publicCase("HELP-901").at("/case/received").asLong();
        assertThat(delete(leaving.browser(), PASSWORD, true).status()).isEqualTo(204);
        // The two gifts of this donor; the fixture's own sample donors of HELP-901 are as they were.
        List<JsonNode> theirs = new java.util.ArrayList<>();
        publicCase("HELP-901").get("donors").forEach(donor -> {
            if (donor.get("id").asText().startsWith("lst_")) {
                theirs.add(donor);
            }
        });
        assertThat(theirs).hasSize(2);
        theirs.forEach(donor -> assertThat(donor.get("name").isNull()).as(donor.toString()).isTrue());
        assertThat(publicCase("HELP-901").get("donors").toString()).contains("Sample Donor Two");
        assertThat(publicCase("HELP-901").at("/case/received").asLong()).isEqualTo(received);
        JsonNode detail = owner.browser().get("/api/admin/donations/" + giftId(leaving.named().reference())).json();
        assertThat(detail.at("/display/mode").asText()).isEqualTo("anonymous");
        assertThat(detail.get("linkedAccount").asBoolean()).isFalse();
        assertThat(detail.get("history").toString()).contains("listing_restricted");
        assertThat(count("select count(*) from audit_event where event_type = 'donation.listing_restricted' and details ->> 'by' = 'account_deletion'"))
                .isEqualTo(1);
    }

    /**
     * Review finding F1: a gift not confirmed yet that asks to be listed by name loses that request
     * with the account when the donor chose to hide names, so confirming it "as the donor asked"
     * never shows the name. A rejected one, reopened and confirmed, likewise.
     */
    @Test
    void m4_3_aNamedGiftNotYetConfirmedIsConfirmedWithoutTheNameAfterADeletionThatHidNames() {
        String details = zelle();
        Staff owner = owner();
        Browser donor = donor(EMAIL);
        Map<String, Object> waiting = reportOf("HELP-904", 1500, details);
        waiting.put("display", map("mode", "named", "publicName", "Waiting Named"));
        Reported reported = reported(post(donor, "/api/donations", body(waiting), key()));
        Map<String, Object> refused = reportOf("HELP-904", 1600, details);
        refused.put("display", map("mode", "named", "publicName", "Refused Named"));
        Reported rejected = reported(post(donor, "/api/donations", body(refused), key()));
        String rejectedId = giftId(rejected.reference());
        assertThat(owner.browser().post("/api/admin/donations/" + rejectedId + "/reject", body(map("reason", "not_received"))).status())
                .isEqualTo(200);

        assertThat(delete(donor, PASSWORD, true).status()).isEqualTo(204);
        confirm(owner, reported, "HELP-904", 1500);
        assertThat(owner.browser().postEmpty("/api/admin/donations/" + rejectedId + "/reopen").status()).isEqualTo(200);
        confirm(owner, rejected, "HELP-904", 1600);

        JsonNode donors = publicCase("HELP-904").get("donors");
        assertThat(donors).hasSize(2);
        donors.forEach(listed -> assertThat(listed.get("name").isNull()).as(listed.toString()).isTrue());
        assertThat(donors.toString()).doesNotContain("Waiting Named").doesNotContain("Refused Named");
        JsonNode detail = owner.browser().get("/api/admin/donations/" + giftId(reported.reference())).json();
        assertThat(detail.get("history").toString()).contains("listing_restricted");
        assertThat(count("select count(*) from audit_event where event_type = 'donation.listing_restricted' and details ->> 'by' = 'account_deletion'"))
                .isEqualTo(2);
        assertThat(count("select count(*) from donation where public_name is not null")).isZero();
    }

    @Test
    void m4_3_withoutHidingAWaitingNamedGiftKeepsItsName() {
        String details = zelle();
        Staff owner = owner();
        Browser donor = donor(EMAIL);
        Map<String, Object> waiting = reportOf("HELP-904", 1500, details);
        waiting.put("display", map("mode", "named", "publicName", "Waiting Named"));
        Reported reported = reported(post(donor, "/api/donations", body(waiting), key()));
        assertThat(delete(donor, PASSWORD, false).status()).isEqualTo(204);
        confirm(owner, reported, "HELP-904", 1500);
        assertThat(publicCase("HELP-904").at("/donors/0/name").asText()).isEqualTo("Waiting Named");
    }

    @Test
    void m4_5_theAddressSignsUpAgainAsANewAccountAndItsOldGiftsAreClaimedOnlyWithTheirCodes() {
        String details = zelle();
        Staff owner = owner();
        Leaving leaving = leaving(owner, details);
        assertThat(delete(leaving.browser(), PASSWORD, false).status()).isEqualTo(204);
        Browser again = donor(EMAIL);
        String newId = again.get("/api/me").json().get("id").asText();
        assertThat(newId).isNotEqualTo(leaving.accountId());
        assertThat(again.get("/api/me/donations").json().get("items")).isEmpty();
        Browser.Answer claimed = again.post("/api/me/donations/claim", body(map("trackingCode", leaving.named().trackingCode())));
        assertThat(claimed.status()).as(claimed.body()).isEqualTo(200);
        assertThat(again.get("/api/me/donations").json().get("totalItems").asLong()).isEqualTo(1);
    }

    @Test
    void m4_6_m4_9_aWrongPasswordChangesNothingAndIsCounted() {
        String details = zelle();
        Leaving leaving = leaving(owner(), details);
        Browser.Answer wrong = delete(leaving.browser(), OTHER_PASSWORD, false);
        assertError(wrong, 401, "invalid_credentials");
        assertThat(leaving.browser().get("/api/me").status()).isEqualTo(200);
        assertThat(count("select count(*) from account where deleted_at is not null")).isZero();
        assertThat(count("select count(*) from audit_event where event_type = 'account.deletion_refused'")).isEqualTo(1);
        // The account's password counter, shared with sign-in and password change: 20 failures in an hour.
        int refused = 1;
        Browser.Answer last = wrong;
        while (last.status() == 401 && refused < 40) {
            leaving.browser().address = "10.99.0." + refused;
            last = delete(leaving.browser(), OTHER_PASSWORD, false);
            refused++;
        }
        assertError(last, 429, "rate_limited");
        assertThat(count("select count(*) from account where deleted_at is not null")).isZero();
    }

    @Test
    void m4_7_m4_8_staffCannotDeleteThemselvesAndTheBodyIsClosed() {
        Staff admin = staff("sample.admin@example.org", "admin");
        Staff owner = owner();
        for (Staff staff : List.of(admin, owner)) {
            assertError(delete(staff.browser(), PASSWORD, false), 403, "forbidden");
        }
        assertThat(count("select count(*) from audit_event where event_type = 'staff.permission_refused' and details ->> 'operation' = 'POST /api/me/delete'"))
                .isEqualTo(2);
        Browser donor = donor("sample.donor@example.org");
        assertFieldError(delete(donor, PASSWORD, null), "hideNameOnGifts", "required");
        assertFieldError(donor.post("/api/me/delete", body(map("currentPassword", PASSWORD, "hideNameOnGifts", "yes"))), "hideNameOnGifts",
                "invalid_type");
        assertFieldError(donor.post("/api/me/delete", body(map("currentPassword", PASSWORD, "hideNameOnGifts", false,
                "accountId", "acc_7Yk2mQ9xT1bLw4RmN8cYp3"))), "accountId", "unknown_field");
        assertError(browser().post("/api/me/delete", body(map("currentPassword", PASSWORD, "hideNameOnGifts", false))), 403, "csrf_invalid");
        assertThat(count("select count(*) from account where deleted_at is not null")).isZero();
    }

    @Test
    void m4_10_aClaimRacingTheDeletionEitherCommitsBeforeOrIsRefused() {
        String details = zelle();
        Reported guest = report("FUND", 900, details);
        Browser donor = donor(EMAIL);
        Browser other = sameSessionOf(donor);
        List<Integer> statuses = together(List.of(
                () -> delete(donor, PASSWORD, false).status(),
                () -> other.post("/api/me/donations/claim", body(map("trackingCode", guest.trackingCode()))).status()));
        assertThat(statuses.get(0)).isEqualTo(204);
        // Whatever the order, nothing stays linked to the deleted account.
        assertThat(count("select count(*) from donation where account_id is not null")).isZero();
    }

    private static Browser sameSessionOf(Browser browser) {
        Browser copy = browser.copyOfCookie();
        copy.token = browser.token;
        return copy;
    }

    @Test
    void m4_11_oneRecordWithCountsAndNothingOfThePerson(CapturedOutput output) {
        String details = zelle();
        Leaving leaving = leaving(owner(), details);
        assertThat(delete(leaving.browser(), PASSWORD, false).status()).isEqualTo(204);
        JsonNode record = org.apvgakasinay.support.Json.parse(jdbc.sql(
                "select details::text from audit_event where event_type = 'account.deleted'").query(String.class).single());
        assertThat(record.get("gifts_unlinked").asText()).isEqualTo("2");
        assertThat(record.get("hide_name_on_gifts").asText()).isEqualTo("false");
        assertThat(record.get("listings_changed").asText()).isEqualTo("0");
        assertThat(record.get("picture_removed").asText()).isEqualTo("true");
        assertThat(record.get("sessions_ended").asText()).isEqualTo("all");
        assertThat(count("select count(*) from audit_event where details::text like '%" + EMAIL + "%'")).isZero();
        assertThat(output.getAll()).doesNotContain(EMAIL).doesNotContain(PASSWORD);
    }
}
