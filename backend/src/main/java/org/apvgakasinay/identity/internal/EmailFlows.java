package org.apvgakasinay.identity.internal;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.apvgakasinay.audit.AuditService;
import org.apvgakasinay.identity.GiftMail;
import org.apvgakasinay.identity.internal.email.EmailFormats;
import org.apvgakasinay.identity.internal.email.EmailMessage;
import org.apvgakasinay.identity.internal.email.EmailOutbox;
import org.apvgakasinay.identity.internal.email.EmailOutbox.Category;
import org.apvgakasinay.identity.internal.email.EmailSettings;
import org.apvgakasinay.identity.internal.email.Wording;
import org.apvgakasinay.shared.ApiException;
import org.apvgakasinay.shared.Language;
import org.apvgakasinay.site.SiteService;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Everything contract/email.md asks of the identity module: sign-up with address proof (4),
 * password reset by email (5), gift emails to an account or a guest (6), changing and proving the
 * address (7), and the security notices (8).
 *
 * <p>An email is queued by an outbox row written in the transaction of the change it is about
 * (2.2): nothing here talks to the mail server, so no answer waits for it or depends on it.
 * Operations that may send email answer the same for every address after the same work; the
 * per-recipient limits hold an email back without changing the answer (9). Nothing typed by a
 * requester who has not proved the address reaches it (2.5).
 */
@Component
public class EmailFlows implements GiftMail {

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(EmailFlows.class);

    static final Duration SIGNUP_LIFETIME = Duration.ofHours(24);
    static final Duration RESET_LIFETIME = Duration.ofMinutes(30);
    static final Duration CHANGE_LIFETIME = Duration.ofHours(24);
    static final int UNSOLICITED_PER_HOUR = 3;
    static final int UNSOLICITED_PER_DAY = 6;
    static final int GIFT_PER_DAY = 5;

    public static final Throttle.Limit EMAIL_REQUESTS_BY_ADDRESS = new Throttle.Limit("email.request.address", Duration.ofHours(1), 5, null);
    public static final Throttle.Limit CHANGES_BY_ACCOUNT_HOURLY = new Throttle.Limit("email.change.account.h", Duration.ofHours(1), 3, null);
    public static final Throttle.Limit CHANGES_BY_ACCOUNT_DAILY = new Throttle.Limit("email.change.account.d", Duration.ofDays(1), 10, null);
    public static final Throttle.Limit PROOFS_BY_ACCOUNT = new Throttle.Limit("email.prove.account", Duration.ofHours(1), 3, null);

    private final AccountRepository accounts;
    private final EmailRows rows;
    private final EmailOutbox outbox;
    private final EmailSettings settings;
    private final PasswordPolicy policy;
    private final PasswordHasher hasher;
    private final Throttle throttle;
    private final Keys keys;
    private final Sessions sessions;
    private final Audit audit;
    private final IdentityClock clock;
    private final SiteService site;
    private final TransactionTemplate transaction;
    private final org.apvgakasinay.identity.GiftNames giftNames;

    public EmailFlows(AccountRepository accounts, EmailRows rows, EmailOutbox outbox, EmailSettings settings, PasswordPolicy policy,
                      PasswordHasher hasher, Throttle throttle, Keys keys, Sessions sessions, Audit audit, IdentityClock clock, SiteService site,
                      PlatformTransactionManager transactions, org.apvgakasinay.identity.GiftNames giftNames) {
        this.accounts = accounts;
        this.rows = rows;
        this.outbox = outbox;
        this.settings = settings;
        this.policy = policy;
        this.hasher = hasher;
        this.throttle = throttle;
        this.keys = keys;
        this.sessions = sessions;
        this.audit = audit;
        this.clock = clock;
        this.site = site;
        this.transaction = new TransactionTemplate(transactions);
        this.giftNames = giftNames;
    }

    private Wording wording() {
        return new Wording(settings.publicOrigin());
    }

    private String link(String path, String token) {
        return settings.publicOrigin() + path + "#" + token;
    }

    private static Language language(String tag) {
        return "fr".equals(tag) ? Language.FR : Language.EN;
    }

    /** Today in the organisation's time zone: the day a notice names (2.5). */
    private LocalDate today() {
        return LocalDate.ofInstant(clock.now(), ZoneId.of(site.site().timezone()));
    }

    private String addressHashHex(String address) {
        return HexFormat.of().formatHex(outbox.addressHash(address));
    }

    private boolean unsolicitedHeld(String address, Instant now) {
        return outbox.unsolicitedLimitHolds(address, now, UNSOLICITED_PER_HOUR, UNSOLICITED_PER_DAY);
    }

    private static Map<String, String> details(String... pairs) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put(pairs[i], pairs[i + 1]);
        }
        return map;
    }

    // ------------------------------------------------------------------ 4. sign-up

    /**
     * Sign-up (4.1, 4.2, contract 0.8.1): the address and the language only. The request is
     * recorded and answered; the email worker then handles it ({@link #handleRequests}). The work
     * done before the answer is the same for every address: one row, sealed (E2 of the email review).
     */
    public void register(String email, String locale, Caller caller) {
        request("signup", email, locale, caller);
    }

    /**
     * Records a sign-up, resend or reset request in a transaction of its own. Nothing about the
     * address is read: whether it has an account, a pending sign-up or nothing is decided later,
     * by the email worker, so the answer's time cannot tell them apart (11).
     */
    private void request(String kind, String email, String locale, Caller caller) {
        Instant now = clock.now();
        transaction.executeWithoutResult(status -> rows.insertRequest(kind, email, locale, caller, now));
    }

    static final int REQUESTS_PER_RUN = 200;

    /**
     * Handles the sign-up, resend and reset requests waiting, oldest first, each in a transaction
     * of its own that also removes it. Run by the email worker before it sends. Returns how many
     * were handled. A request whose handling fails stays and is tried again at the next run; after
     * a few failures it is left alone, so it cannot hold up the others.
     */
    public int handleRequests() {
        return handleRequests(() -> false);
    }

    /**
     * As {@link #handleRequests()}, stopping before the next request once {@code stopping} says so
     * (the application is shutting down, R2 of the re-check): the request under way is finished in
     * its transaction, the rest wait for the next start. A failure while stopping is not counted
     * against the request, and is not an error: the database may already be going away.
     */
    public int handleRequests(java.util.function.BooleanSupplier stopping) {
        int handled = 0;
        for (int i = 0; i < REQUESTS_PER_RUN && !stopping.getAsBoolean() && !Thread.currentThread().isInterrupted(); i++) {
            long[] current = {-1};
            try {
                Boolean one = transaction.execute(status -> handleOneRequest(current));
                if (!Boolean.TRUE.equals(one)) {
                    break;
                }
                handled++;
            } catch (RuntimeException failure) {
                if (stopping.getAsBoolean()) {
                    LOG.info("Email: stopped while handling a request ({}); it is handled after the next start", failure.getClass().getSimpleName());
                    break;
                }
                // Never the exception's text: it may quote an address.
                LOG.error("Email: a request could not be handled ({})", failure.getClass().getSimpleName());
                if (current[0] >= 0) {
                    transaction.executeWithoutResult(status -> rows.requestFailed(current[0]));
                }
                break;
            }
        }
        return handled;
    }

    private boolean handleOneRequest(long[] current) {
        EmailRows.Request request = rows.takeRequest().orElse(null);
        if (request == null) {
            return false;
        }
        current[0] = request.id();
        String email;
        try {
            email = rows.address(request);
        } catch (org.apvgakasinay.identity.internal.email.OutboxCipher.KeyMissing missing) {
            // Recorded under a key no longer configured: dropped, as an outbox row would be (2.2).
            return true;
        }
        Caller caller = new Caller(request.clientAddress(), request.requestId());
        Instant now = clock.now();
        switch (request.kind()) {
            case "signup" -> registerWithin(email, request.locale(), caller, now);
            case "resend" -> resendWithin(email, caller, now);
            case "reset" -> requestResetWithin(email, caller, now);
            default -> throw new IllegalStateException("unknown email request kind");
        }
        return true;
    }

    /**
     * What a sign-up calls for, in the email worker's transaction: exactly one email is queued
     * (the sign-up link, or "you already have an account"), unless the per-recipient limit holds
     * it back, in which case nothing at all is recorded but the audit record.
     */
    private void registerWithin(String email, String locale, Caller caller, Instant now) {
        String normalized = email.toLowerCase(Locale.ROOT);
        Language language = language(locale);
        Account existing = accounts.findByNormalizedEmail(normalized).orElse(null);
        if (unsolicitedHeld(email, now)) {
            audit.eventWithin("account.sign_up", AuditService.Outcome.SUCCESS, null, caller, details("outcome", "not_sent_limit", "email_hash", addressHashHex(email)));
            return;
        }
        if (existing != null) {
            // The real owner is told, in their own account's language; nothing about the account changes.
            Language theirs = existing.locale() == null ? language : language(existing.locale());
            outbox.queue(new EmailOutbox.Queued("already_registered", Category.UNSOLICITED, existing.email(), existing.id(), null, null,
                    wording().alreadyRegistered(theirs, !existing.isStaff()), null, now), now);
            audit.eventWithin("account.sign_up", AuditService.Outcome.SUCCESS, null, caller, details("outcome", "already_registered", "email_hash", addressHashHex(email)));
            return;
        }
        EmailRows.Recorded recorded = rows.insertPending(email, normalized, locale, now, now.plus(SIGNUP_LIFETIME));
        EmailRows.Issued issued = rows.issue("signup", recorded.id(), null, null, null, null, now, now.plus(SIGNUP_LIFETIME));
        outbox.queue(new EmailOutbox.Queued("signup", Category.UNSOLICITED, email, null, null, issued.id(),
                wording().confirmSignUp(language, link("/auth/verify-email", issued.token())), null, now), now);
        audit.eventWithin("account.sign_up", AuditService.Outcome.SUCCESS, null, caller,
                details("outcome", recorded.replaced() ? "pending_replaced" : "pending_recorded", "email_hash", addressHashHex(email)));
    }

    /** The pending sign-up a link names, if the link is a sign-up link that is alive. */
    private Optional<EmailRows.Pending> pendingOf(String token, Instant now) {
        return rows.find(token).filter(found -> found.purpose().equals("signup") && found.alive(now))
                .flatMap(link -> rows.pending(link.pendingSignupId()));
    }

    /**
     * Checks a sign-up link (4.4, contract 0.8.1): the address it was sent to, as typed. Does not
     * use the link, changes no session, records nothing; the per-address counter of link uses
     * was advanced at step 5.
     */
    public String checkSignUp(String token) {
        return pendingOf(token, clock.now()).map(EmailRows.Pending::email).orElseThrow(IdentityService::credentialInvalid);
    }

    /**
     * Finishes a sign-up (4.4, contract 0.8.1): the link's token, a display name and a new
     * password. The rules of the name and the password that need no address are step 7; then the
     * token, before any hashing; then the rule that a password must not be built from the address;
     * then, in one transaction, the link is used and the account created. On success the session
     * is signed in under a new identifier, exactly as a sign-in.
     */
    public IdentityService.SignIn confirmSignUp(String token, String displayName, String password, boolean staySignedIn,
                                                HttpServletRequest request, HttpServletResponse response, Caller caller) {
        return confirmSignUp(token, displayName, password, staySignedIn, false, request, response, caller);
    }

    /** As above, with the unticked box "Email me when a new case is published" (contract/case-administration.md 12.1). */
    public IdentityService.SignIn confirmSignUp(String token, String displayName, String password, boolean staySignedIn, boolean newCaseEmails,
                                                HttpServletRequest request, HttpServletResponse response, Caller caller) {
        policy.accept("password", password, List.of(displayName));
        Instant now = clock.now();
        EmailRows.Link link = rows.find(token).filter(found -> found.purpose().equals("signup") && found.alive(now)).orElse(null);
        EmailRows.Pending pending = link == null ? null : rows.pending(link.pendingSignupId()).orElse(null);
        if (pending == null) {
            audit.event("account.sign_up_confirmation", AuditService.Outcome.REFUSED, null, caller, details("reason", "link"));
            throw IdentityService.credentialInvalid();
        }
        String normalizedPassword = policy.accept("password", password, IdentityService.context(pending.email(), displayName));
        String hash = hasher.hash(normalizedPassword);
        Account created = transaction.execute(status -> {
            EmailRows.Pending locked = rows.lockPending(pending.id()).orElse(null);
            if (locked == null || !rows.use(link.id(), now)) {
                return null;
            }
            Optional<Long> id = rows.insertVerifiedDonor(Keys.accountPublicId(), locked.email(), locked.normalized(), displayName,
                    locked.locale(), now);
            if (id.isEmpty()) {
                // An account for the address was created meanwhile: nothing is created (4.4).
                status.setRollbackOnly();
                return null;
            }
            accounts.setPassword(id.get(), hash, now);
            if (newCaseEmails) {
                rows.setNewCaseEmails(id.get(), true);
            }
            // Every other pending sign-up of the address, and its links, end with this one.
            rows.deletePendingFor(locked.normalized());
            audit.eventWithin("account.sign_up_confirmed", AuditService.Outcome.SUCCESS, id.get(), caller);
            return accounts.findById(id.get()).orElseThrow();
        });
        if (created == null) {
            audit.event("account.sign_up_confirmation", AuditService.Outcome.REFUSED, null, caller, details("reason", "link"));
            throw IdentityService.credentialInvalid();
        }
        String attempted = HexFormat.of().formatHex(keys.throttleKeyHash("audit.email|" + created.email().toLowerCase(Locale.ROOT)));
        sessions.establish(request, response, created, SessionState.AUTHENTICATED, now, staySignedIn);
        return new IdentityService.SignIn(SessionState.AUTHENTICATED, created, null, attempted, staySignedIn);
    }

    /** Sends the sign-up link again (4.3): recorded and answered; the email worker handles it (E2). */
    public void resend(String email, Caller caller) {
        request("resend", email, "en", caller);
    }

    /** What a resend calls for, in the email worker's transaction: the newest pending sign-up of the address gets a new link and 24 more hours. */
    private void resendWithin(String email, Caller caller, Instant now) {
        String normalized = email.toLowerCase(Locale.ROOT);
        EmailRows.Pending pending = rows.newestPending(normalized, now).orElse(null);
        String outcome;
        if (pending == null) {
            outcome = "nothing";
        } else if (unsolicitedHeld(email, now)) {
            outcome = "not_sent_limit";
        } else {
            rows.invalidatePendingLinks(pending.id(), now);
            rows.extendPending(pending.id(), now.plus(SIGNUP_LIFETIME));
            EmailRows.Issued issued = rows.issue("signup", pending.id(), null, null, null, null, now, now.plus(SIGNUP_LIFETIME));
            outbox.queue(new EmailOutbox.Queued("signup", Category.UNSOLICITED, pending.email(), null, null, issued.id(),
                    wording().confirmSignUp(language(pending.locale()), link("/auth/verify-email", issued.token())), null, now), now);
            outcome = "sent";
        }
        audit.eventWithin("account.sign_up_resend", AuditService.Outcome.SUCCESS, null, caller, details("outcome", outcome, "email_hash", addressHashHex(email)));
    }

    // ------------------------------------------------------------------ 5. password reset

    /**
     * "Forgot your password" (5.1). The same answer and the same work for every address: the
     * request is recorded and answered; the email worker handles it (E2).
     */
    public void requestReset(String email, Caller caller) {
        request("reset", email, "en", caller);
    }

    /** What a reset request calls for, in the email worker's transaction. An enabled donor gets a link; a staff account gets "ask the operator"; anything else nothing. */
    private void requestResetWithin(String email, Caller caller, Instant now) {
        String normalized = email.toLowerCase(Locale.ROOT);
        Account account = accounts.findByNormalizedEmail(normalized).orElse(null);
        String outcome;
        if (account == null || !account.enabled()) {
            outcome = "nothing";
        } else if (unsolicitedHeld(account.email(), now)) {
            outcome = "not_sent_limit";
        } else if (account.isStaff()) {
            outbox.queue(new EmailOutbox.Queued("staff_reset", Category.UNSOLICITED, account.email(), account.id(), null, null,
                    wording().staffReset(language(account.locale())), null, now), now);
            outcome = "staff";
        } else {
            rows.invalidateAccountLinks(account.id(), List.of("reset"), now);
            EmailRows.Issued issued = rows.issue("reset", null, account.id(), null, null, null, now, now.plus(RESET_LIFETIME));
            outbox.queue(new EmailOutbox.Queued("reset", Category.UNSOLICITED, account.email(), account.id(), null, issued.id(),
                    wording().resetPassword(language(account.locale()), link("/auth/set-password", issued.token())), null, now), now);
            outcome = "sent";
        }
        audit.aboutWithin("account.reset_requested", AuditService.Outcome.SUCCESS, account == null ? null : account.id(), caller,
                details("outcome", outcome, "email_hash", addressHashHex(email)));
    }

    /** The reset link a token names, if it is one that may be redeemed now. */
    Optional<EmailRows.Link> resetLink(String token) {
        Instant now = clock.now();
        return rows.find(token).filter(link -> link.purpose().equals("reset") && link.alive(now));
    }

    /**
     * Sets the password with an emailed reset link (5.2), inside the transaction of
     * {@link IdentityService#setPassword}, with the account locked: uses the link, proves the
     * address, ends the account's other links and queues the notice. False when the link was used
     * meanwhile.
     */
    boolean redeemResetWithin(EmailRows.Link link, Account locked, Instant now) {
        if (!rows.use(link.id(), now)) {
            return false;
        }
        rows.markVerified(locked.id());
        rows.invalidateAccountLinks(locked.id(), List.of("reset", "change", "prove"), now);
        notice(locked, "password_reset", wording().passwordReset(language(locked.locale()), today()), now);
        return true;
    }

    // ------------------------------------------------------------------ 8. security notices, and what ends with a password change

    /** In the transaction of a password change: the reset and change links end, and the notice is queued (8). */
    void passwordChangedWithin(Account locked, Instant now) {
        rows.invalidateAccountLinks(locked.id(), List.of("reset", "change"), now);
        notice(locked, "password_changed", wording().passwordChanged(language(locked.locale()), today()), now);
    }

    /** In the transaction of a deletion, before the account is erased: the notice to the address it had, and every link ends. */
    void deletingWithin(Account locked, Instant now) {
        notice(locked, "account_deleted", wording().accountDeleted(language(locked.locale()), today()), now);
        rows.invalidateAccountLinks(locked.id(), List.of("reset", "change", "prove"), now);
        outbox.abandonFor(locked.id(), List.of("account_deleted"), "account_gone", now);
    }

    private void notice(Account account, String kind, EmailMessage message, Instant now) {
        if (!settings.enabled() || account.email() == null) {
            return;
        }
        outbox.queue(new EmailOutbox.Queued(kind, Category.NOTICE, account.email(), account.id(), null, null, message, null, now), now);
    }

    // ------------------------------------------------------------------ 7. the address

    /** Asks to change the address (7.1). Step 8: the password counters, the password, the change counters, then the rules. */
    public void requestChange(Account current, String currentPassword, String newEmail, Caller caller) {
        String normalizedNew = newEmail.toLowerCase(Locale.ROOT);
        if (normalizedNew.equals(current.email().toLowerCase(Locale.ROOT))) {
            throw ApiException.invalid("newEmail", "same_as_current", "newEmail is the current address");
        }
        String counter = IdentityService.passwordCounter(current);
        long wait = throttle.count(Throttle.PASSWORD_BY_ACCOUNT, counter);
        if (wait > 0) {
            throw Throttle.tooMany(wait);
        }
        String hash = accounts.passwordHash(current.id()).orElse(null);
        if (!hasher.matches(PasswordPolicy.normalize(currentPassword), hash)) {
            audit.event("account.email_change", AuditService.Outcome.FAILURE, current.id(), caller, details("reason", "invalid_credentials"));
            throw IdentityService.invalidCredentials();
        }
        throttle.forgive(Throttle.PASSWORD_BY_ACCOUNT, counter);
        for (Throttle.Limit limit : List.of(CHANGES_BY_ACCOUNT_HOURLY, CHANGES_BY_ACCOUNT_DAILY)) {
            long held = throttle.count(limit, String.valueOf(current.id()));
            if (held > 0) {
                throw Throttle.tooMany(held);
            }
        }
        Instant now = clock.now();
        transaction.executeWithoutResult(status -> {
            Account locked = accounts.findByIdForShare(current.id()).orElse(null);
            if (locked == null || !locked.enabled()) {
                return;
            }
            if (accounts.findByNormalizedEmail(normalizedNew).isPresent()) {
                // Nothing is sent, and the answer does not say so (7.1).
                audit.eventWithin("account.email_change", AuditService.Outcome.SUCCESS, locked.id(), caller, details("outcome", "address_taken"));
                return;
            }
            rows.invalidateAccountLinks(locked.id(), List.of("change"), now);
            EmailRows.Issued issued = rows.issue("change", null, locked.id(), null, null, newEmail, now, now.plus(CHANGE_LIFETIME));
            outbox.queue(new EmailOutbox.Queued("change", Category.ACCOUNT, newEmail, locked.id(), null, issued.id(),
                    wording().confirmNewAddress(language(locked.locale()), link("/auth/confirm-email", issued.token())), null, now), now);
            audit.eventWithin("account.email_change", AuditService.Outcome.SUCCESS, locked.id(), caller, details("outcome", "link_sent"));
        });
    }

    /** Asks for a link that proves the current address (7.3). Nothing is sent when it is proved already. */
    public void requestProof(Account current, Caller caller) {
        if (current.emailVerified()) {
            return;
        }
        long wait = throttle.count(PROOFS_BY_ACCOUNT, String.valueOf(current.id()));
        if (wait > 0) {
            throw Throttle.tooMany(wait);
        }
        Instant now = clock.now();
        transaction.executeWithoutResult(status -> {
            Account locked = accounts.findByIdForShare(current.id()).orElse(null);
            if (locked == null || !locked.enabled() || locked.emailVerified()) {
                return;
            }
            rows.invalidateAccountLinks(locked.id(), List.of("prove"), now);
            EmailRows.Issued issued = rows.issue("prove", null, locked.id(), null, null, null, now, now.plus(CHANGE_LIFETIME));
            outbox.queue(new EmailOutbox.Queued("prove", Category.ACCOUNT, locked.email(), locked.id(), null, issued.id(),
                    wording().proveAddress(language(locked.locale()), link("/auth/confirm-email", issued.token())), null, now), now);
            audit.eventWithin("account.email_proof_requested", AuditService.Outcome.SUCCESS, locked.id(), caller);
        });
    }

    /**
     * Confirms a change of address, or the proof of the current one, with its link (7.2, 7.3). A
     * change replaces the address, proves it, ends every session of the account and tells the old
     * address. Works in any session state.
     */
    public void confirmAddress(String token, HttpServletRequest request, Caller caller) {
        Instant now = clock.now();
        EmailRows.Link link = rows.find(token)
                .filter(found -> (found.purpose().equals("change") || found.purpose().equals("prove")) && found.alive(now)).orElse(null);
        if (link == null) {
            audit.event("account.email_confirmation", AuditService.Outcome.REFUSED, null, caller, details("reason", "link"));
            throw IdentityService.credentialInvalid();
        }
        Boolean done;
        try {
            done = transaction.execute(status -> {
                Account locked = accounts.findByIdForUpdate(link.accountId()).orElse(null);
                if (locked == null || !locked.enabled() || locked.email() == null || !rows.use(link.id(), now)) {
                    return false;
                }
                if (link.purpose().equals("prove")) {
                    rows.markVerified(locked.id());
                    audit.eventWithin("account.email_proved", AuditService.Outcome.SUCCESS, locked.id(), caller);
                    return true;
                }
                if (accounts.findByNormalizedEmail(link.newEmailNormalized()).isPresent()) {
                    status.setRollbackOnly();
                    return false;
                }
                String old = locked.email();
                rows.replaceEmail(locked.id(), link.newEmail());
                rows.deletePendingFor(link.newEmailNormalized());
                rows.invalidateAccountLinks(locked.id(), List.of("reset", "change", "prove"), now);
                accounts.raiseSecurityVersion(locked.id());
                sessions.endAllOf(locked, null);
                outbox.queue(new EmailOutbox.Queued("address_changed", Category.NOTICE, old, locked.id(), null, null,
                        wording().addressChanged(language(locked.locale()), today(), EmailFormats.masked(link.newEmail())), null, now), now);
                audit.eventWithin("account.email_changed", AuditService.Outcome.SUCCESS, locked.id(), caller,
                        details("old_email_hash", addressHashHex(old), "new_email_hash", addressHashHex(link.newEmail()), "sessions_ended", "all"));
                return true;
            });
        } catch (DuplicateKeyException taken) {
            done = false;
        }
        if (!Boolean.TRUE.equals(done)) {
            audit.about("account.email_confirmation", AuditService.Outcome.REFUSED, link.accountId(), caller, details("reason", "link"));
            throw IdentityService.credentialInvalid();
        }
        if (link.purpose().equals("change")) {
            Sessions.Identity identity = Sessions.identity(request.getSession(false));
            if (identity != null && identity.accountId() == link.accountId()) {
                Sessions.end(request);
            }
        }
    }

    // ------------------------------------------------------------------ 6. preferences and opt-out

    public boolean giftEmails(long accountId) {
        return rows.giftEmails(accountId);
    }

    public boolean setGiftEmails(long accountId, boolean on, Caller caller) {
        transaction.executeWithoutResult(status -> {
            boolean before = rows.giftEmails(accountId);
            rows.setGiftEmails(accountId, on);
            audit.eventWithin("account.gift_emails", AuditService.Outcome.SUCCESS, accountId, caller, details("from", String.valueOf(before), "to", String.valueOf(on)));
        });
        return on;
    }

    public boolean newCaseEmails(long accountId) {
        return rows.newCaseEmails(accountId);
    }

    /** The new-case switch (contract/case-administration.md 12.1): audited with its old and new value, like the gift switch. */
    public boolean setNewCaseEmails(long accountId, boolean on, Caller caller) {
        transaction.executeWithoutResult(status -> {
            boolean before = rows.newCaseEmails(accountId);
            rows.setNewCaseEmails(accountId, on);
            audit.eventWithin("account.new_case_emails", AuditService.Outcome.SUCCESS, accountId, caller,
                    details("from", String.valueOf(before), "to", String.valueOf(on)));
        });
        return on;
    }

    /** A guest's opt-out (6.3): every gift email to that address stops, for good. May be used again. */
    public void optOut(String token, Caller caller) {
        Instant now = clock.now();
        EmailRows.Link link = rows.find(token).filter(found -> found.purpose().equals("opt_out") && found.alive(now)).orElse(null);
        if (link == null) {
            audit.event("email.opt_out", AuditService.Outcome.REFUSED, null, caller, details("reason", "link"));
            throw IdentityService.credentialInvalid();
        }
        transaction.executeWithoutResult(status -> {
            rows.suppress(link.addressHash(), now);
            audit.eventWithin("email.opt_out", AuditService.Outcome.SUCCESS, null, caller, details("gift", giftNames.publicId(link.giftId())));
        });
    }

    /** The account's locale follows the language of its last signed-in use (2.5). */
    public void followLanguage(long accountId, Language language) {
        transaction.executeWithoutResult(status -> rows.setLocale(accountId, language.tag()));
    }

    // ------------------------------------------------------------------ GiftMail: in the donations module's transaction

    @Override
    public Outcome toAccount(long accountId, Gift gift) {
        if (!settings.enabled()) {
            return Outcome.NO_RECIPIENT;
        }
        Account account = accounts.findById(accountId).orElse(null);
        if (account == null || account.email() == null || !account.enabled() || !account.emailVerified()) {
            return Outcome.NO_RECIPIENT;
        }
        if (!rows.giftEmails(accountId)) {
            return Outcome.NOT_WANTED;
        }
        Instant now = clock.now();
        outbox.queue(new EmailOutbox.Queued("gift_" + gift.kind().name().toLowerCase(Locale.ROOT), Category.GIFT, account.email(), account.id(),
                gift.giftId(), null, wording().gift(gift, language(account.locale()), Wording.Recipient.ofAccount()),
                settings.publicOrigin() + "/account", now, gift.caseId(), null), now);
        return Outcome.QUEUED;
    }

    @Override
    public Outcome toGuest(String address, String language, Gift gift) {
        if (!settings.enabled() || address == null) {
            return Outcome.NO_RECIPIENT;
        }
        byte[] hash = outbox.addressHash(address);
        if (rows.suppressed(hash)) {
            return Outcome.NOT_WANTED;
        }
        Instant now = clock.now();
        if (outbox.queuedFor(address, List.of(Category.GIFT), now.minus(Duration.ofDays(1))) >= GIFT_PER_DAY) {
            return Outcome.LATER;
        }
        EmailRows.Issued optOut = rows.issue("opt_out", null, null, gift.giftId(), hash, null, now, null);
        String optOutUrl = link("/email/opt-out", optOut.token());
        outbox.queue(new EmailOutbox.Queued("gift_" + gift.kind().name().toLowerCase(Locale.ROOT), Category.GIFT, address, null, gift.giftId(),
                null, wording().gift(gift, language(language), Wording.Recipient.ofGuest(optOutUrl)), optOutUrl, now, gift.caseId(), null), now);
        return Outcome.QUEUED;
    }

    @Override
    public void retireOptOut(long giftId) {
        rows.retireOptOut(giftId, clock.now());
    }

    /** For the operator command email-test: queues nothing, the caller sends at once. */
    public EmailMessage testMessage(Language language) {
        return wording().test(language);
    }

    static ApiException emailUnavailable() {
        return ApiException.of(HttpStatus.FORBIDDEN, "email_unavailable", "This server does not send email");
    }
}
