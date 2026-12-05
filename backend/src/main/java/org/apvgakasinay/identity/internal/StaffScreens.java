package org.apvgakasinay.identity.internal;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.BiFunction;
import org.apvgakasinay.identity.Reauthentication;
import org.apvgakasinay.identity.StaffAccess;
import org.apvgakasinay.identity.internal.email.EmailSettings;
import org.apvgakasinay.shared.ApiCaller;
import org.apvgakasinay.shared.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The staff screens of contract/super-administration.md 4, for a super administrator holding
 * {@code staff.manage}. They act on administrators only: a super administrator's account is the
 * operator's (409 {@code staff_operator_only}), a donor's is answered as an unknown one (404
 * {@code staff_not_found}).
 *
 * <p>Every change follows step 8 of section 6 in this order: the rows (404, 409), then the
 * password of the re-check, before any transaction; then one transaction that takes its locks in
 * the order of 6.1 (the guard of I&S 8.6, the actor's own row in share mode, the target's row
 * exclusively after its role was read without a lock), repeats the state checks under them,
 * checks the code last, and only then makes the change through {@link StaffAdministration}, which
 * writes its audit record and queues its emails in the same transaction. A refused code commits
 * the counted attempt and its record alone, and is answered once that has committed.
 */
@Component
public class StaffScreens {

    /** The link of 4.3: the page that already takes reset links, with the credential in the fragment only. */
    static final String SET_PASSWORD = "/auth/set-password#";

    /** A staff account as the list shows it (4.2). No secret, counter, session or client address. */
    public record StaffView(String id, String email, String displayName, String role, boolean canDisburse, String state, boolean mfaEnrolled,
                            PendingLink pendingLink, Instant createdAt) {
    }

    /** That an unused, unexpired one-time credential exists: its purpose and expiry, never the credential. */
    public record PendingLink(String purpose, Instant expiresAt) {
    }

    /** The one answer that carries a link (4.3, D15). Never logged. */
    public record Link(String purpose, String link, Instant expiresAt) {

        @Override
        public String toString() {
            return "Link[" + purpose + "]";
        }
    }

    /** The six changes on an existing account, each with the states it applies to (4.5 to 4.8). */
    public enum Change {
        ACTIVATION("issueStaffActivationLink", Set.of("not_activated")),
        PASSWORD_RESET("issueStaffPasswordReset", Set.of("active")),
        RECOVERY("recoverStaffAccess", Set.of("active", "not_activated")),
        CAN_DISBURSE("setStaffCanDisburse", Set.of("active", "not_activated", "disabled")),
        DISABLE("disableStaffAccount", Set.of("active", "not_activated")),
        ENABLE("enableStaffAccount", Set.of("disabled"));

        private final String operation;
        private final Set<String> states;

        Change(String operation, Set<String> states) {
            this.operation = operation;
            this.states = states;
        }
    }

    private final AccountRepository accounts;
    private final StaffAdministration staff;
    private final Reauthentication reauth;
    private final StaffAccess access;
    private final IdentityClock clock;
    private final EmailSettings email;
    private final TransactionTemplate transaction;
    private final TransactionTemplate reading;

    public StaffScreens(AccountRepository accounts, StaffAdministration staff, Reauthentication reauth, StaffAccess access, IdentityClock clock,
                        EmailSettings email, PlatformTransactionManager transactions) {
        this.accounts = accounts;
        this.staff = staff;
        this.reauth = reauth;
        this.access = access;
        this.clock = clock;
        this.email = email;
        this.transaction = new TransactionTemplate(transactions);
        this.reading = new TransactionTemplate(transactions);
        this.reading.setReadOnly(true);
    }

    // ------------------------------------------------------------------ reading (4.2)

    /** In an ordinary transaction, as every staff read: the actor's row is read in share mode (I&S 6.3). */
    public List<StaffView> list(ApiCaller caller) {
        return transaction.execute(status -> {
            access.require(caller, "staff.manage");
            Instant now = clock.now();
            return accounts.staffRows(now).stream().map(StaffScreens::view).toList();
        });
    }

    static String state(Account account, boolean passwordSet, boolean mfaEnrolled) {
        if (!account.enabled()) {
            return "disabled";
        }
        return passwordSet && mfaEnrolled ? "active" : "not_activated";
    }

    private static StaffView view(AccountRepository.StaffRow row) {
        Account account = row.account();
        PendingLink pending = row.pendingPurpose() == null ? null : new PendingLink(row.pendingPurpose(), row.pendingExpiresAt());
        // A super administrator records disbursements by role: canDisburse is always false for them (4.2).
        return new StaffView(account.publicId(), account.email(), account.displayName(), account.role(),
                account.role().equals("admin") && account.canDisburse(), state(account, row.passwordSet(), row.mfaEnrolled()), row.mfaEnrolled(),
                pending, account.createdAt());
    }

    private StaffView viewOf(long accountId) {
        return view(accounts.staffRow(accountId, clock.now()).orElseThrow());
    }

    // ------------------------------------------------------------------ adding an administrator (4.4)

    public Link create(ApiCaller caller, String address, String displayName, boolean canDisburse, String locale, Reauthentication.Secrets secrets) {
        String normalized = address.toLowerCase(Locale.ROOT);
        // Step 8: the address (409), then the password.
        reading.executeWithoutResult(status -> {
            if (accounts.findByNormalizedEmail(normalized).isPresent()) {
                throw accountExists();
            }
        });
        Reauthentication.Checked checked = reauth.password(caller, secrets, "createStaffAccount");
        Result<StaffAdministration.Issued> result = transaction.execute(status -> {
            accounts.lockGuard();
            StaffAdministration.Actor actor = actor(caller);
            if (accounts.findByNormalizedEmail(normalized).isPresent()) {
                throw accountExists();
            }
            Reauthentication.Verdict verdict = reauth.code(checked);
            if (!verdict.accepted()) {
                return Result.refused(verdict);
            }
            // A sign-up does not take the guard: an address taken meanwhile rolls the code back with the rest.
            return Result.of(staff.created(actor, address, displayName, "admin", locale, canDisburse).orElseThrow(StaffScreens::accountExists));
        });
        return link(result.get());
    }

    // ------------------------------------------------------------------ the changes on an account (4.5 to 4.8)

    public Link activation(ApiCaller caller, String accountId, Reauthentication.Secrets secrets) {
        return link(change(caller, accountId, Change.ACTIVATION, null, secrets, (actor, target) -> staff.activationIssued(actor, target)));
    }

    public Link passwordReset(ApiCaller caller, String accountId, String identityCheck, Reauthentication.Secrets secrets) {
        return link(change(caller, accountId, Change.PASSWORD_RESET, null, secrets, (actor, target) -> staff.resetIssued(actor, target, identityCheck)));
    }

    public Link recovery(ApiCaller caller, String accountId, String identityCheck, Reauthentication.Secrets secrets) {
        return link(change(caller, accountId, Change.RECOVERY, null, secrets, (actor, target) -> staff.recovered(actor, target, identityCheck)));
    }

    public StaffView canDisburse(ApiCaller caller, String accountId, boolean canDisburse, Reauthentication.Secrets secrets) {
        return change(caller, accountId, Change.CAN_DISBURSE, canDisburse, secrets, (actor, target) -> {
            staff.canDisburseSet(actor, target, canDisburse);
            return viewOf(target.id());
        });
    }

    public StaffView disable(ApiCaller caller, String accountId, Reauthentication.Secrets secrets) {
        return change(caller, accountId, Change.DISABLE, null, secrets, (actor, target) -> {
            staff.enabledSet(actor, target, false);
            return viewOf(target.id());
        });
    }

    public StaffView enable(ApiCaller caller, String accountId, Reauthentication.Secrets secrets) {
        return change(caller, accountId, Change.ENABLE, null, secrets, (actor, target) -> {
            staff.enabledSet(actor, target, true);
            return viewOf(target.id());
        });
    }

    /**
     * One change on an existing account, in the order of section 6 and the locks of 6.1.
     *
     * @param canDisburse the value asked for, for {@link Change#CAN_DISBURSE}; null otherwise
     */
    private <T> T change(ApiCaller caller, String accountId, Change change, Boolean canDisburse, Reauthentication.Secrets secrets,
                         BiFunction<StaffAdministration.Actor, Account, T> apply) {
        // Step 8, the rows: the account (404), a super administrator (409), its state (409).
        reading.executeWithoutResult(status -> {
            Account target = target(accountId);
            refuseUnlessAllowed(target, change, canDisburse);
        });
        Reauthentication.Checked checked = reauth.password(caller, secrets, change.operation);
        Result<T> result = transaction.execute(status -> {
            // 6.1: the guard, then the actor's own row in share mode, then the target.
            accounts.lockGuard();
            StaffAdministration.Actor actor = actor(caller);
            // The role is read first, without a lock: a super administrator is answered without being locked.
            Account unlocked = target(accountId);
            Account target = accounts.findByIdForUpdate(unlocked.id()).orElseThrow(StaffScreens::notFound);
            if (!target.role().equals("admin")) {
                throw target.isStaff() ? operatorOnly() : notFound();
            }
            // Under the locks, the state checks again: a change of state since they were first made uses no code.
            refuseUnlessAllowed(target, change, canDisburse);
            Reauthentication.Verdict verdict = reauth.code(checked);
            if (!verdict.accepted()) {
                return Result.refused(verdict);
            }
            return Result.of(apply.apply(actor, target));
        });
        return result.get();
    }

    /** The account the path names: 404 unless staff, the same answer as an unknown one; 409 for a super administrator. */
    private Account target(String accountId) {
        Account account = accounts.findByPublicId(accountId).orElseThrow(StaffScreens::notFound);
        if (!account.isStaff()) {
            throw notFound();
        }
        if (account.role().equals("super_admin")) {
            throw operatorOnly();
        }
        return account;
    }

    private void refuseUnlessAllowed(Account target, Change change, Boolean canDisburse) {
        String state = state(target, accounts.passwordHash(target.id()).isPresent(), accounts.hasActiveTotp(target.id()));
        boolean allowed = change.states.contains(state) && (change != Change.CAN_DISBURSE || target.canDisburse() != canDisburse);
        if (!allowed) {
            throw ApiException.of(HttpStatus.CONFLICT, "staff_state_conflict", "The account is not in the required state");
        }
    }

    /** The actor's own row, in share mode, still enabled, unchanged and holding the permission (I&S 6.3). */
    private StaffAdministration.Actor actor(ApiCaller caller) {
        StaffAccess.Actor actor = access.require(caller, "staff.manage");
        return StaffAdministration.Actor.account(actor.id(), actor.displayName(), caller.address(), caller.requestId());
    }

    private Link link(StaffAdministration.Issued issued) {
        return new Link(issued.purpose(), email.publicOrigin() + SET_PASSWORD + issued.credential(), issued.expiresAt());
    }

    static ApiException notFound() {
        return ApiException.of(HttpStatus.NOT_FOUND, "staff_not_found", "Staff account not found");
    }

    static ApiException operatorOnly() {
        return ApiException.of(HttpStatus.CONFLICT, "staff_operator_only", "Only the operator command changes a super administrator's account");
    }

    static ApiException accountExists() {
        return ApiException.of(HttpStatus.CONFLICT, "account_exists", "An account with this address already exists");
    }

    /** What the change's transaction ended with: the change, or a refused code to answer once it has committed. */
    private record Result<T>(T value, Reauthentication.Verdict refusal) {

        static <T> Result<T> of(T value) {
            return new Result<>(value, null);
        }

        static <T> Result<T> refused(Reauthentication.Verdict verdict) {
            return new Result<>(null, verdict);
        }

        T get() {
            if (refusal != null) {
                throw refusal.exception();
            }
            return value;
        }
    }
}
