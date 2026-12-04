package org.apvgakasinay.money;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import org.apvgakasinay.donations.Pictures;
import org.apvgakasinay.identity.Browser;
import org.apvgakasinay.support.MailCatcher;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** Withdrawing a case with money out, and what never reaches a log (contract/tests/money-acceptance.md 2.4, 7.4, 7.6, 7.6b). */
@ExtendWith({org.apvgakasinay.support.RestoreLogLevels.class, OutputCaptureExtension.class})
class MoneyWithdrawalIT extends MoneyIntegration {

    private static final String NOTICE_EN = "This case was withdrawn at the request of the person concerned. Its totals and its record of gifts stay public.";
    private static final String NOTICE_FR = "Ce cas a été retiré à la demande de la personne concernée. Ses montants et l'historique de ses dons restent publics.";
    private static final String OUT_REASON = "School fees of the Fictional-Family children were paid.";
    private static final String IN_REASON = "Topped up from the fund for the Fictional-Family term.";
    private static final String CORRECTION_NOTE = "Fictional correction note about the Fictional-Family.";

    @Test
    void mo2_4_mo7_6_withdrawingACase_erasesItsNotesAndProofs_andNeutralisesItsTransferReasons() throws Exception {
        MailCatcher.clear();
        String code = publishedWith(60000);
        String id = disburse(disbursingAdmin(), code, disbursement(20000, TODAY, "cash", NOTE), key()).json().get("id").asText();
        assertThat(upload(disbursingAdmin(), "/api/admin/disbursements/" + id + "/proof", Pictures.jpeg(300, 200), "image/jpeg").status()).isEqualTo(200);
        Path proof = proofFile(id);
        assertThat(correct(theOwner(), id, 1000, "wrong_amount", CORRECTION_NOTE, key()).status()).isEqualTo(200);
        String out = transfer(theOwner(), code, "FUND", 5000, TODAY, reason(OUT_REASON, null), key()).json().get("id").asText();
        String in = transfer(theOwner(), "FUND", code, 3000, TODAY, reason(IN_REASON, "Complément du fonds pour le trimestre de la famille."), key())
                .json().get("id").asText();
        long entries = count("select count(*) from ledger_entry");
        long received = publicCase(code).at("/financials/allocated").asLong();
        // The staff email about the administrator's disbursement is still waiting.
        assertThat(count("select count(*) from email_outbox where kind = 'disbursement_recorded' and sent_at is null")).isEqualTo(1);

        Browser.Answer withdrawn = theOwner().browser().post("/api/admin/cases/" + code + "/withdraw", body(map("confirm", true)));
        assertThat(withdrawn.status()).as(withdrawn.body()).isEqualTo(200);

        // Notes erased, the proof deleted, row and file; every amount, date, method and entry kept.
        assertThat(count("select count(*) from disbursement_detail where note is not null")).isZero();
        assertThat(count("select count(*) from ledger_correction_detail where note is not null")).isZero();
        assertThat(count("select count(*) from disbursement_proof where gone_reason = 'withdrawn'")).isEqualTo(1);
        assertThat(count("select count(*) from disbursement_proof where gone_at is null")).isZero();
        assertThat(Files.exists(proof)).isFalse();
        assertThat(count("select count(*) from ledger_entry")).isEqualTo(entries);
        assertThat(publicCase(code).at("/financials/allocated").asLong()).isEqualTo(received);
        JsonNode view = money(theOwner(), code);
        JsonNode disbursement = view.get("disbursements").get(0);
        assertThat(disbursement.get("note").isNull()).isTrue();
        assertThat(disbursement.get("method").asText()).isEqualTo("cash");
        assertThat(disbursement.get("amount").asLong()).isEqualTo(20000);
        assertThat(disbursement.get("proof").isNull()).isTrue();
        assertThat(disbursement.get("corrections").get(0).get("note").isNull()).isTrue();
        assertThat(disbursement.get("corrections").get(0).get("reason").asText()).isEqualTo("wrong_amount");
        // Both transfers' reasons, on both sides, are the notice's sentence.
        for (JsonNode transfer : view.get("transfers")) {
            assertThat(transfer.at("/reason/en").asText()).isEqualTo(NOTICE_EN);
            assertThat(transfer.at("/reason/fr").asText()).isEqualTo(NOTICE_FR);
        }
        for (String ledgerOf : List.of(code, "FUND")) {
            for (String language : List.of("en", "fr")) {
                String body = publicLedger(ledgerOf, language).toString();
                assertThat(body).as(ledgerOf + " " + language).doesNotContain("Fictional-Family").doesNotContain("famille")
                        .contains(language.equals("en") ? NOTICE_EN : NOTICE_FR);
            }
        }
        assertThat(audits("case.withdrawn")).contains("\"money_notes_erased\": \"2\"").contains("\"proofs_deleted\": \"1\"")
                .contains("\"transfer_reasons_overwritten\": \"2\"").contains("\"staff_emails_requeued\": \"1\"");

        // The waiting staff email was given up and queued again with the neutral title (MO 9.2).
        assertThat(count("select count(*) from email_outbox where kind = 'disbursement_recorded' and abandon_reason = 'case_withdrawn'")).isEqualTo(1);
        outboxWorker.sendDue();
        List<MailCatcher.Mail> notices = waitFor("sample.owner@example.org", "A disbursement was recorded");
        assertThat(notices).hasSize(1);
        assertThat(notices.get(0).text()).contains("Case withdrawn").contains(code).contains(org.apvgakasinay.support.Xof.en("20,000")).doesNotContain("School fees for a family");

        // After the withdrawal: no proof can be added; a real handover is still recorded.
        assertError(upload(disbursingAdmin(), "/api/admin/disbursements/" + id + "/proof", Pictures.jpeg(30, 20), "image/jpeg"), 409,
                "case_state_conflict");
        assertThat(audits("money.proof_refused")).contains("case_state_conflict");
        assertThat(disburse(theOwner(), code, disbursement(1000, TODAY, "in_kind", NOTE), key()).status()).isEqualTo(201);
        // Its transfers can still be undone; the undoing's reason is the notice too.
        Browser.Answer undone = undo(theOwner(), in, 1000, reason("Fictional-Family reason for undoing it.", null), key());
        assertThat(undone.status()).as(undone.body()).isEqualTo(200);
        assertThat(undone.json().get("reversals").get(0).at("/reason/en").asText()).isEqualTo(NOTICE_EN);
        assertThat(out).isNotBlank();
    }

    @Test
    void mo7_6b_whatIsRecordedAfterAWithdrawal_keepsNoNote_andAPublicReasonIsTheNotice() {
        String code = publishedWith(60000);
        assertThat(theOwner().browser().post("/api/admin/cases/" + code + "/withdraw", body(map("confirm", true))).status()).isEqualTo(200);
        Browser.Answer recorded = disburse(theOwner(), code, disbursement(10000, TODAY, "cash", NOTE), key());
        assertThat(recorded.status()).isEqualTo(201);
        assertThat(recorded.json().get("note").isNull()).isTrue();
        Browser.Answer corrected = correct(theOwner(), recorded.json().get("id").asText(), 1000, "other", CORRECTION_NOTE, key());
        assertThat(corrected.status()).isEqualTo(200);
        assertThat(corrected.json().get("corrections").get(0).get("note").isNull()).isTrue();
        Browser.Answer moved = transfer(theOwner(), code, "FUND", 2000, TODAY, reason(OUT_REASON, null), key());
        assertThat(moved.status()).isEqualTo(201);
        assertThat(moved.json().at("/reason/en").asText()).isEqualTo(NOTICE_EN);
        for (String ledgerOf : List.of(code, "FUND")) {
            assertThat(publicLedger(ledgerOf, "en").toString()).as(ledgerOf).doesNotContain("Fictional-Family").contains(NOTICE_EN);
        }
        assertThat(count("select count(*) from disbursement_detail where note is not null")).isZero();
        assertThat(count("select count(*) from ledger_correction_detail where note is not null")).isZero();
    }

    @Test
    void mo7_4_nothingPrivateInAnyLog_atTrace(CapturedOutput output) {
        LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());
        for (String name : List.of("org.apvgakasinay", "org.springframework.web", "org.springframework.http", "org.springframework.security",
                "org.springframework.jdbc", "org.springframework.transaction", "org.apache.coyote", "org.apache.catalina", "org.postgresql")) {
            logging.setLogLevel(name, LogLevel.TRACE);
        }
        int from = output.getAll().length();
        String code = publishedWith(60000);
        String id = disburse(disbursingAdmin(), code, disbursement(20000, TODAY, "cash", NOTE), key()).json().get("id").asText();
        upload(disbursingAdmin(), "/api/admin/disbursements/" + id + "/proof", Pictures.withExif(Pictures.jpeg(300, 200), 1, "PROOF-FICTIONAL-MARKER"),
                "image/jpeg");
        disbursingAdmin().browser().get("/api/admin/disbursements/" + id + "/proof");
        correct(theOwner(), id, 1000, "wrong_amount", CORRECTION_NOTE, key());
        transfer(theOwner(), code, "FUND", 5000, TODAY, reason(OUT_REASON, null), key());
        money(theOwner(), code);
        outboxWorker.sendDue();
        theOwner().browser().post("/api/admin/cases/" + code + "/withdraw", body(map("confirm", true)));
        outboxWorker.sendDue();
        String log = output.getAll().substring(from);
        assertThat(log).as("the capture is working").contains("DEBUG");
        for (String secret : List.of("Fictional private note", "fictional school gate", "Fictional correction note", "PROOF-FICTIONAL-MARKER", OUT_REASON)) {
            assertThat(log.toLowerCase(Locale.ROOT)).as(secret).doesNotContain(secret.toLowerCase(Locale.ROOT));
        }
        for (String level : List.of("DEBUG", "TRACE")) {
            assertThat(org.apvgakasinay.support.Logs.records(log, level)).as(level).noneMatch(line -> line.contains("@example.org"));
        }
    }

    private List<MailCatcher.Mail> waitFor(String address, String subjectPart) {
        for (int attempt = 0; attempt < 50; attempt++) {
            List<MailCatcher.Mail> found = MailCatcher.to(address).stream().filter(mail -> mail.subject().contains(subjectPart)).toList();
            if (!found.isEmpty()) {
                return found;
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(interrupted);
            }
        }
        return List.of();
    }
}
