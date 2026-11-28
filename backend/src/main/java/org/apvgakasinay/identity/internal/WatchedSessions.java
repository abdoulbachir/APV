package org.apvgakasinay.identity.internal;

import java.time.Duration;
import java.time.Instant;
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
import org.springframework.stereotype.Component;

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

    private final SessionRepository<S> store;

    WatchedSessions(SessionRepository<S> store) {
        this.store = store;
    }

    @Override
    public Watched<S> createSession() {
        return new Watched<>(store.createSession(), true);
    }

    @Override
    public Watched<S> findById(String id) {
        S found = RequestWork.notTheRequestsOwn(() -> store.findById(id));
        return found == null ? null : new Watched<>(found, false);
    }

    @Override
    public void save(Watched<S> session) {
        if (session.notStored || (session.lastUseNotNoted && !session.changed)) {
            // Already tried for this request, and answered for.
            return;
        }
        boolean changed = session.changed;
        try {
            RequestWork.notTheRequestsOwn(() -> {
                store.save(session.stored);
                return null;
            });
        } catch (RuntimeException failure) {
            String unavailable = DatabaseUnavailable.reasonEvenWhileCommitting(failure);
            if (!changed && unavailable != null) {
                session.lastUseNotNoted = true;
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
        try {
            RequestWork.notTheRequestsOwn(() -> {
                store.deleteById(id);
                return null;
            });
        } catch (RuntimeException failure) {
            RequestWork.note(NOT_ENDED);
            if (DatabaseUnavailable.reason(failure) == null && DatabaseUnavailable.reasonEvenWhileCommitting(failure) != null) {
                RequestWork.recorded();
            }
            throw failure;
        }
        RequestWork.recorded();
    }

    /** One session of the store, which notes whether the request changed it or only used it. */
    public static final class Watched<S extends Session> implements Session {

        private final S stored;
        private boolean changed;
        private boolean notStored;
        private boolean lastUseNotNoted;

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
            return watching(beans.getBean(SessionRepository.class), beans.getBean(HttpSessionIdResolver.class));
        }

        private static <S extends Session> SessionRepositoryFilter<Watched<S>> watching(SessionRepository<S> store, HttpSessionIdResolver cookies) {
            SessionRepositoryFilter<Watched<S>> filter = new SessionRepositoryFilter<>(new WatchedSessions<>(store));
            filter.setHttpSessionIdResolver(cookies);
            return filter;
        }
    }
}
