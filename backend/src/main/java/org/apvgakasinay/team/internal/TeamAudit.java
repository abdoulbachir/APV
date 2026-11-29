package org.apvgakasinay.team.internal;

import java.util.LinkedHashMap;
import java.util.Map;
import org.apvgakasinay.audit.AuditService;
import org.apvgakasinay.audit.AuditService.AuditEvent;
import org.apvgakasinay.audit.AuditService.Outcome;
import org.apvgakasinay.shared.ApiCaller;
import org.springframework.stereotype.Component;

/**
 * The team's audit events (contract/team-members.md, section 9).
 *
 * <p>Details are built from fixed keys and from values that are identifiers, counts, formats and
 * yes or no. The one text of a member that is ever written is its name, and only where it is
 * public at that instant: a publication, the renaming of a published member, a new photo
 * attested for a published member. There is no parameter here for a title, a short text or a
 * description of a photo.
 *
 * <p>An event of a change is written in the transaction of that change. An event of a refusal
 * is written in a transaction of its own once the refused operation's transaction has ended, so
 * it stays when that rolls back and no request ever holds two connections.
 */
@Component
class TeamAudit {

    /** Builds the details of one event. Null values are left out. */
    static final class Details {

        private final Map<String, String> values = new LinkedHashMap<>();

        Details member(String publicId) {
            return put("member", publicId);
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

    TeamAudit(AuditService audit) {
        this.audit = audit;
    }

    /** A change, recorded with it: in the caller's transaction, which there must be. */
    void changed(String type, ApiCaller caller, long actorAccountId, Details details) {
        audit.recordWithin(event(type, Outcome.SUCCESS, caller, actorAccountId, details));
    }

    /** A refusal, recorded in a transaction of its own. Called only once no transaction is open. */
    void refused(String type, ApiCaller caller, Details details) {
        audit.record(event(type, Outcome.REFUSED, caller, caller.accountId(), details));
    }

    private static AuditEvent event(String type, Outcome outcome, ApiCaller caller, Long actorAccountId, Details details) {
        AuditEvent event = AuditEvent.of(type, outcome).details(details.values());
        if (actorAccountId != null) {
            event = event.account(actorAccountId);
        }
        return event.request(caller.address(), caller.requestId());
    }
}
