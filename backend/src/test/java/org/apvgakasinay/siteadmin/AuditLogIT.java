package org.apvgakasinay.siteadmin;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apvgakasinay.identity.Browser;
import org.junit.jupiter.api.Test;

/** Section 3 of contract/tests/site-admin-acceptance.md: the audit log (SI 3). */
class AuditLogIT extends SiteAdminIntegration {

    private static final Instant LONG_AGO = Instant.parse("2026-01-15T12:00:00Z");

    private static List<Long> ids(Browser.Answer page) {
        List<Long> ids = new ArrayList<>();
        page.json().get("events").forEach(event -> ids.add(event.get("id").asLong()));
        return ids;
    }

    private static Map<String, String> details(JsonNode event) {
        Map<String, String> details = new HashMap<>();
        event.get("details").forEach(detail -> details.put(detail.get("name").asText(), detail.get("value").asText()));
        return details;
    }

    private static JsonNode first(Browser.Answer page, String type) {
        for (JsonNode event : page.json().get("events")) {
            if (event.get("type").asText().equals(type)) {
                return event;
            }
        }
        throw new AssertionError("no " + type + " in " + page.body());
    }

    @Test
    void a3_1_aSearchGivesFiftyNewestFirstWithoutItsOwnRecordOrAddresses() {
        Staff owner = owner();
        for (int i = 0; i < 60; i++) {
            eventAt(LONG_AGO.plusSeconds(i), "sample.event", "success");
        }
        long before = count("select max(id) from audit_event");
        Browser.Answer page = search(owner);
        assertThat(page.status()).as(page.body()).isEqualTo(200);
        List<Long> ids = ids(page);
        assertThat(ids).hasSize(50).isSortedAccordingTo((a, b) -> Long.compare(b, a));
        assertThat(ids.get(0)).isEqualTo(before);
        assertThat(page.json().get("next").isTextual()).isTrue();
        for (JsonNode event : page.json().get("events")) {
            assertThat(event.has("clientAddress")).isFalse();
            assertThat(event.has("requestId")).isFalse();
            assertThat(event.has("target")).isTrue();
        }
        assertThat(page.body()).doesNotContain("audit.searched");
        assertThat(audited("audit.searched")).isEqualTo(1);
    }

    @Test
    void a3_2_olderUntilTheEndGivesEveryEventOnceAndRecordsNothingMore() {
        Staff owner = owner();
        for (int i = 0; i < 120; i++) {
            eventAt(LONG_AGO.plusSeconds(i), "sample.event", "success");
        }
        long newest = count("select max(id) from audit_event");
        long all = count("select count(*) from audit_event");
        Browser.Answer page = search(owner);
        List<Long> seen = new ArrayList<>(ids(page));
        int pages = 1;
        while (!page.json().get("next").isNull()) {
            // New events meanwhile change nothing in the pages that follow.
            eventAt(Instant.now(), "sample.event", "success");
            page = search(owner, "before", page.json().get("next").asText());
            assertThat(page.status()).as(page.body()).isEqualTo(200);
            seen.addAll(ids(page));
            pages++;
        }
        assertThat(pages).isEqualTo(3);
        assertThat(seen).doesNotHaveDuplicates().hasSize((int) all).isSortedAccordingTo((a, b) -> Long.compare(b, a));
        assertThat(seen.get(0)).isEqualTo(newest);
        assertThat(audited("audit.searched")).isEqualTo(1);
    }

    @Test
    void a3_2b_aCursorThisServerDidNotGiveForThisSearchIsRefused() {
        Staff owner = owner();
        Staff other = staff("other.owner@example.org", "super_admin");
        for (int i = 0; i < 60; i++) {
            eventAt(LONG_AGO.plusSeconds(i), "sample.event", i % 2 == 0 ? "success" : "refused");
        }
        String next = search(owner).json().get("next").asText();
        String refusedNext = search(owner, "kind", "other").json().get("next").asText();
        String othersNext = search(other).json().get("next").asText();
        long searches = audited("audit.searched");
        // Only the cursor exactly as issued. The signature is 43 base64url characters, whose last holds 2 bits
        // that no byte uses: all 4 spellings of it decode to the same signature, and the 3 not issued are
        // refused, as a changed character in the middle is. (The test of PR #64 changed the last character
        // once, to A or B, which sometimes left the signature as it was.)
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
        int last = alphabet.indexOf(next.charAt(next.length() - 1));
        List<String> changed = new ArrayList<>();
        for (int spelling = last & ~3; spelling < (last & ~3) + 4; spelling++) {
            if (spelling != last) {
                changed.add(next.substring(0, next.length() - 1) + alphabet.charAt(spelling));
            }
        }
        int middle = next.indexOf('.') + 22;
        changed.add(next.substring(0, middle) + alphabet.charAt((alphabet.indexOf(next.charAt(middle)) + 1) % 64) + next.substring(middle + 1));
        assertThat(changed).hasSize(4).doesNotContain(next);
        List<Browser.Answer> answers = new ArrayList<>();
        for (String cursor : changed) {
            answers.add(search(owner, "before", cursor));
        }
        answers.addAll(List.of(
                search(owner, "before", "48213"),
                search(owner, "before", refusedNext),
                search(owner, "before", next, "outcome", "refused"),
                search(owner, "before", othersNext),
                search(owner, "before", "not a cursor!")));
        for (Browser.Answer refused : answers) {
            assertFieldError(refused, "before", "invalid_value");
        }
        assertThat(search(owner, "before", 48213).status()).isEqualTo(400);
        assertThat(audited("audit.searched")).isEqualTo(searches);
        assertThat(search(owner, "before", next).status()).isEqualTo(200);
        assertThat(search(owner, "before", refusedNext, "kind", "other").status()).isEqualTo(200);
    }

    @Test
    void a3_3_eachKindByTheTable() {
        Staff owner = owner();
        Map<String, String> sample = new java.util.LinkedHashMap<>();
        sample.put("session.sign_in", "access");
        sample.put("account.password_changed", "access");
        sample.put("credential.redeem", "access");
        sample.put("credential.issued", "staff");
        sample.put("account.created", "staff");
        sample.put("reauth.refused", "staff");
        sample.put("email.opt_out", "email");
        sample.put("case.approved", "cases");
        sample.put("fund.text_changed", "cases");
        sample.put("donation.confirmed", "money");
        sample.put("money.refused", "money");
        sample.put("payment_method.details_published", "payment_methods");
        sample.put("exchange_rate.set", "payment_methods");
        sample.put("team.member_published", "team");
        sample.put("category.created", "categories");
        sample.put("contact.paused", "contact");
        sample.put("contact_message.deleted", "contact");
        sample.put("audit.event_opened", "audit");
        sample.put("nobody.placed_this", "other");
        Map<String, Long> inserted = new HashMap<>();
        sample.forEach((type, kind) -> inserted.put(type, eventAt(LONG_AGO, type, "success")));
        for (String kind : List.of("access", "email", "staff", "cases", "money", "payment_methods", "team", "categories", "contact", "audit",
                "other")) {
            Browser.Answer page = search(owner, "kind", kind);
            assertThat(page.status()).as(page.body()).isEqualTo(200);
            for (JsonNode event : page.json().get("events")) {
                assertThat(event.get("kind").asText()).as(event.toString()).isEqualTo(kind);
            }
            List<Long> found = ids(page);
            sample.forEach((type, itsKind) -> {
                if (itsKind.equals(kind)) {
                    assertThat(found).as(type).contains(inserted.get(type));
                } else {
                    assertThat(found).as(type + " is not " + kind).doesNotContain(inserted.get(type));
                }
            });
        }
        assertFieldError(search(owner, "kind", "everything"), "kind", "invalid_value");
    }

    @Test
    void a3_4_daysAreTheOrganizationsDays() {
        Staff owner = owner();
        // America/Chicago, UTC-6 in November: 2026-11-20 there runs from 06:00 UTC to 06:00 UTC the next day.
        long beforeMidnight = eventAt(Instant.parse("2026-11-20T05:59:59Z"), "sample.event", "success");
        long atMidnight = eventAt(Instant.parse("2026-11-20T06:00:00Z"), "sample.event", "success");
        long lastSecond = eventAt(Instant.parse("2026-11-21T05:59:59Z"), "sample.event", "success");
        long nextDay = eventAt(Instant.parse("2026-11-21T06:00:00Z"), "sample.event", "success");
        Browser.Answer day = search(owner, "from", "2026-11-20", "to", "2026-11-20");
        assertThat(ids(day)).containsExactly(lastSecond, atMidnight);
        assertThat(ids(search(owner, "from", "2026-11-21", "to", "2026-11-21"))).contains(nextDay).doesNotContain(lastSecond);
        assertThat(ids(search(owner, "to", "2026-11-19"))).contains(beforeMidnight).doesNotContain(atMidnight);
        assertThat(search(owner, "from", "2026-11-21", "to", "2026-11-20").status()).isEqualTo(400);
        assertFieldError(search(owner, "from", "2026-02-30"), "from", "invalid_format");
        assertFieldError(search(owner, "to", "20-11-2026"), "to", "invalid_format");
    }

    @Test
    void a3_5_thePersonFilterFindsWhereTheAccountActedOrWasActedOn() {
        Staff owner = owner();
        Staff admin = staff("sample.admin@example.org", "admin");
        Browser stranger = browser();
        assertError(stranger.login(admin.email(), "not the right passphrase"), 401, "invalid_credentials");
        Browser.Answer page = search(owner, "person", "Sample.Admin@example.org");
        assertThat(page.status()).as(page.body()).isEqualTo(200);
        String adminId = accountId(admin.email());
        for (JsonNode event : page.json().get("events")) {
            boolean actor = adminId.equals(event.at("/actor/accountId").asText());
            boolean target = adminId.equals(event.at("/target/accountId").asText());
            assertThat(actor || target).as(event.toString()).isTrue();
        }
        JsonNode failed = first(page, "session.sign_in");
        assertThat(failed.get("outcome").asText()).isEqualTo("failure");
        assertThat(failed.at("/actor/kind").asText()).isEqualTo("system");
        assertThat(failed.at("/target/kind").asText()).isEqualTo("account");
        assertThat(failed.at("/target/email").asText()).isEqualTo(admin.email());
        assertThat(failed.at("/target/displayName").asText()).isEqualTo("Sample Staff");
        assertThat(ids(search(owner, "person", "nobody.here@example.org"))).isEmpty();
        assertFieldError(search(owner, "person", "not an address"), "person", "invalid_format");
    }

    @Test
    void a3_5b_whoActedForTasksOperatorsAndRequests() {
        Staff owner = owner();
        // Signed in with password and code: the account acted, no target.
        Staff admin = staff("sample.admin@example.org", "admin");
        String adminId = accountId(admin.email());
        // A scheduled task's record, as the writers make it (RetentionIT, EvidenceFilesIT check the writers).
        jdbc.sql("insert into audit_event (event_type, outcome, details) values ('donation.evidence_deleted', 'success', '{\"task\":\"retention-task\",\"reason\":\"retention\"}')")
                .update();
        Browser.Answer page = search(owner);
        JsonNode created = first(page, "account.created");
        assertThat(created.at("/actor/kind").asText()).isEqualTo("operator");
        assertThat(created.at("/actor/operator").asText()).isEqualTo("test-operator");
        assertThat(created.at("/target/accountId").asText()).isEqualTo(adminId);
        JsonNode task = first(page, "donation.evidence_deleted");
        assertThat(task.at("/actor/kind").asText()).isEqualTo("system");
        assertThat(details(task)).containsEntry("task", "retention-task");
        for (JsonNode event : page.json().get("events")) {
            String type = event.get("type").asText();
            if (type.equals("session.sign_in") && event.get("outcome").asText().equals("success")
                    || type.equals("session.second_factor") || type.equals("mfa.enrolled")) {
                assertThat(event.at("/actor/kind").asText()).as(event.toString()).isEqualTo("account");
                assertThat(event.get("target").isNull()).as(event.toString()).isTrue();
            }
        }
        // A password changed by the signed-in administrator: the account as actor, no target.
        Browser.Answer changed = admin.browser().post("/api/auth/change-password", json("currentPassword", PASSWORD, "newPassword", OTHER_PASSWORD));
        assertThat(changed.status()).as(changed.body()).isEqualTo(204);
        JsonNode event = first(search(owner, "kind", "access"), "account.password_change");
        assertThat(event.at("/actor/accountId").asText()).isEqualTo(adminId);
        assertThat(event.get("target").isNull()).isTrue();
    }

    @Test
    void a3_6_theOutcomeFilter() {
        Staff owner = owner();
        eventAt(LONG_AGO, "reauth.refused", "refused");
        eventAt(LONG_AGO, "sample.event", "failure");
        Browser.Answer page = search(owner, "outcome", "refused");
        assertThat(page.json().get("events")).isNotEmpty().allSatisfy(event -> assertThat(event.get("outcome").asText()).isEqualTo("refused"));
        assertFieldError(search(owner, "outcome", "maybe"), "outcome", "invalid_value");
    }

    @Test
    void a3_7_anOpenedEventShowsItsAddressAndIsRecordedAboutItsAccount() {
        Staff owner = owner();
        Staff admin = staff("sample.admin@example.org", "admin");
        long signIn = jdbc.sql("select max(id) from audit_event where event_type = 'session.sign_in' and actor_account_id = :id")
                .param("id", accountNumber(admin.email())).query(Long.class).single();
        Browser.Answer opened = owner.browser().get("/api/admin/audit/events/" + signIn);
        assertThat(opened.status()).as(opened.body()).isEqualTo(200);
        assertThat(opened.json().get("clientAddress").asText()).isEqualTo(admin.browser().address);
        assertThat(opened.json().get("requestId").asText()).matches("[0-9a-f]{16}");
        assertThat(opened.json().get("kind").asText()).isEqualTo("access");
        assertThat(count("select count(*) from audit_event where event_type = 'audit.event_opened' and details ->> 'event' = '" + signIn + "'"
                + " and details ->> 'kind' = 'access' and actor_account_id = " + accountNumber(owner.email())
                + " and target_account_id = " + accountNumber(admin.email()))).isEqualTo(1);
        assertThat(jdbc.sql("select details::text from audit_event where event_type = 'audit.event_opened'").query(String.class).single())
                .doesNotContain(admin.browser().address).doesNotContain(admin.email());
        assertError(owner.browser().get("/api/admin/audit/events/999999999"), 404, "audit_event_not_found");
        assertFieldError(owner.browser().get("/api/admin/audit/events/0"), "eventId", "invalid_format");
        assertFieldError(owner.browser().get("/api/admin/audit/events/abc"), "eventId", "invalid_format");
        assertThat(audited("audit.event_opened")).isEqualTo(1);
    }

    @Test
    void a3_8_aSearchIsRecordedOnceWithTheAccountMatchedNeverTheAddressTyped() {
        Staff owner = owner();
        Staff admin = staff("sample.admin@example.org", "admin");
        for (int i = 0; i < 60; i++) {
            jdbc.sql("insert into audit_event (occurred_at, event_type, outcome, target_account_id) values (:at, 'sample.event', 'success', :id)")
                    .param("at", java.sql.Timestamp.from(LONG_AGO.plusSeconds(i))).param("id", accountNumber(admin.email())).update();
        }
        Browser.Answer page = search(owner, "person", admin.email(), "kind", "other", "from", "2026-01-01");
        String next = page.json().get("next").asText();
        Browser.Answer older = search(owner, "person", admin.email(), "kind", "other", "from", "2026-01-01", "before", next);
        assertThat(older.status()).as(older.body()).isEqualTo(200);
        assertThat(ids(older)).hasSize(10);
        owner.browser().get("/api/admin/audit/events/" + ids(older).get(0));
        assertThat(audited("audit.searched")).isEqualTo(1);
        assertThat(audited("audit.event_opened")).isEqualTo(1);
        Map<String, Object> searched = jdbc.sql("select target_account_id, details::text as details from audit_event where event_type = 'audit.searched'")
                .query().singleRow();
        assertThat(searched.get("target_account_id")).isEqualTo(accountNumber(admin.email()));
        assertThat((String) searched.get("details")).contains("\"kind\": \"other\"").contains("\"from\": \"2026-01-01\"")
                .contains("\"person\": \"account\"").doesNotContain(admin.email()).doesNotContain("example.org");
        // An address with no account: recorded as such, no target.
        search(owner, "person", "nobody.here@example.org");
        assertThat(count("select count(*) from audit_event where event_type = 'audit.searched' and details ->> 'person' = 'no_account'"
                + " and target_account_id is null")).isEqualTo(1);
        assertThat(everythingRecorded()).doesNotContain("nobody.here");
    }

    @Test
    void a3_9_aDeletedAccountIsShownAsDeleted() {
        Staff owner = owner();
        Browser donor = donor("sample.donor@example.org");
        donor.csrf();
        Browser.Answer deleted = donor.post("/api/me/delete", "{\"currentPassword\":\"" + PASSWORD + "\",\"hideNameOnGifts\":false}");
        assertThat(deleted.status()).as(deleted.body()).isBetween(200, 204);
        Browser.Answer page = search(owner, "kind", "access");
        boolean shown = false;
        for (JsonNode event : page.json().get("events")) {
            for (String side : List.of("actor", "target")) {
                JsonNode who = event.get(side);
                if (who != null && who.path("kind").asText().equals("deleted")) {
                    shown = true;
                    assertThat(who.size()).as(who.toString()).isEqualTo(1);
                }
            }
        }
        assertThat(shown).as(page.body()).isTrue();
        assertThat(page.body()).doesNotContain("sample.donor@example.org").doesNotContain("Sample Person");
    }

    @Test
    void a3_10_noSecretInAnyAnswerOrRecord() {
        Staff owner = owner();
        String typed = "someone.unknown@example.org";
        List<Browser.Answer> answers = new ArrayList<>(List.of(search(owner), search(owner, "person", typed)));
        long any = count("select max(id) from audit_event");
        answers.add(owner.browser().get("/api/admin/audit/events/" + any));
        for (Browser.Answer answer : answers) {
            assertThat(answer.body()).doesNotContain(PASSWORD).doesNotContain(owner.browser().sessionId).doesNotContain(owner.browser().token)
                    .doesNotContain(typed);
            assertThat(answer.path()).doesNotContain("@");
        }
        assertThat(everythingRecorded()).doesNotContain(typed);
    }

    @Test
    void a3_11a_otherMethodsAre405WithAllow() {
        Staff owner = owner();
        Browser.Answer get = owner.browser().get("/api/admin/audit/search");
        assertError(get, 405, "method_not_allowed");
        assertThat(get.header("Allow")).contains("POST");
        Browser.Answer post = owner.browser().post("/api/admin/audit/events/1", "{}");
        assertError(post, 405, "method_not_allowed");
        assertThat(post.header("Allow")).contains("GET");
    }
}
