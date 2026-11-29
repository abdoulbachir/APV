package org.apvgakasinay.team;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.apvgakasinay.donations.Pictures;
import org.apvgakasinay.identity.Browser;
import org.junit.jupiter.api.Test;

/**
 * Sections 7 and 10 of contract/tests/team-acceptance.md: who may manage the team, the order of
 * checks, the headers, and the limits of decision 6.
 */
class TeamPermissionsIT extends TeamIntegration {

    private record Operation(String method, String path, String body, String type) {
    }

    private static final String SOME_ID = "mem_0000000000000000000000";

    /** The ten staff operations, each with a valid body, on a member identifier. */
    private static List<Operation> operations(String id) {
        String text = body(memberBody("A Person"));
        return List.of(
                new Operation("GET", "/api/admin/team/members", null, null),
                new Operation("POST", "/api/admin/team/members", text, "application/json"),
                new Operation("POST", "/api/admin/team/order", body(map("memberIds", List.of(id))), "application/json"),
                new Operation("POST", "/api/admin/team/members/" + id, text, "application/json"),
                new Operation("POST", "/api/admin/team/members/" + id + "/publish", body(map("consentAttested", true, "photoConsentAttested", false)), "application/json"),
                new Operation("POST", "/api/admin/team/members/" + id + "/unpublish", null, null),
                new Operation("POST", "/api/admin/team/members/" + id + "/delete", null, null),
                new Operation("GET", "/api/admin/team/members/" + id + "/photo", null, null),
                new Operation("POST", "/api/admin/team/members/" + id + "/photo", null, "image/png"),
                new Operation("POST", "/api/admin/team/members/" + id + "/photo/delete", null, null));
    }

    private static Browser.Answer send(Browser browser, Operation operation, String token) {
        if (operation.type() != null && operation.type().equals("image/png")) {
            return browser.sendBytes(operation.method(), operation.path(), Pictures.png(300, 300), "image/png", token);
        }
        return browser.send(operation.method(), operation.path(), operation.body(), operation.type(), token);
    }

    @Test
    void t7_1_t7_10_withoutASession() {
        String id = member("Someone");
        long before = count("select count(*) from team_member");
        for (Operation operation : operations(id)) {
            Browser nobody = browser();
            Browser.Answer answer = send(nobody, operation, null);
            if (operation.method().equals("GET")) {
                assertError(answer, 401, "unauthenticated");
            } else {
                assertError(answer, 403, "csrf_invalid");
                // With a fresh token of an anonymous session: still nobody.
                Browser anonymous = visitor();
                assertError(send(anonymous, operation, anonymous.token), 401, "unauthenticated");
            }
            assertThat(answer.header("ETag")).isNull();
        }
        assertThat(count("select count(*) from team_member")).isEqualTo(before);
    }

    @Test
    void t7_2_aPendingSessionHasNoPermission() {
        Staff staff = staff("pending.staff@example.org", "super_admin");
        Browser second = pending(staff);
        for (Operation operation : operations(SOME_ID)) {
            assertError(send(second, operation, second.token), 401, "mfa_required");
        }
    }

    @Test
    void t7_3_t7_4_t7_5_onlyTheSuperAdministratorHoldsTeamManage() {
        String id = member("Someone Known");
        Browser donor = donor("team.donor@example.org");
        Staff admin = staff("team.admin@example.org", "admin");
        Staff disburser = staff("team.disburser@example.org", "admin");
        jdbc.sql("update account set can_disburse = true where email = 'team.disburser@example.org'").update();
        for (Browser browser : List.of(donor, admin.browser())) {
            for (String target : List.of(id, SOME_ID)) {
                for (Operation operation : operations(target)) {
                    assertError(send(browser, operation, browser.token), 403, "forbidden");
                }
            }
        }
        // The same answer whether or not the member exists: the identifier is not looked at.
        Browser.Answer known = send(admin.browser(), operations(id).get(3), admin.browser().token);
        Browser.Answer unknown = send(admin.browser(), operations(SOME_ID).get(3), admin.browser().token);
        assertThat(known.body().replaceAll("\"requestId\":\"[^\"]+\"", "")).isEqualTo(unknown.body().replaceAll("\"requestId\":\"[^\"]+\"", ""));

        assertThat(ownerBrowser().get("/api/me").json().get("permissions").toString()).contains("team.manage");
        assertThat(admin.browser().get("/api/me").json().get("permissions").toString()).doesNotContain("team.manage");
        assertThat(disburser.browser().get("/api/me").json().get("permissions").toString()).doesNotContain("team.manage");
        assertThat(count("select count(*) from audit_event where event_type = 'staff.permission_refused'")).isPositive();
    }

    @Test
    void t7_6_t7_7_t7_8_theFirstStepsComeBeforeTheToken() {
        Browser owner = ownerBrowser();
        owner.extraHeaders.put("Origin", "https://elsewhere.example");
        try {
            assertError(owner.post("/api/admin/team/members", body(memberBody("A Person"))), 403, "forbidden");
        } finally {
            owner.extraHeaders.remove("Origin");
        }
        assertError(owner.post("/api/admin/team/members", "{\"name\":\"" + "x".repeat(17 * 1024) + "\"}", "not-the-token"), 413, "payload_too_large");
        assertError(owner.send("POST", "/api/admin/team/members", body(memberBody("A Person")), "text/plain", "not-the-token"), 415, "unsupported_media_type");
        assertError(owner.post("/api/admin/team/members", body(memberBody("A Person")), "not-the-token-at-all"), 403, "csrf_invalid");
        assertThat(count("select count(*) from team_member")).isZero();
    }

    @Test
    void t7_9_otherMethodsAre405WithAllow() {
        String id = member("Methods");
        for (String path : List.of("/api/admin/team/members", "/api/admin/team/order", "/api/admin/team/members/" + id,
                "/api/admin/team/members/" + id + "/publish", "/api/admin/team/members/" + id + "/photo", "/api/team")) {
            for (String method : List.of("PUT", "PATCH", "DELETE")) {
                Browser.Answer answer = ownerBrowser().send(method, path, null, null, ownerBrowser().token);
                assertThat(answer.status()).as(method + " " + path).isEqualTo(405);
                assertThat(answer.header("Allow")).as(method + " " + path).isNotBlank();
            }
        }
    }

    @Test
    void t7_10_everyStaffAnswerIsNeverStored() {
        String id = member("Headers");
        List<Browser.Answer> answers = new ArrayList<>();
        answers.add(roster());
        answers.add(create(memberBody("Second")));
        answers.add(publish(id, true));
        answers.add(ownerBrowser().postEmpty("/api/admin/team/members/" + id + "/unpublish"));
        answers.add(ownerBrowser().post("/api/admin/team/members/not-an-id", "{}"));
        for (Browser.Answer answer : answers) {
            assertThat(answer.header("Cache-Control")).as(answer.path() + " " + answer.status()).isEqualTo("no-store");
            assertThat(answer.header("ETag")).as(answer.path()).isNull();
        }
    }

    // ------------------------------------------------------------------ 10. limits

    @Test
    void t10_1_t10_4_writesShareOneBudgetWithDonationReview() {
        String id = member("Budget");
        // 1 create above, then 59 more writes: 30 edits here and 29 confirmations-to-nothing of donation review.
        for (int i = 0; i < 30; i++) {
            assertThat(ownerBrowser().post("/api/admin/team/members/" + id, body(memberBody("Budget " + i))).status()).isEqualTo(200);
        }
        for (int i = 0; i < 29; i++) {
            assertThat(ownerBrowser().post("/api/admin/donations/don_0000000000000000000000/reject", body(map("reason", "not_received")))
                    .status()).isEqualTo(404);
        }
        Browser.Answer over = ownerBrowser().post("/api/admin/team/members/" + id, body(memberBody("One Too Many")));
        assertError(over, 429, "rate_limited");
        assertThat(Integer.parseInt(over.header("Retry-After"))).isBetween(1, 3600);
        assertThat(detail(id).get("name").asText()).isEqualTo("Budget 29");
    }

    @Test
    void t10_2_readsShareOneBudgetWithDonationReview() {
        ownerBrowser();
        for (int i = 0; i < 150; i++) {
            assertThat(roster().status()).isEqualTo(200);
        }
        for (int i = 0; i < 150; i++) {
            assertThat(ownerBrowser().get("/api/admin/donations").status()).isEqualTo(200);
        }
        assertError(roster(), 429, "rate_limited");
        assertError(ownerBrowser().get("/api/admin/team/members/mem_0000000000000000000000/photo"), 429, "rate_limited");
    }

    @Test
    void t10_3_twentyUploadsAnHour() {
        String id = member("Many Uploads");
        for (int i = 0; i < 20; i++) {
            assertThat(uploadPng(id, 200 + i, 200, false).status()).isEqualTo(200);
        }
        Browser.Answer over = uploadPng(id, 300, 300, false);
        assertError(over, 429, "rate_limited");
        assertThat(Integer.parseInt(over.header("Retry-After"))).isBetween(1, 3600);
    }
}
