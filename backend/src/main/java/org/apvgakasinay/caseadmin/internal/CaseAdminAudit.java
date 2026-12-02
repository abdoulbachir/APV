package org.apvgakasinay.caseadmin.internal;

import java.util.LinkedHashMap;
import java.util.Map;
import org.apvgakasinay.audit.AuditService;
import org.apvgakasinay.audit.AuditService.AuditEvent;
import org.apvgakasinay.audit.AuditService.Outcome;
import org.apvgakasinay.shared.ApiCaller;
import org.springframework.stereotype.Component;

/**
 * The audit events of case administration (contract/case-administration.md 15).
 *
 * <p>Details are built from fixed keys and from values that are codes, identifiers, field names,
 * states, amounts, days, counts, formats and yes or no. No text of a case, an update, a review
 * comment or a private record is ever written: there is no parameter here for one.
 *
 * <p>An event of a change is written in the transaction of that change; an event of a refusal in a
 * transaction of its own once the refused operation's transaction has ended.
 */
@Component
class CaseAdminAudit {

    /** The details of one event. Null values are left out. */
    static final class Details {

        private final Map<String, String> values = new LinkedHashMap<>();

        Details code(String code) {
            return put("case", code);
        }

        Details put(String key, Object value) {
            if (value != null) {
                values.put(key, String.valueOf(value));
            }
            return this;
        }

        Map<String, String> values() {
            return values;
        }
    }

    static Details details() {
        return new Details();
    }

    private final AuditService audit;

    CaseAdminAudit(AuditService audit) {
        this.audit = audit;
    }

    /** A change, recorded with it, in the caller's transaction. */
    void changed(String type, ApiCaller caller, long actorAccountId, Details details) {
        AuditEvent event = AuditEvent.of(type, Outcome.SUCCESS).details(details.values()).account(actorAccountId);
        audit.recordWithin(caller == null ? event : event.request(caller.address(), caller.requestId()));
    }

    /** A change made by the site itself (the deadline sweep), in the caller's transaction. */
    void byTheSite(String type, String task, Details details) {
        audit.recordWithin(AuditEvent.of(type, Outcome.SUCCESS).operator(task).details(details.values()));
    }

    /** A refusal, recorded in a transaction of its own. Called only once no transaction is open. */
    void refused(String type, ApiCaller caller, Details details) {
        AuditEvent event = AuditEvent.of(type, Outcome.REFUSED).details(details.values());
        if (caller.accountId() != null) {
            event = event.account(caller.accountId());
        }
        audit.record(event.request(caller.address(), caller.requestId()));
    }
}
