package org.apvgakasinay.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import java.io.IOException;
import java.sql.SQLException;
import java.util.List;
import org.apache.coyote.CloseNowException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * What the outermost filter answers when the database is lost outside any controller, before
 * and after the request has recorded work, and what it does once the answer has started to
 * leave (independent check of the re-check branch, findings P1 and P2).
 */
@ExtendWith(OutputCaptureExtension.class)
class RequestIdFilterTest {

    private static final RuntimeException LOST = new DataAccessResourceFailureException("PreparedStatementCallback; ...",
            new SQLException("FATAL: terminating connection due to administrator command", "57P01"));

    private final RequestIdFilter filter = new RequestIdFilter();
    private final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/admin/donations/x/confirm");
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    @Test
    void aDatabaseLostBeforeAnythingIsRecordedIsAnsweredUnavailable(CapturedOutput output) throws Exception {
        int from = output.getAll().length();
        filter.doFilter(request, response, (req, res) -> {
            throw LOST;
        });

        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(response.getHeader("Retry-After")).isEqualTo("5");
        assertThat(response.getContentAsString()).contains("\"code\":\"unavailable\"");
        assertThat(output.getAll().substring(from)).contains("Database connection lost (SQLSTATE 57P01) outside a controller, request " + response.getHeader("X-Request-Id"));
        assertThat(output.getAll().substring(from)).doesNotContain("ERROR");
    }

    @Test
    void aDatabaseLostAfterTheRequestRecordedWorkIsNeverAnsweredUnavailable(CapturedOutput output) throws Exception {
        int from = output.getAll().length();
        filter.doFilter(request, response, (req, res) -> {
            // What a commit of the request does (shared/Transactions).
            RequestWork.recorded();
            throw LOST;
        });

        assertThat(response.getStatus()).isEqualTo(500);
        assertThat(response.getHeader("Retry-After")).isNull();
        assertThat(response.getContentAsString()).contains("\"code\":\"internal_error\"");
        List<String> errors = output.getAll().substring(from).lines().filter(line -> line.contains(" ERROR ")).toList();
        assertThat(errors).hasSize(1);
        assertThat(errors.get(0)).contains("after this request had recorded work, request " + response.getHeader("X-Request-Id"));
    }

    @Test
    void whatOneRequestRecordedSaysNothingOfTheNext() throws Exception {
        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> RequestWork.recorded());
        assertThat(RequestWork.inRequest()).as("the request is closed").isFalse();

        filter.doFilter(new MockHttpServletRequest("GET", "/api/site"), response, (req, res) -> {
            throw LOST;
        });
        assertThat(response.getStatus()).isEqualTo(503);
    }

    @Test
    void anErrorAnswerDeclaresItsOwnLengthWhateverTheFailedAnswerHadDeclared() throws Exception {
        filter.doFilter(request, response, (req, res) -> {
            // The page that failed had announced its length before the failure.
            res.setContentLength(1204);
            throw LOST;
        });

        assertThat(response.getContentLength()).isEqualTo(response.getContentAsByteArray().length);
    }

    @Test
    void aFailureAfterTheAnswerHasStartedEndsTheConnectionAndIsLoggedInOneLine(CapturedOutput output) {
        int from = output.getAll().length();
        FilterChain started = (req, res) -> {
            res.setContentType("application/json");
            res.flushBuffer();
            throw LOST;
        };

        // The server closes the connection for this exception and logs nothing of its own.
        assertThatThrownBy(() -> filter.doFilter(request, response, started)).isInstanceOf(CloseNowException.class);

        assertThat(response.getStatus()).as("no second status").isEqualTo(200);
        List<String> logged = output.getAll().substring(from).lines().toList();
        List<String> errors = logged.stream().filter(line -> line.contains(" ERROR ")).toList();
        assertThat(errors).hasSize(1);
        assertThat(errors.get(0)).contains("Answer ended half-way, its status already sent: Database connection lost (SQLSTATE 57P01), request "
                + response.getHeader("X-Request-Id"));
        assertThat(logged).as("no stack trace").noneMatch(line -> line.startsWith("\tat ") || line.startsWith("Caused by: "));
    }

    /**
     * Finding Q2 of the re-check: the database driver reports a broken connection to the
     * database as an input/output error of its own. That is not the client going away.
     */
    @Test
    void aDatabaseLostAtTheNetworkAfterTheAnswerHasStartedIsLoggedInOneLineToo(CapturedOutput output) {
        RuntimeException cutAtTheNetwork = new DataAccessResourceFailureException("PreparedStatementCallback; ...",
                new SQLException("An I/O error occurred while sending to the backend.", "08006", new java.net.SocketException("Connection reset")));
        for (Exception failure : new Exception[] {cutAtTheNetwork, new ServletException("Request processing failed", cutAtTheNetwork)}) {
            int from = output.getAll().length();
            MockHttpServletResponse answer = new MockHttpServletResponse();
            FilterChain started = (req, res) -> {
                res.flushBuffer();
                if (failure instanceof ServletException wrapped) {
                    throw wrapped;
                }
                throw (RuntimeException) failure;
            };

            assertThatThrownBy(() -> filter.doFilter(request, answer, started)).isInstanceOf(CloseNowException.class);

            List<String> logged = output.getAll().substring(from).lines().toList();
            List<String> errors = logged.stream().filter(line -> line.contains(" ERROR ")).toList();
            assertThat(errors).hasSize(1);
            assertThat(errors.get(0)).contains("Answer ended half-way, its status already sent: Database connection lost (SQLSTATE 08006), request "
                    + answer.getHeader("X-Request-Id"));
            assertThat(logged).as("no stack trace").noneMatch(line -> line.startsWith("\tat ") || line.startsWith("Caused by: "));
        }
    }

    @Test
    void anInputOutputErrorIsTheClientsOnlyWhenNothingOfTheDatabaseStandsAboveIt() {
        IOException brokenPipe = new IOException("Broken pipe");
        assertThat(RequestIdFilter.ofTheStream(brokenPipe)).isTrue();
        assertThat(RequestIdFilter.ofTheStream(new ServletException("Request processing failed", brokenPipe))).isTrue();
        assertThat(RequestIdFilter.ofTheStream(new java.io.UncheckedIOException(brokenPipe))).isTrue();
        assertThat(RequestIdFilter.ofTheStream(new SQLException("An I/O error occurred while sending to the backend.", "08006", brokenPipe))).isFalse();
        assertThat(RequestIdFilter.ofTheStream(new DataAccessResourceFailureException("...",
                new SQLException("This connection has been closed.", "08003", new java.io.EOFException())))).isFalse();
        assertThat(RequestIdFilter.ofTheStream(new IllegalStateException("anything else"))).isFalse();
    }

    @Test
    void aClientThatWentAwayWhileItsAnswerWasSentIsPassedOnAsItIs(CapturedOutput output) {
        int from = output.getAll().length();
        IOException gone = new IOException("Broken pipe");
        FilterChain started = (req, res) -> {
            res.flushBuffer();
            throw gone;
        };

        assertThatThrownBy(() -> filter.doFilter(request, response, started)).isSameAs(gone);
        // Also as the servlet hands it on when a controller met it.
        ServletException wrapped = new ServletException("Request processing failed", gone);
        assertThatThrownBy(() -> filter.doFilter(request, response, (req, res) -> {
            throw wrapped;
        })).isSameAs(wrapped);
        assertThat(output.getAll().substring(from)).doesNotContain("ERROR");
    }
}
