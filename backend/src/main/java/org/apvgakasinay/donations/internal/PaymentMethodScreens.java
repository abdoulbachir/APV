package org.apvgakasinay.donations.internal;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import org.apvgakasinay.donations.internal.PaymentMethodAdministration.Actor;
import org.apvgakasinay.donations.internal.PaymentMethodAdministration.Attestation;
import org.apvgakasinay.donations.internal.PaymentMethodAdministration.Definition;
import org.apvgakasinay.donations.internal.PaymentMethodRepository.Details;
import org.apvgakasinay.donations.internal.PaymentMethodRepository.Localized;
import org.apvgakasinay.donations.internal.PaymentMethodRepository.Method;
import org.apvgakasinay.identity.Reauthentication;
import org.apvgakasinay.identity.StaffAccess;
import org.apvgakasinay.shared.ApiCaller;
import org.apvgakasinay.shared.ApiException;
import org.apvgakasinay.shared.Timestamps;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The payment-method screens of contract/super-administration.md 3, for a super administrator
 * holding {@code payment_methods.manage}.
 *
 * <p>Every change follows step 8 of section 6 in this order: the rows (404, 409), then the
 * password of the re-check, before any transaction; then one transaction that takes its locks in
 * the order of 6.1 (the actor's own row in share mode, then the method's row, or every method's
 * row for a creation or an order), repeats the state checks under them, checks the code last, and
 * only then makes the change through {@link PaymentMethodAdministration}, which writes its audit
 * record and queues its emails in the same transaction. A refused code commits the counted
 * attempt and its record alone, and is answered once that has committed.
 */
@Component
public class PaymentMethodScreens {

    static final String PERMISSION = "payment_methods.manage";

    /**
     * Taken by a creation and an order before they lock every method's row: with no method yet
     * there is no row to lock, and two creations must still get consecutive positions (6.1).
     */
    private static final long THE_SET_OF_METHODS = 0x61707670_6d736574L;

    private final PaymentMethodRepository methods;
    private final PaymentMethodAdministration administration;
    private final Reauthentication reauth;
    private final StaffAccess access;
    private final DonationSettings settings;
    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final TransactionTemplate reading;

    public PaymentMethodScreens(PaymentMethodRepository methods, PaymentMethodAdministration administration, Reauthentication reauth,
                                StaffAccess access, DonationSettings settings, JdbcClient jdbc, PlatformTransactionManager transactions) {
        this.methods = methods;
        this.administration = administration;
        this.reauth = reauth;
        this.access = access;
        this.settings = settings;
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactions);
        this.reading = new TransactionTemplate(transactions);
        this.reading.setReadOnly(true);
    }

    /** Outside dev and test every activation carries the eligibility attestation (3.6). */
    public boolean attestationRequired() {
        return !settings.development();
    }

    /** Today in the organization's time zone: an attestation is not dated after it (3.6). */
    public LocalDate today() {
        return administration.today();
    }

    // ------------------------------------------------------------------ reading (3.1)

    /** In an ordinary transaction, as every staff read: the actor's row is read in share mode (I&S 6.3). */
    public Views.AdminPaymentMethodList list(ApiCaller caller) {
        return transaction.execute(status -> {
            access.require(caller, PERMISSION);
            return listView();
        });
    }

    public Views.AdminPaymentMethod one(ApiCaller caller, String methodId) {
        return transaction.execute(status -> {
            access.require(caller, PERMISSION);
            Method method = methods.method(methodId).orElseThrow(PaymentMethodScreens::notFound);
            return view(method);
        });
    }

    private Views.AdminPaymentMethodList listView() {
        Set<String> named = methods.namedByAGift();
        List<Method> all = methods.methods();
        List<Details> current = new ArrayList<>();
        for (Method method : all) {
            methods.currentDetails(method.id()).ifPresent(current::add);
        }
        Map<Long, String> publishers = publishers(current);
        List<Views.AdminPaymentMethod> views = new ArrayList<>();
        for (Method method : all) {
            Details details = current.stream().filter(d -> d.methodId().equals(method.id())).findFirst().orElse(null);
            views.add(view(method, !named.contains(method.id()), details == null ? null : version(details, publishers), null));
        }
        return new Views.AdminPaymentMethodList(views);
    }

    /** One method with its history, newest first: the single read and the answer to every change (3.7). */
    private Views.AdminPaymentMethod view(Method method) {
        List<Details> all = new ArrayList<>(methods.allDetails(method.id()));
        all.sort(Comparator.comparingInt(Details::revision).reversed());
        Map<Long, String> publishers = publishers(all);
        List<Views.DetailsVersion> history = all.stream().map(d -> version(d, publishers)).toList();
        Views.DetailsVersion current = all.stream().filter(d -> d.supersededAt() == null).findFirst().map(d -> version(d, publishers)).orElse(null);
        return view(method, !methods.namedByAGift(method.id()), current, history);
    }

    private static Views.AdminPaymentMethod view(Method method, boolean currencyChangeable, Views.DetailsVersion current, List<Views.DetailsVersion> history) {
        Views.Attestation attestation = method.eligibilityCheckedBy() == null || method.eligibilityCheckedOn() == null || method.eligibilityNotes() == null
                ? null : new Views.Attestation(method.eligibilityCheckedBy(), method.eligibilityCheckedOn().toString(), method.eligibilityNotes());
        return new Views.AdminPaymentMethod(method.id(), new Localized(method.nameEn(), method.nameFr()), method.position(), method.currency(),
                currencyChangeable, method.active(), attestation, current, history, Timestamps.format(method.createdAt()));
    }

    private static Views.DetailsVersion version(Details details, Map<Long, String> publishers) {
        return new Views.DetailsVersion(details.publicId(), details.revision(), Timestamps.format(details.publishedAt()),
                details.publishedByAccountId() == null ? null : publishers.get(details.publishedByAccountId()),
                details.supersededAt() == null ? null : Timestamps.format(details.supersededAt()), details.instructions(), details.recipient());
    }

    /** The display names of the accounts that published these versions (3.1 {@code publishedBy}). */
    private Map<Long, String> publishers(List<Details> versions) {
        Set<Long> ids = new HashSet<>();
        versions.stream().map(Details::publishedByAccountId).filter(Objects::nonNull).forEach(ids::add);
        Map<Long, String> names = new java.util.HashMap<>();
        access.actors(ids).forEach((id, actor) -> names.put(id, actor.displayName()));
        return names;
    }

    // ------------------------------------------------------------------ creating (3.2) and ordering (3.3)

    public Views.AdminPaymentMethod create(ApiCaller caller, String id, String nameEn, String nameFr, String currency, Reauthentication.Secrets secrets) {
        // Step 8: an identifier ever used (409), then the password.
        reading.executeWithoutResult(status -> {
            if (methods.method(id).isPresent()) {
                throw exists();
            }
        });
        Reauthentication.Checked checked = reauth.password(caller, secrets, "createPaymentMethod");
        Result<Views.AdminPaymentMethod> result = transaction.execute(status -> {
            Actor actor = actor(caller);
            List<Method> all = lockTheSet();
            if (all.stream().anyMatch(method -> method.id().equals(id))) {
                throw exists();
            }
            Reauthentication.Verdict verdict = reauth.code(checked);
            if (!verdict.accepted()) {
                return Result.refused(verdict);
            }
            // D3: last in the display order, read under the locks, so two creations get consecutive positions.
            int position = all.stream().mapToInt(Method::position).max().orElse(0) + 1;
            if (!administration.created(actor, id, nameEn, nameFr, position, currency)) {
                throw exists();
            }
            return Result.of(view(methods.method(id).orElseThrow()));
        });
        return result.get();
    }

    public Views.AdminPaymentMethodList order(ApiCaller caller, List<String> ids, Reauthentication.Secrets secrets) {
        reading.executeWithoutResult(status -> refuseUnlessANewOrder(methods.methods(), ids));
        Reauthentication.Checked checked = reauth.password(caller, secrets, "setPaymentMethodOrder");
        Result<Views.AdminPaymentMethodList> result = transaction.execute(status -> {
            Actor actor = actor(caller);
            List<Method> all = lockTheSet();
            refuseUnlessANewOrder(all, ids);
            Reauthentication.Verdict verdict = reauth.code(checked);
            if (!verdict.accepted()) {
                return Result.refused(verdict);
            }
            administration.ordered(actor, all, ids);
            return Result.of(listView());
        });
        return result.get();
    }

    /** D3: exactly the current methods, each once, and not the current order; otherwise 409 and read the list again. */
    private static void refuseUnlessANewOrder(List<Method> current, List<String> ids) {
        List<String> now = current.stream().map(Method::id).toList();
        if (!new HashSet<>(now).equals(new HashSet<>(ids)) || now.size() != ids.size() || now.equals(ids)) {
            throw stateConflict();
        }
    }

    /** 6.1 for a creation or an order: every method's row, in identifier order, after the lock of the set itself. */
    private List<Method> lockTheSet() {
        jdbc.sql("select pg_advisory_xact_lock(:key)").param("key", THE_SET_OF_METHODS).query((rs, row) -> 0).list();
        return methods.lockAllMethods();
    }

    // ------------------------------------------------------------------ a change of one method (3.3 to 3.6)

    public Views.AdminPaymentMethod rename(ApiCaller caller, String methodId, String nameEn, String nameFr, Reauthentication.Secrets secrets) {
        return change(caller, methodId, "renamePaymentMethod", secrets, method -> {
            if (method.nameEn().equals(nameEn) && method.nameFr().equals(nameFr)) {
                throw stateConflict();
            }
        }, (actor, method) -> administration.renamed(actor, method, nameEn, nameFr));
    }

    public Views.AdminPaymentMethod currency(ApiCaller caller, String methodId, String currency, Reauthentication.Secrets secrets) {
        return change(caller, methodId, "setPaymentMethodCurrency", secrets, method -> {
            if (method.currency().equals(currency)) {
                throw stateConflict();
            }
            if (methods.namedByAGift(method.id())) {
                throw ApiException.of(HttpStatus.CONFLICT, "payment_method_currency_fixed", "A gift names this method: its currency can no longer change");
            }
        }, (actor, method) -> administration.currencySet(actor, method, currency));
    }

    /** @param replaces the version the screen showed as current, or null when it showed none (D4) */
    public Views.AdminPaymentMethod publish(ApiCaller caller, String methodId, String replaces, Definition definition, Reauthentication.Secrets secrets) {
        return change(caller, methodId, "publishPaymentDetails", secrets, method -> {
            String current = methods.currentDetails(method.id()).map(Details::publicId).orElse(null);
            if (!Objects.equals(current, replaces)) {
                throw ApiException.of(HttpStatus.CONFLICT, "payment_details_stale", "Other recipient details were published meanwhile");
            }
        }, (actor, method) -> administration.published(actor, method, definition));
    }

    /** @param attestation null only in dev and test (3.6), which step 7 has checked */
    public Views.AdminPaymentMethod activate(ApiCaller caller, String methodId, Attestation attestation, Reauthentication.Secrets secrets) {
        return change(caller, methodId, "activatePaymentMethod", secrets, method -> {
            if (method.active()) {
                throw stateConflict();
            }
            if (methods.currentDetails(method.id()).isEmpty()) {
                throw ApiException.of(HttpStatus.CONFLICT, "payment_details_missing", "A method without recipient details cannot be activated");
            }
        }, (actor, method) -> administration.activated(actor, method, attestation));
    }

    public Views.AdminPaymentMethod deactivate(ApiCaller caller, String methodId, Reauthentication.Secrets secrets) {
        return change(caller, methodId, "deactivatePaymentMethod", secrets, method -> {
            if (!method.active()) {
                throw stateConflict();
            }
        }, (actor, method) -> administration.deactivated(actor, method));
    }

    /** One change of one method, in the order of section 6 and the locks of 6.1. */
    private Views.AdminPaymentMethod change(ApiCaller caller, String methodId, String operation, Reauthentication.Secrets secrets,
                                            Consumer<Method> checks, java.util.function.BiConsumer<Actor, Method> apply) {
        // Step 8, the rows: the method (404), then its state (409).
        reading.executeWithoutResult(status -> checks.accept(methods.method(methodId).orElseThrow(PaymentMethodScreens::notFound)));
        Reauthentication.Checked checked = reauth.password(caller, secrets, operation);
        Result<Views.AdminPaymentMethod> result = transaction.execute(status -> {
            Actor actor = actor(caller);
            Method method = methods.lockMethod(methodId).orElseThrow(PaymentMethodScreens::notFound);
            // Under the lock, the state checks again: a change since they were first made uses no code.
            checks.accept(method);
            Reauthentication.Verdict verdict = reauth.code(checked);
            if (!verdict.accepted()) {
                return Result.refused(verdict);
            }
            apply.accept(actor, method);
            return Result.of(view(methods.method(methodId).orElseThrow()));
        });
        return result.get();
    }

    /** The actor's own row, in share mode, still enabled, unchanged and holding the permission (I&S 6.3). */
    private Actor actor(ApiCaller caller) {
        StaffAccess.Actor actor = access.require(caller, PERMISSION);
        return Actor.account(actor.id(), actor.displayName(), caller.address(), caller.requestId());
    }

    static ApiException notFound() {
        return ApiException.of(HttpStatus.NOT_FOUND, "payment_method_not_found", "Payment method not found");
    }

    private static ApiException exists() {
        return ApiException.of(HttpStatus.CONFLICT, "payment_method_exists", "A method with this identifier exists or existed");
    }

    private static ApiException stateConflict() {
        return ApiException.of(HttpStatus.CONFLICT, "payment_method_state_conflict", "The method is already in that state; read the list again");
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
