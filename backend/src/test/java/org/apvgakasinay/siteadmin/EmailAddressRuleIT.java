package org.apvgakasinay.siteadmin;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.apvgakasinay.identity.Browser;
import org.apvgakasinay.support.EmailAddressList;
import org.apvgakasinay.support.MailCatcher;
import org.junit.jupiter.api.Test;

/**
 * Tests 1.4b, 1.4c and 1.4d of contract/tests/security-acceptance.md (contracts 0.13.1 and 0.13.2,
 * I&S 2.1): the one
 * address rule, over HTTP, at every place an address is accepted, with every address of
 * {@code contract/tests/email-addresses.json} read from the repository. An accepted address is
 * taken, or answered as any address the site does not know; a refused one is 400 on the field
 * with the list's code ({@code too_short}, {@code too_long} or {@code invalid_format}), and
 * nothing is stored, sent or audited. The server never trims, so an entry's {@code trimmedBy}
 * (the screens, the operator commands) does not apply here: every refused entry is refused. The
 * length's edges in code points (two in the list since 0.13.2, two more in {@link
 * EmailAddressList#lengthEdges}) get the same code at every
 * place (1.4d). An empty address is {@code required} where the address is required, and
 * {@code too_short} at the two places where it is optional, a gift's address for updates and the
 * audit log's person filter (1.4d). The operator commands are in EmailAddressOperatorIT; the rule and the mail library,
 * address by address, in AddressRuleAndSenderTest.
 *
 * <p>The limits are not what is measured here: each request comes from a client address of its
 * own, and the counters are emptied before it.
 */
class EmailAddressRuleIT extends SiteAdminIntegration {

    /** The code of an empty address where the address is required, and where it is optional (I&S 2.1, 0.13.2). */
    private static final String REQUIRED = "required";
    private static final String OPTIONAL = "too_short";

    /** One request to a place, the answer an accepted address gets there and the code of an empty one. */
    private record Place(String name, String field, int acceptedStatus, String emptyCode, Function<String, Browser.Answer> request) {
    }

    @Test
    void a1_4b_signUpSignInANewSignUpLinkAndAResetRequest() {
        for (Place place : List.of(
                anonymous("sign-up", "/api/auth/register", 202, REQUIRED, address -> map("email", address, "locale", "en")),
                // An address the site does not know: as any unknown address.
                anonymous("sign-in", "/api/auth/login", 401, REQUIRED, address -> map("email", address, "password", PASSWORD)),
                anonymous("a new sign-up link", "/api/auth/verify-email/resend", 202, REQUIRED, address -> map("email", address)),
                anonymous("a reset request", "/api/auth/password-reset", 202, REQUIRED, address -> map("email", address)))) {
            everyAddressAt(place);
        }
        handleEmailRequests();
        // Each accepted address, once, has a sign-up waiting for its link; nothing for a refused one.
        assertThat(count("select count(*) from pending_signup")).isEqualTo(EmailAddressList.accepted().size());
    }

    @Test
    void a1_4b_anAddressChange() {
        Browser donor = donor("address.changer@example.org");
        everyAddressAt(new Place("an address change", "newEmail", 202, REQUIRED,
                address -> donor.post("/api/me/email/change", body(map("currentPassword", PASSWORD, "newEmail", address)))));
        assertThat(count("select count(*) from email_link where purpose = 'change'")).isEqualTo(EmailAddressList.accepted().size());
    }

    @Test
    void a1_4b_aGuestGiftsAddressForUpdates() {
        String details = zelle();
        int[] amount = {5000};
        everyAddressAt(new Place("a guest gift's address for updates", "updatesEmail", 201, OPTIONAL, address -> {
            Browser guest = browser();
            guest.csrf();
            Map<String, Object> report = new LinkedHashMap<>(reportOf("HELP-901", amount[0]++, details));
            report.put("updatesEmail", address);
            return post(guest, "/api/donations", body(report), key());
        }));
        assertThat(count("select count(*) from donation where updates_email is not null")).isEqualTo(EmailAddressList.accepted().size());
    }

    @Test
    void a1_4b_theContactForm() {
        everyAddressAt(new Place("the contact form", "email", 202, REQUIRED, address -> contact(sender(), message("email", address))));
        assertThat(storedMessages()).isEqualTo(EmailAddressList.accepted().size());
    }

    @Test
    void a1_4b_aStaffAccountAddedOnTheScreens() {
        Staff owner = owner();
        everyAddressAt(new Place("POST /admin/staff", "email", 201, REQUIRED, address -> change(owner, "/api/admin/staff",
                "email", address, "displayName", "Sample Staff", "canDisburse", false, "locale", "en")));
        assertThat(count("select count(*) from account where role = 'admin'")).isEqualTo(EmailAddressList.accepted().size());
    }

    @Test
    void a1_4b_theAuditLogsPersonFilter() {
        Staff owner = owner();
        long searches = audited("audit.searched");
        everyAddressAt(new Place("the audit log's person filter", "person", 200, OPTIONAL, address -> search(owner, "person", address)));
        assertThat(audited("audit.searched")).isEqualTo(searches + EmailAddressList.accepted().size());
    }

    /**
     * Test 1.4c over the mail catcher: a few accepted addresses, the 64- and 254-character ones
     * among them, each the recipient of a sign-up email and the Reply-To of an organisers' copy.
     * Every message is sent, none abandoned, and each address arrives as typed.
     */
    @Test
    void a1_4c_aFewAcceptedAddressesAreSentToAndRepliedToAsTyped() {
        List<String> few = new ArrayList<>();
        for (EmailAddressList.Entry entry : EmailAddressList.accepted()) {
            String local = entry.address().substring(0, entry.address().lastIndexOf('@'));
            if (local.length() == 64 || entry.address().contains("'") || entry.address().contains("+")) {
                few.add(entry.address());
            }
        }
        assertThat(few).anyMatch(address -> address.length() == 254).anyMatch(address -> address.length() == 76).hasSizeGreaterThanOrEqualTo(4);
        MailCatcher.clear();
        for (String address : few) {
            noLimits();
            assertThat(signUpRequest(browser(), address).status()).isEqualTo(202);
            noLimits();
            assertThat(contact(sender(), message("email", address)).status()).isEqualTo(202);
        }
        deliver();
        assertThat(count("select count(*) from email_outbox where abandoned_at is not null")).as("abandoned").isZero();
        assertThat(count("select count(*) from email_outbox where sent_at is not null")).isEqualTo(2L * few.size());
        List<String> recipients = new ArrayList<>();
        List<String> replyTo = new ArrayList<>();
        for (MailCatcher.Mail mail : MailCatcher.all()) {
            String raw = MailCatcher.raw(mail.id());
            if (mail.to().equalsIgnoreCase(ORGANISERS)) {
                replyTo.add(header(raw, "Reply-To"));
            } else {
                recipients.add(header(raw, "To"));
            }
        }
        assertThat(recipients).containsExactlyInAnyOrderElementsOf(few);
        assertThat(replyTo).containsExactlyInAnyOrderElementsOf(few);
    }

    // ------------------------------------------------------------------ the places

    private Place anonymous(String name, String path, int acceptedStatus, String emptyCode, Function<String, Map<String, Object>> values) {
        return new Place(name, "email", acceptedStatus, emptyCode, address -> {
            Browser browser = browser();
            browser.csrf();
            return browser.post(path, body(values.apply(address)));
        });
    }

    /**
     * Every address of the list at one place, the length's edges in code points and an empty
     * address (1.4d): accepted ones taken, refused ones refused with their code and nothing kept.
     */
    private void everyAddressAt(Place place) {
        for (EmailAddressList.Entry entry : EmailAddressList.accepted()) {
            noLimits();
            Browser.Answer answer = place.request().apply(entry.address());
            // Never the body in a message: an answer here can hold a one-time link.
            assertThat(answer.status()).as(place.name() + " takes " + entry.named()).isEqualTo(place.acceptedStatus());
        }
        List<EmailAddressList.Entry> refused = new ArrayList<>(EmailAddressList.refused());
        refused.addAll(EmailAddressList.lengthEdges());
        refused.add(new EmailAddressList.Entry("", "empty", place.emptyCode(), List.of()));
        for (EmailAddressList.Entry entry : refused) {
            noLimits();
            handleEmailRequests();
            String before = state();
            Browser.Answer answer = place.request().apply(entry.address());
            String what = place.name() + " refuses " + entry.named();
            assertThat(answer.status()).as(what).isEqualTo(400);
            assertThat(answer.code()).as(what).isEqualTo("validation_error");
            assertThat(answer.json().at("/error/fields/0/name").asText()).as(what).isEqualTo(place.field());
            assertThat(answer.fieldCode()).as(what).isEqualTo(entry.code());
            handleEmailRequests();
            assertThat(state()).as(what + ": nothing stored, sent or audited").isEqualTo(before);
        }
    }

    /** What a request could leave behind: accounts, sign-ups, email requests, links and messages, gifts, contact messages, audit events. */
    private String state() {
        return jdbc.sql("""
                select (select count(*) from account) || ' ' || (select count(*) from pending_signup) || ' ' || (select count(*) from email_request)
                       || ' ' || (select count(*) from email_link) || ' ' || (select count(*) from email_outbox) || ' ' || (select count(*) from donation)
                       || ' ' || (select count(*) from contact_message) || ' ' || (select count(*) from audit_event)
                """).query(String.class).single();
    }

    /** The limits are measured by their own tests: here every counter starts empty. */
    private void noLimits() {
        jdbc.sql("delete from auth_throttle").update();
        jdbc.sql("delete from contact_throttle").update();
        jdbc.sql("delete from donation_throttle").update();
    }

    /** A header's value as a mail program reads it: unfolded, white space at the ends removed. */
    private static String header(String raw, String name) {
        String headers = "\r\n" + raw.substring(0, raw.indexOf("\r\n\r\n")).replaceAll("\r\n(?=[ \t])", "") + "\r\n";
        int start = headers.indexOf("\r\n" + name + ":");
        assertThat(start).as(name).isNotNegative();
        return headers.substring(start + 2 + name.length() + 1, headers.indexOf("\r\n", start + 2)).strip();
    }
}
