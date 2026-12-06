package org.apvgakasinay.siteadmin;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.apvgakasinay.identity.Browser;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * Scenarios 1.4 and 4.10 of contract/tests/site-admin-acceptance.md: with the server's email off,
 * every operation of SI 8 works as with email on; only the organisers' copy is not queued.
 */
@TestPropertySource(properties = "apv.email.enabled=false")
// A context of its own, with its own connection pool: closed when the class is done.
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
class SiteAdminEmailOffIT extends SiteAdminIntegration {

    @Test
    void a1_4_and_4_10_everyOperationWorksAndTheMessageIsStoredOnly() {
        Staff owner = owner();
        sent(sender(), "topic", "gift", "giftReference", "ABCD-2345");
        assertThat(storedMessages()).isEqualTo(1);
        assertThat(count("select count(*) from email_outbox")).isZero();

        assertThat(owner.browser().get("/api/admin/categories").status()).isEqualTo(200);
        assertThat(category(owner, "water", "Water", "Eau").status()).isEqualTo(201);
        assertThat(rename(owner, "water", "Drinking water", "Eau potable").status()).isEqualTo(200);
        List<String> ids = new java.util.ArrayList<>(List.of("water", "education", "medical", "housing", "family", "emergency", "other", "food",
                "transport", "retired"));
        assertThat(order(owner, ids).status()).isEqualTo(200);
        assertThat(deactivate(owner, "water").status()).isEqualTo(200);
        assertThat(activate(owner, "water").status()).isEqualTo(200);

        Browser.Answer page = search(owner);
        assertThat(page.status()).isEqualTo(200);
        long event = page.json().at("/events/0/id").asLong();
        assertThat(owner.browser().get("/api/admin/audit/events/" + event).status()).isEqualTo(200);

        Browser.Answer messages = owner.browser().get("/api/admin/contact-messages");
        assertThat(messages.status()).isEqualTo(200);
        String id = messages.json().at("/messages/0/id").asText();
        assertThat(messages.json().at("/messages/0/giftReference").asText()).isEqualTo("ABCD-2345");
        assertThat(owner.browser().post("/api/admin/contact-messages/" + id + "/answered", body(map("answered", true))).status()).isEqualTo(200);
        assertThat(owner.browser().postEmpty("/api/admin/contact-messages/" + id + "/delete").status()).isEqualTo(204);
        assertThat(count("select count(*) from email_outbox")).isZero();
    }
}
