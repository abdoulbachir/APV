package org.apvgakasinay.identity.internal;

import java.util.Map;
import org.apvgakasinay.audit.AuditService;
import org.apvgakasinay.audit.AuditService.AuditEvent;
import org.apvgakasinay.audit.AuditService.Outcome;
import org.springframework.stereotype.Component;

/**
 * The identity module's audit events. Details are built here from fixed keys, never copied
 * from a request: no password, hash, token, code, secret or credential can reach the log.
 */
@Component
class Audit {

    private final AuditService audit;

    Audit(AuditService audit) {
        this.audit = audit;
    }

    /** Records an event in a transaction of its own: a refusal or a failure, kept whatever becomes of the request. */
    void event(String type, Outcome outcome, Long accountId, Caller caller, Map<String, String> details) {
        audit.record(of(type, outcome, accountId, caller, details));
    }

    /**
     * Records the event of a change inside the transaction that makes the change: the record
     * and what it describes are stored together or not at all. There must be a transaction.
     */
    void eventWithin(String type, Outcome outcome, Long accountId, Caller caller, Map<String, String> details) {
        audit.recordWithin(of(type, outcome, accountId, caller, details));
    }

    void eventWithin(String type, Outcome outcome, Long accountId, Caller caller) {
        eventWithin(type, outcome, accountId, caller, Map.of());
    }

    private static AuditEvent of(String type, Outcome outcome, Long accountId, Caller caller, Map<String, String> details) {
        AuditEvent event = AuditEvent.of(type, outcome).details(details);
        if (accountId != null) {
            event = event.account(accountId);
        }
        if (caller != null) {
            event = event.request(caller.address(), caller.requestId());
        }
        return event;
    }

    void event(String type, Outcome outcome, Long accountId, Caller caller) {
        event(type, outcome, accountId, caller, Map.of());
    }

    void operator(String type, Outcome outcome, Long targetAccountId, String operator, Map<String, String> details) {
        AuditEvent event = AuditEvent.of(type, outcome).operator(operator).details(details);
        if (targetAccountId != null) {
            event = event.target(targetAccountId);
        }
        audit.record(event);
    }
}
