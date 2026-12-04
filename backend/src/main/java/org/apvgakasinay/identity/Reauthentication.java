package org.apvgakasinay.identity;

import java.time.Instant;
import java.util.Map;
import java.util.regex.Pattern;
import org.apvgakasinay.audit.AuditService;
import org.apvgakasinay.audit.AuditService.AuditEvent;
import org.apvgakasinay.audit.AuditService.Outcome;
import org.apvgakasinay.identity.internal.Account;
import org.apvgakasinay.identity.internal.AccountRepository;
import org.apvgakasinay.identity.internal.IdentityClock;
import org.apvgakasinay.identity.internal.IdentityService;
import org.apvgakasinay.identity.internal.Keys;
import org.apvgakasinay.identity.internal.MfaService;
import org.apvgakasinay.identity.internal.PasswordHasher;
import org.apvgakasinay.identity.internal.PasswordPolicy;
import org.apvgakasinay.identity.internal.Throttle;
import org.apvgakasinay.identity.internal.Totp;
import org.apvgakasinay.shared.ApiCaller;
import org.apvgakasinay.shared.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The re-check of contract/super-administration.md 2: the account's password and a fresh code
 * from its authenticator application, asked by every change of payment methods and staff.
 *
 * <p>In two parts (2.3), so that no password is hashed while a change holds its locks:
 *
 * <ol>
 * <li>{@link #password}, before the change's transaction, after every other check of step 8
 *     that comes before it: the account's password counter (429), then the password (401
 *     {@code invalid_credentials}). A refusal, its counter and its {@code reauth.refused}
 *     record are written in transactions of their own and stand.
 * <li>{@link #code}, last inside the change's transaction, after its locks and the state checks
 *     repeated under them: the password hash is still the one just checked, then the account's
 *     second-factor counter (429), then the code with the conditional update of I&S 5.2 (401
 *     {@code mfa_code_invalid}). A refusal is returned, not thrown: the change's transaction then
 *     commits holding only the counted attempt and the refusal's record, and the caller answers
 *     the refusal once it has committed. A failure after the code is accepted rolls the code
 *     back with the change.
 * </ol>
 *
 * <p>The counters are those of sign-in and {@code POST /auth/mfa/recovery-codes} and count
 * failures only: an attempt is counted before its secret is checked and given back when the
 * secret is right. The account's own row is never locked here; the code's conditional update is
 * the only exclusive lock the re-check takes. Neither secret is ever logged, recorded, emailed or
 * returned.
 */
@Component
public class Reauthentication {

    /** The event of a refused re-check (7, D14): audited, never emailed. */
    public static final String REFUSED = "reauth.refused";

    private static final Pattern CODE = Pattern.compile("^[0-9]{6}$");

    /** What the request carried in {@code reauth}. Never shown. */
    public record Secrets(String currentPassword, String code) {

        @Override
        public String toString() {
            return "Secrets[not shown]";
        }
    }

    /** A password found right for one change, by one account, with the code still to check. Never shown. */
    public static final class Checked {

        private final long accountId;
        private final String hash;
        private final String code;
        private final String operation;
        private final ApiCaller caller;

        private Checked(long accountId, String hash, String code, String operation, ApiCaller caller) {
            this.accountId = accountId;
            this.hash = hash;
            this.code = code;
            this.operation = operation;
            this.caller = caller;
        }

        public long accountId() {
            return accountId;
        }

        @Override
        public String toString() {
            return "Checked[" + operation + "]";
        }
    }

    /**
     * How the code part ended. {@code refusal} is null when the code was accepted; otherwise
     * {@code password}, {@code code} or {@code throttled}, which {@link #exception} answers.
     */
    public record Verdict(String refusal, long retryAfter) {

        static final Verdict ACCEPTED = new Verdict(null, 0);

        public boolean accepted() {
            return refusal == null;
        }

        /** The answer of a refusal, given after the transaction that recorded it has committed. */
        public ApiException exception() {
            return switch (refusal) {
                case "password" -> IdentityService.invalidCredentials();
                case "code" -> MfaService.codeInvalid();
                case "throttled" -> Throttle.tooMany(retryAfter);
                default -> throw new IllegalStateException("the code was accepted");
            };
        }
    }

    private final AccountRepository accounts;
    private final Throttle throttle;
    private final PasswordHasher hasher;
    private final Keys keys;
    private final AuditService audit;
    private final IdentityClock clock;

    public Reauthentication(AccountRepository accounts, Throttle throttle, PasswordHasher hasher, Keys keys, AuditService audit,
                            IdentityClock clock) {
        this.accounts = accounts;
        this.throttle = throttle;
        this.hasher = hasher;
        this.keys = keys;
        this.audit = audit;
        this.clock = clock;
    }

    /**
     * Reads {@code reauth} of a request body at step 7 (super-administration.md 2.1): an object
     * with exactly {@code currentPassword} (1 to 128 characters, nothing else judged) and
     * {@code code} (six digits: a recovery code is refused here, 400).
     */
    public static Secrets secrets(Object value) {
        if (value == null) {
            throw ApiException.invalid("reauth", "required", "reauth is required");
        }
        if (!(value instanceof Map<?, ?> object)) {
            throw ApiException.invalid("reauth", "invalid_type", "reauth must be an object");
        }
        for (Object name : object.keySet()) {
            if (!"currentPassword".equals(name) && !"code".equals(name)) {
                String text = String.valueOf(name);
                throw ApiException.invalid(text.length() > 64 ? "body" : "reauth." + text, "unknown_field", "Unknown property");
            }
        }
        Object password = object.get("currentPassword");
        if (password == null) {
            throw ApiException.invalid("reauth.currentPassword", "required", "reauth.currentPassword is required");
        }
        if (!(password instanceof String text)) {
            throw ApiException.invalid("reauth.currentPassword", "invalid_type", "reauth.currentPassword must be text");
        }
        int length = text.codePointCount(0, text.length());
        if (length == 0) {
            throw ApiException.invalid("reauth.currentPassword", "required", "reauth.currentPassword is required");
        }
        if (length > 128) {
            throw ApiException.invalid("reauth.currentPassword", "too_long", "reauth.currentPassword is too long");
        }
        Object code = object.get("code");
        if (code == null) {
            throw ApiException.invalid("reauth.code", "required", "reauth.code is required");
        }
        if (!(code instanceof String digits)) {
            throw ApiException.invalid("reauth.code", "invalid_type", "reauth.code must be text");
        }
        if (!CODE.matcher(digits).matches()) {
            // A recovery code works only at sign-in (2.1).
            throw ApiException.invalid("reauth.code", "invalid_format", "reauth.code is six digits from the authenticator application");
        }
        return new Secrets(text, digits);
    }

    /**
     * The first part: the password, before the change's transaction. Called with no transaction
     * active, after the checks of step 8 that come before it.
     *
     * @param operation the operation's identifier in the contract, for the audit record of a refusal
     */
    public Checked password(ApiCaller caller, Secrets secrets, String operation) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("the password of the re-check is checked before the change's transaction, never inside one");
        }
        Account account = caller.signedIn() ? accounts.findById(caller.accountId()).orElse(null) : null;
        if (account == null || !account.enabled() || account.securityVersion() != caller.securityVersion()) {
            throw ApiException.of(HttpStatus.UNAUTHORIZED, "unauthenticated", "Sign-in required");
        }
        String counter = IdentityService.passwordCounter(account);
        long wait = throttle.count(Throttle.PASSWORD_BY_ACCOUNT, counter);
        if (wait > 0) {
            audit.record(refusal(account.id(), caller, operation, "throttled"));
            throw Throttle.tooMany(wait);
        }
        String hash = accounts.passwordHash(account.id()).orElse(null);
        // Hashing follows I&S 3: the hasher's cap and its 503 included.
        if (!hasher.matches(PasswordPolicy.normalize(secrets.currentPassword()), hash)) {
            audit.record(refusal(account.id(), caller, operation, "password"));
            throw IdentityService.invalidCredentials();
        }
        throttle.forgive(Throttle.PASSWORD_BY_ACCOUNT, counter);
        return new Checked(account.id(), hash, secrets.code(), operation, caller);
    }

    /**
     * The second part: the code, last inside the change's transaction, after its locks and the
     * state checks repeated under them. A refusal is recorded in that transaction and returned:
     * the caller makes no change, lets the transaction commit, then throws
     * {@link Verdict#exception()}.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Verdict code(Checked checked) {
        long id = checked.accountId;
        if (!checked.hash.equals(accounts.passwordHash(id).orElse(null))) {
            // The password changed since it was checked: the one given is no longer the account's.
            audit.recordWithin(refusal(id, checked.caller, checked.operation, "password"));
            return new Verdict("password", 0);
        }
        String counter = MfaService.secondFactorCounter(id);
        long wait = throttle.countWithin(Throttle.SECOND_FACTOR_BY_ACCOUNT, counter);
        if (wait > 0) {
            audit.recordWithin(refusal(id, checked.caller, checked.operation, "throttled"));
            return new Verdict("throttled", wait);
        }
        if (!acceptTotp(id, checked.code, clock.now())) {
            audit.recordWithin(refusal(id, checked.caller, checked.operation, "code"));
            return new Verdict("code", 0);
        }
        throttle.forgiveWithin(Throttle.SECOND_FACTOR_BY_ACCOUNT, counter);
        return Verdict.ACCEPTED;
    }

    /** A code from the authenticator application, once: the conditional update of I&S 5.2. Never a recovery code. */
    private boolean acceptTotp(long accountId, String code, Instant now) {
        AccountRepository.TotpRow row = accounts.totp(accountId).orElse(null);
        if (row == null || !row.active()) {
            return false;
        }
        long step = Totp.matchingStep(keys.decrypt(row.secretEncrypted()), code, now);
        return step >= 0 && accounts.acceptStep(accountId, step);
    }

    private static AuditEvent refusal(long accountId, ApiCaller caller, String operation, String reason) {
        return AuditEvent.of(REFUSED, Outcome.REFUSED).account(accountId).request(caller.address(), caller.requestId())
                .details(Map.of("operation", operation, "reason", reason));
    }
}
