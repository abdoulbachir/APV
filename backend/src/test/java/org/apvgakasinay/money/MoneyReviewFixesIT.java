package org.apvgakasinay.money;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import org.apvgakasinay.donations.Pictures;
import org.apvgakasinay.donations.internal.EvidenceSweep;
import org.apvgakasinay.identity.Browser;
import org.apvgakasinay.support.SharedPostgres;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The findings of the independent review of milestone 5 that are the backend's: F4, N1, N6. */
class MoneyReviewFixesIT extends MoneyIntegration {

    private static final String TOMORROW = "2026-11-25";

    @Autowired
    private EvidenceSweep sweep;

    /**
     * F4: four uploads at the same moment for one disbursement used to end in two or three 500s,
     * each reading the same standing proof before another committed. Each now waits for the one
     * before it and replaces its proof (MO 3.2).
     */
    @Test
    void f4_proofUploadsAtTheSameMoment_eachReplacesTheOneBefore() throws Exception {
        Browser first = theOwner().browser();
        first.csrf();
        Browser second = sameSession(first);
        Browser third = disbursingAdmin().browser();
        third.csrf();
        Browser fourth = sameSession(third);
        List<Browser> browsers = List.of(first, second, third, fourth);
        List<String> entries = new ArrayList<>();
        for (int round = 0; round < 6; round++) {
            String id = disbursed(disbursingAdmin(), publishedWith(10000), 5000).get("id").asText();
            entries.add(id);
            String path = "/api/admin/disbursements/" + id + "/proof";
            List<Callable<Browser.Answer>> uploads = new ArrayList<>();
            for (int i = 0; i < browsers.size(); i++) {
                Browser browser = browsers.get(i);
                byte[] picture = Pictures.jpeg(300 + i, 200);
                uploads.add(() -> browser.sendBytes("POST", path, picture, "image/jpeg", browser.token));
            }
            List<Browser.Answer> answers = together(uploads);
            assertThat(answers.stream().map(answer -> answer.status() + " " + answer.body()).toList()).as("round " + round)
                    .allMatch(answer -> answer.startsWith("200 "));
            assertThat(proofRows(id, "gone_at is null")).as("round " + round).isEqualTo(1);
            assertThat(proofRows(id, "gone_reason = 'replaced'")).as("round " + round).isEqualTo(3);
            assertThat(audits("money.proof_added")).contains(id);
            assertThat(count("select count(*) from audit_event where event_type = 'money.proof_replaced' and details ->> 'ledger_entry' = '" + id + "'"))
                    .as("round " + round).isEqualTo(3);
        }
        // On disk: the standing proof's file only, also once the sweep has run over files old enough to be looked at.
        for (String id : entries) {
            Files.setLastModifiedTime(standingFile(id), FileTime.from(clock.now().minus(Duration.ofDays(2))));
        }
        assertThat(sweep.run().refusal()).as("the sweep ran").isNull();
        for (String id : entries) {
            assertThat(standingFile(id)).as(id).exists();
            assertThat(replacedFiles(id)).as(id).hasSize(3).allSatisfy(file -> assertThat(file).doesNotExist());
        }

        // A removal at the same moment as uploads: never a 500, and at most one proof stands.
        String id = disbursed(disbursingAdmin(), publishedWith(10000), 5000).get("id").asText();
        String path = "/api/admin/disbursements/" + id + "/proof";
        assertThat(third.sendBytes("POST", path, Pictures.jpeg(300, 200), "image/jpeg", third.token).status()).isEqualTo(200);
        for (int round = 0; round < 4; round++) {
            List<Browser.Answer> answers = together(List.<Callable<Browser.Answer>>of(
                    () -> first.sendBytes("POST", path, Pictures.jpeg(310, 200), "image/jpeg", first.token),
                    () -> second.postEmpty(path + "/delete"),
                    () -> third.postEmpty(path + "/delete"),
                    () -> fourth.sendBytes("POST", path, Pictures.jpeg(320, 200), "image/jpeg", fourth.token)));
            assertThat(answers.stream().map(answer -> answer.status() + " " + answer.body()).toList()).as("round " + round)
                    .allMatch(answer -> answer.startsWith("200 ") || answer.startsWith("404 {\"error\":{\"code\":\"proof_not_found\""));
            assertThat(proofRows(id, "gone_at is null")).as("round " + round).isLessThanOrEqualTo(1);
        }
    }

    /** N1: a reused key on a correction or an undo is recorded with its case (MO 12), as on a disbursement or a transfer. */
    @Test
    void n1_aReusedKeyOnACorrectionOrAnUndo_isRecordedWithItsCase() {
        String code = publishedWith(10000);
        String id = disbursed(theOwner(), code, 5000).get("id").asText();
        String key = key();
        assertThat(correct(theOwner(), id, 100, "wrong_amount", NOTE, key).status()).isEqualTo(200);
        assertError(correct(theOwner(), id, 200, "wrong_amount", NOTE, key), 409, "idempotency_key_reused");
        String transfer = transferred(code, "FUND", 1000).get("id").asText();
        String undoKey = key();
        Browser.Answer undone = undo(theOwner(), transfer, 100, reason("Moved by mistake; it goes back.", null), undoKey);
        assertThat(undone.status()).as(undone.body()).isEqualTo(200);
        assertError(undo(theOwner(), transfer, 200, reason("Moved by mistake; it goes back.", null), undoKey), 409, "idempotency_key_reused");
        // As on a disbursement and a transfer, which carried it already.
        String disburseKey = key();
        assertThat(disburse(theOwner(), code, disbursement(100, TODAY, "cash", null), disburseKey).status()).isEqualTo(201);
        assertError(disburse(theOwner(), code, disbursement(200, TODAY, "cash", null), disburseKey), 409, "idempotency_key_reused");
        String transferKey = key();
        assertThat(transfer(theOwner(), code, "FUND", 100, TODAY, reason("Goal reached; the rest goes to the fund.", null), transferKey).status())
                .isEqualTo(201);
        assertError(transfer(theOwner(), code, "FUND", 200, TODAY, reason("Goal reached; the rest goes to the fund.", null), transferKey), 409,
                "idempotency_key_reused");

        List<String> refusals = jdbc.sql("""
                        select (details ->> 'operation') || ' ' || coalesce(details ->> 'case', '-') || ' ' || (details ->> 'rule')
                          from audit_event where event_type = 'money.refused'
                        """).query(String.class).list();
        assertThat(refusals).containsExactlyInAnyOrder("correct " + code + " idempotency_key_reused",
                "undo " + code + ">FUND idempotency_key_reused", "disburse " + code + " idempotency_key_reused",
                "transfer " + code + ">FUND idempotency_key_reused");
        // Who did it, every time (MO 12: operation, case code, actor).
        assertThat(count("select count(*) from audit_event where event_type = 'money.refused' and actor_account_id is null")).isZero();
    }

    /**
     * N6: a day in the future is refused at step 7, before the account's counters of step 8 (MO
     * 11): 400 even at the write limit, and it uses up no write.
     */
    @Test
    void n6_aDayInTheFuture_isRefusedBeforeTheCounters() {
        Staff owner = theOwner();
        Browser browser = owner.browser();
        for (int i = 0; i < 3; i++) {
            assertFieldError(disburse(owner, "HELP-901", disbursement(100, TOMORROW, "cash", null), key()), "deliveredOn", "out_of_range");
            assertFieldError(transfer(owner, "FUND", "HELP-901", 100, TOMORROW, reason("Topped up from the fund.", null), key()), "transferredOn",
                    "out_of_range");
        }
        assertThat(writesCounted()).as("a refusal at step 7 is not counted").isZero();

        // Sixty counted writes: the limit of a minute.
        for (int i = 0; i < 60; i++) {
            assertError(browser.postEmpty("/api/admin/disbursements/nothing/proof/delete"), 404, "disbursement_not_found");
        }
        assertThat(writesCounted()).isEqualTo(60);
        assertFieldError(disburse(owner, "HELP-901", disbursement(100, TOMORROW, "cash", null), key()), "deliveredOn", "out_of_range");
        assertFieldError(transfer(owner, "FUND", "HELP-901", 100, TOMORROW, reason("Topped up from the fund.", null), key()), "transferredOn",
                "out_of_range");
        assertError(disburse(owner, "HELP-901", disbursement(100, TODAY, "cash", null), key()), 429, "rate_limited");
        assertError(transfer(owner, "FUND", "HELP-901", 100, TODAY, reason("Topped up from the fund.", null), key()), 429, "rate_limited");
    }

    private long writesCounted() {
        return count("select coalesce(sum(attempts), 0) from donation_throttle where scope = 'staff.write.account'");
    }

    private long proofRows(String entryId, String condition) {
        return count("""
                select count(*) from disbursement_proof p join ledger_entry e on e.id = p.ledger_entry_id
                 where e.public_id = '%s' and %s
                """.formatted(entryId, condition));
    }

    private Path standingFile(String entryId) {
        return SharedPostgres.evidenceRoot().resolve(jdbc.sql("""
                        select p.storage_key from disbursement_proof p join ledger_entry e on e.id = p.ledger_entry_id
                         where e.public_id = :id and p.gone_at is null
                        """).param("id", entryId).query(String.class).single());
    }

    private List<Path> replacedFiles(String entryId) {
        return jdbc.sql("""
                        select p.storage_key from disbursement_proof p join ledger_entry e on e.id = p.ledger_entry_id
                         where e.public_id = :id and p.gone_at is not null
                        """).param("id", entryId).query(String.class).list().stream().map(SharedPostgres.evidenceRoot()::resolve).toList();
    }
}
