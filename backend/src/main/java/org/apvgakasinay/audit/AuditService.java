package org.apvgakasinay.audit;

import java.util.Map;
import org.apvgakasinay.audit.internal.AuditRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The append-only record of security events. Other modules call this; none reads or writes the
 * table itself.
 *
 * An event is written in its own transaction, so a refused or failed attempt is recorded even
 * when the operation around it rolls back.
 */
@Service
@Transactional(propagation = Propagation.REQUIRES_NEW)
public class AuditService {

    /** How an event ended. */
    public enum Outcome { SUCCESS, FAILURE, REFUSED }

    private final AuditRepository repository;

    public AuditService(AuditRepository repository) {
        this.repository = repository;
    }

    /**
     * Records one event. {@code details} must hold only what the event type documents: never a
     * password, hash, token, code, secret or one-time credential. Values are stored as text.
     */
    public void record(AuditEvent event) {
        repository.insert(event);
    }

    /**
     * Records the event of a change inside the transaction that makes the change, so the record
     * and the change commit together or not at all (contract/donation-lifecycle.md, 13). There
     * must be a transaction: an event of a refusal, which has none to share, uses {@link #record}.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordWithin(AuditEvent event) {
        repository.insert(event);
    }

    /** As {@link #recordWithin}, returning the event's number. */
    @Transactional(propagation = Propagation.MANDATORY)
    public long recordWithinNumbered(AuditEvent event) {
        return repository.insert(event);
    }

    /** One security event. Use {@link #of} and the with-methods. */
    public record AuditEvent(
            String type,
            Outcome outcome,
            Long actorAccountId,
            String actorOperator,
            Long targetAccountId,
            String clientAddress,
            String requestId,
            Map<String, String> details) {

        public static AuditEvent of(String type, Outcome outcome) {
            return new AuditEvent(type, outcome, null, null, null, null, null, Map.of());
        }

        /**
         * The account that acted: the request proved to be its holder, by a session signed in as
         * it (fully, or past its password) or by its right password or one of its valid links in
         * the request itself (contract/site-administration.md 3.1, owner answer B2). An event on
         * one's own account has no target: set one only for another account.
         */
        public AuditEvent account(Long accountId) {
            return new AuditEvent(type, outcome, accountId, actorOperator, targetAccountId, clientAddress, requestId, details);
        }

        /**
         * A scheduled task: no actor and no operator, its name in the {@code task} detail
         * (site-administration.md 3.1). A task started by its operator command is recorded with
         * {@link #operator} instead.
         */
        public AuditEvent task(String name) {
            Map<String, String> values = new java.util.HashMap<>(details);
            values.put("task", name);
            return new AuditEvent(type, outcome, actorAccountId, null, targetAccountId, clientAddress, requestId, Map.copyOf(values));
        }

        public AuditEvent operator(String operator) {
            return new AuditEvent(type, outcome, actorAccountId, operator, targetAccountId, clientAddress, requestId, details);
        }

        public AuditEvent target(Long accountId) {
            return new AuditEvent(type, outcome, actorAccountId, actorOperator, accountId, clientAddress, requestId, details);
        }

        public AuditEvent request(String address, String id) {
            return new AuditEvent(type, outcome, actorAccountId, actorOperator, targetAccountId, address, id, details);
        }

        /** Replaces the details; a {@code task} detail set before is kept. */
        public AuditEvent details(Map<String, String> values) {
            Map<String, String> all = new java.util.HashMap<>(values);
            if (details.containsKey("task")) {
                all.put("task", details.get("task"));
            }
            return new AuditEvent(type, outcome, actorAccountId, actorOperator, targetAccountId, clientAddress, requestId, Map.copyOf(all));
        }
    }
}
