package org.apvgakasinay.identity.internal;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apvgakasinay.shared.DatabaseUnavailable;
import org.apvgakasinay.shared.RequestWork;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.BeanFactoryAware;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.session.web.http.HttpSessionIdResolver;
import org.springframework.session.web.http.SessionRepositoryFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The session store as the session filter sees it: the framework's own, watched for what each
 * of its writes means to the request that causes it.
 *
 * <p>The filter writes the session when the answer starts to leave, which is after the request
 * has done its work. It writes the same way whether the request changed the session or only
 * used it, and when that write failed the whole request failed with it. Two different things
 * were lost under one name:
 *
 * <ul>
 * <li><b>The session was only used.</b> All there is to write is when it was last used. When
 *     the database cannot be had for that, or is lost during it, nothing the request did is
 *     undone and nothing it was promised is missing: the write is left out, one warning line
 *     says so, and the request is answered as it would have been. The session's idle time is
 *     then counted from its previous use, so it can only end sooner, never last longer.
 * <li><b>The request changed the session.</b> It was created, given a new identifier, given
 *     or stripped of an attribute (a sign-in, its token), or ended. That write is the
 *     operation, or part of it, and is never left out. When it fails the failure goes on to
 *     whoever answers the request, it is not tried a second time when the error answer is
 *     sent, and the browser's cookie is left as it was ({@link #NOT_STORED},
 *     {@link #NOT_ENDED}): the stored session, the cookie and the answer then agree that
 *     nothing about the session changed. When it succeeds the request has recorded something
 *     ({@link RequestWork#recorded}).
 * </ul>
 *
 * <p>Three more things follow from the same idea, that what is stored of a session and what
 * the request is answered must agree:
 *
 * <ul>
 * <li><b>A session and the record of it are stored together.</b> A sign-in is nothing but its
 *     session; the audit record of its success, and the pending sign-in of a staff account,
 *     are handed over with {@link #withTheSession} and written in the one transaction that
 *     stores the session. Either all of it is stored or none: no session is ever established
 *     without its record, and no record says "success" of a session that was not stored.
 * <li><b>A request that failed stores no change.</b> When a request is answered as an
 *     unexpected failure ({@link RequestWork#answeredAsFailure}) after it had changed its
 *     session in memory, the change is dropped: nothing is written, no cookie is issued, and
 *     the stored session is what it was. An answer of 500 or 503 therefore never signs anyone
 *     in, whatever failed and wherever.
 * <li><b>Nothing is asked of the database once the answer has started.</b> The filter writes
 *     the session just before the first byte of the answer leaves, and comes back when the
 *     request ends, when it would look the session up and write it a second time; the web
 *     framework asks for the session once more after every request, and after a session was
 *     ended that is a look-up too. From the first time a request's session is written or
 *     ended, what the request already knows is given back from memory, and a session that has
 *     not changed since is not written again. An answer that has started is thus never cut
 *     short for the session's sake.
 * </ul>
 *
 * <p>Looking a session up, and removing one found expired, is the store's own business and no
 * work of the request.
 *
 * @param <S> the store's own kind of session
 */
public final class WatchedSessions<S extends Session> implements SessionRepository<WatchedSessions.Watched<S>> {

    /** Noted for the request when a change to its session could not be stored: no cookie is issued for it. */
    public static final Object NOT_STORED = new Object();
    /** Noted for the request when its session could not be ended: the cookie is not withdrawn. */
    public static final Object NOT_ENDED = new Object();

    private static final Logger LOG = LoggerFactory.getLogger(WatchedSessions.class);

    /** Under this key a request keeps what it knows of its sessions ({@link OfThisRequest}). */
    private static final Object OF_THIS_REQUEST = new Object();

    private final SessionRepository<S> store;
    private final TransactionOperations transaction;

    WatchedSessions(SessionRepository<S> store, TransactionOperations transaction) {
        this.store = store;
        this.transaction = transaction;
    }

    /** What one request knows of its sessions; it lives as long as the request. */
    private static final class OfThisRequest {
        /** Every identifier this request asked the store about, with what was found; null for nothing. */
        private final Map<String, Watched<?>> lookedUp = new HashMap<>();
        /** To be written in the transaction that next stores a change of this request's session. */
        private final List<Runnable> withTheSession = new ArrayList<>();
        /**
         * True from the first time this request's session was written or ended, or either was
         * tried: the answer may have started, and what this request knows is what it goes by.
         */
        private boolean settled;
    }

    private static OfThisRequest ofThisRequest() {
        return RequestWork.keep(OF_THIS_REQUEST, OfThisRequest::new);
    }

    /**
     * Hands over something to be written in the same transaction as the session of this
     * request, when the change the request is making to it is stored: the record of a sign-in,
     * the pending sign-in it opens. It runs inside that transaction, after the session's own
     * statements, and must join it. If the session is not stored, it is never run.
     */
    static void withTheSession(Runnable written) {
        OfThisRequest request = ofThisRequest();
        if (request == null) {
            throw new IllegalStateException("a session is changed in a request");
        }
        request.withTheSession.add(written);
    }

    @Override
    public Watched<S> createSession() {
        return new Watched<>(store.createSession(), true);
    }

    @Override
    @SuppressWarnings("unchecked")
    public Watched<S> findById(String id) {
        OfThisRequest request = ofThisRequest();
        if (request != null && request.settled && request.lookedUp.containsKey(id)) {
            // The answer may have started: what was found then is what is known, and the database is not asked again.
            return (Watched<S>) request.lookedUp.get(id);
        }
        S found = RequestWork.notTheRequestsOwn(() -> store.findById(id));
        Watched<S> watched = found == null ? null : new Watched<>(found, false);
        if (request != null) {
            request.lookedUp.put(id, watched);
        }
        return watched;
    }

    @Override
    public void save(Watched<S> session) {
        OfThisRequest request = ofThisRequest();
        if (request != null) {
            request.settled = true;
        }
        if (session.notStored || (session.written && !session.changed)) {
            // Already tried for this request, and answered for; or written, and the same since.
            return;
        }
        session.written = true;
        boolean changed = session.changed;
        if (changed && RequestWork.answeredAsFailure()) {
            // The request failed after changing its session in memory: the change is not stored, and no cookie is issued for it.
            session.notStored = true;
            RequestWork.note(NOT_STORED);
            return;
        }
        List<Runnable> together = List.of();
        if (changed && request != null && !request.withTheSession.isEmpty()) {
            together = List.copyOf(request.withTheSession);
            // Handed over once: whatever becomes of this write, they are not written by a later one.
            request.withTheSession.clear();
        }
        List<Runnable> withIt = together;
        try {
            RequestWork.notTheRequestsOwn(() -> {
                if (withIt.isEmpty()) {
                    store.save(session.stored);
                } else {
                    // One transaction: the store joins it (JoiningTheTransaction), and so does what was handed over.
                    transaction.executeWithoutResult(status -> {
                        store.save(session.stored);
                        withIt.forEach(Runnable::run);
                    });
                }
                return null;
            });
        } catch (RuntimeException failure) {
            String unavailable = DatabaseUnavailable.reasonEvenWhileCommitting(failure);
            if (!changed && unavailable != null) {
                // No session identifier here, at any level: the request's identifier is enough to find it.
                LOG.warn("Session's last use not noted: {}, request {}", unavailable, RequestWork.requestId());
                return;
            }
            if (changed) {
                session.notStored = true;
                RequestWork.note(NOT_STORED);
                if (unavailable != null && DatabaseUnavailable.reason(failure) == null) {
                    // Lost while committing: the change may be stored.
                    RequestWork.recorded();
                }
            }
            throw failure;
        }
        if (changed) {
            session.changed = false;
            RequestWork.recorded();
        }
    }

    @Override
    public void deleteById(String id) {
        OfThisRequest request = ofThisRequest();
        if (request != null) {
            request.settled = true;
        }
        try {
            RequestWork.notTheRequestsOwn(() -> {
                store.deleteById(id);
                return null;
            });
        } catch (RuntimeException failure) {
            if (request != null) {
                // It still stands, and the request is answered for that: it is not written behind that answer.
                request.lookedUp.values().stream().filter(found -> found != null && found.getId().equals(id))
                        .forEach(found -> found.written = true);
            }
            RequestWork.note(NOT_ENDED);
            if (DatabaseUnavailable.reason(failure) == null && DatabaseUnavailable.reasonEvenWhileCommitting(failure) != null) {
                RequestWork.recorded();
            }
            throw failure;
        }
        if (request != null) {
            // What this request found under an identifier is gone: asked again, it is told so, from memory.
            request.lookedUp.replaceAll((lookedUp, found) -> found != null && found.getId().equals(id) ? null : found);
            request.lookedUp.put(id, null);
        }
        RequestWork.recorded();
    }

    /** One session of the store, which notes whether the request changed it or only used it. */
    public static final class Watched<S extends Session> implements Session {

        private final S stored;
        private boolean changed;
        private boolean notStored;
        /** True once the filter has written, or tried to write, this session in this request. */
        private boolean written;

        Watched(S stored, boolean created) {
            this.stored = stored;
            this.changed = created;
        }

        @Override
        public String getId() {
            return stored.getId();
        }

        @Override
        public String changeSessionId() {
            changed = true;
            return stored.changeSessionId();
        }

        @Override
        public <T> T getAttribute(String name) {
            return stored.getAttribute(name);
        }

        @Override
        public Set<String> getAttributeNames() {
            return stored.getAttributeNames();
        }

        @Override
        public void setAttribute(String name, Object value) {
            changed = true;
            stored.setAttribute(name, value);
        }

        @Override
        public void removeAttribute(String name) {
            changed = true;
            stored.removeAttribute(name);
        }

        @Override
        public Instant getCreationTime() {
            return stored.getCreationTime();
        }

        /** The one thing a request that only uses its session writes. */
        @Override
        public void setLastAccessedTime(Instant lastAccessedTime) {
            stored.setLastAccessedTime(lastAccessedTime);
        }

        @Override
        public Instant getLastAccessedTime() {
            return stored.getLastAccessedTime();
        }

        @Override
        public void setMaxInactiveInterval(Duration interval) {
            changed = true;
            stored.setMaxInactiveInterval(interval);
        }

        @Override
        public Duration getMaxInactiveInterval() {
            return stored.getMaxInactiveInterval();
        }

        @Override
        public boolean isExpired() {
            return stored.isExpired();
        }
    }

    /**
     * Puts the watched store in the session filter. The framework builds its filter around its
     * own store; here the filter is built again around the same store, watched, with the same
     * way of reading the cookie. Everything else that uses the store (revocation, the clean-up
     * task) keeps using it directly.
     */
    @Component
    static class InTheSessionFilter implements BeanPostProcessor, BeanFactoryAware {

        private BeanFactory beans;

        @Override
        public void setBeanFactory(BeanFactory beanFactory) throws BeansException {
            this.beans = beanFactory;
        }

        @Override
        public Object postProcessAfterInitialization(Object bean, String beanName) {
            if (!(bean instanceof SessionRepositoryFilter<?>)) {
                return bean;
            }
            // Looked up now, not injected: what a post-processor is given at its own creation is created too early.
            return watching(beans.getBean(SessionRepository.class), beans.getBean(HttpSessionIdResolver.class),
                    new TransactionTemplate(beans.getBean(PlatformTransactionManager.class)));
        }

        private static <S extends Session> SessionRepositoryFilter<Watched<S>> watching(SessionRepository<S> store, HttpSessionIdResolver cookies,
                                                                                         TransactionOperations transaction) {
            SessionRepositoryFilter<Watched<S>> filter = new SessionRepositoryFilter<>(new WatchedSessions<>(store, transaction));
            filter.setHttpSessionIdResolver(cookies);
            return filter;
        }
    }

    /**
     * How the framework's store uses transactions. By default each of its writes opens a
     * transaction of its own, even inside another one. Here it joins the transaction it is
     * called in, and opens one when there is none, which is every time but one: the write of a
     * session together with its record ({@link #withTheSession}). The framework takes this
     * bean by its name.
     */
    @Configuration(proxyBeanMethods = false)
    static class JoiningTheTransaction {

        @Bean
        TransactionOperations springSessionTransactionOperations(PlatformTransactionManager transactions) {
            return new TransactionTemplate(transactions);
        }
    }
}
