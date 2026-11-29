package org.apvgakasinay.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * What a controller's failure is answered when the database could not be had or was lost:
 * "nothing was done" only while that is true, and nothing at all once the answer has started
 * (independent check of the re-check branch, findings P1 and P2).
 */
class ApiExceptionHandlerTest {

    private static final Exception LOST = new DataAccessResourceFailureException("PreparedStatementCallback; ...",
            new SQLException("FATAL: terminating connection due to administrator command", "57P01"));
    private static final Exception NONE_IN_TIME = new CannotGetJdbcConnectionException("Failed to obtain JDBC Connection",
            new SQLTransientConnectionException("HikariPool-1 - Connection is not available, request timed out after 2000ms"));

    private final ApiExceptionHandler handler = new ApiExceptionHandler();
    private final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/auth/logout");
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    @BeforeEach
    void aRequest() {
        RequestWork.beginRequest("0123456789abcdef");
        request.setAttribute(RequestIdFilter.ATTRIBUTE, "0123456789abcdef");
    }

    @AfterEach
    void ends() {
        RequestWork.endRequest();
    }

    @SuppressWarnings("unchecked")
    private static String code(ResponseEntity<Map<String, Object>> answer) {
        return (String) ((Map<String, Object>) answer.getBody().get("error")).get("code");
    }

    @Test
    void whileNothingIsRecordedALostOrBusyDatabaseIsAnsweredUnavailable() throws Exception {
        for (Exception unavailable : new Exception[] {LOST, NONE_IN_TIME}) {
            ResponseEntity<Map<String, Object>> answer = handler.unexpected(unavailable, request, response);
            assertThat(answer.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(answer.getHeaders().getFirst("Retry-After")).isEqualTo("5");
            assertThat(code(answer)).isEqualTo("unavailable");
        }
    }

    /** Finding S1 of the re-check: what reads this is the session store, which then stores no change of the session. */
    @Test
    void anUnexpectedFailureIsSaidSoBeforeItsAnswerIsWritten() throws Exception {
        assertThat(RequestWork.answeredAsFailure()).isFalse();
        handler.unexpected(new IllegalStateException("anything"), request, response);
        assertThat(RequestWork.answeredAsFailure()).isTrue();
    }

    @Test
    void aRefusalIsNotAFailure() {
        handler.clientError(ApiException.of(HttpStatus.UNAUTHORIZED, "invalid_credentials", "Invalid credentials"), request, response);
        assertThat(RequestWork.answeredAsFailure()).isFalse();
    }

    @Test
    void onceTheRequestHasRecordedWorkTheSameFailuresAreNeverAnsweredUnavailable() throws Exception {
        RequestWork.recorded();
        for (Exception unavailable : new Exception[] {LOST, NONE_IN_TIME}) {
            ResponseEntity<Map<String, Object>> answer = handler.unexpected(unavailable, request, response);
            assertThat(answer.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
            assertThat(answer.getHeaders().getFirst("Retry-After")).isNull();
            assertThat(code(answer)).isEqualTo("internal_error");
        }
    }

    @Test
    void onceTheAnswerHasStartedNothingIsWrittenAndTheFailureIsHandedBackAsItCame() throws Exception {
        response.flushBuffer();

        // The same exception, not another: that is how the framework knows it was not handled.
        assertThatThrownBy(() -> handler.unexpected(LOST, request, response)).isSameAs(LOST);
        ApiException refusal = ApiException.of(HttpStatus.CONFLICT, "donation_state_conflict", "Not in a state for this");
        assertThatThrownBy(() -> handler.clientError(refusal, request, response)).isSameAs(refusal);
        assertThat(response.getContentAsByteArray()).isEmpty();
    }
}
