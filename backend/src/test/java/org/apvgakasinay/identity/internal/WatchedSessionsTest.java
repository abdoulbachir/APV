package org.apvgakasinay.identity.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.apvgakasinay.shared.CommitOutcomeUnknown;
import org.apvgakasinay.shared.InARequest;
import org.apvgakasinay.shared.RequestWork;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.session.MapSession;
import org.springframework.session.SessionRepository;

/**
 * The session store as the session filter sees it (independent check of the re-check branch,
 * finding P1): which of its writes may be left out when the database is lost, and which may
 * not. No database is needed: the store here is a stand-in that fails when told to.
 */
class WatchedSessionsTest {

    /** A store that keeps nothing and can be made to fail. */
    private static final class Store implements SessionRepository<MapSession> {

        final List<String> calls = new ArrayList<>();
        RuntimeException failure;

        @Override
        public MapSession createSession() {
            return new MapSession("new-session");
        }

        @Override
        public void save(MapSession session) {
            calls.add("save");
            fail();
        }

        @Override
        public MapSession findById(String id) {
            calls.add("find");
            fail();
            return new MapSession(id);
        }

        @Override
        public void deleteById(String id) {
            calls.add("delete");
            fail();
        }

        private void fail() {
            if (failure != null) {
                throw failure;
            }
        }
    }

    private static final RuntimeException LOST = new DataAccessResourceFailureException("PreparedStatementCallback; ...",
            new SQLException("FATAL: terminating connection due to administrator command", "57P01"));
    private static final RuntimeException NONE_IN_TIME = new CannotGetJdbcConnectionException("Failed to obtain JDBC Connection",
            new SQLTransientConnectionException("HikariPool-1 - Connection is not available, request timed out after 2000ms"));
    private static final RuntimeException LOST_AT_COMMIT = new CommitOutcomeUnknown(
            new DataAccessResourceFailureException("commit", new SQLException("An I/O error occurred while sending to the backend.", "08006")));
    private static final RuntimeException FAULT = new DataIntegrityViolationException("PreparedStatementCallback; ...",
            new SQLException("ERROR: insert or update on table violates foreign key constraint", "23503"));

    private final Store store = new Store();
    private final WatchedSessions<MapSession> watched = new WatchedSessions<>(store);

    @BeforeEach
    void aRequest() {
        InARequest.begin("0123456789abcdef");
    }

    @AfterEach
    void ends() {
        InARequest.end();
    }

    private WatchedSessions.Watched<MapSession> used() {
        WatchedSessions.Watched<MapSession> session = watched.findById("a-session");
        // What the session filter does to every session a request arrives with.
        session.setLastAccessedTime(Instant.now());
        store.calls.clear();
        return session;
    }

    @Test
    void aSessionThatWasOnlyUsedIsStoredWithoutCountingAsWorkOfTheRequest() {
        watched.save(used());
        assertThat(store.calls).containsExactly("save");
        assertThat(RequestWork.anythingRecorded()).isFalse();
    }

    @Test
    void whenTheDatabaseIsLostTheLastUseOfASessionIsLeftOutAndNothingFails() {
        for (RuntimeException unavailable : List.of(LOST, NONE_IN_TIME, LOST_AT_COMMIT)) {
            WatchedSessions.Watched<MapSession> session = used();
            store.failure = unavailable;
            watched.save(session);
            // Not tried again when the answer is sent, nor when the filter ends.
            watched.save(session);
            assertThat(store.calls).as(unavailable.getClass().getSimpleName()).containsExactly("save");
            store.failure = null;
        }
        assertThat(RequestWork.anythingRecorded()).isFalse();
        assertThat(RequestWork.noted(WatchedSessions.NOT_STORED)).isFalse();
    }

    @Test
    void aGenuineFaultWhileNotingTheLastUseIsStillAFault() {
        WatchedSessions.Watched<MapSession> session = used();
        store.failure = FAULT;
        assertThatThrownBy(() -> watched.save(session)).isSameAs(FAULT);
    }

    @Test
    void everyChangeARequestMakesToItsSessionMustBeStored() {
        List<java.util.function.Consumer<WatchedSessions.Watched<MapSession>>> changes = List.of(
                session -> session.setAttribute("apv.accountId", 7L),
                session -> session.removeAttribute("apv.pendingSignIn"),
                WatchedSessions.Watched::changeSessionId,
                session -> session.setMaxInactiveInterval(Duration.ofMinutes(30)));
        for (java.util.function.Consumer<WatchedSessions.Watched<MapSession>> change : changes) {
            WatchedSessions.Watched<MapSession> session = used();
            change.accept(session);
            store.failure = LOST;
            assertThatThrownBy(() -> watched.save(session)).isSameAs(LOST);
            store.failure = null;
        }
        // A session that did not exist before is a change too.
        store.failure = LOST;
        WatchedSessions.Watched<MapSession> created = watched.createSession();
        assertThatThrownBy(() -> watched.save(created)).isSameAs(LOST);
    }

    @Test
    void aChangeThatCouldNotBeStoredIsNotTriedAgainAndNoCookieIsIssuedForIt() {
        WatchedSessions.Watched<MapSession> session = used();
        session.changeSessionId();
        session.setAttribute("apv.accountId", 7L);
        store.failure = LOST;
        assertThatThrownBy(() -> watched.save(session)).isSameAs(LOST);
        assertThat(RequestWork.noted(WatchedSessions.NOT_STORED)).isTrue();
        assertThat(RequestWork.anythingRecorded()).as("nothing of the session was stored").isFalse();

        // The error answer is sent: the database is back, and the session must not be stored now, behind that answer.
        store.failure = null;
        watched.save(session);
        watched.save(session);
        assertThat(store.calls).containsExactly("save");
    }

    @Test
    void aChangeThatWasStoredIsWorkOfTheRequestAndTheNextWriteIsOnlyTheLastUse() {
        WatchedSessions.Watched<MapSession> session = used();
        session.setAttribute("apv.accountId", 7L);
        watched.save(session);
        assertThat(RequestWork.anythingRecorded()).isTrue();

        // Stored once; the filter writes again when it ends, and that write may be lost.
        store.failure = LOST;
        watched.save(session);
        assertThat(RequestWork.noted(WatchedSessions.NOT_STORED)).isFalse();
    }

    @Test
    void aChangeLostWhileCommittingMayHaveBeenStored() {
        WatchedSessions.Watched<MapSession> session = used();
        session.setAttribute("apv.accountId", 7L);
        store.failure = LOST_AT_COMMIT;
        assertThatThrownBy(() -> watched.save(session)).isSameAs(LOST_AT_COMMIT);
        assertThat(RequestWork.anythingRecorded()).isTrue();
    }

    @Test
    void endingASessionIsWorkOfTheRequest() {
        watched.deleteById("a-session");
        assertThat(store.calls).containsExactly("delete");
        assertThat(RequestWork.anythingRecorded()).isTrue();
        assertThat(RequestWork.noted(WatchedSessions.NOT_ENDED)).isFalse();
    }

    @Test
    void aSessionThatCouldNotBeEndedKeepsItsCookieAndNothingIsRecorded() {
        store.failure = LOST;
        assertThatThrownBy(() -> watched.deleteById("a-session")).isSameAs(LOST);
        assertThat(RequestWork.noted(WatchedSessions.NOT_ENDED)).isTrue();
        assertThat(RequestWork.anythingRecorded()).isFalse();
    }

    @Test
    void lookingASessionUpIsNotWorkOfTheRequest() {
        assertThat(watched.findById("a-session").getId()).isEqualTo("a-session");
        assertThat(RequestWork.anythingRecorded()).isFalse();
        store.failure = LOST;
        assertThatThrownBy(() -> watched.findById("a-session")).isSameAs(LOST);
    }
}
