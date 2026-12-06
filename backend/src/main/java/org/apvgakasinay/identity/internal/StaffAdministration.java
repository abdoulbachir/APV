package org.apvgakasinay.identity.internal;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.apvgakasinay.audit.AuditService;
import org.apvgakasinay.audit.AuditService.AuditEvent;
import org.apvgakasinay.audit.AuditService.Outcome;
import org.apvgakasinay.shared.TextRules;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creating and recovering staff accounts (identity-and-security.md, section 8): the operator
 * command's, and from contract 0.12.0 the staff screens' too (contract/super-administration.md
 * 4), which act on administrators only and reach the changes here through {@link StaffScreens}.
 * Both follow the same rules, write the same audit records with their own actor (SA 7), and are
 * emailed the same way to every usable super administrator (SA 5.1, D10).
 *
 * Every method that can change who the usable super administrators are locks the guard row
 * first, so two such changes can never run at the same time, and then checks the invariant
 * while holding it. Nothing here ever handles a password: a person is given a one-time
 * credential and chooses their own.
 */
@Service
@Transactional
public class StaffAdministration {

    static final Duration ACTIVATION_VALIDITY = Duration.ofMinutes(60);
    static final Duration RESET_VALIDITY = Duration.ofMinutes(30);
    private static final Pattern EMAIL = Pattern.compile(
            "^[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?(\\.[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?)+$");

    /** A refusal the operator must read. Never contains a secret. */
    public static class Refused extends RuntimeException {
        public Refused(String message) {
            super(message);
        }
    }

    /**
     * Who changes a staff account (SA 7): an account through the screens, with the request it
     * came with, or the operating-system user who ran the operator command.
     */
    public record Actor(Long accountId, String displayName, String operator, String address, String requestId) {

        public static Actor operator(String name) {
            return new Actor(null, null, name, null, null);
        }

        public static Actor account(long accountId, String displayName, String address, String requestId) {
            return new Actor(accountId, displayName, null, address, requestId);
        }

        /** As the emails name them: the display name, or null for the operator command. */
        String who() {
            return accountId == null ? null : displayName;
        }

        AuditEvent on(String type, long targetAccountId, Map<String, String> details) {
            AuditEvent event = AuditEvent.of(type, Outcome.SUCCESS).details(details);
            event = accountId == null ? event.operator(operator) : event.account(accountId).request(address, requestId);
            return event.target(targetAccountId);
        }
    }

    /** A one-time credential just issued: shown once, never stored in clear, never logged. */
    public record Issued(String credential, String purpose, Instant expiresAt) {

        @Override
        public String toString() {
            return "Issued[" + purpose + "]";
        }
    }

    private final AccountRepository accounts;
    private final SessionStore sessions;
    private final AuditService auditService;
    private final IdentityClock clock;
    private final SuperAdminMailService mail;

    public StaffAdministration(AccountRepository accounts, SessionStore sessions, AuditService auditService, IdentityClock clock,
                               SuperAdminMailService mail) {
        this.accounts = accounts;
        this.sessions = sessions;
        this.auditService = auditService;
        this.clock = clock;
        this.mail = mail;
    }

    // ------------------------------------------------------------------ the operator command

    /** Creates a staff account that is not activated, and returns its one-time activation credential. */
    public String createStaff(String email, String displayName, String role, String operator) {
        if (!role.equals("admin") && !role.equals("super_admin")) {
            throw new Refused("the role must be admin or super_admin");
        }
        // The address rule of POST /admin/staff (EmailAddress: 6 to 254 characters and the pattern).
        if (email == null || email.length() < 6 || email.length() > 254 || !EMAIL.matcher(email).matches()) {
            throw new Refused("that is not an email address this site accepts");
        }
        plainLine(displayName, 80, "the display name");
        accounts.lockGuard();
        return created(Actor.operator(operator), email, displayName, role, "en", false)
                .orElseThrow(() -> new Refused("an account with that address already exists")).credential();
    }

    /** Issues a password-reset credential. The second factor is not touched. */
    public String issuePasswordReset(String email, String operator, String identityCheck) {
        plainLine(identityCheck, 200, "the identity check");
        Account account = find(email);
        if (!account.enabled()) {
            throw new Refused("that account is disabled");
        }
        return resetIssued(Actor.operator(operator), account, identityCheck).credential();
    }

    /**
     * For a staff member who lost their second factor. In one transaction: removes the factor
     * and its recovery codes, invalidates the current password, ends every session, cancels
     * every outstanding credential and emailed reset or address-change link, and issues one fresh
     * credential bound to the account. Someone holding only the old password gains nothing.
     */
    public String recoverStaffAccess(String email, String operator, String identityCheck) {
        plainLine(identityCheck, 200, "the identity check");
        accounts.lockGuard();
        Account account = accounts.findByIdForUpdate(find(email).id()).orElseThrow();
        if (!account.isStaff()) {
            throw new Refused("staff recovery is for staff accounts; a donor is given a password reset");
        }
        return recovered(Actor.operator(operator), account, identityCheck).credential();
    }

    /**
     * A display name or an identity check typed in an operator command (contract 0.12.1): 1 to
     * {@code max} characters and the rule of the screens. The command has already removed the spaces
     * at either end; anything else that breaks the rule is refused before anything changes.
     */
    private static void plainLine(String value, int max, String what) {
        if (value == null || value.isEmpty() || value.codePointCount(0, value.length()) > max) {
            throw new Refused(what + " must be 1 to " + max + " characters");
        }
        if (!TextRules.plainLine(value)) {
            throw new Refused(what + " has white space at either end, a tab, a line break, another control character, or a character that "
                    + "changes the direction of text or shows as nothing; nothing was changed");
        }
    }

    public void setEnabled(String email, boolean enabled, String operator) {
        accounts.lockGuard();
        Account account = accounts.findByIdForUpdate(find(email).id()).orElseThrow();
        enabledSet(Actor.operator(operator), account, enabled);
    }

    public void setCanDisburse(String email, boolean canDisburse, String operator) {
        accounts.lockGuard();
        Account account = accounts.findByIdForUpdate(find(email).id()).orElseThrow();
        if (!account.role().equals("admin")) {
            throw new Refused("the disbursement permission is set on administrators only; a super administrator always has it");
        }
        canDisburseSet(Actor.operator(operator), account, canDisburse);
    }

    @Transactional(readOnly = true)
    public List<Account> listStaff() {
        return accounts.findStaff();
    }

    /** Whether the staff changes are emailed on this server (SA 5.4): the operator command says so when they are not. */
    @Transactional(readOnly = true)
    public boolean emailing() {
        return mail.sending();
    }

    private Account find(String email) {
        return accounts.findByNormalizedEmail(String.valueOf(email).toLowerCase(Locale.ROOT))
                .orElseThrow(() -> new Refused("no account has that address"));
    }

    // ------------------------------------------------------------------ the changes, for both
    //
    // Each runs in the caller's transaction, which already holds the guard and the target's row
    // where the change needs them, and writes its audit record in that transaction: the record
    // and what it describes commit together or not at all.

    /** Creates an account, enabled and not activated, with its activation credential. Empty when the address is taken. */
    Optional<Issued> created(Actor actor, String email, String displayName, String role, String locale, boolean canDisburse) {
        Instant now = clock.now();
        Optional<Long> id = accounts.insertIfAbsent(Keys.accountPublicId(), email, email.toLowerCase(Locale.ROOT), displayName, locale, role, false, now);
        if (id.isEmpty()) {
            return Optional.empty();
        }
        if (canDisburse) {
            accounts.setCanDisburse(id.get(), true);
        }
        Issued issued = issue(id.get(), "activation", ACTIVATION_VALIDITY, now);
        Map<String, String> details = new LinkedHashMap<>();
        details.put("role", role);
        if (role.equals("admin")) {
            details.put("can_disburse", String.valueOf(canDisburse));
        }
        auditService.recordWithin(actor.on("account.created", id.get(), details));
        mail.staffAdded(actor.who(), accounts.findById(id.get()).orElseThrow(), canDisburse);
        return Optional.of(issued);
    }

    /** A new activation credential for an account that is not activated (SA 4.5); the earlier ones are cancelled. */
    Issued activationIssued(Actor actor, Account account) {
        Issued issued = issue(account.id(), "activation", ACTIVATION_VALIDITY, clock.now());
        auditService.recordWithin(actor.on("credential.issued", account.id(), Map.of("purpose", "activation")));
        mail.activationLinkIssued(actor.who(), account);
        return issued;
    }

    /** A password-reset credential (I&S 8.5, SA 4.6). Emailed to the super administrators for a staff account only (D10). */
    Issued resetIssued(Actor actor, Account account, String identityCheck) {
        Issued issued = issue(account.id(), "password_reset", RESET_VALIDITY, clock.now());
        auditService.recordWithin(actor.on("credential.issued", account.id(), Map.of("purpose", "password_reset", "identity_check", identityCheck)));
        if (account.isStaff()) {
            mail.linkIssued(actor.who(), account, false, identityCheck);
        }
        return issued;
    }

    /** A recovery (I&S 8.5, SA 4.7), on a locked staff account, with the guard held. */
    Issued recovered(Actor actor, Account account, String identityCheck) {
        Instant now = clock.now();
        accounts.removeSecondFactor(account.id());
        accounts.removePassword(account.id());
        accounts.setActivation(account.id(), false, null);
        accounts.raiseSecurityVersion(account.id());
        keepASuperAdministrator(account, actor, "staff_recovery");
        sessions.endAllOf(account, null);
        // With the password invalidated, the emailed reset and address-change links lead nowhere they should (SA 4.7).
        accounts.endPasswordLinks(account.id(), now);
        Issued issued = issue(account.id(), "staff_recovery", ACTIVATION_VALIDITY, now);
        auditService.recordWithin(actor.on("account.staff_recovery", account.id(), Map.of("identity_check", identityCheck)));
        mail.linkIssued(actor.who(), account, true, identityCheck);
        return issued;
    }

    /** Disables or enables a locked account, with the guard held. */
    void enabledSet(Actor actor, Account account, boolean enabled) {
        Instant now = clock.now();
        accounts.setEnabled(account.id(), enabled);
        accounts.raiseSecurityVersion(account.id());
        if (!enabled) {
            keepASuperAdministrator(account, actor, "disable");
            accounts.cancelCredentials(account.id(), now);
            // Every emailed link of the account ends and its queued emails are abandoned (contract/email.md 3).
            accounts.endEmailOf(account.id(), now);
        }
        sessions.endAllOf(account, null);
        auditService.recordWithin(actor.on(enabled ? "account.enabled" : "account.disabled", account.id(),
                Map.of("old", String.valueOf(account.enabled()), "new", String.valueOf(enabled))));
        if (account.isStaff()) {
            mail.enabledChanged(actor.who(), account, enabled);
        }
    }

    /** Sets the disbursement permission of a locked administrator, with the guard held; their sessions end. */
    void canDisburseSet(Actor actor, Account account, boolean canDisburse) {
        accounts.setCanDisburse(account.id(), canDisburse);
        accounts.raiseSecurityVersion(account.id());
        sessions.endAllOf(account, null);
        auditService.recordWithin(actor.on("account.can_disburse_changed", account.id(),
                Map.of("old", String.valueOf(account.canDisburse()), "new", String.valueOf(canDisburse))));
        mail.canDisburseChanged(actor.who(), account, canDisburse);
    }

    private Issued issue(long accountId, String purpose, Duration validity, Instant now) {
        String credential = Keys.oneTimeCredential();
        Instant expires = now.plus(validity);
        accounts.issueCredential(accountId, purpose, Keys.sha256(credential), now, expires);
        return new Issued(credential, purpose, expires);
    }

    /** Called while holding the guard, after a change that may have removed a usable super administrator. */
    private void keepASuperAdministrator(Account account, Actor actor, String action) {
        if (accounts.guard().bootstrapped() && accounts.usableSuperAdministrators() == 0) {
            // Recorded in a transaction of its own: the refusal stands while the change rolls back.
            AuditEvent refused = AuditEvent.of("account.last_super_administrator_refused", Outcome.REFUSED).target(account.id())
                    .details(Map.of("action", action));
            auditService.record(actor.accountId() == null ? refused.operator(actor.operator())
                    : refused.account(actor.accountId()).request(actor.address(), actor.requestId()));
            throw new Refused("refused: this would leave no usable super administrator. Create and enroll another one first.");
        }
    }
}
