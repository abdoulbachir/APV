package org.apvgakasinay.money;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.apvgakasinay.caseadmin.CaseAdminIntegration;
import org.apvgakasinay.identity.Browser;
import org.apvgakasinay.support.SharedPostgres;
import org.junit.jupiter.api.AfterEach;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * The base of the money out tests (contract/tests/money-acceptance.md). The example fixture's
 * money, before any test changes it:
 *
 * <ul>
 *   <li>FUND: received 40000, delivered 0, available 40000;</li>
 *   <li>HELP-901, active, goal 100000, featured: received 38500, delivered 30000 (L07), available 8500;</li>
 *   <li>HELP-902: a draft;</li>
 *   <li>HELP-903, delivered: received 24000, delivered 25000 (L13), a shortfall of 1000;</li>
 *   <li>HELP-904, active, goal 60000: nothing.</li>
 * </ul>
 *
 * The clock is 2026-11-24T12:00:00Z: 2026-11-24 in America/Chicago, the organisation's zone.
 * Every answer is checked against the contract after each test, as for the other staff routes.
 */
public abstract class MoneyIntegration extends CaseAdminIntegration {

    protected static final String NOTE = "Fictional private note: handed over at the fictional school gate.";

    private Staff disbursing;

    /** Proof files are stored in the evidence directory: those the test stored go with it. */
    @AfterEach
    void leaveNoProofBehind() throws IOException {
        for (String key : jdbc.sql("select storage_key from disbursement_proof").query(String.class).list()) {
            Files.deleteIfExists(SharedPostgres.evidenceRoot().resolve(key));
        }
    }

    /** An administrator chosen to disburse (can_disburse), fully signed in after the choice. */
    protected Staff disbursingAdmin() {
        if (disbursing == null) {
            String email = "disbursing.admin@example.org";
            Staff created = staff(email, "admin");
            staffAdministration.setCanDisburse(email, true, "test-operator");
            nextCode();
            disbursing = new Staff(email, signedInAgain(created), created.secret(), created.recoveryCodes());
        }
        return disbursing;
    }

    // ------------------------------------------------------------------ requests

    protected static Map<String, Object> disbursement(long amount, String deliveredOn, String method, String note) {
        return map("amount", amount, "deliveredOn", deliveredOn, "method", method, "note", note);
    }

    protected Browser.Answer disburse(Staff staff, String code, Map<String, Object> request, String key) {
        return post(staff.browser(), "/api/admin/cases/" + code + "/disbursements", body(request), key);
    }

    /** A disbursement that must be recorded: its answer. */
    protected JsonNode disbursed(Staff staff, String code, long amount) {
        Browser.Answer answer = disburse(staff, code, disbursement(amount, TODAY, "cash", NOTE), key());
        assertThat(answer.status()).as(answer.body()).isEqualTo(201);
        return answer.json();
    }

    protected Browser.Answer correct(Staff staff, String entryId, long amount, String reason, String note, String key) {
        return post(staff.browser(), "/api/admin/disbursements/" + entryId + "/reversals",
                body(map("amount", amount, "reason", reason, "note", note)), key);
    }

    protected static Map<String, Object> reason(String en, String fr) {
        return map("en", en, "fr", fr);
    }

    protected Browser.Answer transfer(Staff staff, String from, String to, long amount, String day, Map<String, Object> reason, String key) {
        return transfer(staff.browser(), from, to, amount, day, reason, key);
    }

    /** Requests sent at the same moment each go through a browser handle of their own (sameSession): a handle's headers are its own. */
    protected Browser.Answer transfer(Browser browser, String from, String to, long amount, String day, Map<String, Object> reason, String key) {
        return post(browser, "/api/admin/transfers",
                body(map("fromCode", from, "toCode", to, "amount", amount, "transferredOn", day, "reason", reason)), key);
    }

    protected JsonNode transferred(String from, String to, long amount) {
        Browser.Answer answer = transfer(theOwner(), from, to, amount, TODAY, reason("Goal reached; the rest goes where it is needed.", null), key());
        assertThat(answer.status()).as(answer.body()).isEqualTo(201);
        return answer.json();
    }

    protected Browser.Answer undo(Staff staff, String transferId, long amount, Map<String, Object> reason, String key) {
        return post(staff.browser(), "/api/admin/transfers/" + transferId + "/reversals", body(map("amount", amount, "reason", reason)), key);
    }

    protected JsonNode money(Staff staff, String code) {
        Browser.Answer answer = staff.browser().get("/api/admin/cases/" + code + "/money");
        assertThat(answer.status()).as(answer.body()).isEqualTo(200);
        return answer.json();
    }

    /** A published case created by the test, with this much confirmed for it. */
    protected String publishedWith(long confirmed) {
        String code = published(false);
        if (confirmed > 0) {
            confirm(theOwner(), report(code, confirmed, details()), code, confirmed);
        }
        return code;
    }

    /** The public ledger of a case, in a language. */
    protected JsonNode publicLedger(String code, String language) {
        Browser reader = browser();
        reader.extraHeaders.put("Accept-Language", language);
        Browser.Answer answer = reader.get("/api/cases/" + code + "/ledger?pageSize=48");
        assertThat(answer.status()).as(answer.body()).isEqualTo(200);
        assertValid("LedgerEntryPage", answer);
        return answer.json();
    }

    protected static JsonNode entry(JsonNode ledger, String id) {
        for (JsonNode item : ledger.get("items")) {
            if (item.get("id").asText().equals(id)) {
                return item;
            }
        }
        throw new AssertionError("no entry " + id + " in " + ledger);
    }

    protected String audits(String type) {
        String all = jdbc.sql("select coalesce(string_agg(details::text, ' '), '') from audit_event where event_type = :type").param("type", type)
                .query(String.class).single();
        return all == null ? "" : all;
    }

    protected Path proofFile(String entryId) {
        String key = jdbc.sql("""
                        select p.storage_key from disbursement_proof p join ledger_entry e on e.id = p.ledger_entry_id
                         where e.public_id = :id order by p.id desc limit 1
                        """).param("id", entryId).query(String.class).single();
        return SharedPostgres.evidenceRoot().resolve(key);
    }

    protected String status(String code) {
        return jdbc.sql("select status from aid_case where code = :code").param("code", code).query(String.class).single();
    }

    protected boolean reviewFlag(String code) {
        return jdbc.sql("select review_flag from aid_case where code = :code").param("code", code).query(Boolean.class).single();
    }

    // ------------------------------------------------------------------ the contract of every answer

    @Override
    protected boolean isPicture(String method, String path) {
        return super.isPicture(method, path) || (method.equals("GET") && path.matches("^/api/admin/disbursements/[^/]+/proof$"));
    }

    @Override
    protected String successSchema(String method, String path) {
        if (path.matches("^/api/admin/cases/[^/]+/money$")) {
            return "CaseMoney";
        }
        if (path.matches("^/api/admin/cases/[^/]+/disbursements$") || path.startsWith("/api/admin/disbursements/")) {
            return "StaffDisbursement";
        }
        if (path.startsWith("/api/admin/transfers")) {
            return "StaffTransfer";
        }
        return super.successSchema(method, path);
    }

    protected static List<String> ids(JsonNode array) {
        List<String> ids = new java.util.ArrayList<>();
        array.forEach(node -> ids.add(node.get("id").asText()));
        return ids;
    }
}
