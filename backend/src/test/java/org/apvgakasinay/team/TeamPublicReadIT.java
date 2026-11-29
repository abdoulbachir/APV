package org.apvgakasinay.team;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import org.apvgakasinay.identity.Browser;
import org.junit.jupiter.api.Test;

/** Section 1 of contract/tests/team-acceptance.md: the public read, {@code GET /team}. */
class TeamPublicReadIT extends TeamIntegration {

    private static List<String> names(Browser.Answer answer) {
        List<String> names = new ArrayList<>();
        answer.json().get("members").forEach(member -> names.add(member.get("name").asText()));
        return names;
    }

    @Test
    void t1_1_t1_2_withNobodyPublishedTheAnswerIsAnEmptyList() {
        Browser.Answer none = team();
        assertThat(none.status()).isEqualTo(200);
        assertThat(none.body()).isEqualTo("{\"members\":[]}");
        assertValid("TeamMemberList", none);

        // Members that are not published change nothing.
        member("Unpublished Person");
        member("Another Unpublished");
        Browser.Answer stillNone = team();
        assertThat(stillNone.body()).isEqualTo(none.body());
    }

    @Test
    void t1_3_publishedMembersInTheirOrderAndNoOneElse() {
        List<String> ids = new ArrayList<>();
        for (String name : List.of("Person One", "Person Two", "Person Three", "Person Four", "Person Five")) {
            ids.add(member(name));
        }
        for (int i : new int[] {2, 0, 4}) {
            assertThat(publish(ids.get(i), false).status()).isEqualTo(200);
        }
        assertThat(names(team())).containsExactly("Person One", "Person Three", "Person Five");
    }

    @Test
    void t1_4_t1_5_t1_6_aPublishedMemberHasFourFieldsAndNothingElse() {
        String withPhoto = publishedWithPhoto("Photo Person");
        Browser.Answer created = create(memberBody("Plain Person", text("Treasurer", "Trésorier"), null, null));
        String plain = created.json().get("id").asText();
        publish(plain, false);

        Browser.Answer answer = team();
        assertValid("TeamMemberList", answer);
        for (JsonNode member : answer.json().get("members")) {
            List<String> fields = new ArrayList<>();
            member.fieldNames().forEachRemaining(fields::add);
            assertThat(fields).containsExactly("name", "title", "bio", "photo");
        }
        JsonNode first = answer.json().at("/members/0");
        assertThat(first.at("/title/en").asText()).isEqualTo("Founder");
        assertThat(first.at("/title/fr").asText()).isEqualTo("Fondatrice");
        assertThat(first.at("/bio/fr").asText()).isEqualTo("Vérifie chaque don à la main.");
        assertThat(first.at("/photo/alt/en").asText()).isEqualTo("Portrait of Photo Person");
        assertThat(first.at("/photo/width").asInt()).isEqualTo(400);
        assertThat(first.at("/photo/url").asText()).matches("^/media/public/[A-Za-z0-9_-]{22,64}/display\\.png$");
        JsonNode second = answer.json().at("/members/1");
        assertThat(second.get("bio").isNull()).isTrue();
        assertThat(second.get("photo").isNull()).isTrue();
        // Nothing of the staff view, and nothing of an account.
        assertThat(answer.body()).doesNotContain(withPhoto).doesNotContain(plain).doesNotContain("acc_").doesNotContain("attested")
                .doesNotContain("Sample Owner").doesNotContain("position");
    }

    @Test
    void t1_7_aPhotoTheAttestationDoesNotCoverHasNoPublicAddress() {
        String id = member("Private Photo");
        assertThat(uploadPng(id, 300, 300, false).status()).isEqualTo(200);
        assertThat(publish(id, false).status()).isEqualTo(200);

        assertThat(team().json().at("/members/0/photo").isNull()).isTrue();
        assertThat(count("select count(*) from team_member_photo where public_token is not null")).isZero();
        assertThat(count("select count(*) from team_photo_token")).isZero();
    }

    @Test
    void t1_8_t1_10_theAnswerDependsOnNoLanguageAndNoSession() {
        publishedWithPhoto("Same For All");
        Browser anonymous = browser();
        anonymous.extraHeaders.put("Accept-Language", "fr");
        Browser.Answer french = anonymous.get("/api/team");
        anonymous.extraHeaders.put("Accept-Language", "en");
        Browser.Answer english = anonymous.get("/api/team");
        Browser.Answer signedIn = ownerBrowser().get("/api/team");
        Browser visitor = visitor();
        Browser.Answer withAnonymousSession = visitor.get("/api/team");

        assertThat(english.body()).isEqualTo(french.body());
        assertThat(signedIn.body()).isEqualTo(french.body());
        assertThat(withAnonymousSession.body()).isEqualTo(french.body());
        for (Browser.Answer answer : List.of(french, english, signedIn, withAnonymousSession)) {
            assertThat(answer.header("Cache-Control")).isEqualTo("no-cache");
            assertThat(answer.headers().allValues("Set-Cookie")).isEmpty();
        }
    }

    @Test
    void t1_9_revalidationAnswers304() {
        publishedWithPhoto("Cached Person");
        Browser browser = browser();
        Browser.Answer first = browser.get("/api/team");
        String etag = first.header("ETag");
        assertThat(etag).isNotBlank();
        assertThat(browser().get("/api/team").header("ETag")).isEqualTo(etag);
        browser.extraHeaders.put("If-None-Match", etag);
        assertThat(browser.get("/api/team").status()).isEqualTo(304);
    }

    @Test
    void t1_11_anotherMethodIs405WithAllow() {
        Browser visitor = visitor();
        Browser.Answer post = visitor.post("/api/team", "{}");
        assertThat(post.status()).isEqualTo(405);
        assertThat(post.header("Allow")).contains("GET");
    }

    @Test
    void t11_1_thePublicReadsOfMilestoneZeroCarryNoMemberData() {
        publishedWithPhoto("Not In Cases");
        for (String path : List.of("/api/site", "/api/stats", "/api/cases", "/api/cases/HELP-904")) {
            Browser.Answer answer = browser().get(path);
            assertThat(answer.status()).as(path).isEqualTo(200);
            assertThat(answer.body()).as(path).doesNotContain("Not In Cases");
        }
    }
}
