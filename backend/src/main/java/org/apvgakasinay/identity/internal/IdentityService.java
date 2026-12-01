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
import org.apvgakasinay.identity.AccountDeletion;
import org.apvgakasinay.shared.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sign-up, sign-in, sign-out, password change and setting a password with a one-time credential.
 *
 * Not transactional as a whole, on purpose. Hashing a password takes tens of milliseconds and
 * megabytes of memory; it is done while holding no database connection. Only the few statements
 * that must succeed or fail together run in a transaction. Rate-limit counters, and the audit
 * records of refusals and failures, are written outside it, so they are kept whatever the
 * outcome and no request ever needs two connections at once.
 *
 * The audit record of a success is different: it is written in the same transaction as what it
 * describes. An account is never changed without its record, and since the session is changed
 * only after that transaction has committed, a session is never established or continued on
 * the strength of a change whose record is missing. A sign-in changes no account; what its
 * record describes is the session, so it is written in the transaction that stores the session
 * ({@link Sessions#withTheSession}).
 */
@Component
public class IdentityService {

    static final Duration ENROLLMENT_WINDOW = Duration.ofMinutes(60);

    /**
     * The outcome of a successful password check. {@code attempted} is the keyed hash under
     * which the audit log names the address that was typed.
     */
    public record SignIn(SessionState state, Account account, Instant pendingExpiresAt, String attempted, boolean staysSignedIn) {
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
    private final org.springframework.beans.factory.ObjectProvider<AccountDeletion> deletionListeners;
    private final PictureService pictures;
    private final EmailFlows email;

    public IdentityService(AccountRepository accounts, PasswordPolicy policy, PasswordHasher hasher, Throttle throttle, Keys keys,
                           Sessions sessions, Audit audit, IdentityClock clock, PlatformTransactionManager transactions,
                           org.springframework.beans.factory.ObjectProvider<AccountDeletion> deletionListeners, PictureService pictures,
                           EmailFlows email) {
        this.email = email;
        this.deletionListeners = deletionListeners;
        this.pictures = pictures;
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
     * Sign-up (contract/email.md 4): no account until the emailed link is used with the password
     * chosen here. The same work is done and the same answer is given whatever the address: the
     * password is always hashed, an existing account is left untouched and its owner is told by
     * email instead.
     */
    public void register(String emailAddress, String password, String displayName, String locale, Caller caller) {
        email.register(emailAddress, password, displayName, locale, caller);
    }

    /**
     * Password sign-in. A wrong password, an unknown address, a disabled account and a staff
     * account that is not activated all end in the same refusal after the same work.
     *
     * On success the session of this request has been changed in memory and nothing more: it
     * is stored, and the sign-in recorded with it, by {@link #confirmSignIn}.
     */
    public SignIn login(String email, String password, boolean staySignedIn, HttpServletRequest request, HttpServletResponse response,
                        Caller caller) {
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
                audit.eventWithin("account.enrollment_window_closed", Outcome.REFUSED, locked.id(), caller);
                return new Checked(locked, false, true);
            }
            if (upgraded != null) {
                accounts.replacePasswordHash(locked.id(), hash, upgraded);
            }
            return new Checked(locked, hasFactor, false);
        });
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
        // "Stay signed in" has an effect on a donor's session only (donor-accounts.md 4).
        boolean stays = staySignedIn && state == SessionState.AUTHENTICATED && !current.isStaff();
        sessions.establish(request, response, current, state, now, stays);
        return new SignIn(state, current, state.pending() ? now.plus(Sessions.PENDING) : null, attempted, stays);
    }

    /**
     * Completes a sign-in: stores the session and, in the same transaction, the record of the
     * sign-in as a success and the pending sign-in of a staff account.
     *
     * Verifying a password takes time, and the session the request arrived with can be ended
     * meanwhile, by a sign-out sent at the same moment. A session that no longer exists
     * cannot be signed in. That is found out here, before anything is answered: the request
     * is refused exactly as it would have been had it arrived just after the sign-out, 403
     * csrf_invalid, because the token it sent belonged to a session that is gone. Nobody is
     * signed in, no cookie is issued, and the audit log says refused, not success.
     *
     * One transaction for the three: the session is stored exactly when its record is. When
     * either cannot be written, neither is, nobody is signed in and the browser's cookie is
     * left as it was. Storing the session sends the start of the answer, and nothing is
     * written after it.
     */
    public void confirmSignIn(SignIn signIn, HttpServletRequest request, HttpServletResponse response, Caller caller) {
        storeSignedIn("session.sign_in", signIn, request, response, caller);
    }

    /**
     * Completes the sign-in that finishing a sign-up gives (contract/email.md 4.4): as
     * {@link #confirmSignIn}, recorded as its own event, since no password was checked: the
     * emailed link was the proof.
     */
    public void confirmSignUpSession(SignIn signIn, HttpServletRequest request, HttpServletResponse response, Caller caller) {
        storeSignedIn("session.signed_in_by_sign_up", signIn, request, response, caller);
    }

    private void storeSignedIn(String event, SignIn signIn, HttpServletRequest request, HttpServletResponse response, Caller caller) {
        sessions.withTheSession(() -> audit.eventWithin(event, Outcome.SUCCESS, signIn.account().id(), caller,
                Map.of("state", signIn.state().code(), "email_hash", signIn.attempted(), "stay_signed_in", String.valueOf(signIn.staysSignedIn()))));
        if (!sessions.storeNow(request, response)) {
            audit.event(event, Outcome.REFUSED, signIn.account().id(), caller,
                    Map.of("reason", "session_ended", "email_hash", signIn.attempted()));
            throw sessionEnded();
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
            // The account's reset and change links end, and the owner is told (contract/email.md 3, 8).
            email.passwordChangedWithin(locked, now);
            audit.eventWithin("account.password_change", Outcome.SUCCESS, locked.id(), caller, Map.of("sessions_ended", "others"));
            return accounts.findById(locked.id()).orElseThrow();
        });
        if (updated == null) {
            // The identity was revoked while this request was running.
            Sessions.end(request);
            throw unauthenticated();
        }
        // The last thing, with the change and its record already stored: nothing after this can fail but the session's own write.
        // A stay-signed-in session keeps its choice and its absolute deadline: a password change never makes a session last longer.
        sessions.establish(request, response, updated, SessionState.AUTHENTICATED, identity.signedInAt(), identity.staySignedIn());
    }

    /**
     * Deletes the signed-in donor's own account (contract/donor-accounts.md 5). The permission was
     * checked at step 6. Here, step 8: the password counters, the password, then, in one
     * transaction with its audit record, everything the deletion does. Every session of the
     * account ends, this one included.
     *
     * @return the storage key of the picture that was removed, for its file to be deleted once this has committed
     */
    public String deleteAccount(Account current, String currentPassword, boolean hideNameOnGifts, HttpServletRequest request, Caller caller) {
        String counter = passwordCounter(current);
        refuseIfThrottled(Throttle.PASSWORD_BY_ACCOUNT, counter, current.id(), caller, null);
        String hash = accounts.passwordHash(current.id()).orElse(null);
        if (!hasher.matches(PasswordPolicy.normalize(currentPassword), hash)) {
            // About the secret only: the session stays exactly as it was.
            audit.event("account.deletion_refused", Outcome.FAILURE, current.id(), caller, Map.of("reason", "invalid_credentials"));
            throw invalidCredentials();
        }
        throttle.forgive(Throttle.PASSWORD_BY_ACCOUNT, counter);

        Sessions.Identity identity = Sessions.identity(request.getSession(false));
        Instant now = clock.now();
        Deletion done = transaction.execute(status -> {
            // The exclusive lock makes every write of this account made at the same moment either
            // commit before the deletion or wait for it and be refused (I&S 6.3).
            Account locked = accounts.findByIdForUpdate(current.id()).orElse(null);
            if (locked == null || !locked.enabled() || locked.isStaff() || identity == null
                    || locked.securityVersion() != identity.securityVersion() || !hash.equals(accounts.passwordHash(locked.id()).orElse(null))) {
                return null;
            }
            AccountDeletion.Effect effect = AccountDeletion.Effect.NONE;
            for (AccountDeletion listener : deletionListeners) {
                effect = AccountDeletion.sum(effect, listener.deleting(locked.id(), hideNameOnGifts, now));
            }
            Deletion deletion = new Deletion(effect, pictures.discardWithin(locked.id(), now).orElse(null));
            // The notice goes to the address the account had, queued before the address is erased (contract/email.md 8).
            email.deletingWithin(locked, now);
            accounts.cancelCredentials(locked.id(), now);
            accounts.removePassword(locked.id());
            accounts.erase(locked.id(), now);
            sessions.endAllOf(locked, null);
            Map<String, String> details = new java.util.LinkedHashMap<>();
            details.put("gifts_unlinked", String.valueOf(deletion.effect().giftsUnlinked()));
            details.put("hide_name_on_gifts", String.valueOf(hideNameOnGifts));
            details.put("listings_changed", String.valueOf(deletion.effect().listingsHidden()));
            details.put("picture_removed", String.valueOf(deletion.pictureKey() != null));
            details.put("sessions_ended", "all");
            audit.eventWithin("account.deleted", Outcome.SUCCESS, locked.id(), caller, details);
            return deletion;
        });
        Sessions.end(request);
        if (done == null) {
            // The identity was revoked while this request was running.
            throw unauthenticated();
        }
        return done.pictureKey();
    }

    /** What the deletion's transaction did besides the account: the other modules' effect and the picture removed. */
    private record Deletion(AccountDeletion.Effect effect, String pictureKey) {
    }

    /**
     * Sets a password with a one-time credential issued by the operator. A wrong, malformed,
     * expired or already used credential is refused the same way. It signs nobody in.
     */
    public void setPassword(String credential, String newPassword, Caller caller) {
        // Rules that need no knowledge of the account come first.
        policy.accept("newPassword", newPassword, List.of());
        // An emailed reset link's token is sent as the credential (contract/email.md 5.2).
        Optional<EmailRows.Link> resetLink = email.resetLink(credential);
        if (resetLink.isPresent()) {
            setPasswordByLink(resetLink.get(), newPassword, caller);
            return;
        }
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
            audit.eventWithin("credential.redeem", Outcome.SUCCESS, locked.id(), caller, Map.of("purpose", pending.purpose(), "sessions_ended", "all"));
            return true;
        }));
        if (!redeemed) {
            audit.event("credential.redeem", Outcome.REFUSED, account.id(), caller);
            throw credentialInvalid();
        }
    }

    /**
     * Sets a donor's password with an emailed reset link (contract/email.md 5.2): the same rules as
     * the operator's credential, and every session of the account ends. Using the link proves the
     * address; the account's other links end; a notice is queued.
     */
    private void setPasswordByLink(EmailRows.Link link, String newPassword, Caller caller) {
        Account account = accounts.findById(link.accountId()).orElse(null);
        if (account == null || !account.enabled() || account.isStaff() || account.email() == null) {
            audit.event("credential.redeem", Outcome.REFUSED, account == null ? null : account.id(), caller, Map.of("purpose", "email_reset"));
            throw credentialInvalid();
        }
        String normalized = policy.accept("newPassword", newPassword, context(account.email(), account.displayName()));
        String hash = hasher.hash(normalized);
        Instant now = clock.now();
        boolean redeemed = Boolean.TRUE.equals(transaction.execute(status -> {
            Account locked = accounts.findByIdForUpdate(account.id()).orElse(null);
            if (locked == null || !locked.enabled() || locked.isStaff() || !email.redeemResetWithin(link, locked, now)) {
                return false;
            }
            accounts.setPassword(locked.id(), hash, now);
            accounts.raiseSecurityVersion(locked.id());
            sessions.endAllOf(locked, null);
            audit.eventWithin("credential.redeem", Outcome.SUCCESS, locked.id(), caller, Map.of("purpose", "email_reset", "sessions_ended", "all"));
            return true;
        }));
        if (!redeemed) {
            audit.event("credential.redeem", Outcome.REFUSED, account.id(), caller, Map.of("purpose", "email_reset"));
            throw credentialInvalid();
        }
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
