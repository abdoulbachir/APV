package org.apvgakasinay.superadmin;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.apvgakasinay.donations.DonationIntegration;
import org.apvgakasinay.identity.Browser;
import org.apvgakasinay.support.MailCatcher;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The screens of contract/super-administration.md: helpers shared by the acceptance tests of
 * contract/tests/super-admin-acceptance.md. "The owner" is a fully signed-in super
 * administrator with an authenticator; "with the re-check" means the account's password and the
 * authenticator code of the current time step.
 */
public abstract class SuperAdminIntegration extends DonationIntegration {

    protected static final String WRONG_PASSWORD = "not the right passphrase at all";

    /** The fourteen changes, as method + path templates: {m} a method, {a} an account. */
    protected static final List<String> CHANGES = List.of(
            "/api/admin/payment-methods", "/api/admin/payment-methods/{m}", "/api/admin/payment-method-order",
            "/api/admin/payment-methods/{m}/currency", "/api/admin/payment-methods/{m}/details", "/api/admin/payment-methods/{m}/activate",
            "/api/admin/payment-methods/{m}/deactivate",
            "/api/admin/staff", "/api/admin/staff/{a}/activation", "/api/admin/staff/{a}/password-reset", "/api/admin/staff/{a}/recovery",
            "/api/admin/staff/{a}/can-disburse", "/api/admin/staff/{a}/disable", "/api/admin/staff/{a}/enable");

    /** The three reads. */
    protected static final List<String> READS = List.of("/api/admin/payment-methods", "/api/admin/payment-methods/{m}", "/api/admin/staff");

    protected static String path(String template, String method, String account) {
        return template.replace("{m}", method).replace("{a}", account);
    }

    /** The re-check with the account's password and the code of the current time step. */
    protected Map<String, Object> reauth(Staff staff) {
        return map("currentPassword", PASSWORD, "code", code(staff.secret()));
    }

    /** A body with the re-check added. */
    protected Map<String, Object> with(Staff staff, Object... pairs) {
        Map<String, Object> values = map(pairs);
        values.put("reauth", reauth(staff));
        return values;
    }

    /** A change by a staff member with the re-check; the clock then moves to the next code, which the next change needs. */
    protected Browser.Answer change(Staff staff, String path, Object... pairs) {
        Browser.Answer answer = staff.browser().post(path, body(with(staff, pairs)));
        nextCode();
        return answer;
    }

    /** A change that must apply. */
    protected Browser.Answer applied(Staff staff, String path, Object... pairs) {
        Browser.Answer answer = change(staff, path, pairs);
        assertThat(answer.status()).as("%s -> %s", path, answer.body()).isBetween(200, 201);
        return answer;
    }

    /** The body of a details publication with one text field. */
    protected static Object[] details(String replaces, String sendTo) {
        return new Object[] {"replaces", replaces,
                "instructions", map("en", "Send your gift, then report it.", "fr", "Envoyez votre don, puis déclarez-le."),
                "recipient", List.of(map("labels", map("en", "Send to", "fr", "Envoyer à"), "value", sendTo, "format", "text"))};
    }

    protected static Map<String, Object> attestation(String checkedOn) {
        return map("checkedBy", "Sample Checker", "checkedOn", checkedOn, "notes", "Read the provider's terms for organizations.");
    }

    /** Creates {@code wave_money}, publishes revision 1 and returns its identifier, through the screens. */
    protected String waveWithDetails(Staff owner) {
        applied(owner, "/api/admin/payment-methods", "id", "wave_money", "labels", map("en", "Wave", "fr", "Wave"), "currency", "XOF");
        return applied(owner, "/api/admin/payment-methods/wave_money/details", details(null, "+227 90 00 00 01"))
                .json().at("/current/detailsId").asText();
    }

    /** An authenticator secret as the enrollment answer gives it (RFC 4648 base 32). */
    protected static byte[] base32(String text) {
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        int buffer = 0;
        int bits = 0;
        for (char c : text.toCharArray()) {
            buffer = (buffer << 5) | alphabet.indexOf(c);
            bits += 5;
            if (bits >= 8) {
                out.write((buffer >> (bits - 8)) & 0xff);
                bits -= 8;
            }
        }
        return out.toByteArray();
    }

    protected String accountId(String email) {
        return jdbc.sql("select public_id from account where email = :email").param("email", email).query(String.class).single();
    }

    /** The failures counted against accounts by the re-check's counters (I&S 4.4): those of sign-in and recovery codes. */
    protected long accountFailures() {
        return count("select coalesce(sum(attempts), 0) from auth_throttle where scope in ('password.account', 'mfa.account')");
    }

    protected long audited(String eventType) {
        return count("select count(*) from audit_event where event_type = '" + eventType + "'");
    }

    /** Delivers what the outbox holds to the local mail catcher. */
    protected void deliver() {
        for (int i = 0; i < 50 && outboxWorker.sendDue() > 0; i++) {
            // until nothing more is due
        }
    }

    protected List<MailCatcher.Mail> mailsTo(String address) {
        return MailCatcher.to(address);
    }

    /**
     * Runs a request while the test's own transaction holds a lock the request needs, changes
     * something under that lock, then lets the request go on: what happens between the two parts
     * of the re-check, made certain.
     *
     * @param lockAndChange runs inside the test's transaction: takes the lock and makes the change
     */
    protected Browser.Answer whileLocked(Runnable lockAndChange, java.util.concurrent.Callable<Browser.Answer> request) {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Browser.Answer>[] pending = new Future[1];
            new TransactionTemplate(transactions).executeWithoutResult(status -> {
                lockAndChange.run();
                pending[0] = pool.submit(request);
                awaitAWaitingLock();
            });
            return pending[0].get(60, TimeUnit.SECONDS);
        } catch (Exception failure) {
            throw new AssertionError(failure);
        } finally {
            pool.shutdownNow();
        }
    }

    /** Until a backend of this database waits for a lock (pg_locks is not a cached snapshot). */
    private void awaitAWaitingLock() {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (count("select count(*) from pg_locks where not granted") == 0) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("the request never waited for the lock");
            }
            try {
                Thread.sleep(20);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new AssertionError(interrupted);
            }
        }
    }

    /** Every audit record, every outbox row and every delivered email, as text: where no secret may be. */
    protected String everythingRecorded() {
        List<String> parts = new ArrayList<>();
        parts.add(jdbc.sql("select coalesce(string_agg(row_to_json(a)::text, ' '), '') from audit_event a").query(String.class).single());
        for (MailCatcher.Mail mail : MailCatcher.all()) {
            parts.add(mail.subject() + " " + mail.text() + " " + mail.html());
        }
        return String.join("\n", parts);
    }

    // ------------------------------------------------------------------ the contract's schemas

    @Override
    protected String successSchema(String method, String path) {
        if (path.equals("/api/admin/payment-methods")) {
            return method.equals("GET") ? "AdminPaymentMethodList" : "AdminPaymentMethod";
        }
        if (path.equals("/api/admin/payment-method-order")) {
            return "AdminPaymentMethodList";
        }
        if (path.startsWith("/api/admin/payment-methods/")) {
            return "AdminPaymentMethod";
        }
        if (path.equals("/api/admin/staff")) {
            return method.equals("GET") ? "StaffList" : "StaffLink";
        }
        if (path.startsWith("/api/admin/staff/")) {
            return path.endsWith("/activation") || path.endsWith("/password-reset") || path.endsWith("/recovery") ? "StaffLink" : "StaffAccount";
        }
        return super.successSchema(method, path);
    }
}
