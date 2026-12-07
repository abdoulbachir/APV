package org.apvgakasinay.siteadmin;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.apvgakasinay.identity.Browser;
import org.apvgakasinay.siteadmin.internal.ContactMaintenance;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Section 5 of contract/tests/site-admin-acceptance.md: the messages screen (SI 5). */
class ContactMessagesIT extends SiteAdminIntegration {

    private static final String UNKNOWN = "cmsg_AAAAAAAAAAAAAAAAAAAAAA";

    @Autowired
    ContactMaintenance maintenance;

    private static List<String> ids(Browser.Answer page) {
        List<String> ids = new ArrayList<>();
        page.json().get("messages").forEach(message -> ids.add(message.get("id").asText()));
        return ids;
    }

    private Browser.Answer answered(Staff owner, String id, Object value) {
        return owner.browser().post("/api/admin/contact-messages/" + id + "/answered", body(map("answered", value)));
    }

    @Test
    void a5_1_theListIsNewestFirstFiftyAPageWithCounts() {
        Staff owner = owner();
        List<String> open = new ArrayList<>();
        for (int i = 0; i < 55; i++) {
            open.add(0, storedAt(clock.now().minus(Duration.ofMinutes(100 - i)), "gift"));
        }
        String answeredOne = storedAt(clock.now().minus(Duration.ofDays(2)), "case");
        jdbc.sql("update contact_message set answered_at = :at, answered_by_account_id = :by where public_id = :id")
                .param("at", java.sql.Timestamp.from(clock.now())).param("by", accountNumber(owner.email())).param("id", answeredOne).update();
        Browser.Answer first = owner.browser().get("/api/admin/contact-messages");
        assertThat(first.status()).as(first.body()).isEqualTo(200);
        assertThat(ids(first)).containsExactlyElementsOf(open.subList(0, 50));
        assertThat(first.json().at("/counts/open").asLong()).isEqualTo(55);
        assertThat(first.json().at("/counts/answered").asLong()).isEqualTo(1);
        JsonNode newest = first.json().at("/messages/0");
        Instant received = Instant.parse(newest.get("receivedAt").asText());
        assertThat(Instant.parse(newest.get("expiresAt").asText())).isEqualTo(received.plus(Duration.ofDays(365)));
        assertThat(newest.get("name").asText()).isEqualTo("Sample Sender");
        assertThat(newest.get("account").isNull()).isTrue();
        assertThat(newest.get("answeredAt").isNull()).isTrue();
        String next = first.json().get("next").asText();
        Browser.Answer second = owner.browser().get("/api/admin/contact-messages?before=" + next);
        assertThat(ids(second)).containsExactlyElementsOf(open.subList(50, 55));
        assertThat(second.json().get("next").isNull()).isTrue();
        Browser.Answer answeredOnes = owner.browser().get("/api/admin/contact-messages?state=answered");
        assertThat(ids(answeredOnes)).containsExactly(answeredOne);
        assertThat(answeredOnes.json().at("/messages/0/answeredBy").asText()).isEqualTo("Sample Staff");
        assertThat(ids(owner.browser().get("/api/admin/contact-messages?state=all"))).hasSize(50).contains(open.get(0));
        assertFieldError(owner.browser().get("/api/admin/contact-messages?state=closed"), "state", "invalid_value");
        assertFieldError(owner.browser().get("/api/admin/contact-messages?before=not!a!cursor"), "before", "invalid_value");
        assertFieldError(owner.browser().get("/api/admin/contact-messages?before=bm90IGEgY3Vyc29y"), "before", "invalid_value");
    }

    /** Every page from the first, following {@code next}: the identifiers in the order shown, and the size of each page. */
    private static List<String> walk(Staff owner, String state, List<Integer> sizes) {
        List<String> seen = new ArrayList<>();
        String next = null;
        do {
            Browser.Answer page = owner.browser().get("/api/admin/contact-messages?state=" + state + (next == null ? "" : "&before=" + next));
            assertThat(page.status()).as(page.body()).isEqualTo(200);
            seen.addAll(ids(page));
            sizes.add(ids(page).size());
            next = page.json().get("next").isNull() ? null : page.json().get("next").asText();
            assertThat(sizes).as("pages").hasSizeLessThanOrEqualTo(5);
        } while (next != null);
        return seen;
    }

    /**
     * The M8 review's F5: the 50th and 51st newest messages arrived in the same second (at .700 and
     * .300), so the first page ends inside that second; "Older" still lists the 51st. Further on, two
     * messages at the very same instant sit on either side of the next page's end: the identifier
     * decides. Walking every page lists every message once, in order, for open and for all.
     */
    @Test
    void a5_1b_olderFindsAMessageReceivedInTheSameSecondAsTheLastShown() {
        Staff owner = owner();
        Instant second = clock.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).minus(Duration.ofHours(1));
        String[] open = new String[101];
        // Stored oldest first, so of the two at the same instant the 100th newest is stored after the 101st.
        for (int newest = 101; newest >= 1; newest--) {
            Instant at = switch (newest) {
                case 50 -> second.minus(Duration.ofMinutes(50)).plusMillis(700);
                case 51 -> second.minus(Duration.ofMinutes(50)).plusMillis(300);
                case 100, 101 -> second.minus(Duration.ofMinutes(100)).plusNanos(250_123_000);
                default -> second.minus(Duration.ofMinutes(newest));
            };
            open[newest - 1] = storedAt(at, "gift");
        }
        List<String> answered = new ArrayList<>();
        for (int days = 1; days <= 2; days++) {
            String id = storedAt(second.minus(Duration.ofDays(days)), "case");
            jdbc.sql("update contact_message set answered_at = :at, answered_by_account_id = :by where public_id = :id")
                    .param("at", java.sql.Timestamp.from(clock.now())).param("by", accountNumber(owner.email())).param("id", id).update();
            answered.add(id);
        }
        List<Integer> sizes = new ArrayList<>();
        assertThat(walk(owner, "open", sizes)).containsExactly(open);
        assertThat(sizes).containsExactly(50, 50, 1);
        List<String> all = new ArrayList<>(List.of(open));
        all.addAll(answered);
        sizes.clear();
        assertThat(walk(owner, "all", sizes)).containsExactlyElementsOf(all);
        assertThat(sizes).containsExactly(50, 50, 3);
        // The cursor holds the arrival at its stored precision; one cut to the second, as before, is refused.
        String cut = java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString((second.getEpochSecond() + ":1").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertFieldError(owner.browser().get("/api/admin/contact-messages?before=" + cut), "before", "invalid_value");
    }

    @Test
    void a5_2_markedAnsweredAndOpenAgainEachAudited() {
        Staff owner = owner();
        String id = storedAt(clock.now(), "gift");
        Browser.Answer done = answered(owner, id, true);
        assertThat(done.status()).as(done.body()).isEqualTo(200);
        assertThat(done.json().get("answeredAt").asText()).isEqualTo(clock.now().toString());
        assertThat(done.json().get("answeredBy").asText()).isEqualTo("Sample Staff");
        assertError(answered(owner, id, true), 409, "contact_message_state_conflict");
        Browser.Answer reopened = answered(owner, id, false);
        assertThat(reopened.status()).as(reopened.body()).isEqualTo(200);
        assertThat(reopened.json().get("answeredAt").isNull()).isTrue();
        assertThat(reopened.json().get("answeredBy").isNull()).isTrue();
        assertError(answered(owner, id, false), 409, "contact_message_state_conflict");
        String who = " and actor_account_id = " + accountNumber(owner.email()) + " and details ->> 'message' = '" + id + "'";
        assertThat(count("select count(*) from audit_event where event_type = 'contact_message.answered'" + who)).isEqualTo(1);
        assertThat(count("select count(*) from audit_event where event_type = 'contact_message.reopened'" + who)).isEqualTo(1);
        assertFieldError(answered(owner, id, "yes"), "answered", "invalid_type");
        assertError(answered(owner, UNKNOWN, true), 404, "contact_message_not_found");
        assertFieldError(answered(owner, "cmsg_short", true), "messageId", "invalid_format");
    }

    @Test
    void a5_3_aDeletedMessageIsGoneAndAuditedWithoutItsText() {
        Staff owner = owner();
        String id = storedAt(clock.now(), "case");
        String kept = storedAt(clock.now(), "gift");
        Browser.Answer deleted = owner.browser().postEmpty("/api/admin/contact-messages/" + id + "/delete");
        assertThat(deleted.status()).as(deleted.body()).isEqualTo(204);
        for (String state : List.of("open", "answered", "all")) {
            assertThat(ids(owner.browser().get("/api/admin/contact-messages?state=" + state))).doesNotContain(id);
        }
        assertError(owner.browser().postEmpty("/api/admin/contact-messages/" + id + "/delete"), 404, "contact_message_not_found");
        String details = jdbc.sql("select details::text from audit_event where event_type = 'contact_message.deleted'").query(String.class).single();
        assertThat(details).contains("\"message\": \"" + id + "\"").contains("\"topic\": \"case\"").contains("\"received_at\": \"" + clock.now() + "\"")
                .doesNotContain("Sample Sender").doesNotContain("example.org").doesNotContain("stored by the test");
        assertThat(storedMessages()).isEqualTo(1);
        assertThat(ids(owner.browser().get("/api/admin/contact-messages"))).containsExactly(kept);
    }

    @Test
    void a5_4_theDailyTaskDeletesWhatIsOlderThanTheConfiguredDays() {
        String days364 = storedAt(clock.now().minus(Duration.ofDays(364)), "gift");
        String days365 = storedAt(clock.now().minus(Duration.ofDays(365)), "gift");
        String days366 = storedAt(clock.now().minus(Duration.ofDays(366)), "gift");
        maintenance.daily();
        assertThat(jdbc.sql("select public_id from contact_message order by received_at").query(String.class).list()).containsExactly(days365, days364)
                .doesNotContain(days366);
        assertThat(count("select count(*) from audit_event where event_type = 'contact_message.expired' and details ->> 'count' = '1'"
                + " and details ->> 'task' = 'contact-expiry' and actor_account_id is null and actor_operator is null and client_address is null"))
                .isEqualTo(1);
        maintenance.daily();
        assertThat(audited("contact_message.expired")).as("a run that deletes none writes nothing").isEqualTo(1);
        // Shown in the audit log as the system, with the task named.
        Staff owner = owner();
        JsonNode event = search(owner, "kind", "contact").json().at("/events/0");
        assertThat(event.get("type").asText()).isEqualTo("contact_message.expired");
        assertThat(event.at("/actor/kind").asText()).isEqualTo("system");
    }

    @Test
    void a5_6_readingWritesNoAuditEvent() {
        Staff owner = owner();
        storedAt(clock.now(), "gift");
        long before = count("select count(*) from audit_event");
        owner.browser().get("/api/admin/contact-messages");
        owner.browser().get("/api/admin/contact-messages?state=all");
        assertThat(count("select count(*) from audit_event")).isEqualTo(before);
    }
}
