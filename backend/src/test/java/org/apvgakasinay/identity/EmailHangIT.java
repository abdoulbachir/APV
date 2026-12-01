package org.apvgakasinay.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * E3 of the email review, in the running application: the mail server accepts the connection and
 * never writes a byte. The email worker runs on its own thread and waits there; the jobs of the
 * shared scheduler (here the email housekeeping, which shares it with session cleanup, retention,
 * the sweeps and the gift hold) go on, and no transaction is held open while the worker waits.
 *
 * <p>Its context runs the email worker every half second, so it is closed after this class: a
 * cached context would go on taking the rows of other test classes from the shared database.
 */
@org.springframework.test.annotation.DirtiesContext
@org.springframework.context.annotation.Import(EmailHangIT.SilentTransport.class)
class EmailHangIT extends IdentityIntegration {

    private static final ServerSocket SILENT = silent();
    private static final List<Socket> ACCEPTED = new CopyOnWriteArrayList<>();

    private static ServerSocket silent() {
        try {
            ServerSocket server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
            Thread thread = new Thread(() -> {
                while (!server.isClosed()) {
                    try {
                        ACCEPTED.add(server.accept());
                    } catch (IOException closed) {
                        return;
                    }
                }
            }, "silent-smtp");
            thread.setDaemon(true);
            thread.start();
            return server;
        } catch (IOException failure) {
            throw new IllegalStateException(failure);
        }
    }

    @DynamicPropertySource
    static void silentMailServer(DynamicPropertyRegistry registry) {
        registry.add("apv.email.worker-initial-delay", () -> "PT0.2S");
        registry.add("apv.email.worker-interval", () -> "PT0.5S");
        registry.add("apv.email.cleanup-interval", () -> "PT0.5S");
    }

    /**
     * The application's mail transport, aimed at the silent server. (A property override of the
     * host and port would lose to the shared mail catcher's, which every identity test registers.)
     */
    @org.springframework.boot.test.context.TestConfiguration
    static class SilentTransport {

        @org.springframework.context.annotation.Bean
        @org.springframework.context.annotation.Primary
        org.apvgakasinay.identity.internal.email.SmtpTransport silentSmtpTransport(
                org.apvgakasinay.identity.internal.email.EmailSettings configured) {
            org.springframework.mock.env.MockEnvironment environment = new org.springframework.mock.env.MockEnvironment()
                    .withProperty("apv.email.enabled", "true").withProperty("apv.email.smtp.host", "127.0.0.1")
                    .withProperty("apv.email.smtp.port", String.valueOf(SILENT.getLocalPort()))
                    .withProperty("apv.email.smtp.username", "test").withProperty("apv.email.smtp.token", "test-catcher-accepts-anything")
                    .withProperty("apv.email.smtp.read-timeout-millis", "30000")
                    .withProperty("apv.email.from-address", configured.fromAddress()).withProperty("apv.email.reply-to", configured.replyTo())
                    .withProperty("apv.email.public-origin", configured.publicOrigin());
            environment.setActiveProfiles("test");
            return new org.apvgakasinay.identity.internal.email.SmtpTransport(
                    new org.apvgakasinay.identity.internal.email.EmailSettings(environment));
        }
    }

    @AfterAll
    static void closeTheSilentServer() throws IOException {
        SILENT.close();
        for (Socket socket : ACCEPTED) {
            socket.close();
        }
    }

    private static void waitFor(String what, java.util.function.BooleanSupplier condition) throws InterruptedException {
        long until = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime() < until).as(what).isTrue();
            Thread.sleep(50);
        }
    }

    @Test
    void e1_18a_whileTheMailServerHangs_theSharedSchedulerGoesOn_andNoTransactionIsHeld() throws Exception {
        assertThat(signUpRequest(browser(), "waiting.patiently@example.org").status()).isEqualTo(202);
        waitFor("the email worker is talking to the silent server", () -> !ACCEPTED.isEmpty());
        waitFor("the row is claimed", () -> count("select count(*) from email_outbox where sending_until is not null") == 1);

        // The send waits on its own thread, the email worker's.
        assertThat(Thread.getAllStackTraces().entrySet().stream()
                .filter(entry -> java.util.Arrays.stream(entry.getValue()).anyMatch(frame -> frame.getClassName().endsWith("SmtpTransport")
                        && frame.getMethodName().equals("send")))
                .map(entry -> entry.getKey().getName()).toList()).containsExactly("apv-email");

        // Meanwhile a job of the shared scheduler runs: an expired pending sign-up is removed by the housekeeping.
        jdbc.sql("""
                insert into pending_signup (email, email_normalized, locale, created_at, expires_at)
                values ('expired.one@example.org', 'expired.one@example.org', 'en', :created, :expired)
                """).param("created", Timestamp.from(clock.now().minus(Duration.ofHours(25))))
                .param("expired", Timestamp.from(clock.now().minus(Duration.ofHours(1)))).update();
        waitFor("the housekeeping removed the expired sign-up while the send still waits",
                () -> count("select count(*) from pending_signup where email_normalized = 'expired.one@example.org'") == 0);
        assertThat(count("select count(*) from email_outbox where sending_until is not null and attempts = 0"))
                .as("the send is still waiting").isEqualTo(1);

        // No transaction is open across the SMTP conversation, and the row is not locked.
        assertThat(count("""
                select count(*) from pg_stat_activity
                 where datname = current_database() and state like 'idle in transaction%'
                """)).isZero();
        Long free = new org.springframework.transaction.support.TransactionTemplate(transactions).execute(status -> jdbc.sql(
                "select id from email_outbox where sending_until is not null for update nowait").query(Long.class).single());
        assertThat(free).isNotNull();
    }
}
