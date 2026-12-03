package org.apvgakasinay.donations;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.apvgakasinay.identity.Browser;
import org.apvgakasinay.support.Logs;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.env.Environment;

/**
 * A database connection lost while a request is using it (re-check of milestone 2B, observation
 * O2): the request is told the site is temporarily unavailable, 503 {@code unavailable} with
 * {@code Retry-After}, and one warning line is logged. It used to answer 500 with two errors
 * and their stack traces in the log.
 *
 * <p>Each test makes one request wait inside the database, on a table this test has locked,
 * and then ends that request's connection from the database's side with the command an
 * operator or a stopping server uses. The request sees what it sees when the database goes
 * away under it. What a genuine fault answers is covered next to it, and in
 * {@code shared/DatabaseUnavailableTest}.
 */
@ExtendWith(OutputCaptureExtension.class)
class DatabaseLostIT extends DonationIntegration {

    @Autowired
    private DataSource dataSource;

    @Autowired
    private Environment environment;

    /**
     * Locks the tables, sends the request, ends the connection of whatever is then waiting for
     * them, and returns the answer. The lock is released before this returns.
     */
    private Browser.Answer lostWhileWaitingFor(String tables, Callable<Browser.Answer> request) throws Exception {
        ExecutorService sender = Executors.newSingleThreadExecutor();
        try (Connection holder = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            try (Statement statement = holder.createStatement()) {
                statement.execute("lock table " + tables + " in access exclusive mode");
                Future<Browser.Answer> pending = sender.submit(request);
                int ended = 0;
                for (int attempt = 0; attempt < 200 && ended == 0; attempt++) {
                    Thread.sleep(25);
                    try (ResultSet result = statement.executeQuery("""
                            select count(pg_terminate_backend(pid)) from pg_stat_activity
                             where wait_event_type = 'Lock' and pid <> pg_backend_pid() and datname = current_database()
                            """)) {
                        result.next();
                        ended = result.getInt(1);
                    }
                }
                assertThat(ended).as("the request was waiting in the database when its connection was ended").isEqualTo(1);
                return pending.get(20, TimeUnit.SECONDS);
            } finally {
                holder.rollback();
            }
        } finally {
            sender.shutdownNow();
        }
    }

    /**
     * 503 unavailable in the contract's shape, promptly; and in the log one warning line for it,
     * no error, no stack trace. The pool's own record of the connection this test ended is left
     * out (support/Logs): whether it is printed depends on the level another test class left the
     * pool's logger at. That the application keeps it off is checked on its configuration, below.
     */
    private void assertToldUnavailable(Browser.Answer answer, CapturedOutput output, int logFrom) {
        assertThat(answer.status()).as("%s %s -> %s", answer.method(), answer.path(), answer.body()).isEqualTo(503);
        assertThat(answer.code()).isEqualTo("unavailable");
        assertValid("Error", answer);
        assertThat(Integer.parseInt(answer.header("Retry-After"))).isBetween(1, 60);

        String requestId = answer.json().at("/error/requestId").asText();
        List<String> lines = Logs.withoutCutConnections(output.getAll().substring(logFrom));
        assertThat(lines).as("no error line").noneMatch(line -> line.contains(" ERROR "));
        assertThat(lines).as("no stack trace").noneMatch(line -> line.startsWith("\tat ") || line.startsWith("Caused by: "));
        List<String> ofThisRequest = lines.stream().filter(line -> line.contains(requestId)).toList();
        assertThat(ofThisRequest).as("one line for the request").hasSize(1);
        assertThat(ofThisRequest.get(0)).contains(" WARN ").contains("Database connection lost (SQLSTATE 57P01)").contains("request " + requestId);
        // Nothing else warns either: not the transaction machinery. (The schema validator of these tests is not the application.)
        assertThat(lines.stream().filter(line -> line.contains(" WARN ") && !line.contains("UnknownKeywordFactory")).toList())
                .as("no other warning").containsExactly(ofThisRequest.get(0));
        // Nor the pool: the application's configuration keeps its warning, with a stack trace, off
        // (the request's own line above says the same in one line).
        assertThat(environment.getProperty("logging.level.com.zaxxer.hikari.pool.ProxyConnection")).as("the pool's warning is off").isEqualTo("ERROR");
    }

    @Test
    void o2_aPublicPageWhoseConnectionIsLostAnswersUnavailableAndIsReadAgainAtOnce(CapturedOutput output) throws Exception {
        zelle();
        int from = output.getAll().length();
        Browser.Answer answer = lostWhileWaitingFor("aid_case", () -> browser().get("/api/cases/HELP-904"));

        assertToldUnavailable(answer, output, from);
        // The pool has thrown the dead connection away: the next read is served.
        assertThat(browser().get("/api/cases/HELP-904").status()).isEqualTo(200);
    }

    @Test
    void o2_aReportWhoseConnectionIsLostAnswersUnavailableAndRecordsNothing(CapturedOutput output) throws Exception {
        String details = zelle();
        Browser visitor = visitor();
        String key = key();
        String body = body(reportOf("HELP-904", 1200, details));
        int from = output.getAll().length();
        Browser.Answer answer = lostWhileWaitingFor("donation", () -> post(visitor, "/api/donations", body, key));

        assertToldUnavailable(answer, output, from);
        assertThat(count("select count(*) from donation")).isZero();
        assertThat(count("select count(*) from idempotency_record")).isZero();
        // The same report sent again, with the same key as the page would, is recorded once.
        Browser.Answer again = post(visitor, "/api/donations", body, key);
        assertThat(again.status()).as(again.body()).isEqualTo(201);
        assertThat(count("select count(*) from donation")).isEqualTo(1);
    }

    @Test
    void o2_aConfirmationWhoseConnectionIsLostAnswersUnavailableAndChangesNothing(CapturedOutput output) throws Exception {
        String details = zelle();
        Staff owner = owner();
        Reported gift = report("HELP-904", 2500, details);
        String id = giftId(gift.reference());
        String key = key();
        String body = body(confirmationOf("HELP-904", 2500));
        long entries = count("select count(*) from ledger_entry");
        int from = output.getAll().length();
        Browser.Answer answer = lostWhileWaitingFor("donation", () -> post(owner.browser(), "/api/admin/donations/" + id + "/confirm", body, key));

        assertToldUnavailable(answer, output, from);
        assertThat(jdbc.sql("select state from donation where public_id = :id").param("id", id).query(String.class).single()).isEqualTo("reported");
        assertThat(count("select count(*) from ledger_entry")).isEqualTo(entries);
        Browser.Answer again = post(owner.browser(), "/api/admin/donations/" + id + "/confirm", body, key);
        assertThat(again.status()).as(again.body()).isEqualTo(200);
        assertThat(count("select count(*) from ledger_entry")).isEqualTo(entries + 1);
    }

    @Test
    void o2_aSessionLookupWhoseConnectionIsLostAnswersUnavailableBeforeAnyController(CapturedOutput output) throws Exception {
        zelle();
        Browser visitor = visitor();
        int from = output.getAll().length();
        Browser.Answer answer = lostWhileWaitingFor("spring_session", () -> visitor.get("/api/giving/methods"));

        assertToldUnavailable(answer, output, from);
        assertThat(output.getAll().substring(from)).contains("outside a controller");
        // The session is still there: nothing ended it.
        assertThat(visitor.get("/api/giving/methods").status()).isEqualTo(200);
        assertThat(count("select count(*) from spring_session")).isEqualTo(1);
    }

    @Test
    void o2_aStatusLookupWhoseConnectionIsLostOutsideAnyTransactionAnswersUnavailable(CapturedOutput output) throws Exception {
        String details = zelle();
        Reported gift = report("HELP-904", 2500, details);
        Browser visitor = visitor();
        int from = output.getAll().length();
        Browser.Answer answer = lostWhileWaitingFor("donation", () -> status(visitor, gift.trackingCode()));

        assertToldUnavailable(answer, output, from);
        Browser.Answer again = status(visitor, gift.trackingCode());
        assertThat(again.status()).as(again.body()).isEqualTo(200);
    }

    @Test
    void o2_whatIsNotALostConnectionStillAnswers500AndIsLoggedAsAnError(CapturedOutput output) throws Exception {
        zelle();
        // A statement the database cancels (here: it waited too long for a lock) is a fault to look
        // at, whatever the framework calls it: its SQLSTATE says nothing of a lost connection.
        Browser reader = browser();
        ExecutorService sender = Executors.newSingleThreadExecutor();
        int from = output.getAll().length();
        Browser.Answer answer;
        try (Connection holder = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            try (Statement statement = holder.createStatement()) {
                statement.execute("lock table aid_case in access exclusive mode");
                Future<Browser.Answer> pending = sender.submit(() -> reader.get("/api/cases/HELP-904"));
                int cancelled = 0;
                for (int attempt = 0; attempt < 200 && cancelled == 0; attempt++) {
                    Thread.sleep(25);
                    try (ResultSet result = statement.executeQuery("""
                            select count(pg_cancel_backend(pid)) from pg_stat_activity
                             where wait_event_type = 'Lock' and pid <> pg_backend_pid() and datname = current_database()
                            """)) {
                        result.next();
                        cancelled = result.getInt(1);
                    }
                }
                assertThat(cancelled).isEqualTo(1);
                answer = pending.get(20, TimeUnit.SECONDS);
            } finally {
                holder.rollback();
            }
        } finally {
            sender.shutdownNow();
        }

        assertThat(answer.status()).as(answer.body()).isEqualTo(500);
        assertThat(answer.code()).isEqualTo("internal_error");
        assertThat(answer.header("Retry-After")).isNull();
        String requestId = answer.json().at("/error/requestId").asText();
        assertThat(output.getAll().substring(from).lines().filter(line -> line.contains(" ERROR ") && line.contains(requestId)).toList()).hasSize(1);
    }
}
