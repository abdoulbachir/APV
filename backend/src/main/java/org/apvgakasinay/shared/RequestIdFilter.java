package org.apvgakasinay.shared;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.util.HexFormat;
import org.apache.coyote.CloseNowException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * The outermost filter. It gives every request an identifier (quoted in error bodies and logs)
 * and sets the caching rule: public API responses are reusable only after checking with the
 * server, identity responses are never stored.
 *
 * It is also where a failure that no controller saw ends: an exception raised inside a filter
 * (the security filters, the session store) never reaches the controller advice. It is logged
 * here and answered with the contract's generic 500, so the framework's own error body is
 * never sent (identity-and-security.md, 9.7). The one exception is a database that could not
 * be had or went away before the request had recorded anything, which is answered 503
 * {@code unavailable} ({@link DatabaseUnavailable}).
 *
 * It is also where a request begins and ends for {@link ConnectionWait}: a request waits for a
 * database connection in vain once at most; and for {@link RequestWork}: once a request has
 * recorded work, a database lost later in it is answered 500, never 503.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestIdFilter extends OncePerRequestFilter {

    public static final String ATTRIBUTE = "apv.requestId";

    private static final Logger log = LoggerFactory.getLogger(RequestIdFilter.class);
    private static final SecureRandom RANDOM = new SecureRandom();

    /** A new identifier: 16 hexadecimal digits. */
    public static String newId() {
        byte[] bytes = new byte[8];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    /**
     * The identifier of this request. A request this filter never saw (one answered on the
     * error path of the server itself) is given one here, so every error body carries one.
     */
    public static String idOf(HttpServletRequest request, HttpServletResponse response) {
        if (request.getAttribute(ATTRIBUTE) instanceof String known) {
            return known;
        }
        String requestId = newId();
        request.setAttribute(ATTRIBUTE, requestId);
        if (response != null && !response.isCommitted()) {
            response.setHeader("X-Request-Id", requestId);
        }
        return requestId;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String requestId = newId();
        request.setAttribute(ATTRIBUTE, requestId);
        response.setHeader("X-Request-Id", requestId);
        String path = request.getRequestURI();
        if (ApiPaths.isNeverStored(path)) {
            // Every identity and donation answer, errors included: never stored by any cache.
            response.setHeader("Cache-Control", "no-store");
        } else if (path.startsWith("/api/")) {
            response.setHeader("Cache-Control", "no-cache");
        }
        ConnectionWait.beginRequest();
        RequestWork.beginRequest(requestId);
        try {
            chain.doFilter(request, response);
        } catch (IOException | ServletException | RuntimeException failure) {
            if (response.isCommitted()) {
                if (ofTheStream(failure)) {
                    // A client that went away while its answer was sent is not our failure: passed on as it is.
                    throw failure;
                }
                throw endedHalfWay(failure, requestId);
            }
            // What was buffered for the answer that failed is dropped; the headers stay.
            String unavailable = DatabaseUnavailable.reason(failure);
            if (unavailable != null && !RequestWork.anythingRecorded()) {
                // The session store or a counter met it (shared/DatabaseUnavailable). One line, no stack trace.
                log.warn("{} outside a controller, request {}", unavailable, requestId);
                response.resetBuffer();
                response.setHeader("Cache-Control", "no-store");
                response.setHeader("Retry-After", DatabaseUnavailable.RETRY_AFTER);
                ErrorWriter.write(request, response, 503, "unavailable", "Temporarily unavailable");
                return;
            }
            if (unavailable != null) {
                // Part of the request is recorded: "nothing was done, send it again" would be false (shared/RequestWork).
                log.error("{} outside a controller after this request had recorded work, request {}", unavailable, requestId, failure);
            } else {
                log.error("Unexpected error outside a controller, request {}", requestId, failure);
            }
            response.resetBuffer();
            response.setHeader("Cache-Control", "no-store");
            ErrorWriter.write(request, response, 500, "internal_error", "Unexpected error");
        } finally {
            RequestWork.endRequest();
            ConnectionWait.endRequest();
        }
    }

    /**
     * A failure after the answer has started to leave. Its status line and headers are with the
     * client and cannot be taken back, and no second answer can follow them. What is left is to
     * end the connection, so that the client sees an answer that stopped and not one that looks
     * whole, and to say so in one line. The server closes the connection for this exception and
     * logs nothing more itself.
     */
    private static IOException endedHalfWay(Exception failure, String requestId) {
        // The servlet wraps what a controller threw; the kind of failure is the one inside.
        Throwable thrown = failure instanceof ServletException && failure.getCause() != null ? failure.getCause() : failure;
        String unavailable = DatabaseUnavailable.reasonEvenWhileCommitting(failure);
        String what = unavailable != null ? unavailable : thrown.getClass().getSimpleName();
        log.error("Answer ended half-way, its status already sent: {}, request {}", what, requestId);
        return new CloseNowException(what);
    }

    /**
     * True when the failure is, or was caused by, the connection to the client itself.
     *
     * <p>An input or output error says so only when nothing of the database stands above it in
     * the chain of causes. The database driver reports a broken connection to the database as
     * an I/O error too, wrapped in its own exception: that is the database going away, not the
     * client, and it gets the one line of {@link #endedHalfWay} like any other failure.
     */
    static boolean ofTheStream(Throwable failure) {
        Throwable cause = failure;
        for (int depth = 0; cause != null && depth < 16; depth++) {
            if (cause instanceof SQLException) {
                return false;
            }
            if (cause instanceof IOException) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }
}
