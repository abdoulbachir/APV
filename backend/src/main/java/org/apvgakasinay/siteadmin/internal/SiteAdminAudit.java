package org.apvgakasinay.siteadmin.internal;

import java.util.LinkedHashMap;
import java.util.Map;
import org.apvgakasinay.audit.AuditService;
import org.apvgakasinay.audit.AuditService.AuditEvent;
import org.apvgakasinay.audit.AuditService.Outcome;
import org.apvgakasinay.shared.ApiCaller;
import org.springframework.stereotype.Component;

/**
 * The audit events of contract/site-administration.md 9. Details are built here from fixed names,
 * never copied from a request: no message's text, no sender's name or address, no address typed
 * in a filter.
 */
@Component
class SiteAdminAudit {

    /** The daily task's name in its records (3.1). */
    static final String EXPIRY_TASK = "contact-expiry";

    private final AuditService audit;

    SiteAdminAudit(AuditService audit) {
        this.audit = audit;
    }

    static Map<String, String> details(String... pairs) {
        Map<String, String> values = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            if (pairs[i + 1] != null) {
                values.put(pairs[i], pairs[i + 1]);
            }
        }
        return values;
    }

    private static AuditEvent byAccount(String type, ApiCaller caller, long actor, Long target, Map<String, String> details) {
        AuditEvent event = AuditEvent.of(type, Outcome.SUCCESS).details(details).account(actor).request(caller.address(), caller.requestId());
        return target == null || target == actor ? event : event.target(target);
    }

    /** A change by the signed-in super administrator, in the transaction that makes it. */
    void changed(String type, ApiCaller caller, long actor, Map<String, String> details) {
        audit.recordWithin(byAccount(type, caller, actor, null, details));
    }

    /** A reading of the log (3.3, 3.4), in the reading's transaction, about an account when one is named; returns its number. */
    long read(String type, ApiCaller caller, long actor, Long target, Map<String, String> details) {
        return audit.recordWithinNumbered(byAccount(type, caller, actor, target, details));
    }

    /** What the daily task did (5.4): no actor, the task named. */
    void byTheTask(String type, Map<String, String> details) {
        audit.recordWithin(AuditEvent.of(type, Outcome.SUCCESS).details(details).task(EXPIRY_TASK));
    }

    /** The site bound of the contact form started to hold (4.3), in a transaction of its own: no actor, the request's address. */
    void paused(ApiCaller caller, int bound) {
        audit.record(AuditEvent.of("contact.paused", Outcome.REFUSED).details(details("limit", String.valueOf(bound), "window", "PT1H"))
                .request(caller.address(), caller.requestId()));
    }
}
