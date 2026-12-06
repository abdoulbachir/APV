package org.apvgakasinay.siteadmin.internal;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.apvgakasinay.audit.AuditKinds;
import org.apvgakasinay.audit.AuditReader;
import org.apvgakasinay.identity.AccountDirectory;
import org.apvgakasinay.identity.StaffAccess;
import org.apvgakasinay.shared.ApiCaller;
import org.apvgakasinay.shared.ApiException;
import org.apvgakasinay.shared.Timestamps;
import org.apvgakasinay.siteadmin.internal.SiteAdminViews.AuditEvent;
import org.apvgakasinay.siteadmin.internal.SiteAdminViews.AuditEventDetail;
import org.apvgakasinay.siteadmin.internal.SiteAdminViews.AuditEventPage;
import org.apvgakasinay.siteadmin.internal.SiteAdminViews.Detail;
import org.apvgakasinay.siteadmin.internal.SiteAdminViews.Who;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The audit log screen (contract/site-administration.md 3): a search, newest first, 50 at a time,
 * and one event opened. A search's first page reads first and records {@code audit.searched}
 * after, in one transaction, so its own record is not on it (3.4); "Older" records nothing and
 * follows a recorded first page only (3.1). Opening an event records {@code audit.event_opened}
 * (3.3). Reading needs {@code audit.read} only: no re-check, no export.
 */
@Service
@Transactional
public class AuditLog {

    static final String PERMISSION = "audit.read";
    static final int PAGE = 50;

    /** The filters as step 7 checked them; {@code person} lower-cased, {@code before} verified. */
    public record Search(LocalDate from, LocalDate to, String kind, String person, String outcome, AuditCursors.Position before) {

        /** The filters as the cursor's signature covers them (3.1). */
        public String signed() {
            return "from=" + text(from) + "|to=" + text(to) + "|kind=" + text(kind) + "|person=" + text(person) + "|outcome=" + text(outcome);
        }

        private static String text(Object value) {
            return value == null ? "" : value.toString();
        }

        @Override
        public String toString() {
            return "Search[not shown]";
        }
    }

    private final AuditReader reader;
    private final AccountDirectory directory;
    private final StaffAccess staff;
    private final SiteAdminAudit audit;
    private final AuditCursors cursors;
    private final JdbcClient jdbc;

    AuditLog(AuditReader reader, AccountDirectory directory, StaffAccess staff, SiteAdminAudit audit, AuditCursors cursors, JdbcClient jdbc) {
        this.reader = reader;
        this.directory = directory;
        this.staff = staff;
        this.audit = audit;
        this.cursors = cursors;
        this.jdbc = jdbc;
    }

    /** The filters as the cursor signs them, the address lower-cased (3.1). */
    public static String lowerCased(String person) {
        return person == null ? null : person.toLowerCase(Locale.ROOT);
    }

    public AuditEventPage search(ApiCaller caller, Search search) {
        StaffAccess.Actor actor = staff.require(caller, PERMISSION);
        ZoneId zone = organizationZone();
        Optional<Long> person = search.person() == null ? Optional.empty() : directory.withAddress(search.person());
        List<AuditReader.Event> found;
        if (search.person() != null && person.isEmpty()) {
            // An address that has no account finds nothing (3.1).
            found = List.of();
        } else {
            AuditReader.Filter filter = new AuditReader.Filter(
                    search.from() == null ? null : search.from().atStartOfDay(zone).toInstant(),
                    search.to() == null ? null : search.to().plusDays(1).atStartOfDay(zone).toInstant(),
                    search.kind(), person.orElse(null), search.outcome());
            found = reader.search(filter, search.before() == null ? null : search.before().lastShown(), PAGE + 1);
        }
        List<AuditReader.Event> shown = found.size() > PAGE ? found.subList(0, PAGE) : found;
        long searchRecord;
        if (search.before() == null) {
            // Read first, recorded after (3.4): the filters, the account matched as target, never the address typed.
            searchRecord = audit.read("audit.searched", caller, actor.id(), person.orElse(null), SiteAdminAudit.details(
                    "from", search.from() == null ? null : search.from().toString(), "to", search.to() == null ? null : search.to().toString(),
                    "kind", search.kind(), "outcome", search.outcome(),
                    "person", search.person() == null ? null : person.isPresent() ? "account" : "no_account"));
        } else {
            searchRecord = search.before().search();
        }
        String next = found.size() > PAGE
                ? cursors.issue(new AuditCursors.Position(searchRecord, shown.get(shown.size() - 1).id()), caller.accountId(), search.signed())
                : null;
        Map<Long, AccountDirectory.View> accounts = directory.views(accountsOf(shown));
        return new AuditEventPage(shown.stream().map(event -> listed(event, accounts)).toList(), next);
    }

    /** 3.3: one event, with its client address and request identifier; recorded. */
    public AuditEventDetail one(ApiCaller caller, long id) {
        StaffAccess.Actor actor = staff.require(caller, PERMISSION);
        AuditReader.Event event = reader.one(id)
                .orElseThrow(() -> ApiException.of(HttpStatus.NOT_FOUND, "audit_event_not_found", "Audit event not found"));
        Map<Long, AccountDirectory.View> accounts = directory.views(accountsOf(List.of(event)));
        // B5: the account the opened event was about, its target or else its actor; never the address shown.
        Long about = event.targetAccountId() != null ? event.targetAccountId() : event.actorAccountId();
        audit.read("audit.event_opened", caller, actor.id(), about, SiteAdminAudit.details("event", String.valueOf(event.id()), "kind", event.kind()));
        return new AuditEventDetail(event.id(), Timestamps.format(event.occurredAt()), event.type(), event.kind(), event.outcome(),
                actor(event, accounts), target(event, accounts), details(event), event.clientAddress(), event.requestId());
    }

    private static Set<Long> accountsOf(List<AuditReader.Event> events) {
        Set<Long> ids = new HashSet<>();
        for (AuditReader.Event event : events) {
            if (event.actorAccountId() != null) {
                ids.add(event.actorAccountId());
            }
            if (event.targetAccountId() != null) {
                ids.add(event.targetAccountId());
            }
        }
        return ids;
    }

    private static AuditEvent listed(AuditReader.Event event, Map<Long, AccountDirectory.View> accounts) {
        return new AuditEvent(event.id(), Timestamps.format(event.occurredAt()), event.type(), event.kind(), event.outcome(),
                actor(event, accounts), target(event, accounts), details(event));
    }

    /** The account when one acted; the operator for an operator command; otherwise the system (3.1). */
    private static Who actor(AuditReader.Event event, Map<Long, AccountDirectory.View> accounts) {
        if (event.actorAccountId() != null) {
            return Who.of(accounts.get(event.actorAccountId()));
        }
        if (event.actorOperator() != null) {
            return Who.operator(event.actorOperator());
        }
        return Who.SYSTEM;
    }

    /** The account the event is about, when known and not the actor; otherwise null. Events before 0.13.0 are shown as recorded. */
    private static Who target(AuditReader.Event event, Map<Long, AccountDirectory.View> accounts) {
        if (event.targetAccountId() == null || event.targetAccountId().equals(event.actorAccountId())) {
            return null;
        }
        return Who.of(accounts.get(event.targetAccountId()));
    }

    private static List<Detail> details(AuditReader.Event event) {
        List<Detail> details = new ArrayList<>();
        event.details().forEach((name, value) -> details.add(new Detail(name, value)));
        return details;
    }

    private ZoneId organizationZone() {
        return ZoneId.of(jdbc.sql("select timezone from organization_settings").query(String.class).single());
    }

    /** Every kind a search may name (3.2). */
    public static Set<String> kinds() {
        return Set.copyOf(AuditKinds.KINDS);
    }
}
