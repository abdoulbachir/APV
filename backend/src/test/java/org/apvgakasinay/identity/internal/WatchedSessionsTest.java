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
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

/**
 * The session store as the session filter sees it (independent check of the re-check branch,
 * finding P1): which of its writes may be left out when the database is lost, and which may
 * not. And, from the re-check of that correction (findings S1 and Q1): what is written in the
 * same transaction as a session, what a failed request stores of its session (nothing), and
 * what is asked of the store once the answer may have started (nothing). No database is
 * needed: the store here is a stand-in that fails when told to.
 */
class WatchedSessionsTest {

    /** A store that keeps nothing and can be made to fail. */
    private static final class Store implements SessionRepository<MapSession> {

        final List<String> calls = new ArrayList<>();
        final java.util.Set<String> absent = new java.util.HashSet<>();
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
            return absent.contains(id) ? null : new MapSession(id);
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
    /** Stands in for the transaction manager: it says in the store's list of calls where a transaction began and how it ended. */
    private final TransactionOperations transaction = new TransactionOperations() {
        @Override
        public <T> T execute(TransactionCallback<T> action) {
            store.calls.add("begin");
            try {
                T result = action.doInTransaction(new SimpleTransactionStatus());
                store.calls.add("commit");
                return result;
            } catch (RuntimeException failure) {
                store.calls.add("rollback");
                throw failure;
            }
        }
    };
    private final WatchedSessions<MapSession> watched = new WatchedSessions<>(store, transaction);

    @BeforeEach
    void aRequest() {
        InARequest.begin("0123456789abcdef");
    }

    @AfterEach
    void ends() {
        InARequest.end();
    }

    /** The request ends and another one begins: what a request knows of its sessions ends with it. */
    private void nextRequest() {
        InARequest.end();
        InARequest.begin("fedcba9876543210");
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
            nextRequest();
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
            nextRequest();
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
    void aChangeThatWasStoredIsWorkOfTheRequestAndIsNotWrittenASecondTime() {
        WatchedSessions.Watched<MapSession> session = used();
        session.setAttribute("apv.accountId", 7L);
        watched.save(session);
        assertThat(RequestWork.anythingRecorded()).isTrue();

        // Stored once; the filter comes back when the request ends, and the database is not asked again.
        store.failure = LOST;
        watched.save(session);
        assertThat(store.calls).containsExactly("save");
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

    // ------------------------------------------------------------------ S1: a session and its record

    @Test
    void whatIsHandedOverIsWrittenInTheTransactionThatStoresTheSession() {
        WatchedSessions.Watched<MapSession> session = used();
        session.changeSessionId();
        session.setAttribute("apv.accountId", 7L);
        WatchedSessions.withTheSession(() -> store.calls.add("pending sign-in"));
        WatchedSessions.withTheSession(() -> store.calls.add("record"));

        watched.save(session);

        assertThat(store.calls).containsExactly("begin", "save", "pending sign-in", "record", "commit");
        assertThat(RequestWork.anythingRecorded()).isTrue();
        assertThat(RequestWork.noted(WatchedSessions.NOT_STORED)).isFalse();
    }

    @Test
    void whenTheRecordCannotBeWrittenTheSessionIsNotStoredAndNoCookieIsIssued() {
        WatchedSessions.Watched<MapSession> session = used();
        session.changeSessionId();
        session.setAttribute("apv.accountId", 7L);
        WatchedSessions.withTheSession(() -> {
            store.calls.add("record");
            throw LOST;
        });

        assertThatThrownBy(() -> watched.save(session)).isSameAs(LOST);

        assertThat(store.calls).as("one transaction, rolled back").containsExactly("begin", "save", "record", "rollback");
        assertThat(RequestWork.noted(WatchedSessions.NOT_STORED)).isTrue();
        assertThat(RequestWork.anythingRecorded()).isFalse();
        // The error answer is sent: neither the session nor its record is written behind it.
        watched.save(session);
        assertThat(store.calls).hasSize(4);
    }

    @Test
    void whenTheSessionCannotBeStoredItsRecordIsNotWritten() {
        WatchedSessions.Watched<MapSession> session = used();
        session.setAttribute("apv.accountId", 7L);
        WatchedSessions.withTheSession(() -> store.calls.add("record"));
        store.failure = FAULT;

        assertThatThrownBy(() -> watched.save(session)).isSameAs(FAULT);

        assertThat(store.calls).containsExactly("begin", "save", "rollback");
    }

    @Test
    void aSessionThatWasOnlyUsedIsWrittenInNoTransactionOfOurs() {
        watched.save(used());
        assertThat(store.calls).containsExactly("save");
    }

    @Test
    void aRequestAnsweredAsAFailureStoresNoChangeOfItsSession() {
        WatchedSessions.Watched<MapSession> session = used();
        // A second factor was accepted and the session made a signed-in one, in memory; then something failed.
        session.changeSessionId();
        session.setAttribute("apv.state", "authenticated");
        WatchedSessions.withTheSession(() -> store.calls.add("record"));
        RequestWork.answersAsFailure();

        watched.save(session);
        watched.save(session);

        assertThat(store.calls).as("nothing is written").isEmpty();
        assertThat(RequestWork.noted(WatchedSessions.NOT_STORED)).as("and no cookie is issued for the new identifier").isTrue();
        assertThat(RequestWork.anythingRecorded()).isFalse();
    }

    @Test
    void aRequestAnsweredAsAFailureStillNotesTheLastUseOfASessionItDidNotChange() {
        WatchedSessions.Watched<MapSession> session = used();
        RequestWork.answersAsFailure();
        watched.save(session);
        assertThat(store.calls).containsExactly("save");
        assertThat(RequestWork.noted(WatchedSessions.NOT_STORED)).isFalse();
    }

    // ------------------------------------------------------------------ Q1: nothing once the answer may have started

    @Test
    void onceTheSessionWasWrittenTheStoreIsNotAskedAgainInTheSameRequest() {
        store.absent.add("a-stale-cookie");
        assertThat(watched.findById("a-stale-cookie")).isNull();
        WatchedSessions.Watched<MapSession> session = used();
        // The answer starts: the filter writes the session.
        watched.save(session);
        store.calls.clear();
        // Any failure now would cut the answer short.
        store.failure = LOST;

        // The filter comes back when the request ends: it looks the cookie's identifiers up again and writes the session again.
        assertThat(watched.findById("a-stale-cookie")).isNull();
        assertThat(watched.findById("a-session")).isSameAs(session);
        session.setLastAccessedTime(Instant.now());
        watched.save(session);

        assertThat(store.calls).as("the database is not asked for anything").isEmpty();
    }

    @Test
    void beforeTheSessionIsWrittenEveryLookUpAsksTheStore() {
        watched.findById("a-session");
        watched.findById("a-session");
        assertThat(store.calls).containsExactly("find", "find");
    }

    @Test
    void theSameHoldsWhenTheFirstWriteWasLeftOutOrFailed() {
        WatchedSessions.Watched<MapSession> session = used();
        store.failure = NONE_IN_TIME;
        watched.save(session);
        store.calls.clear();

        assertThat(watched.findById("a-session")).isSameAs(session);
        watched.save(session);

        assertThat(store.calls).isEmpty();
    }

    @Test
    void aSessionThatWasEndedIsNotFoundAgainFromMemory() {
        WatchedSessions.Watched<MapSession> session = used();
        String newIdentifier = session.changeSessionId();
        watched.save(session);
        watched.deleteById(newIdentifier);
        store.calls.clear();

        assertThat(watched.findById("a-session")).as("looked up by the identifier the request arrived with").isNull();
        assertThat(store.calls).isEmpty();
    }

    @Test
    void aSessionEndedBeforeAnyAnswerIsNotLookedUpAgainEither() {
        // A refusal ends the session, then answers; the framework asks for the session once more after the answer.
        used();
        watched.deleteById("a-session");
        store.calls.clear();
        store.failure = LOST;

        assertThat(watched.findById("a-session")).isNull();
        assertThat(store.calls).isEmpty();
    }

    @Test
    void aSessionThatCouldNotBeEndedIsNeitherLookedUpNorWrittenBehindTheAnswer() {
        WatchedSessions.Watched<MapSession> session = used();
        store.failure = LOST;
        assertThatThrownBy(() -> watched.deleteById("a-session")).isSameAs(LOST);
        store.calls.clear();

        // It stands: the request still knows it, and leaves it alone.
        assertThat(watched.findById("a-session")).isSameAs(session);
        session.setLastAccessedTime(Instant.now());
        watched.save(session);
        assertThat(store.calls).isEmpty();
    }

    @Test
    void anIdentifierTheRequestNeverAskedAboutIsStillLookedUp() {
        watched.save(used());
        store.calls.clear();
        // A second value of the session cookie, which the filter had no reason to look at before.
        assertThat(watched.findById("another-session")).isNotNull();
        assertThat(store.calls).containsExactly("find");
    }

    @Test
    void whatOneRequestKnowsOfItsSessionsSaysNothingToTheNext() {
        watched.save(used());
        nextRequest();
        store.calls.clear();
        watched.findById("a-session");
        assertThat(store.calls).containsExactly("find");
    }
}
