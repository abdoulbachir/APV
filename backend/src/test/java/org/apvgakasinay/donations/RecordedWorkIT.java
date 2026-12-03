package org.apvgakasinay.donations;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.apvgakasinay.identity.Browser;
import org.apvgakasinay.shared.InARequest;
import org.apvgakasinay.support.AfterTheAnswerStarted;
import org.apvgakasinay.support.ConnectionCut;
import org.apvgakasinay.support.Logs;
import org.apvgakasinay.support.WritesOutsideTransactions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A request that has recorded its work is never told that nothing was done (independent check
 * of the re-check branch, finding P1).
 *
 * <p>A giving or review operation commits its work in one transaction, and the session is
 * written afterwards, when the answer starts to leave. For these operations that write holds
 * one thing, when the session was last used. The connection used to be lost at that write
 * with the work already recorded, and the request was answered 503 {@code unavailable}, "send
 * it again". Here the connection is lost at exactly that statement, with the reviewer's own
 * means ({@link ConnectionCut}), and the request is answered as what it is: done.
 */
@ExtendWith(OutputCaptureExtension.class)
class RecordedWorkIT extends DonationIntegration {

    @AfterEach
    void noCutLeftBehind() {
        ConnectionCut.nowhere(jdbc);
    }

    private long lastUse(Browser browser) {
        return jdbc.sql("select last_access_time from spring_session where session_id = :id").param("id", browser.storedSessionId())
                .query(Long.class).single();
    }

    /**
     * In the log: one warning line, which names the request and what was left out, and no error.
     * The pool's own record of the connection this test cut is not the application's: it is left
     * out (support/Logs), whatever level another test class left the pool's logger at.
     */
    private void assertOneWarningAboutTheSession(Browser.Answer answer, CapturedOutput output, int logFrom) {
        String requestId = answer.header("X-Request-Id");
        List<String> lines = Logs.withoutCutConnections(output.getAll().substring(logFrom));
        assertThat(lines).as("no error line").noneMatch(line -> line.contains(" ERROR "));
        assertThat(lines).as("no stack trace").noneMatch(line -> line.startsWith("\tat ") || line.startsWith("Caused by: "));
        List<String> warnings = lines.stream().filter(line -> line.contains(" WARN ") && !line.contains("UnknownKeywordFactory")).toList();
        assertThat(warnings).as("one warning line").hasSize(1);
        assertThat(warnings.get(0)).contains("Session's last use not noted: Database connection lost (SQLSTATE 57P01)").contains("request " + requestId);
    }

    @Test
    void p1_aReportWhoseSessionWriteIsLostIsAnsweredAsTheRecordedGiftItIs(CapturedOutput output) {
        String details = zelle();
        Browser visitor = visitor();
        String key = key();
        String body = body(reportOf("HELP-904", 1200, details));
        long usedBefore = lastUse(visitor);
        int from = output.getAll().length();

        ConnectionCut.at(jdbc, "spring_session", "update");
        Browser.Answer answer = post(visitor, "/api/donations", body, key);
        ConnectionCut.nowhere(jdbc);

        assertThat(answer.status()).as(answer.body()).isEqualTo(201);
        Reported gift = reported(answer);
        assertThat(count("select count(*) from donation")).isEqualTo(1);
        assertThat(jdbc.sql("select reference from donation").query(String.class).single()).isEqualTo(gift.reference());
        assertOneWarningAboutTheSession(answer, output, from);
        // All that was lost: the session is as it was, and still serves.
        assertThat(lastUse(visitor)).isEqualTo(usedBefore);
        assertThat(status(visitor, gift.trackingCode()).status()).isEqualTo(200);
        // The page had its answer, so it has no reason to send the report again; if it does, there is still one gift.
        Browser.Answer again = post(visitor, "/api/donations", body, key);
        assertThat(again.status()).as(again.body()).isEqualTo(201);
        assertThat(reported(again).reference()).isEqualTo(gift.reference());
        assertThat(count("select count(*) from donation")).isEqualTo(1);
    }

    @Test
    void p1_aConfirmationWhoseSessionWriteIsLostIsAnsweredAsTheConfirmationItIs(CapturedOutput output) {
        String details = zelle();
        Staff owner = owner();
        Reported gift = report("HELP-904", 2500, details);
        String id = giftId(gift.reference());
        long entries = count("select count(*) from ledger_entry");
        int from = output.getAll().length();

        ConnectionCut.at(jdbc, "spring_session", "update");
        Browser.Answer answer = post(owner.browser(), "/api/admin/donations/" + id + "/confirm", body(confirmationOf("HELP-904", 2500)), key());
        ConnectionCut.nowhere(jdbc);

        assertThat(answer.status()).as(answer.body()).isEqualTo(200);
        assertValid("DonationDetail", answer);
        assertThat(answer.json().get("state").asText()).isEqualTo("confirmed");
        assertThat(jdbc.sql("select state from donation where public_id = :id").param("id", id).query(String.class).single()).isEqualTo("confirmed");
        assertThat(count("select count(*) from ledger_entry")).isEqualTo(entries + 1);
        assertOneWarningAboutTheSession(answer, output, from);
        // The staff member is still signed in.
        assertThat(owner.browser().get("/api/me").status()).isEqualTo(200);
    }

    @Test
    void p1_aRejectionWhoseSessionWriteIsLostIsAnsweredAsTheRejectionItIs(CapturedOutput output) {
        String details = zelle();
        Staff owner = owner();
        Reported gift = report("HELP-904", 2600, details);
        String id = giftId(gift.reference());
        int from = output.getAll().length();

        ConnectionCut.at(jdbc, "spring_session", "update");
        Browser.Answer answer = post(owner.browser(), "/api/admin/donations/" + id + "/reject", body(map("reason", "not_received")), key());
        ConnectionCut.nowhere(jdbc);

        assertThat(answer.status()).as(answer.body()).isEqualTo(200);
        assertValid("DonationDetail", answer);
        assertThat(answer.json().get("state").asText()).isEqualTo("rejected");
        assertThat(jdbc.sql("select state from donation where public_id = :id").param("id", id).query(String.class).single()).isEqualTo("rejected");
        assertOneWarningAboutTheSession(answer, output, from);
    }

    @Test
    void p2_aPublicPageReadWithASessionIsAnsweredWholeWhenTheSessionWriteIsLost(CapturedOutput output) {
        zelle();
        Browser visitor = visitor();
        String whole = browser().get("/api/cases/HELP-904").body();
        int from = output.getAll().length();

        // This answer used to stop half-way: the length of the page was announced, then the 99 bytes of an error followed.
        ConnectionCut.at(jdbc, "spring_session", "update");
        Browser.Answer answer = visitor.get("/api/cases/HELP-904");
        ConnectionCut.nowhere(jdbc);

        assertThat(answer.status()).as(answer.body()).isEqualTo(200);
        assertThat(answer.body()).isEqualTo(whole);
        assertThat(answer.header("ETag")).isNotNull();
        assertOneWarningAboutTheSession(answer, output, from);
    }

    @Test
    void aRefusalWhoseSessionWriteIsLostIsStillTheRefusal(CapturedOutput output) {
        String details = zelle();
        Staff owner = owner();
        Reported gift = report("HELP-904", 2500, details);
        String id = giftId(gift.reference());
        confirm(owner, gift, "HELP-904", 2500);
        int from = output.getAll().length();

        // Already confirmed: 409, whatever happens to the session's last use.
        ConnectionCut.at(jdbc, "spring_session", "update");
        Browser.Answer answer = post(owner.browser(), "/api/admin/donations/" + id + "/reject", body(map("reason", "not_received")), key());
        ConnectionCut.nowhere(jdbc);

        assertThat(answer.status()).as(answer.body()).isEqualTo(409);
        assertValid("Error", answer);
        assertThat(answer.code()).isEqualTo("donation_state_conflict");
        assertOneWarningAboutTheSession(answer, output, from);
    }

    /**
     * Finding Q1 of the re-check of that correction. The session filter came back after an
     * answer that had already started and asked the database for the session once more; with
     * no connection to be had at that moment, the 201 of a recorded gift was cut short. Here no
     * connection is to be had from the first byte of the answer on, as with every connection
     * of the pool in use, and the answer arrives whole because nothing is asked for.
     */
    @Test
    void q1_aRecordedReportIsAnsweredWholeWhenNoConnectionIsToBeHadOnceItsAnswerHasStarted() {
        String details = zelle();
        Browser visitor = visitor();
        String body = body(reportOf("HELP-904", 1200, details));

        Browser.Answer answer = AfterTheAnswerStarted.refusing(() -> post(visitor, "/api/donations", body, key()));

        assertThat(answer.status()).as(answer.body()).isEqualTo(201);
        assertValid("DonationReceipt", answer);
        assertThat(jdbc.sql("select reference from donation").query(String.class).single()).isEqualTo(reported(answer).reference());
        assertThat(AfterTheAnswerStarted.drain()).as("nothing was asked of the database after the answer had started").isEmpty();
    }

    @Test
    void q1_staffAnswersAreWholeToo() {
        String details = zelle();
        Staff owner = owner();
        Reported gift = report("HELP-904", 2500, details);
        String id = giftId(gift.reference());

        // 200 for the decision, then 409 for the same decision sent again without its key.
        Browser.Answer confirmed = AfterTheAnswerStarted.refusing(() ->
                post(owner.browser(), "/api/admin/donations/" + id + "/confirm", body(confirmationOf("HELP-904", 2500)), key()));
        assertThat(confirmed.status()).as(confirmed.body()).isEqualTo(200);
        assertValid("DonationDetail", confirmed);
        Browser.Answer refused = AfterTheAnswerStarted.refusing(() ->
                post(owner.browser(), "/api/admin/donations/" + id + "/reject", body(map("reason", "not_received")), key()));
        assertThat(refused.status()).as(refused.body()).isEqualTo(409);
        // And a public page read with a session.
        Browser.Answer page = AfterTheAnswerStarted.refusing(() -> owner.browser().get("/api/cases/HELP-904"));
        assertThat(page.status()).as(page.body()).isEqualTo(200);

        assertThat(AfterTheAnswerStarted.drain()).as("nothing was asked of the database after an answer had started").isEmpty();
    }

    @Test
    void theCheckAppliedToEveryTestSeesAWriteARequestMakesOutsideATransaction() {
        zelle();
        String write = "update donation set state = state where false";
        try {
            // Outside a request (a scheduled task, this test's own statements): not watched.
            jdbc.sql(write).update();
            assertThat(WritesOutsideTransactions.drain()).isEmpty();

            InARequest.begin("0123456789abcdef");
            // In a request and in a transaction: the commit is where the application learns of it.
            new TransactionTemplate(transactions).executeWithoutResult(status -> jdbc.sql(write).update());
            jdbc.sql("select count(*) from donation").query(Long.class).single();
            assertThat(WritesOutsideTransactions.drain()).isEmpty();

            // In a request and outside any transaction: this is what must not exist.
            jdbc.sql(write).update();
            assertThat(WritesOutsideTransactions.drain()).singleElement().asString()
                    .contains("a request wrote outside any transaction").contains("update donation set state")
                    .contains("RecordedWorkIT.theCheckAppliedToEveryTest");
        } finally {
            InARequest.end();
            // Found on purpose: not this test's failure.
            WritesOutsideTransactions.drain();
        }
    }
}
