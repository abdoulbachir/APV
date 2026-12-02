package org.apvgakasinay.identity.internal;

import jakarta.mail.MessagingException;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintStream;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apvgakasinay.audit.AuditService.Outcome;
import org.apvgakasinay.identity.OperatorCommandSet;
import org.apvgakasinay.identity.internal.email.EmailLayout;
import org.apvgakasinay.identity.internal.email.EmailMessage;
import org.apvgakasinay.identity.internal.email.EmailSettings;
import org.apvgakasinay.identity.internal.email.OutboxCipher;
import org.apvgakasinay.identity.internal.email.SmtpTransport;
import org.apvgakasinay.identity.internal.email.Wording;
import org.apvgakasinay.shared.Language;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The operator's two email commands (contract/email.md 2.3, 2.4):
 *
 *   java -jar apv-backend.jar operator email-test     sends one message to an address typed on the terminal
 *   java -jar apv-backend.jar operator email-status   counts by kind and state, and the age of the oldest unsent row
 *
 * Neither prints the SMTP token, an address from the database, a link or a message body.
 */
@Component
public class EmailCommands implements OperatorCommandSet {

    private final EmailSettings settings;
    private final SmtpTransport transport;
    private final JdbcClient jdbc;
    private final Audit audit;
    private final IdentityClock clock;

    public EmailCommands(EmailSettings settings, SmtpTransport transport, JdbcClient jdbc, Audit audit, IdentityClock clock) {
        this.settings = settings;
        this.transport = transport;
        this.jdbc = jdbc;
        this.audit = audit;
        this.clock = clock;
    }

    @Override
    public Set<String> commands() {
        return Set.of("email-test", "email-status");
    }

    @Override
    public int run(String command, String operator, BufferedReader in, PrintStream out) throws IOException {
        if (command.equals("email-status")) {
            return status(operator, out);
        }
        if (!settings.enabled()) {
            out.println("Refused: email is off on this server (APV_EMAIL_ENABLED).");
            return 1;
        }
        out.println("SMTP server: " + settings.host() + ":" + settings.port() + ", STARTTLS required, as " + settings.username());
        out.print("Send a test message to which address? ");
        out.flush();
        String address = in.readLine();
        if (address == null || !address.strip().matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) {
            out.println("Stopped: that is not an address. Nothing was sent.");
            return 1;
        }
        out.print("Language, en or fr? ");
        out.flush();
        String typed = in.readLine();
        Language language = typed != null && typed.strip().equalsIgnoreCase("fr") ? Language.FR : Language.EN;
        EmailMessage message = new Wording(settings.publicOrigin()).test(language);
        OutboxCipher.Rendered rendered = new OutboxCipher.Rendered(language.tag(), message.subject(),
                EmailLayout.text(message, settings.publicOrigin(), settings.replyTo()),
                EmailLayout.html(message, settings.publicOrigin(), settings.replyTo()), "");
        SmtpTransport.Result result;
        try {
            result = transport.send(transport.build(address.strip(), "<test-" + System.nanoTime() + "@"
                    + settings.fromAddress().substring(settings.fromAddress().indexOf('@') + 1) + ">", rendered, clock.now()));
        } catch (MessagingException failure) {
            result = SmtpTransport.Result.PERMANENT;
        }
        out.println(result == SmtpTransport.Result.SENT ? "Sent: the mail server accepted the message." : "Not sent: " + result.stored() + ".");
        audit.operator("email.test", result == SmtpTransport.Result.SENT ? Outcome.SUCCESS : Outcome.FAILURE, null, operator,
                Map.of("outcome", result.stored()));
        return result == SmtpTransport.Result.SENT ? 0 : 1;
    }

    private int status(String operator, PrintStream out) {
        Instant now = clock.now();
        out.println("Email is " + (settings.enabled() ? "on" : "off") + ". Outbox keys configured: " + settings.keyIds().size()
                + (settings.keyIds().isEmpty() ? "" : " (current " + settings.keyIds().get(0) + ")") + ".");
        List<String> lines = jdbc.sql("""
                        select kind, case when sent_at is not null then 'sent' when abandoned_at is not null then 'abandoned (' || abandon_reason || ')'
                                          else 'waiting' end as state, count(*) as n
                          from email_outbox group by 1, 2 order by 1, 2
                        """)
                .query((rs, row) -> "  " + rs.getString("kind") + ", " + rs.getString("state") + ": " + rs.getLong("n")).list();
        out.println(lines.isEmpty() ? "The outbox is empty." : "Messages in the last 30 days, by kind and state:");
        lines.forEach(out::println);
        jdbc.sql("select min(created_at) from email_outbox where sent_at is null and abandoned_at is null")
                .query((rs, row) -> rs.getTimestamp(1)).optional()
                .filter(java.util.Objects::nonNull)
                .ifPresent(oldest -> out.println("Oldest unsent message: " + Duration.between(oldest.toInstant(), now).toMinutes() + " minutes old."));
        int unreadable = jdbc.sql("select count(*) from email_outbox where sent_at is null and abandoned_at is null and not (key_id in (:ids))")
                .param("ids", settings.keyIds().isEmpty() ? List.of("-") : settings.keyIds()).query(Integer.class).single();
        if (unreadable > 0) {
            out.println("Waiting messages under a key no longer configured (they will be abandoned): " + unreadable);
        }
        // Class 4 (contract/case-administration.md 12.9, 4): what 14 days can deliver at the configured limits.
        int waitingAnnouncements = jdbc.sql("select count(*) from email_outbox where sent_at is null and abandoned_at is null and priority >= 4")
                .query(Integer.class).single();
        long capacity = 14L * Math.min(EmailSettings.announcementQuarter(settings.maxPerDay()),
                24L * EmailSettings.announcementQuarter(settings.maxPerHour()));
        out.println("Announcements waiting (new cases and donor emails): " + waitingAnnouncements + "; 14 days at the configured limits deliver "
                + capacity + ".");
        if (waitingAnnouncements > capacity) {
            out.println("WARNING: the announcement backlog is more than 14 days can deliver; the oldest will be abandoned unsent. "
                    + "Raise apv.email.max-per-day or apv.email.max-per-hour if the provider allows it.");
        }
        audit.operator("email.status", Outcome.SUCCESS, null, operator, Map.of());
        return 0;
    }
}
