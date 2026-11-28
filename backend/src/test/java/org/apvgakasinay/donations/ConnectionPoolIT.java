package org.apvgakasinay.donations;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import javax.sql.DataSource;
import org.apvgakasinay.identity.Browser;
import org.apvgakasinay.support.ConnectionNesting;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The connection pool under more simultaneous requests than it has connections (independent
 * review of milestone 2B, defect N1).
 *
 * <p>A request must never wait for a second database connection while it holds one: when as
 * many requests as the pool has connections do that together, none can go on, and every other
 * request of the site, public pages included, waits with them. These tests send more reports,
 * status lookups and staff requests at once than the pool has connections and require every
 * one of them, and a public page read at the same moment, to be answered promptly with the
 * contract's statuses. The pool here is the one production runs with.
 *
 * <p>The last tests cover the pool being used up for any other reason: a request then waits a
 * short, bounded time and is told the site is temporarily unavailable, never an error after
 * half a minute. It waits that time once, whatever it carries (re-check of milestone 2B,
 * observation O1: a public page read with a session cookie waited twice).
 */
class ConnectionPoolIT extends DonationIntegration {

    /** Far below the 30 seconds a request used to wait for a connection, far above what any of this takes. */
    private static final Duration PROMPT = Duration.ofSeconds(10);

    /** One wait for a connection is two seconds; two of them are four. */
    private static final Duration ONE_WAIT = Duration.ofMillis(3500);

    @Autowired
    private DataSource dataSource;

    /** An answer and how long it took. */
    private record Timed(Browser.Answer answer, Duration took) {
    }

    private static Callable<Timed> timed(Callable<Browser.Answer> call) {
        return () -> {
            long start = System.nanoTime();
            Browser.Answer answer = call.call();
            return new Timed(answer, Duration.ofNanos(System.nanoTime() - start));
        };
    }

    private int poolSize() throws SQLException {
        return dataSource.unwrap(HikariDataSource.class).getMaximumPoolSize();
    }

    private static java.util.Map<String, Object> withReference(java.util.Map<String, Object> confirmation, String providerReference) {
        confirmation.put("providerReference", providerReference);
        return confirmation;
    }

    private Callable<Timed> publicRead() {
        Browser reader = browser();
        return timed(() -> reader.get("/api/cases/FUND"));
    }

    private static void assertAllPrompt(List<Timed> results) {
        assertThat(results).allSatisfy(result -> assertThat(result.took())
                .as("%s %s -> %s", result.answer().method(), result.answer().path(), result.answer().status()).isLessThan(PROMPT));
    }

    @Test
    void n1_moreReportsAtOnceThanThePoolHasConnectionsAreAllRecordedAndAPublicPageIsReadMeanwhile() throws Exception {
        String details = zelle();
        int reports = poolSize() * 2 + 4;
        List<Callable<Timed>> calls = new ArrayList<>();
        for (int i = 0; i < reports; i++) {
            // Each from its own address, with its own session, as a visitor's page has before any POST.
            Browser guest = visitor();
            String body = body(reportOf("HELP-904", 1000 + i, details));
            String key = key();
            calls.add(timed(() -> post(guest, "/api/donations", body, key)));
        }
        for (int i = 0; i < 6; i++) {
            calls.add(publicRead());
        }

        List<Timed> results = together(calls);

        assertThat(results.subList(0, reports)).allSatisfy(result -> assertThat(result.answer().status()).as(result.answer().body()).isEqualTo(201));
        assertThat(results.subList(reports, results.size())).allSatisfy(result -> assertThat(result.answer().status()).isEqualTo(200));
        assertAllPrompt(results);
        assertThat(count("select count(*) from donation where state = 'reported'")).isEqualTo(reports);
    }

    @Test
    void n1_twelveReportsAtOnceFromTwoAddressesAsTheReviewSentThem() {
        String details = zelle();
        Browser first = visitor();
        Browser second = visitor();
        List<Callable<Timed>> calls = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            Browser guest = sameSession(i % 2 == 0 ? first : second);
            String body = body(reportOf("FUND", 2000 + i, details));
            String key = key();
            calls.add(timed(() -> post(guest, "/api/donations", body, key)));
        }
        calls.add(publicRead());

        List<Timed> results = together(calls);

        // Six an hour for each address: all twelve are within the allowance.
        assertThat(results.subList(0, 12)).allSatisfy(result -> assertThat(result.answer().status()).as(result.answer().body()).isEqualTo(201));
        assertThat(results.get(12).answer().status()).isEqualTo(200);
        assertAllPrompt(results);
    }

    @Test
    void n1_reportsPastTheBoundOfTheHourAtOnceAreCountedExactlyAndTheRestWaitWithoutHoldingAnythingUp() {
        String details = zelle();
        int bound = 60;
        int sent = bound + 12;
        List<Callable<Timed>> calls = new ArrayList<>();
        for (int i = 0; i < sent; i++) {
            Browser guest = visitor();
            String body = body(reportOf("HELP-904", 3000 + i, details));
            String key = key();
            calls.add(timed(() -> post(guest, "/api/donations", body, key)));
        }
        for (int i = 0; i < 4; i++) {
            calls.add(publicRead());
        }

        List<Timed> results = together(calls);

        List<Browser.Answer> answers = results.subList(0, sent).stream().map(Timed::answer).toList();
        assertThat(answers.stream().filter(answer -> answer.status() == 201)).hasSize(bound);
        List<Browser.Answer> paused = answers.stream().filter(answer -> answer.status() != 201).toList();
        assertThat(paused).hasSize(sent - bound).allSatisfy(answer -> {
            assertError(answer, 503, "reporting_paused");
            assertThat(Integer.parseInt(answer.header("Retry-After"))).isBetween(1, 3600);
        });
        assertThat(results.subList(sent, results.size())).allSatisfy(result -> assertThat(result.answer().status()).isEqualTo(200));
        assertAllPrompt(results);

        // Exactly the bound was recorded; a refused report left nothing and did not use its key.
        assertThat(count("select count(*) from donation")).isEqualTo(bound);
        assertThat(count("select count(*) from idempotency_record")).isEqualTo(bound);
        // The refusals were recorded although every one of them rolled back: one record for the brake starting to hold.
        assertThat(count("select count(*) from audit_event where event_type = 'donation.brake_held' and details ->> 'brake' = 'reports_per_hour'")).isEqualTo(1);
        assertThat(count("select count(*) from audit_event where event_type = 'donation.reported'")).isEqualTo(bound);
    }

    @Test
    void n1_moreStatusLookupsAtOnceThanThePoolHasConnectionsAreAllAnswered() throws Exception {
        String details = zelle();
        List<Reported> gifts = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            gifts.add(report("HELP-904", 4000 + i, details));
        }
        int lookups = poolSize() * 4;
        List<Callable<Timed>> calls = new ArrayList<>();
        for (int i = 0; i < lookups; i++) {
            Browser guest = visitor();
            // Three in five are the code of a real gift; the others name a reference nobody was given.
            String code = i % 5 < 3 ? gifts.get(i % gifts.size()).trackingCode() : String.format("ZZZZ-%04d-0000-0000-0000", i);
            calls.add(timed(() -> status(guest, code)));
        }
        calls.add(publicRead());
        calls.add(publicRead());

        List<Timed> results = together(calls);

        for (int i = 0; i < lookups; i++) {
            Browser.Answer answer = results.get(i).answer();
            if (i % 5 < 3) {
                assertThat(answer.status()).as(answer.body()).isEqualTo(200);
                assertValid("DonationStatus", answer);
            } else {
                assertError(answer, 404, "donation_not_found");
            }
        }
        assertThat(results.subList(lookups, results.size())).allSatisfy(result -> assertThat(result.answer().status()).isEqualTo(200));
        assertAllPrompt(results);
        // A wrong code was counted against its reference although the lookup was refused; a right one was not left counted.
        assertThat(count("select count(*) from donation_throttle where scope = 'status.reference' and attempts > 0")).isEqualTo(lookups - lookups * 3 / 5);
    }

    @Test
    void n1_moreStaffRequestsOfOneAccountAtOnceThanThePoolHasConnectionsAreAllAnswered() throws Exception {
        String details = zelle();
        Staff owner = owner();
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            ids.add(giftId(report("HELP-904", 5000 + i, details).reference()));
        }
        int reads = poolSize() * 2;
        List<Callable<Timed>> calls = new ArrayList<>();
        for (int i = 0; i < reads; i++) {
            Browser tab = sameSession(owner.browser());
            String path = i % 2 == 0 ? "/api/admin/donations" : "/api/admin/donations/" + ids.get(i % ids.size());
            calls.add(timed(() -> tab.get(path)));
        }
        // The first gift is confirmed with the provider's reference of its payment.
        Browser.Answer firstConfirmed = post(owner.browser(), "/api/admin/donations/" + ids.get(0) + "/confirm",
                body(withReference(confirmationOf("HELP-904", 5000), "PAID-0001")), key());
        assertThat(firstConfirmed.status()).as(firstConfirmed.body()).isEqualTo(200);
        // Decisions at the same moment: five confirmations, and six that repeat that reference and are refused by a rule,
        // each refusal recorded after its transaction has rolled back.
        for (int i = 1; i < 12; i++) {
            Browser tab = sameSession(owner.browser());
            String path = "/api/admin/donations/" + ids.get(i) + "/confirm";
            String body = body(i < 6 ? confirmationOf("HELP-904", 5000 + i) : withReference(confirmationOf("HELP-904", 5000 + i), "PAID-0001"));
            String key = key();
            calls.add(timed(() -> post(tab, path, body, key)));
        }
        calls.add(publicRead());

        List<Timed> results = together(calls);

        assertThat(results.subList(0, reads)).allSatisfy(result -> assertThat(result.answer().status()).as(result.answer().body()).isEqualTo(200));
        assertThat(results.subList(reads, reads + 5)).allSatisfy(result -> assertThat(result.answer().status()).as(result.answer().body()).isEqualTo(200));
        assertThat(results.subList(reads + 5, reads + 11)).allSatisfy(result -> assertError(result.answer(), 409, "duplicate_payment_reference"));
        assertThat(results.get(reads + 11).answer().status()).isEqualTo(200);
        assertAllPrompt(results);
        assertThat(count("select count(*) from donation where state = 'confirmed'")).isEqualTo(6);
        // Every request was counted against the account, and every refusal by a rule was recorded.
        assertThat(count("select coalesce(sum(attempts), 0) from donation_throttle where scope = 'staff.read.account'")).isEqualTo(reads);
        assertThat(count("select coalesce(sum(attempts), 0) from donation_throttle where scope = 'staff.write.account'")).isEqualTo(12);
        assertThat(count("select count(*) from audit_event where event_type = 'donation.decision_refused'")).isEqualTo(6);
    }

    @Test
    void whenThePoolIsUsedUpARequestWaitsABoundedTimeAndIsToldTheSiteIsUnavailable() throws Exception {
        zelle();
        Browser reader = browser();
        Browser visitor = visitor();
        // Three more browsers that carry a session cookie: a visitor's, a donor's and a staff member's.
        Browser returning = visitor();
        Browser donor = donor("sample.donor@example.org");
        Staff owner = owner();
        Browser ownerElsewhere = sameSession(owner.browser());
        Browser lookingUp = visitor();
        List<Connection> taken = ConnectionNesting.allowed(() -> {
            List<Connection> all = new ArrayList<>();
            try {
                for (int i = 0; i < poolSize(); i++) {
                    all.add(dataSource.getConnection());
                }
            } catch (SQLException failure) {
                throw new AssertionError(failure);
            }
            return all;
        });
        List<Timed> refused;
        try {
            refused = together(List.of(
                    timed(() -> reader.get("/api/cases/FUND")),
                    timed(() -> browser().get("/api/site")),
                    // O1: a public page read by a browser that has a session. The framework looks
                    // the session up for it, and again once the request has failed.
                    timed(() -> returning.get("/api/cases/FUND")),
                    timed(() -> donor.get("/api/cases/FUND")),
                    timed(() -> ownerElsewhere.get("/api/site")),
                    timed(() -> visitor.get("/api/giving/methods")),
                    timed(() -> status(lookingUp, "0000-0000-0000-0000-0000")),
                    timed(() -> owner.browser().get("/api/admin/donations"))));
        } finally {
            for (Connection connection : taken) {
                connection.close();
            }
        }

        assertThat(refused).allSatisfy(result -> {
            Browser.Answer answer = result.answer();
            assertThat(answer.status()).as("%s %s -> %s", answer.method(), answer.path(), answer.body()).isEqualTo(503);
            assertThat(answer.code()).isEqualTo("unavailable");
            assertValid("Error", answer);
            assertThat(Integer.parseInt(answer.header("Retry-After"))).isBetween(1, 60);
            // Two seconds of waiting for a connection, once, and the answer: never a second wait.
            assertThat(result.took()).as("%s %s", answer.method(), answer.path()).isBetween(Duration.ofMillis(1500), ONE_WAIT);
        });

        // Nothing is left of it: the same requests are answered as soon as the pool has connections again.
        assertThat(reader.get("/api/cases/FUND").status()).isEqualTo(200);
        assertThat(returning.get("/api/cases/FUND").status()).isEqualTo(200);
        assertThat(donor.get("/api/cases/FUND").status()).isEqualTo(200);
        assertThat(donor.get("/api/me").status()).isEqualTo(200);
        assertThat(visitor.get("/api/giving/methods").status()).isEqualTo(200);
        assertThat(owner.browser().get("/api/admin/donations").status()).isEqualTo(200);
    }

    @Test
    void theCheckAppliedToEveryTestNoticesASecondConnectionAskedForWhileOneIsHeld() throws Exception {
        try (Connection first = dataSource.getConnection(); Connection second = dataSource.getConnection()) {
            assertThat(first.isValid(1) && second.isValid(1)).isTrue();
        }
        List<String> found = ConnectionNesting.drain();
        assertThat(found).hasSize(1);
        assertThat(found.get(0)).contains("a second connection was asked for while one was held").contains("ConnectionPoolIT");

        // One after the other is not the pattern.
        try (Connection first = dataSource.getConnection()) {
            assertThat(first.isValid(1)).isTrue();
        }
        try (Connection second = dataSource.getConnection()) {
            assertThat(second.isValid(1)).isTrue();
        }
        assertThat(ConnectionNesting.drain()).isEmpty();
    }
}
