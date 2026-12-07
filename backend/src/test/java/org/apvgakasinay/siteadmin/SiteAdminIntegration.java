package org.apvgakasinay.siteadmin;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.apvgakasinay.identity.Browser;
import org.apvgakasinay.superadmin.SuperAdminIntegration;
import org.junit.jupiter.api.AfterEach;

/**
 * The screens and the form of contract/site-administration.md: helpers shared by the acceptance
 * tests of contract/tests/site-admin-acceptance.md. The data is the example fixture's: nine
 * categories, seven active ({@code food} among them, used by the public case HELP-904), the
 * organization in America/Chicago.
 */
public abstract class SiteAdminIntegration extends SuperAdminIntegration {

    /** {@code apv.contact.to-address} is empty in tests: the organisers' copy goes to {@code apv.email.reply-to}. */
    protected static final String ORGANISERS = "info@apv.life";
    protected static final String SENDER = "sample.sender@example.org";

    // ------------------------------------------------------------------ the contract's schemas

    @Override
    protected String successSchema(String method, String path) {
        if (path.equals("/api/admin/categories")) {
            return method.equals("GET") ? "AdminCategoryList" : "AdminCategory";
        }
        if (path.equals("/api/admin/category-order")) {
            return "AdminCategoryList";
        }
        if (path.startsWith("/api/admin/categories/")) {
            return "AdminCategory";
        }
        if (path.equals("/api/admin/audit/search")) {
            return "AuditEventPage";
        }
        if (path.startsWith("/api/admin/audit/events/")) {
            return "AuditEventDetail";
        }
        if (path.equals("/api/admin/contact-messages")) {
            return "ContactMessagePage";
        }
        if (path.startsWith("/api/admin/contact-messages/")) {
            return "ContactMessage";
        }
        if ((path.equals("/api/admin/cases") && method.equals("POST")) || path.matches("/api/admin/cases/[^/]+")) {
            return "StaffCaseDetail";
        }
        return super.successSchema(method, path);
    }

    /** Every answer of {@code POST /contact}: never stored; 202 has no body; an error the contract's envelope; Retry-After when due. */
    @AfterEach
    void everyContactAnswerMatchesTheContract() {
        for (Browser.Answer answer : List.copyOf(Browser.RECORDED)) {
            if (!answer.path().replaceAll("\\?.*", "").equals("/api/contact")) {
                continue;
            }
            String what = answer.method() + " " + answer.path() + " -> " + answer.status() + " " + answer.body();
            assertThat(answer.header("Cache-Control")).as(what).isEqualTo("no-store");
            assertThat(answer.header("ETag")).as(what).isNull();
            if (answer.status() == 202) {
                assertThat(answer.body()).as(what).isEmpty();
            } else {
                assertThat(answer.status()).as(what).isGreaterThanOrEqualTo(400);
                assertThat(contract.violations("Error", answer.body())).as(what).isEmpty();
            }
            if (answer.status() == 429 || answer.status() == 503) {
                assertThat(Integer.parseInt(answer.header("Retry-After"))).as(what).isBetween(1, 3600);
            }
        }
    }

    // ------------------------------------------------------------------ the contact form

    /** A message that passes every rule of SI 4.1; pairs given replace or add fields (a null value removes one). */
    protected static Map<String, Object> message(Object... pairs) {
        Map<String, Object> values = map("name", "Sample Sender", "email", SENDER, "topic", "other",
                "message", "How are the cases on the site chosen?");
        for (int i = 0; i < pairs.length; i += 2) {
            if (pairs[i + 1] == null) {
                values.remove((String) pairs[i]);
            } else {
                values.put((String) pairs[i], pairs[i + 1]);
            }
        }
        return values;
    }

    /** A new visitor's browser, from an address of its own. */
    protected Browser sender() {
        return visitor();
    }

    protected Browser.Answer contact(Browser browser, Map<String, Object> values) {
        return browser.post("/api/contact", body(values));
    }

    /** A message sent and accepted. */
    protected void sent(Browser browser, Object... pairs) {
        Browser.Answer answer = contact(browser, message(pairs));
        assertThat(answer.status()).as(answer.body()).isEqualTo(202);
    }

    protected long storedMessages() {
        return count("select count(*) from contact_message");
    }

    /** A message stored as if the form had taken it at that instant (SI 5.4's test, the bound of 4.3). */
    protected String storedAt(Instant receivedAt, String topic) {
        String id = "cmsg_" + Long.toString(Math.abs(new java.util.Random().nextLong()), 36).replaceAll("[^A-Za-z0-9]", "")
                + "AAAAAAAAAAAAAAAAAAAAAA";
        id = id.substring(0, 27);
        jdbc.sql("""
                        insert into contact_message (public_id, received_at, name, email, topic, message, locale)
                        values (:id, :at, 'Sample Sender', 'sample.sender@example.org', :topic, 'A message stored by the test.', 'en')
                        """)
                .param("id", id).param("at", java.sql.Timestamp.from(receivedAt)).param("topic", topic).update();
        return id;
    }

    // ------------------------------------------------------------------ categories

    protected static final String STORY = "A fictional family needs help with school fees and supplies for the new term, so the children can stay in school.";

    /** A case's texts as the case form sends them, in a category. */
    protected static Map<String, Object> caseIn(String category) {
        return map("category", category, "title", map("en", "School fees for a family", "fr", null),
                "summary", map("en", "School fees and supplies for three children.", "fr", null), "story", map("en", STORY, "fr", null),
                "publicName", "", "goal", 120000, "deadline", null);
    }

    protected Browser.Answer category(Staff staff, String id, String en, String fr) {
        return staff.browser().post("/api/admin/categories", body(map("id", id, "labels", map("en", en, "fr", fr))));
    }

    protected Browser.Answer rename(Staff staff, String id, String en, String fr) {
        return staff.browser().post("/api/admin/categories/" + id, body(map("labels", map("en", en, "fr", fr))));
    }

    protected Browser.Answer order(Staff staff, List<String> ids) {
        return staff.browser().post("/api/admin/category-order", body(map("categoryIds", ids)));
    }

    protected Browser.Answer activate(Staff staff, String id) {
        return staff.browser().postEmpty("/api/admin/categories/" + id + "/activate");
    }

    protected Browser.Answer deactivate(Staff staff, String id) {
        return staff.browser().postEmpty("/api/admin/categories/" + id + "/deactivate");
    }

    /** The public site's categories, by identifier. */
    protected List<String> publicCategories() {
        List<String> ids = new java.util.ArrayList<>();
        browser().get("/api/site").json().get("categories").forEach(node -> ids.add(node.get("id").asText()));
        return ids;
    }

    // ------------------------------------------------------------------ the audit log

    protected Browser.Answer search(Staff staff, Object... pairs) {
        return staff.browser().post("/api/admin/audit/search", body(map(pairs)));
    }

    /** Inserts an audit event at a chosen instant, as SI 3.4's test does (the append-only rule allows inserts). */
    protected long eventAt(Instant at, String type, String outcome) {
        return jdbc.sql("""
                        insert into audit_event (occurred_at, event_type, outcome, details) values (:at, :type, :outcome, '{}'::jsonb) returning id
                        """)
                .param("at", java.sql.Timestamp.from(at)).param("type", type).param("outcome", outcome).query(Long.class).single();
    }

    protected long accountNumber(String email) {
        return jdbc.sql("select id from account where email = :email").param("email", email).query(Long.class).single();
    }
}
