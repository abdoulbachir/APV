package org.apvgakasinay.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.apvgakasinay.support.ConnectionNesting;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

/**
 * The task that removes expired sessions when it cannot get a database connection (re-check of
 * milestone 2B, observation O3): one warning line for a run that fails, like the other
 * housekeeping, and the next run does the work. It used to log an error with a stack trace on
 * every run for as long as the pool stayed exhausted.
 *
 * <p>The task runs once a minute. Here an application of its own runs it every second, by the
 * setting the application reads and by the one the framework's own timer used to read, so the
 * test sees two runs in a few seconds whichever of the two is at work. That application is
 * closed when this class is done: no other test has sessions removed under it every second.
 */
@ExtendWith(OutputCaptureExtension.class)
@TestPropertySource(properties = {
        "apv.identity.session-cleanup-interval=PT1S",
        "spring.session.jdbc.cleanup-cron=* * * * * *"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SessionCleanupIT extends IdentityIntegration {

    @Autowired
    private DataSource dataSource;

    private static void await(String what, java.util.function.BooleanSupplier condition) throws InterruptedException {
        for (int i = 0; i < 400 && !condition.getAsBoolean(); i++) {
            Thread.sleep(25);
        }
        assertThat(condition.getAsBoolean()).as(what).isTrue();
    }

    @Test
    void o3_aRunThatCannotGetAConnectionIsOneWarningLineAndTheNextRunDoesTheWork(CapturedOutput output) throws Exception {
        int size = dataSource.unwrap(HikariDataSource.class).getMaximumPoolSize();
        int from = output.getAll().length();
        List<Connection> taken = ConnectionNesting.allowed(() -> {
            List<Connection> all = new ArrayList<>();
            try {
                for (int i = 0; i < size; i++) {
                    all.add(dataSource.getConnection());
                }
            } catch (SQLException failure) {
                throw new AssertionError(failure);
            }
            return all;
        });
        try {
            // Long enough for two runs to wait their two seconds for a connection and give up.
            Thread.sleep(5500);
        } finally {
            for (Connection connection : taken) {
                connection.close();
            }
        }

        List<String> lines = output.getAll().substring(from).lines().toList();
        assertThat(lines).as("no error line").noneMatch(line -> line.contains(" ERROR "));
        assertThat(lines).as("no stack trace").noneMatch(line -> line.startsWith("\tat ") || line.startsWith("Caused by: "));
        List<String> warnings = lines.stream().filter(line -> line.contains(" WARN ")).toList();
        assertThat(warnings).as("a warning for each run that failed").isNotEmpty()
                .allSatisfy(line -> assertThat(line).contains("SessionMaintenance").endsWith("Session clean-up failed: CannotCreateTransactionException"));

        // Its next turn, with the pool free again: a session past its deadline is removed.
        Browser visitor = browser();
        visitor.csrf();
        assertThat(jdbc.sql("select count(*) from spring_session").query(Long.class).single()).isEqualTo(1);
        jdbc.sql("update spring_session set expiry_time = 1").update();
        await("the expired session is removed by a later run",
                () -> jdbc.sql("select count(*) from spring_session").query(Long.class).single() == 0);
    }

    @Test
    void o3_theSessionStoreRunsNoTimerOfItsOwn() {
        // Its timer's threads carry this name. There is none, whatever spring.session.jdbc.cleanup-cron says.
        assertThat(Thread.getAllStackTraces().keySet()).extracting(Thread::getName).noneMatch(name -> name.startsWith("spring-session-"));
    }
}
