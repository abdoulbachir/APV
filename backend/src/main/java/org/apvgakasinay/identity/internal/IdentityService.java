package org.apvgakasinay.identity.internal;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.apvgakasinay.audit.AuditService.Outcome;
import org.apvgakasinay.shared.ApiException;
import org.apvgakasinay.shared.DatabaseUnavailable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sign-up, sign-in, sign-out, password change and setting a password with a one-time credential.
 *
 * Not transactional as a whole, on purpose. Hashing a password takes tens of milliseconds and
 * megabytes of memory; it is done while holding no database connection. Only the few statements
 * that must succeed or fail together run in a transaction, and rate-limit counters and audit
 * records are written outside it, so they are kept whatever the outcome and no request ever
 * needs two connections at once.
 */
@Component
public class IdentityService {

    static final Duration ENROLLMENT_WINDOW = Duration.ofMinutes(60);
    private static final Logger LOG = LoggerFactory.getLogger(IdentityService.class);

    /**
     * The outcome of a successful password check. {@code attempted} is the keyed hash under
     * which the audit log names the address that was typed.
     */
    public record SignIn(SessionState state, Account account, Instant pendingExpiresAt, String attempted) {
    }

    private final AccountRepository accounts;
    private final PasswordPolicy policy;
    private final PasswordHasher hasher;
    private final Throttle throttle;
    private final Keys keys;
    private final Sessions sessions;
    private final Audit audit;
    private final IdentityClock clock;
    private final TransactionTemplate transaction;

    public IdentityService(AccountRepository accounts, PasswordPolicy policy, PasswordHasher hasher, Throttle throttle, Keys keys,
                           Sessions sessions, Audit audit, IdentityClock clock, PlatformTransactionManager transactions) {
        this.accounts = accounts;
        this.policy = policy;
        this.hasher = hasher;
        this.throttle = throttle;
        this.keys = keys;
        this.sessions = sessions;
        this.audit = audit;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactions);
    }

    static ApiException invalidCredentials() {
        return ApiException.of(HttpStatus.UNAUTHORIZED, "invalid_credentials", "Invalid credentials");
    }

    static ApiException unauthenticated() {
        return ApiException.of(HttpStatus.UNAUTHORIZED, "unauthenticated", "Sign-in required");
    }

    /** The answer a request gets when its session, and so the token it sent, no longer exists. */
    static ApiException sessionEnded() {
        return ApiException.of(HttpStatus.FORBIDDEN, "csrf_invalid", "Missing or invalid CSRF token");
    }

    static ApiException credentialInvalid() {
        return ApiException.of(HttpStatus.BAD_REQUEST, "credential_invalid", "Invalid or expired credential");
    }

    /**
     * The key of the password counter "per email or account": the normalized address, in every
     * operation that checks a password, so sign-in, password change and recovery-code
     * regeneration draw on one budget, and an unknown address has a counter like any other.
     */
    static String passwordCounter(Account account) {
        return account.email().toLowerCase(Locale.ROOT);
    }

    /** What a password sign-in found once the account was read again under its row lock. */
    private record Checked(Account account, boolean hasFactor, boolean windowClosed) {
    }

    static List<String> context(String email, String displayName) {
        return List.of(email.substring(0, Math.max(0, email.indexOf('@'))), displayName);
    }

    /**
     * Sign-up. The same work is done and the same answer is given whether or not the address
     * already had an account: the password is always hashed, and an existing account is left
     * untouched.
     */
    public void register(String email, String password, String displayName, String locale, Caller caller) {
        String normalizedPassword = policy.accept("password", password, context(email, displayName));
        String hash = hasher.hash(normalizedPassword);
        Instant now = clock.now();
        Optional<Long> created = transaction.execute(status -> {
            Optional<Long> id = accounts.insertIfAbsent(Keys.accountPublicId(), email, email.toLowerCase(Locale.ROOT),
                    displayName, locale, "donor", true, now);
            id.ifPresent(accountId -> accounts.setPassword(accountId, hash, now));
            return id;
        });
        // Whether an account was created is recorded here and nowhere the requester can see.
        audit.event("account.sign_up", Outcome.SUCCESS, created.orElse(null), caller, Map.of("created", String.valueOf(created.isPresent())));
    }

    /**
     * Password sign-in. A wrong password, an unknown address, a disabled account and a staff
     * account that is not activated all end in the same refusal after the same work.
     *
     * On success the session of this request has been changed in memory and nothing more: it
     * is stored, and the sign-in recorded, by {@link #confirmSignIn}.
     */
    public SignIn login(String email, String password, HttpServletRequest request, HttpServletResponse response, Caller caller) {
        String normalizedEmail = email.toLowerCase(Locale.ROOT);
        String pair = normalizedEmail + "|" + caller.address();
        // The attempt is counted before the password is looked at.
        // The audit log names the address attempted by a keyed hash, never in clear.
        String attempted = java.util.HexFormat.of().formatHex(keys.throttleKeyHash("audit.email|" + normalizedEmail));
        refuseIfThrottled(Throttle.PASSWORD_BY_EMAIL_AND_ADDRESS, pair, null, caller, attempted);
        refuseIfThrottled(Throttle.PASSWORD_BY_ACCOUNT, normalizedEmail, null, caller, attempted);

        Instant now = clock.now();
        Account account = accounts.findByNormalizedEmail(normalizedEmail).orElse(null);
        String hash = account == null ? null : accounts.passwordHash(account.id()).orElse(null);
        String normalizedPassword = PasswordPolicy.normalize(password);
        boolean accepted = hasher.matches(normalizedPassword, hash);

        // A hash made with weaker parameters is replaced. The new hash is computed here, holding no connection.
        String upgraded = accepted && hasher.needsUpgrade(hash) ? hasher.hash(normalizedPassword) : null;

        // What was verified above was read without a lock. Before anything is granted or written,
        // the account is read again under its row lock: if it was disabled, recovered, reset or
        // given a new password meanwhile, the password just verified is not its password any more,
        // and this request must neither sign in nor write anything derived from the old state.
        Checked checked = !accepted ? null : transaction.execute(status -> {
            Account locked = accounts.findByIdForUpdate(account.id()).orElse(null);
            if (locked == null || locked.securityVersion() != account.securityVersion()
                    || !hash.equals(accounts.passwordHash(locked.id()).orElse(null))) {
                return null;
            }
            if (!locked.enabled() || !locked.activated()) {
                return null;
            }
            boolean hasFactor = locked.isStaff() && accounts.hasActiveTotp(locked.id());
            if (locked.isStaff() && !hasFactor && !locked.enrollmentWindowOpen(now)) {
                // The enrollment window closed with no second factor: the account is not activated any more.
                accounts.removePassword(locked.id());
                accounts.setActivation(locked.id(), false, null);
                accounts.raiseSecurityVersion(locked.id());
                sessions.endAllOf(locked, null);
                return new Checked(locked, false, true);
            }
            if (upgraded != null) {
                accounts.replacePasswordHash(locked.id(), hash, upgraded);
            }
            return new Checked(locked, hasFactor, false);
        });
        if (checked != null && checked.windowClosed()) {
            audit.event("account.enrollment_window_closed", Outcome.REFUSED, account.id(), caller);
        }
        if (checked == null || checked.windowClosed()) {
            audit.event("session.sign_in", Outcome.FAILURE, account == null ? null : account.id(), caller, Map.of("email_hash", attempted));
            throw invalidCredentials();
        }

        throttle.clear(Throttle.PASSWORD_BY_EMAIL_AND_ADDRESS, pair);
        throttle.forgive(Throttle.PASSWORD_BY_ACCOUNT, normalizedEmail);
        Account current = checked.account();
        boolean hasFactor = checked.hasFactor();

        SessionState state = !current.isStaff() ? SessionState.AUTHENTICATED
                : hasFactor ? SessionState.MFA_REQUIRED : SessionState.MFA_ENROLLMENT_REQUIRED;
        // The session is issued for the account as it was under the lock, with that security version.
        sessions.establish(request, response, current, state, now);
        return new SignIn(state, current, state.pending() ? now.plus(Sessions.PENDING) : null, attempted);
    }

    /**
     * Completes a sign-in: stores the session, and only then records the sign-in as a success.
     *
     * Verifying a password takes time, and the session the request arrived with can be ended
     * meanwhile, by a sign-out sent at the same moment. A session that no longer exists
     * cannot be signed in. That is found out here, before anything is answered: the request
     * is refused exactly as it would have been had it arrived just after the sign-out, 403
     * csrf_invalid, because the token it sent belonged to a session that is gone. Nobody is
     * signed in, no cookie is issued, and the audit log says refused, not success.
     *
     * Storing the session sends the start of the answer. The record of the success is the one
     * thing written after that; when it cannot be written the answer is finished all the same
     * and an error line stands in for the record.
     */
    public void confirmSignIn(SignIn signIn, HttpServletRequest request, HttpServletResponse response, Caller caller) {
        if (!sessions.storeNow(request, response)) {
            audit.event("session.sign_in", Outcome.REFUSED, signIn.account().id(), caller,
                    Map.of("reason", "session_ended", "email_hash", signIn.attempted()));
            throw sessionEnded();
        }
        try {
            audit.event("session.sign_in", Outcome.SUCCESS, signIn.account().id(), caller,
                    Map.of("state", signIn.state().code(), "email_hash", signIn.attempted()));
        } catch (RuntimeException unrecorded) {
            // The session is stored and the first bytes of the answer, its status and the cookie,
            // have left: neither can be taken back. Failing now would cut the answer short and
            // change nothing of that. So the answer is finished, and this line says what the
            // audit log could not be given.
            String unavailable = DatabaseUnavailable.reasonEvenWhileCommitting(unrecorded);
            if (unavailable != null) {
                LOG.error("Audit record not written for session.sign_in success, state {}, account {}: {}, request {}",
                        signIn.state().code(), signIn.account().id(), unavailable, caller.requestId());
            } else {
                LOG.error("Audit record not written for session.sign_in success, state {}, account {}, request {}",
                        signIn.state().code(), signIn.account().id(), caller.requestId(), unrecorded);
            }
        }
    }

    /**
     * Ends the session this request was sent for, whatever identifier it has by now.
     *
     * The session is the one the request resolved when it arrived, the one whose token step 4
     * checked, and it is named by the identifier it had then, not by the session the request
     * still holds when it gets here. A sign-in, a second factor or a password change that
     * finished while this request was running has given the session a new identifier, and a
     * password change has also raised the security version, so step 6 has already dropped the
     * session from this request: here there is then no session to end, and the one the person
     * is signed in with lives on under its new identifier. Every replaced identifier is
     * recorded with its session (migration V4), which is how it is found.
     *
     * The identifier is never read from the Cookie header. A header can hold a second value of
     * the session cookie, and what such a value names is not this request's session.
     */
    public void logout(HttpServletRequest request, Caller caller) {
        String arrivedWith = Sessions.arrivedWith(request);
        Sessions.Identity identity = Sessions.identity(request.getSession(false));
        Sessions.end(request);
        if (arrivedWith != null) {
            // In a transaction, as every write of a request is: that is where it is noted as done (shared/RequestWork).
            transaction.executeWithoutResult(status -> sessions.endSuccessorOf(arrivedWith));
        }
        if (identity != null) {
            audit.event("session.sign_out", Outcome.SUCCESS, identity.accountId(), caller);
        }
    }

    /**
     * Changes the signed-in person's own password. Every other session of the account ends;
     * this one continues under a new identifier.
     */
    public void changePassword(Account current, String currentPassword, String newPassword,
                               HttpServletRequest request, HttpServletResponse response, Caller caller) {
        // Body validation comes before the current password is looked at.
        String normalizedNew = policy.accept("newPassword", newPassword, context(current.email(), current.displayName()));
        String counter = passwordCounter(current);
        refuseIfThrottled(Throttle.PASSWORD_BY_ACCOUNT, counter, current.id(), caller, null);

        String hash = accounts.passwordHash(current.id()).orElse(null);
        if (!hasher.matches(PasswordPolicy.normalize(currentPassword), hash)) {
            // About the secret only: the session stays exactly as it was.
            audit.event("account.password_change", Outcome.FAILURE, current.id(), caller);
            throw invalidCredentials();
        }
        throttle.forgive(Throttle.PASSWORD_BY_ACCOUNT, counter);
        if (hasher.matches(normalizedNew, hash)) {
            throw ApiException.invalid("newPassword", "same_as_current", "newPassword must differ from the current password");
        }
        String newHash = hasher.hash(normalizedNew);

        HttpSession session = request.getSession(false);
        Sessions.Identity identity = Sessions.identity(session);
        Instant now = clock.now();
        Account updated = transaction.execute(status -> {
            // The row lock makes this wait for, or be seen by, a change of the account made at the same moment.
            Account locked = accounts.findByIdForUpdate(current.id()).orElse(null);
            if (locked == null || !locked.enabled() || locked.securityVersion() != identity.securityVersion()
                    || !hash.equals(accounts.passwordHash(locked.id()).orElse(null))) {
                return null;
            }
            accounts.setPassword(locked.id(), newHash, now);
            accounts.raiseSecurityVersion(locked.id());
            sessions.endAllOf(locked, session.getId());
            return accounts.findById(locked.id()).orElseThrow();
        });
        if (updated == null) {
            // The identity was revoked while this request was running.
            Sessions.end(request);
            throw unauthenticated();
        }
        sessions.establish(request, response, updated, SessionState.AUTHENTICATED, identity.signedInAt());
        audit.event("account.password_change", Outcome.SUCCESS, updated.id(), caller, Map.of("sessions_ended", "others"));
    }

    /**
     * Sets a password with a one-time credential issued by the operator. A wrong, malformed,
     * expired or already used credential is refused the same way. It signs nobody in.
     */
    public void setPassword(String credential, String newPassword, Caller caller) {
        // Rules that need no knowledge of the account come first.
        policy.accept("newPassword", newPassword, List.of());
        Instant now = clock.now();
        byte[] credentialHash = Keys.sha256(credential);
        AccountRepository.Redeemed pending = accounts.peekCredential(credentialHash, now).orElse(null);
        Account account = pending == null ? null : accounts.findById(pending.accountId()).orElse(null);
        if (account == null || !account.enabled()) {
            audit.event("credential.redeem", Outcome.REFUSED, account == null ? null : account.id(), caller);
            throw credentialInvalid();
        }
        String normalized = policy.accept("newPassword", newPassword, context(account.email(), account.displayName()));
        String hash = hasher.hash(normalized);

        boolean redeemed = Boolean.TRUE.equals(transaction.execute(status -> {
            accounts.lockGuard();
            Account locked = accounts.findByIdForUpdate(account.id()).orElseThrow();
            // Used once: of two simultaneous redemptions only one changes the row.
            if (!locked.enabled() || accounts.redeemCredential(credentialHash, now).isEmpty()) {
                return false;
            }
            accounts.setPassword(locked.id(), hash, now);
            boolean needsEnrollment = locked.isStaff() && !accounts.hasActiveTotp(locked.id());
            // Only a credential opens the enrollment window; a password alone never does.
            accounts.setActivation(locked.id(), true, needsEnrollment ? now.plus(ENROLLMENT_WINDOW) : null);
            accounts.raiseSecurityVersion(locked.id());
            sessions.endAllOf(locked, null);
            return true;
        }));
        if (!redeemed) {
            audit.event("credential.redeem", Outcome.REFUSED, account.id(), caller);
            throw credentialInvalid();
        }
        audit.event("credential.redeem", Outcome.SUCCESS, account.id(), caller, Map.of("purpose", pending.purpose(), "sessions_ended", "all"));
    }

    private void refuseIfThrottled(Throttle.Limit limit, String key, Long accountId, Caller caller, String attempted) {
        long wait = throttle.count(limit, key);
        if (wait > 0) {
            audit.event("session.throttled", Outcome.REFUSED, accountId, caller,
                    attempted == null ? Map.of("limit", limit.scope()) : Map.of("limit", limit.scope(), "email_hash", attempted));
            throw Throttle.tooMany(wait);
        }
    }
}
