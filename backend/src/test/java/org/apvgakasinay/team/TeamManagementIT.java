package org.apvgakasinay.team;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import org.apvgakasinay.identity.Browser;
import org.junit.jupiter.api.Test;

/**
 * Sections 2 to 5 of contract/tests/team-acceptance.md: listing, creating, editing and ordering
 * members, publishing them with the attestation, unpublishing and deleting them.
 */
class TeamManagementIT extends TeamIntegration {

    // ------------------------------------------------------------------ 2. list, create and edit

    @Test
    void t2_1_t2_8_aNewMemberIsUnpublishedAndLastAndNothingPublicChanges() {
        String first = member("First Person");
        Browser.Answer created = create(memberBody("Second Person", text("Treasurer", "Trésorier"), null, null));

        assertThat(created.status()).as(created.body()).isEqualTo(201);
        assertValid("TeamMemberDetail", created);
        JsonNode member = created.json();
        assertThat(member.get("id").asText()).matches("^mem_[A-Za-z0-9]{22}$");
        assertThat(member.get("position").asInt()).isEqualTo(2);
        assertThat(member.get("published").asBoolean()).isFalse();
        assertThat(member.get("photo").isNull()).isTrue();
        assertThat(member.get("consent").isNull()).isTrue();
        assertThat(member.get("bio").isNull()).isTrue();
        assertThat(created.header("Cache-Control")).isEqualTo("no-store");
        assertThat(team().json().get("members")).isEmpty();

        Browser.Answer list = roster();
        assertThat(list.status()).isEqualTo(200);
        assertValid("TeamRoster", list);
        assertThat(list.header("Cache-Control")).isEqualTo("no-store");
        assertThat(list.json().at("/members/0/id").asText()).isEqualTo(first);
        assertThat(list.json().at("/members/1/name").asText()).isEqualTo("Second Person");
    }

    @Test
    void t2_2_t2_3_bothLanguagesOrNone() {
        Map<String, Object> noFrenchTitle = memberBody("A Person", Map.of("en", "Founder"), null, null);
        assertFieldError(create(noFrenchTitle), "title.fr", "required");
        assertFieldError(create(memberBody("A Person", text("", "Fondatrice"), null, null)), "title.en", "required");
        assertFieldError(create(memberBody("A Person", text("F", "Fondatrice"), null, null)), "title.en", "too_short");
        assertFieldError(create(memberBody("A Person", text("Founder", "Fondatrice"), Map.of("en", "Only English."), null)), "bio.fr", "required");
        assertFieldError(create(memberBody("A Person", text("Founder", "Fondatrice"), null, Map.of("fr", "Portrait."))), "photoAlt.en", "required");
        assertThat(count("select count(*) from team_member")).isZero();
    }

    @Test
    void t2_4_lengths() {
        assertFieldError(create(memberBody("x", text("Founder", "Fondatrice"), null, null)), "name", "too_short");
        assertFieldError(create(memberBody("x".repeat(81), text("Founder", "Fondatrice"), null, null)), "name", "too_long");
        assertFieldError(create(memberBody("A Person", text("x".repeat(61), "Fondatrice"), null, null)), "title.en", "too_long");
        assertFieldError(create(memberBody("A Person", text("Founder", "Fondatrice"), text("x".repeat(401), "Court."), null)), "bio.en", "too_long");
        assertFieldError(create(memberBody("A Person", text("Founder", "Fondatrice"), null, text("Portrait.", "x".repeat(161)))), "photoAlt.fr", "too_long");
        // At the bounds, in code points: 80 letters that take two UTF-16 units each.
        Browser.Answer longest = create(memberBody("𝐀".repeat(80), text("x".repeat(60), "x".repeat(60)), text("x".repeat(400), "x".repeat(400)),
                text("x".repeat(160), "x".repeat(160))));
        assertThat(longest.status()).as(longest.body()).isEqualTo(201);
    }

    @Test
    void t2_5_aBodyCannotSetWhatItDoesNotOwn() {
        for (String property : List.of("role", "accountId", "published", "position", "photoUrl", "consentAttested", "id")) {
            Map<String, Object> body = memberBody("A Person");
            body.put(property, property.equals("position") ? 1 : property.equals("published") ? true : "x");
            assertFieldError(create(body), property, "unknown_field");
        }
        Map<String, Object> nested = memberBody("A Person");
        nested.put("title", Map.of("en", "Founder", "fr", "Fondatrice", "de", "Gründerin"));
        assertFieldError(create(nested), "title.de", "unknown_field");
        Map<String, Object> missing = memberBody("A Person");
        missing.remove("bio");
        assertFieldError(create(missing), "bio", "required");
        assertThat(count("select count(*) from team_member")).isZero();
    }

    @Test
    void t2_6_the25thMemberIsRefused() {
        for (int i = 1; i <= 24; i++) {
            member("Person Number " + i);
        }
        Browser.Answer refused = create(memberBody("One Too Many"));
        assertError(refused, 409, "team_limit_reached");
        assertThat(count("select count(*) from team_member")).isEqualTo(24);
    }

    @Test
    void t2_7_threeCreatesAtOnceWith23MembersLeave24() {
        for (int i = 1; i <= 23; i++) {
            member("Person Number " + i);
        }
        Browser browser = ownerBrowser();
        List<Callable<Browser.Answer>> creates = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            String name = "Racing Person " + i;
            creates.add(() -> browser.post("/api/admin/team/members", body(memberBody(name))));
        }
        List<Integer> statuses = together(creates).stream().map(Browser.Answer::status).sorted().toList();

        assertThat(statuses).containsExactly(201, 409, 409);
        assertThat(count("select count(*) from team_member")).isEqualTo(24);
        assertThat(count("select count(distinct position) from team_member")).isEqualTo(24);
    }

    @Test
    void t2_9_t2_10_anEditReplacesTheTextAndNothingElse() {
        String id = member("Before Edit");
        assertThat(uploadPng(id, 300, 300, false).status()).isEqualTo(200);
        JsonNode before = detail(id);

        Browser.Answer edited = ownerBrowser().post("/api/admin/team/members/" + id,
                body(memberBody("After Edit", text("Secretary", "Secrétaire"), null, text("Portrait.", "Portrait."))));

        assertThat(edited.status()).as(edited.body()).isEqualTo(200);
        assertValid("TeamMemberDetail", edited);
        assertThat(edited.json().get("name").asText()).isEqualTo("After Edit");
        assertThat(edited.json().get("bio").isNull()).as("the short text is removed").isTrue();
        assertThat(edited.json().get("photo")).isEqualTo(before.get("photo"));
        assertThat(edited.json().get("position")).isEqualTo(before.get("position"));
        assertThat(edited.json().get("published").asBoolean()).isFalse();
    }

    @Test
    void t2_11_t2_12_aPublishedMemberCanBeCorrectedButItsPublicPhotoKeepsItsDescription() {
        String id = publishedWithPhoto("Published Person");
        JsonNode consent = detail(id).get("consent");

        Browser.Answer corrected = ownerBrowser().post("/api/admin/team/members/" + id,
                body(memberBody("Published Person", text("Co-founder", "Cofondatrice"), null, text("Portrait.", "Portrait."))));
        assertThat(corrected.status()).as(corrected.body()).isEqualTo(200);
        assertThat(team().json().at("/members/0/title/en").asText()).isEqualTo("Co-founder");
        assertThat(corrected.json().get("consent")).as("the attestation is not renewed for a corrected word").isEqualTo(consent);

        Browser.Answer withoutDescription = ownerBrowser().post("/api/admin/team/members/" + id,
                body(memberBody("Published Person", text("Co-founder", "Cofondatrice"), null, null)));
        assertError(withoutDescription, 409, "team_member_incomplete");
        assertThat(detail(id).at("/photoAlt/en").asText()).isEqualTo("Portrait.");
    }

    @Test
    void t2_13_anUnknownOrMalformedMember() {
        assertError(ownerBrowser().post("/api/admin/team/members/mem_0000000000000000000000", body(memberBody("A Person"))), 404, "team_member_not_found");
        assertFieldError(ownerBrowser().post("/api/admin/team/members/not-an-id", body(memberBody("A Person"))), "memberId", "invalid_format");
    }

    // ------------------------------------------------------------------ 3. order

    private Browser.Answer order(List<String> ids) {
        return ownerBrowser().post("/api/admin/team/order", body(map("memberIds", ids)));
    }

    @Test
    void t3_1_t3_5_theOrderIsSetForAllAndADeletionClosesTheGap() {
        List<String> ids = new ArrayList<>();
        for (String name : List.of("One", "Two", "Three", "Four", "Five")) {
            ids.add(member(name + " Person"));
        }
        publish(ids.get(0), false);
        publish(ids.get(4), false);

        Browser.Answer ordered = order(List.of(ids.get(4), ids.get(2), ids.get(0), ids.get(3), ids.get(1)));
        assertThat(ordered.status()).as(ordered.body()).isEqualTo(200);
        assertValid("TeamRoster", ordered);
        assertThat(ordered.json().at("/members/0/id").asText()).isEqualTo(ids.get(4));
        assertThat(ordered.json().at("/members/4/position").asInt()).isEqualTo(5);
        assertThat(team().json().at("/members/0/name").asText()).isEqualTo("Five Person");

        // Deleting the member in place 2 moves the members after it up one place.
        assertThat(ownerBrowser().postEmpty("/api/admin/team/members/" + ids.get(2) + "/delete").status()).isEqualTo(204);
        List<Integer> places = new ArrayList<>();
        roster().json().get("members").forEach(member -> places.add(member.get("position").asInt()));
        assertThat(places).containsExactly(1, 2, 3, 4);
    }

    @Test
    void t3_2_t3_3_aListThatIsNotExactlyTheMembers() {
        String one = member("One Person");
        String two = member("Two Person");
        assertFieldError(order(List.of(one, one)), "memberIds", "invalid_value");
        assertFieldError(order(List.of()), "memberIds", "too_short");
        assertFieldError(order(List.of(one, "acc_7Yk2mQ9xT1bLw4RmN8cYp3")), "memberIds", "invalid_format");
        assertError(order(List.of(one)), 409, "team_state_conflict");
        assertError(order(List.of(one, two, "mem_0000000000000000000000")), 409, "team_state_conflict");
        assertThat(detail(one).get("position").asInt()).isEqualTo(1);
    }

    @Test
    void t3_4_anOrderAndADeletionAtTheSameMomentLeaveNoGap() {
        List<String> ids = new ArrayList<>();
        for (String name : List.of("One", "Two", "Three", "Four")) {
            ids.add(member(name + " Person"));
        }
        Browser browser = ownerBrowser();
        together(List.<Callable<Browser.Answer>>of(
                () -> browser.post("/api/admin/team/order", body(map("memberIds", List.of(ids.get(3), ids.get(2), ids.get(1), ids.get(0))))),
                () -> browser.postEmpty("/api/admin/team/members/" + ids.get(1) + "/delete")));

        List<Integer> places = jdbc.sql("select position from team_member order by position").query(Integer.class).list();
        assertThat(places).containsExactly(1, 2, 3);
    }

    // ------------------------------------------------------------------ 4. publication and consent

    @Test
    void t4_1_t4_9_publishingRecordsWhoAttestedAndWhen() {
        String id = member("To Publish");
        Browser.Answer published = publish(id, false);

        assertThat(published.status()).as(published.body()).isEqualTo(200);
        assertValid("TeamMemberDetail", published);
        JsonNode consent = published.json().get("consent");
        assertThat(consent.at("/attestedBy/displayName").asText()).isEqualTo("Sample Staff");
        assertThat(consent.at("/attestedBy/id").asText()).matches("^acc_[A-Za-z0-9]{22}$");
        assertThat(consent.get("attestedAt").asText()).isEqualTo(published.json().get("publishedAt").asText());
        assertThat(consent.get("photo").asBoolean()).isFalse();
        assertThat(team().json().at("/members/0/name").asText()).isEqualTo("To Publish");
        assertThat(count("select count(*) from team_member m join account a on a.id = m.attested_by_account_id where a.email = 'sample.owner@example.org'"))
                .isEqualTo(1);
    }

    @Test
    void t4_2_t4_3_t4_4_noPublicationWithoutTheAttestation() {
        String id = member("Not Attested");
        Browser browser = ownerBrowser();
        String path = "/api/admin/team/members/" + id + "/publish";
        assertFieldError(browser.post(path, body(map("consentAttested", false, "photoConsentAttested", false))), "consentAttested", "invalid_value");
        assertFieldError(browser.post(path, body(map("photoConsentAttested", false))), "consentAttested", "required");
        assertFieldError(browser.post(path, "{}"), "consentAttested", "required");
        assertFieldError(browser.post(path, body(map("consentAttested", true))), "photoConsentAttested", "required");
        assertFieldError(browser.post(path, body(map("consentAttested", "true", "photoConsentAttested", false))), "consentAttested", "invalid_type");
        assertFieldError(browser.post(path, body(map("consentAttested", true, "photoConsentAttested", false, "attestedBy", "acc_7Yk2mQ9xT1bLw4RmN8cYp3"))),
                "attestedBy", "unknown_field");
        assertFieldError(browser.post(path, body(map("consentAttested", true, "photoConsentAttested", false, "attestedAt", "2020-01-01T00:00:00Z"))),
                "attestedAt", "unknown_field");
        assertThat(detail(id).get("published").asBoolean()).isFalse();
        assertThat(team().json().get("members")).isEmpty();
    }

    @Test
    void t4_5_t4_6_aPhotoIsPublishedOnlyWithThePhotoAndItsDescription() {
        String noPhoto = member("No Photo Yet");
        assertError(publish(noPhoto, true), 409, "team_member_incomplete");
        Browser.Answer created = create(memberBody("No Description", text("Founder", "Fondatrice"), null, null));
        String noDescription = created.json().get("id").asText();
        assertThat(uploadPng(noDescription, 300, 300, false).status()).isEqualTo(200);
        assertError(publish(noDescription, true), 409, "team_member_incomplete");
        assertThat(team().json().get("members")).isEmpty();

        String complete = member("Complete Person");
        assertThat(uploadPng(complete, 300, 300, false).status()).isEqualTo(200);
        Browser.Answer published = publish(complete, true);
        assertThat(published.status()).isEqualTo(200);
        String url = published.json().at("/photo/url").asText();
        assertThat(published.json().at("/photo/public").asBoolean()).isTrue();
        assertThat(url).isEqualTo(publicUrl("Complete Person"));
        assertThat(bytes(url, null).statusCode()).isEqualTo(200);
    }

    @Test
    void t4_7_t4_8_aMemberIsPublishedOnce() {
        String id = member("Published Once");
        Browser browser = ownerBrowser();
        String path = "/api/admin/team/members/" + id + "/publish";
        String attestation = body(map("consentAttested", true, "photoConsentAttested", false));
        List<Integer> statuses = together(List.<Callable<Browser.Answer>>of(() -> browser.post(path, attestation), () -> browser.post(path, attestation)))
                .stream().map(Browser.Answer::status).sorted().toList();

        assertThat(statuses).containsExactly(200, 409);
        assertThat(auditCount("team.member_published")).isEqualTo(1);
        assertError(publish(id, false), 409, "team_state_conflict");
    }

    @Test
    void t4_11_aSuperAdministratorWhoseIdentityChangedMeanwhileIsRefused() {
        String id = member("Racing The Disablement");
        ownerBrowser();
        // The account's security version is raised, as a password change elsewhere or a recovery does: the identity no longer stands.
        jdbc.sql("update account set security_version = security_version + 1 where email = 'sample.owner@example.org'").update();
        Browser.Answer answer = publish(id, false);
        assertThat(answer.status()).isIn(401, 403);
        assertThat(count("select count(*) from team_member where published_at is not null")).isZero();
    }

    // ------------------------------------------------------------------ 5. unpublishing and deleting

    @Test
    void t5_1_t5_2_t5_3_t5_5_unpublishingRetiresTheAddressAtOnceAndForGood() {
        String id = publishedWithPhoto("Withdrawing Person");
        String url = publicUrl("Withdrawing Person");
        assertThat(bytes(url, null).statusCode()).isEqualTo(200);
        String neverIssued = url.replaceAll("/media/public/[^/]+/", "/media/public/" + "Q".repeat(22) + "/");

        Browser.Answer unpublished = ownerBrowser().postEmpty("/api/admin/team/members/" + id + "/unpublish");

        assertThat(unpublished.status()).as(unpublished.body()).isEqualTo(200);
        assertThat(unpublished.json().get("consent").isNull()).isTrue();
        assertThat(unpublished.json().get("publishedAt").isNull()).isTrue();
        assertThat(unpublished.json().at("/photo/public").asBoolean()).isFalse();
        assertThat(team().json().get("members")).isEmpty();
        var retired = bytes(url, null);
        var never = bytes(neverIssued, null);
        assertThat(retired.statusCode()).isEqualTo(404);
        assertThat(retired.body()).isEqualTo(never.body());
        // The member and its photo stay, private.
        assertThat(bytes("/api/admin/team/members/" + id + "/photo", ownerBrowser()).statusCode()).isEqualTo(200);

        // Published again, the photo has a new address; the old one never answers again.
        assertThat(publish(id, true).status()).isEqualTo(200);
        String again = publicUrl("Withdrawing Person");
        assertThat(again).isNotEqualTo(url);
        assertThat(bytes(again, null).statusCode()).isEqualTo(200);
        assertThat(bytes(url, null).statusCode()).isEqualTo(404);
    }

    @Test
    void t5_4_t5_10_unpublishingAMemberThatIsNotPublished() {
        String id = member("Never Published");
        assertError(ownerBrowser().postEmpty("/api/admin/team/members/" + id + "/unpublish"), 409, "team_state_conflict");
        Browser browser = ownerBrowser();
        assertFieldError(browser.post("/api/admin/team/members/" + id + "/unpublish", "{}"), "body", "invalid_value");
    }

    @Test
    void t5_6_t5_8_t5_9_deletingAPublishedMemberRemovesEverythingOfThePerson() throws Exception {
        String id = publishedWithPhoto("Removed Person");
        String url = publicUrl("Removed Person");
        assertThat(photoFiles()).hasSize(1);

        Browser.Answer deleted = ownerBrowser().postEmpty("/api/admin/team/members/" + id + "/delete");

        assertThat(deleted.status()).isEqualTo(204);
        assertThat(deleted.header("Cache-Control")).isEqualTo("no-store");
        assertThat(team().json().get("members")).isEmpty();
        assertThat(roster().json().get("members")).isEmpty();
        assertThat(bytes(url, null).statusCode()).isEqualTo(404);
        assertThat(photoFiles()).as("the stored file is gone").isEmpty();
        for (String path : List.of("/delete", "/unpublish", "/photo/delete")) {
            assertError(ownerBrowser().postEmpty("/api/admin/team/members/" + id + path), 404, "team_member_not_found");
        }
        // No row holds the person's texts; the audit log holds the identifier and the name it was published under.
        assertThat(count("select count(*) from team_member")).isZero();
        assertThat(count("select count(*) from team_member_photo")).isZero();
        assertThat(count("select count(*) from audit_event where event_type = 'team.member_deleted' and details ->> 'member' = '" + id + "'")).isEqualTo(1);
        assertThat(count("select count(*) from audit_event where event_type = 'team.member_published' and details ->> 'name' = 'Removed Person'")).isEqualTo(1);
    }

    @Test
    void t11_3_aMemberAndAnAccountAreNotLinked() {
        String id = member("Independent Person");
        publish(id, false);
        // What happens to the account that attested changes nothing of the member: the attestation is a record of who said it.
        jdbc.sql("update account set security_version = security_version + 1 where email = 'sample.owner@example.org'").update();
        assertThat(team().json().at("/members/0/name").asText()).isEqualTo("Independent Person");
        // And the member has no column for an account other than the one that attested.
        List<String> columns = jdbc.sql("""
                select table_name || '.' || column_name from information_schema.columns
                 where table_name in ('team_member', 'team_member_photo', 'team_photo_token', 'team_photo_discarded')
                   and (column_name like '%account%' or column_name like '%email%' or column_name like '%role%' or column_name like '%session%')
                """).query(String.class).list();
        assertThat(columns).containsExactly("team_member.attested_by_account_id");
    }

    @Test
    void t5_7_deletingAnUnpublishedMember() {
        publishedWithPhoto("Stays Public");
        String hidden = member("Hidden Person");
        String before = team().body();
        assertThat(ownerBrowser().postEmpty("/api/admin/team/members/" + hidden + "/delete").status()).isEqualTo(204);
        assertThat(team().body()).isEqualTo(before);
    }
}
