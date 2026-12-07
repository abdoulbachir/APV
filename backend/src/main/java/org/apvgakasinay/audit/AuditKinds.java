package org.apvgakasinay.audit;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * The kinds of contract/site-administration.md 3.2: every event type belongs to one, by this
 * table, read top to bottom; a type no rule names is {@code other}. One table for the kind each
 * event is shown with and for the filter of a search, so the two cannot drift apart.
 */
public final class AuditKinds {

    /** One rule: exact event types, and type prefixes ending in a dot. */
    private record Rule(String kind, Set<String> types, List<String> prefixes) {
    }

    /** The order matters: the staff types before every other {@code account.*}, which is access. */
    private static final List<Rule> RULES = List.of(
            new Rule("staff", Set.of("account.created", "account.enabled", "account.disabled", "account.can_disburse_changed",
                    "account.staff_recovery", "account.last_super_administrator_refused", "credential.issued", "site.bootstrapped"),
                    List.of("reauth.", "staff.")),
            new Rule("access", Set.of("credential.redeem"), List.of("session.", "mfa.", "account.")),
            new Rule("email", Set.of(), List.of("email.")),
            new Rule("cases", Set.of(), List.of("case.", "fund.")),
            new Rule("money", Set.of(), List.of("donation.", "money.")),
            new Rule("payment_methods", Set.of(), List.of("payment_method.", "exchange_rate.")),
            new Rule("team", Set.of(), List.of("team.")),
            new Rule("categories", Set.of(), List.of("category.")),
            new Rule("contact", Set.of(), List.of("contact.", "contact_message.")),
            new Rule("audit", Set.of(), List.of("audit.")));

    /** Every kind, in the contract's order. */
    public static final List<String> KINDS = List.of("access", "email", "staff", "cases", "money", "payment_methods", "team", "categories",
            "contact", "audit", "other");

    private AuditKinds() {
    }

    /** The kind of an event type. */
    public static String of(String type) {
        for (Rule rule : RULES) {
            if (rule.types().contains(type) || rule.prefixes().stream().anyMatch(type::startsWith)) {
                return rule.kind();
            }
        }
        return "other";
    }

    /**
     * The same table as a SQL expression over {@code event_type}, for the filter of a search. Built
     * from constants only: no request value is ever part of it.
     */
    static String sqlCase() {
        StringBuilder out = new StringBuilder("case");
        for (Rule rule : RULES) {
            List<String> conditions = new ArrayList<>();
            if (!rule.types().isEmpty()) {
                conditions.add("event_type in (" + String.join(", ", rule.types().stream().sorted().map(t -> "'" + t + "'").toList()) + ")");
            }
            for (String prefix : rule.prefixes()) {
                conditions.add("starts_with(event_type, '" + prefix + "')");
            }
            out.append(" when ").append(String.join(" or ", conditions)).append(" then '").append(rule.kind()).append("'");
        }
        return out.append(" else 'other' end").toString();
    }
}
