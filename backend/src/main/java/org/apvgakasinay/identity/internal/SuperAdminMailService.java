package org.apvgakasinay.identity.internal;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.function.BiFunction;
import org.apvgakasinay.identity.SuperAdminMail;
import org.apvgakasinay.identity.internal.email.EmailMessage;
import org.apvgakasinay.identity.internal.email.EmailOutbox;
import org.apvgakasinay.identity.internal.email.EmailOutbox.Category;
import org.apvgakasinay.identity.internal.email.EmailSettings;
import org.apvgakasinay.identity.internal.email.SuperAdminWording;
import org.apvgakasinay.shared.Language;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The emails of contract/super-administration.md 5: every change of payment methods and staff,
 * the browser's and the operator command's (D10), to every usable super administrator (I&S 8.6),
 * the one who made it included, in each one's language; the notices of 5.2 to the administrator
 * concerned. Security notices (EM 8): no opt-out, the security class of the outbox, queued in the
 * change's own transaction whether or not the address is proved. Nothing is queued when this
 * server does not send email (EM 2.4).
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class SuperAdminMailService implements SuperAdminMail {

    private record Reader(long id, String email, String locale) {

        @Override
        public String toString() {
            return "Reader[" + id + "]";
        }
    }

    private final JdbcClient jdbc;
    private final EmailOutbox outbox;
    private final EmailSettings settings;
    private final IdentityClock clock;

    public SuperAdminMailService(JdbcClient jdbc, EmailOutbox outbox, EmailSettings settings, IdentityClock clock) {
        this.jdbc = jdbc;
        this.outbox = outbox;
        this.settings = settings;
        this.clock = clock;
    }

    private static Language language(String tag) {
        return "fr".equals(tag) ? Language.FR : Language.EN;
    }

    /** The organization's time zone, read where both the server and the operator command can (the site module's settings). */
    private ZoneId zone() {
        return ZoneId.of(jdbc.sql("select timezone from organization_settings").query(String.class).single());
    }

    /** Every usable super administrator, as this transaction sees them; {@code except} is left out (the person a D12 email is about). */
    private List<Reader> superAdministrators(Long except) {
        return jdbc.sql("""
                        select a.id, a.email, a.locale from account a
                          join usable_super_administrator u on u.id = a.id
                         where a.email is not null and a.deleted_at is null and a.id <> coalesce(:except, -1)
                         order by a.id
                        """)
                .param("except", except)
                .query((rs, row) -> new Reader(rs.getLong("id"), rs.getString("email"), rs.getString("locale"))).list();
    }

    private int toSuperAdministrators(String kind, Long except, BiFunction<SuperAdminWording, Language, EmailMessage> message) {
        if (!settings.enabled()) {
            return 0;
        }
        Instant now = clock.now();
        SuperAdminWording wording = new SuperAdminWording(settings.publicOrigin(), now, zone());
        List<Reader> readers = superAdministrators(except);
        for (Reader reader : readers) {
            outbox.queue(new EmailOutbox.Queued(kind, Category.NOTICE, reader.email(), reader.id(), null, null,
                    message.apply(wording, language(reader.locale())), null, now), now);
        }
        return readers.size();
    }

    /** A notice of 5.2 to the administrator concerned, read in this transaction: never to a disabled account (EM 3). */
    private int toPerson(String kind, long accountId, BiFunction<SuperAdminWording, Language, EmailMessage> message) {
        if (!settings.enabled()) {
            return 0;
        }
        Reader person = jdbc.sql("select id, email, locale from account where id = :id and enabled and email is not null and deleted_at is null")
                .param("id", accountId).query((rs, row) -> new Reader(rs.getLong("id"), rs.getString("email"), rs.getString("locale")))
                .optional().orElse(null);
        if (person == null) {
            return 0;
        }
        Instant now = clock.now();
        SuperAdminWording wording = new SuperAdminWording(settings.publicOrigin(), now, zone());
        outbox.queue(new EmailOutbox.Queued(kind, Category.NOTICE, person.email(), person.id(), null, null,
                message.apply(wording, language(person.locale())), null, now), now);
        return 1;
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS, readOnly = true)
    public boolean sending() {
        return settings.enabled();
    }

    // ------------------------------------------------------------------ payment methods

    @Override
    public int methodCreated(String who, Method method, String currency) {
        return toSuperAdministrators("sa_method_created", null, (w, l) -> w.methodCreated(l, who, method, currency));
    }

    @Override
    public int methodRenamed(String who, Method before, Method after) {
        return toSuperAdministrators("sa_method_renamed", null, (w, l) -> w.methodRenamed(l, who, before, after));
    }

    @Override
    public int methodsReordered(String who, List<Method> order) {
        return toSuperAdministrators("sa_methods_reordered", null, (w, l) -> w.methodsReordered(l, who, order));
    }

    @Override
    public int currencyChanged(String who, Method method, String before, String after) {
        return toSuperAdministrators("sa_method_currency", null, (w, l) -> w.currencyChanged(l, who, method, before, after));
    }

    @Override
    public int detailsPublished(String who, Method method, Details newer, Details before) {
        return toSuperAdministrators("sa_details_published", null, (w, l) -> w.detailsPublished(l, who, method, newer, before));
    }

    @Override
    public int methodActivated(String who, Method method, Attestation attestation) {
        return toSuperAdministrators("sa_method_activated", null, (w, l) -> w.methodActivated(l, who, method, attestation));
    }

    @Override
    public int methodDeactivated(String who, Method method) {
        return toSuperAdministrators("sa_method_deactivated", null, (w, l) -> w.methodDeactivated(l, who, method));
    }

    // ------------------------------------------------------------------ staff

    int staffAdded(String who, Account person, boolean canDisburse) {
        boolean superAdministrator = person.role().equals("super_admin");
        return toSuperAdministrators("sa_staff_added", null,
                (w, l) -> w.staffAdded(l, who, person.displayName(), person.email(), superAdministrator, canDisburse));
    }

    /** D12: a staff member completed activation. Not the person themself, and never the first super administrator's own. */
    int staffActivated(Account person) {
        boolean superAdministrator = person.role().equals("super_admin");
        return toSuperAdministrators("sa_staff_activated", person.id(), (w, l) -> w.staffActivated(l, person.displayName(), superAdministrator));
    }

    int activationLinkIssued(String who, Account person) {
        return toSuperAdministrators("sa_activation_link", null, (w, l) -> w.activationLinkIssued(l, who, person.displayName()));
    }

    /** A reset or a recovery of a staff account: to the super administrators with the identity check, and the notice of 5.2. */
    int linkIssued(String who, Account person, boolean recovery, String identityCheck) {
        boolean superAdministrator = person.role().equals("super_admin");
        int queued = toSuperAdministrators(recovery ? "sa_recovery_link" : "sa_reset_link", null,
                (w, l) -> w.linkIssued(l, who, person.displayName(), recovery, identityCheck, superAdministrator));
        return queued + toPerson(recovery ? "staff_recovery_notice" : "staff_reset_notice", person.id(), (w, l) -> w.yourLinkIssued(l, who, recovery));
    }

    int canDisburseChanged(String who, Account person, boolean canDisburse) {
        int queued = toSuperAdministrators("sa_can_disburse", null, (w, l) -> w.canDisburseChanged(l, who, person.displayName(), canDisburse));
        return queued + toPerson("can_disburse_notice", person.id(), (w, l) -> w.yourCanDisburseChanged(l, who, canDisburse));
    }

    /** None to the person when disabled: a disabled account's emails are abandoned (5.2). */
    int enabledChanged(String who, Account person, boolean enabled) {
        boolean superAdministrator = person.role().equals("super_admin");
        int queued = toSuperAdministrators(enabled ? "sa_account_enabled" : "sa_account_disabled", null,
                (w, l) -> w.enabledChanged(l, who, person.displayName(), enabled, superAdministrator));
        return enabled ? queued + toPerson("account_enabled_notice", person.id(), (w, l) -> w.yourAccountEnabled(l, who)) : queued;
    }
}
