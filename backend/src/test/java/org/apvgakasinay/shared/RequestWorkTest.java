package org.apvgakasinay.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** What a request has recorded so far, and what is kept for it until it ends. */
class RequestWorkTest {

    @AfterEach
    void leaveNoRequestOpen() {
        RequestWork.endRequest();
    }

    @Test
    void aRequestHasRecordedNothingUntilItIsToldSo() {
        RequestWork.beginRequest("0123456789abcdef");
        assertThat(RequestWork.inRequest()).isTrue();
        assertThat(RequestWork.requestId()).isEqualTo("0123456789abcdef");
        assertThat(RequestWork.anythingRecorded()).isFalse();

        RequestWork.recorded();
        assertThat(RequestWork.anythingRecorded()).isTrue();
    }

    @Test
    void theNextRequestOnTheSameThreadStartsAfresh() {
        Object fact = new Object();
        RequestWork.beginRequest("first");
        RequestWork.recorded();
        RequestWork.note(fact);
        RequestWork.endRequest();

        RequestWork.beginRequest("second");
        assertThat(RequestWork.anythingRecorded()).isFalse();
        assertThat(RequestWork.noted(fact)).isFalse();
        assertThat(RequestWork.requestId()).isEqualTo("second");
    }

    @Test
    void aFactIsKeptForTheRequestAndOnlyThatFact() {
        Object fact = new Object();
        RequestWork.beginRequest("request");
        assertThat(RequestWork.noted(fact)).isFalse();
        RequestWork.note(fact);
        assertThat(RequestWork.noted(fact)).isTrue();
        assertThat(RequestWork.noted(new Object())).isFalse();
    }

    @Test
    void outsideARequestNothingIsNotedAndNothingIsRecorded() {
        Object fact = new Object();
        RequestWork.recorded();
        RequestWork.note(fact);
        assertThat(RequestWork.inRequest()).isFalse();
        assertThat(RequestWork.requestId()).isNull();
        assertThat(RequestWork.anythingRecorded()).isFalse();
        assertThat(RequestWork.noted(fact)).isFalse();
        assertThat(RequestWork.notTheRequestsOwn(() -> "done")).isEqualTo("done");
        assertThat(RequestWork.countsCommits()).isFalse();
    }

    @Test
    void whatTheSessionStoreDoesForItselfIsNotCountedAndCountingResumesAfterIt() {
        RequestWork.beginRequest("request");
        assertThat(RequestWork.countsCommits()).isTrue();
        Boolean inside = RequestWork.notTheRequestsOwn(() -> RequestWork.notTheRequestsOwn(RequestWork::countsCommits) || RequestWork.countsCommits());
        assertThat(inside).isFalse();
        assertThat(RequestWork.countsCommits()).isTrue();

        assertThatThrownBy(() -> RequestWork.notTheRequestsOwn(() -> {
            throw new IllegalStateException("the store failed");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(RequestWork.countsCommits()).as("also after a failure").isTrue();
    }

    @Test
    void aCounterCanOnlySaySoInsideATransaction() {
        RequestWork.beginRequest("request");
        assertThatThrownBy(RequestWork::thisTransactionOnlyCounts).isInstanceOf(IllegalStateException.class);
    }
}
