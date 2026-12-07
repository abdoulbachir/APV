package org.apvgakasinay.siteadmin.internal;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import org.apvgakasinay.identity.AccountDirectory;

/** The answers of contract/site-administration.md, as the OpenAPI schemas of contract 0.13.0 give them. */
public final class SiteAdminViews {

    private SiteAdminViews() {
    }

    public record Labels(String en, String fr) {
    }

    /** AdminCategory (2.1). */
    public record AdminCategory(String id, Labels labels, int position, boolean active, long cases) {
    }

    /** AdminCategoryList. */
    public record AdminCategoryList(List<AdminCategory> categories) {
    }

    /**
     * Who acted or was acted on: an account ({@code StaffViewOfAccount}), {@code deleted},
     * {@code operator} with the operating-system user, or {@code system} (AuditActor, 3.1).
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Who(String kind, String accountId, String displayName, String email, String operator) {

        static final Who SYSTEM = new Who("system", null, null, null, null);
        static final Who DELETED = new Who("deleted", null, null, null, null);

        static Who of(AccountDirectory.View view) {
            return view.deleted() ? DELETED : new Who("account", view.publicId(), view.displayName(), view.email(), null);
        }

        static Who operator(String user) {
            return new Who("operator", null, null, null, user);
        }

        @Override
        public String toString() {
            return "Who[" + kind + "]";
        }
    }

    /** AuditDetail. */
    public record Detail(String name, String value) {
    }

    /** AuditEvent (3.1): never a client address. */
    public record AuditEvent(long id, String occurredAt, String type, String kind, String outcome, Who actor, Who target, List<Detail> details) {
    }

    /** AuditEventDetail (3.3): the one answer with the client address and the request identifier. */
    public record AuditEventDetail(long id, String occurredAt, String type, String kind, String outcome, Who actor, Who target, List<Detail> details,
                                   String clientAddress, String requestId) {
    }

    /** AuditEventPage. */
    public record AuditEventPage(List<AuditEvent> events, String next) {
    }

    /** ContactMessage (5.1). */
    public record ContactMessage(String id, String receivedAt, String name, String email, String topic, String giftReference, String message,
                                 String locale, Who account, String answeredAt, String answeredBy, String expiresAt) {

        @Override
        public String toString() {
            return "ContactMessage[" + id + "]";
        }
    }

    public record Counts(long open, long answered) {
    }

    /** ContactMessagePage. */
    public record ContactMessagePage(List<ContactMessage> messages, String next, Counts counts) {
    }
}
