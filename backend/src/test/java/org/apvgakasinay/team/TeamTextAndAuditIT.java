package org.apvgakasinay.team;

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
 * Sections 8 and 9 of contract/tests/team-acceptance.md: the text rules of team-members.md 1.3,
 * and what the audit log records of every change, with no text of a member beyond what is
 * public at that moment.
 */
@ExtendWith(OutputCaptureExtension.class)
class TeamTextAndAuditIT extends TeamIntegration {

    // ------------------------------------------------------------------ 8. text safety

    @Test
    void t8_1_t8_10_markupIsStoredAndReturnedAsTheCharactersItIs() {
        String name = "<img src=x onerror=alert(1)>";
        String title = "<script>alert(1)</script>";
        String bio = "&lt;b&gt; & <b>bold</b>";
        Browser.Answer created = create(memberBody(name, text(title, title), text(bio, bio), null));
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        String id = created.json().get("id").asText();
        publish(id, false);

        Browser.Answer answer = team();
        assertThat(answer.json().at("/members/0/name").asText()).isEqualTo(name);
        assertThat(answer.json().at("/members/0/title/fr").asText()).isEqualTo(title);
        assertThat(answer.json().at("/members/0/bio/en").asText()).isEqualTo(bio);
        assertThat(answer.header("Content-Type")).startsWith("application/json");
        assertThat(answer.header("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(roster().header("Content-Type")).startsWith("application/json");
    }

    /** Owner decision of 2026-11-29: characters that show as nothing are refused like the direction characters. */
    @Test
    void t8_3_invisibleCharactersAreRefusedInEveryField() {
        for (String character : List.of("\u200B", "\uFEFF", "\u00AD", "\u2060", "\u2061", "\u2062", "\u2063", "\u2064", "\u180E",
                "\u034F", "\u115F", "\u1160", "\u3164", "\uFFA0")) {
            String text = "Ab" + character + "cd";
            assertFieldError(create(memberBody(text, text("Founder", "Fondatrice"), null, null)), "name", "invalid_format");
            assertFieldError(create(memberBody("A Person", text("Founder", text), null, null)), "title.fr", "invalid_format");
            assertFieldError(create(memberBody("A Person", text("Founder", "Fondatrice"), text(text, "Court."), null)), "bio.en", "invalid_format");
            assertFieldError(create(memberBody("A Person", text("Founder", "Fondatrice"), null, text("Portrait.", text))), "photoAlt.fr", "invalid_format");
        }
        assertThat(count("select count(*) from team_member")).isZero();
        // Still allowed: ZWNJ and ZWJ, which Persian and Indic names and emoji need, and a variation selector.
        for (String name : List.of("می\u200Cخواهم", "क्\u200Dष", "Ana \u2764\uFE0F")) {
            Browser.Answer created = create(memberBody(name, text("Founder", "Fondatrice"), null, null));
            assertThat(created.status()).as(created.body()).isEqualTo(201);
            assertThat(created.json().get("name").asText()).isEqualTo(name);
        }
    }

    /** Owner decision of 2026-11-29: a key named twice is refused, naming it, at step 7, and nothing is created. */
    @Test
    void aKeyNamedTwiceIsRefused() {
        String twice = "{\"name\":\"First Name\",\"name\":\"Second Name\",\"title\":{\"en\":\"Founder\",\"fr\":\"Fondatrice\"},\"bio\":null,\"photoAlt\":null}";
        assertFieldError(ownerBrowser().post("/api/admin/team/members", twice), "name", "invalid_value");
        String nested = "{\"name\":\"A Person\",\"title\":{\"en\":\"Founder\",\"en\":\"Treasurer\",\"fr\":\"Fondatrice\"},\"bio\":null,\"photoAlt\":null}";
        assertFieldError(ownerBrowser().post("/api/admin/team/members", nested), "title.en", "invalid_value");
        assertThat(count("select count(*) from team_member")).isZero();
        assertThat(count("select count(*) from audit_event where event_type like 'team.%'")).isZero();
    }

    @Test
    void t8_3_t8_4_directionCharactersAreRefusedInEveryField() {
        for (String character : List.of("‮", "⁦", "‏", "؜", "‪", "⁩", "‎")) {
            String text = "Ab" + character + "cd";
            assertFieldError(create(memberBody(text, text("Founder", "Fondatrice"), null, null)), "name", "invalid_format");
            assertFieldError(create(memberBody("A Person", text(text, "Fondatrice"), null, null)), "title.en", "invalid_format");
            assertFieldError(create(memberBody("A Person", text("Founder", "Fondatrice"), text("Short text.", text), null)), "bio.fr", "invalid_format");
            assertFieldError(create(memberBody("A Person", text("Founder", "Fondatrice"), null, text(text, "Portrait."))), "photoAlt.en", "invalid_format");
        }
        assertThat(count("select count(*) from team_member")).isZero();
    }

    @Test
    void t8_5_t8_6_t8_7_t8_8_theRestOfTheTextRule() {
        for (String name : List.of("Ab\ncd", "Ab\tcd", "Ab\u0000cd", " Leading", "Trailing ", "Ab cd")) {
            assertFieldError(create(memberBody(name, text("Founder", "Fondatrice"), null, null)), "name", "invalid_format");
        }
        // "é" written as "e" and a combining accent: the same letter, not in NFC.
        assertFieldError(create(memberBody("Rémi Sample", text("Founder", "Fondatrice"), null, null)), "name", "invalid_format");
        assertFieldError(create(memberBody("A Person", text("Founder", "Fondatrice"), text("4111 1111 1111 1111", "Court."), null)), "bio.en", "card_number");
        Browser.Answer nfc = create(memberBody("Rémi Sample", text("Founder", "Fondatrice"), null, null));
        assertThat(nfc.status()).isEqualTo(201);
        assertThat(nfc.json().get("name").asText()).isEqualTo("Rémi Sample");
    }

    /**
     * The M8 review's F4 (the owner's decision of 2026-12-06): a no-break space (U+00A0, U+2007,
     * U+202F) at either end is white space like any other, refused in every field; inside, it stays.
     */
    @Test
    void noBreakSpacesAtEitherEndAreRefusedInEveryField() {
        for (String space : List.of("\u00A0", "\u2007", "\u202F")) {
            for (String text : List.of(space + "Abcd", "Abcd" + space)) {
                assertFieldError(create(memberBody(text, text("Founder", "Fondatrice"), null, null)), "name", "invalid_format");
                assertFieldError(create(memberBody("A Person", text("Founder", text), null, null)), "title.fr", "invalid_format");
                assertFieldError(create(memberBody("A Person", text("Founder", "Fondatrice"), text(text, "Court."), null)), "bio.en", "invalid_format");
                assertFieldError(create(memberBody("A Person", text("Founder", "Fondatrice"), null, text("Portrait.", text))), "photoAlt.fr",
                        "invalid_format");
            }
        }
        assertThat(count("select count(*) from team_member")).isZero();
        Browser.Answer inside = create(memberBody("Ana\u00A0Sample", text("Founder", "Fondatrice\u202Fdu site"), null, null));
        assertThat(inside.status()).as(inside.body()).isEqualTo(201);
        assertThat(inside.json().get("name").asText()).isEqualTo("Ana\u00A0Sample");
    }

    @Test
    void t8_9_namesInAnyScriptAreStoredAsTyped() {
        String arabic = "أمينة مثال";
        Browser.Answer created = create(memberBody(arabic, text("Founder", "Fondatrice"), null, null));
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        publish(created.json().get("id").asText(), false);
        publish(member("Latin Name"), false);
        assertThat(team().json().at("/members/0/name").asText()).isEqualTo(arabic);
    }

    // ------------------------------------------------------------------ 9. audit and privacy

    private JsonNode lastRecord(String type) {
        return org.apvgakasinay.support.Json.parse(jdbc.sql("""
                        select json_build_object('outcome', outcome, 'actor', actor_account_id, 'request', request_id, 'details', details)::text
                          from audit_event where event_type = :type order by id desc limit 1
                        """).param("type", type).query(String.class).single());
    }

    @Test
    void t9_1_t9_2_t9_5_t9_6_everyChangeHasOneRecordWithAllowedKeysOnly(CapturedOutput output) throws Exception {
        String id = member("Audited Person");
        assertThat(uploadPng(id, 300, 300, false).status()).isEqualTo(200);
        String other = member("Other Person");
        ownerBrowser().post("/api/admin/team/order", body(map("memberIds", List.of(other, id))));
        publish(id, true);
        ownerBrowser().post("/api/admin/team/members/" + id, body(memberBody("Renamed Person")));
        ownerBrowser().post("/api/admin/team/members/" + other, body(memberBody("Still Hidden")));
        uploadPng(id, 320, 320, true);
        ownerBrowser().postEmpty("/api/admin/team/members/" + id + "/photo/delete");
        ownerBrowser().postEmpty("/api/admin/team/members/" + id + "/unpublish");
        ownerBrowser().postEmpty("/api/admin/team/members/" + id + "/delete");

        Map<String, List<String>> allowed = Map.of(
                "team.member_created", List.of("member"),
                "team.member_edited", List.of("member", "fields", "published", "name"),
                "team.order_set", List.of("order"),
                "team.member_published", List.of("member", "name", "covers_photo", "bio_shown"),
                "team.member_unpublished", List.of("member", "photo_retired"),
                "team.member_deleted", List.of("member", "was_published", "had_photo"),
                "team.photo_uploaded", List.of("member", "format", "width", "height", "bytes", "sha256", "replaced", "published", "attestation",
                        "name", "previous_address_retired"),
                "team.photo_removed", List.of("member", "was_public"));
        for (Map.Entry<String, List<String>> event : allowed.entrySet()) {
            for (String details : jdbc.sql("select details::text from audit_event where event_type = :type").param("type", event.getKey())
                    .query(String.class).list()) {
                List<String> keys = new java.util.ArrayList<>();
                org.apvgakasinay.support.Json.parse(details).fieldNames().forEachRemaining(keys::add);
                assertThat(event.getValue()).as(event.getKey() + " " + details).containsAll(keys);
            }
        }
        assertThat(auditCount("team.member_created")).isEqualTo(2);
        assertThat(auditCount("team.photo_uploaded")).isEqualTo(2);
        JsonNode published = lastRecord("team.member_published");
        assertThat(published.at("/details/name").asText()).isEqualTo("Audited Person");
        assertThat(published.at("/details/covers_photo").asText()).isEqualTo("true");
        assertThat(published.get("actor").asLong()).isPositive();
        assertThat(published.get("request").asText()).isNotBlank();
        JsonNode replaced = lastRecord("team.photo_uploaded");
        assertThat(replaced.at("/details/attestation").asText()).isEqualTo("photo");
        assertThat(replaced.at("/details/name").asText()).isEqualTo("Renamed Person");
        assertThat(replaced.at("/details/previous_address_retired").asText()).isEqualTo("true");
        // A renamed published member: the new name. A renamed unpublished one: no name at all.
        assertThat(count("select count(*) from audit_event where event_type = 'team.member_edited' and details ->> 'name' = 'Renamed Person'")).isEqualTo(1);
        assertThat(count("select count(*) from audit_event where details::text like '%Still Hidden%'")).isZero();
        assertThat(count("select count(*) from audit_event where details::text like '%Other Person%'")).isZero();
        // No title, short text or description, anywhere in the audit log or the log.
        for (String secret : List.of("Fondatrice", "Checks every gift", "Vérifie chaque", "Portrait of")) {
            assertThat(count("select count(*) from audit_event where details::text like '%" + secret + "%'")).as(secret).isZero();
            assertThat(output.getAll()).as(secret).doesNotContain(secret);
        }
    }

    @Test
    void t9_7_t9_8_refusalsAreRecordedAndNothingElse() {
        String id = member("Refused Person");
        publish(id, true);
        create(memberBody("A Person", text("Founder", "Fondatrice"), null, null));
        JsonNode refused = lastRecord("team.change_refused");
        assertThat(refused.get("outcome").asText()).isEqualTo("refused");
        assertThat(refused.at("/details/rule").asText()).isEqualTo("team_member_incomplete");
        assertThat(refused.at("/details/operation").asText()).isEqualTo("publish");
        assertThat(refused.at("/details/member").asText()).isEqualTo(id);
        assertThat(count("select count(*) from team_member where attested_at is not null")).isZero();

        Browser donor = donor("audit.donor@example.org");
        donor.get("/api/admin/team/members");
        assertThat(count("select count(*) from audit_event where event_type = 'staff.permission_refused' and details ->> 'operation' like '%/api/admin/team/members'"))
                .isEqualTo(1);
    }

    @Test
    void t9_10_readsAreNotAudited() {
        String id = member("Read Often");
        uploadPng(id, 300, 300, false);
        long before = count("select count(*) from audit_event");
        roster();
        bytes("/api/admin/team/members/" + id + "/photo", ownerBrowser());
        team();
        assertThat(count("select count(*) from audit_event")).isEqualTo(before);
    }
}
