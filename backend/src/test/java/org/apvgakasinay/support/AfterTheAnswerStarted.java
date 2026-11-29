package org.apvgakasinay.support;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.sql.SQLTransientConnectionException;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Supplier;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Watches every request of the integration tests for a third thing: a database connection
 * asked for after the answer has started to leave. It is noted, with where it happened, and
 * {@link ConnectionNestingCheck} fails the test during which it happened.
 *
 * <p>Once the status of an answer has left, nothing that fails can be answered any more: the
 * connection to the client is ended and the client sees an answer cut short, although the work
 * may be recorded. A database that cannot be had at that moment did exactly this (independent
 * re-check of the P1 and P2 corrections, finding Q1). So a request is to need nothing of the
 * database once its answer has started: the answer is complete or not started.
 *
 * <p>{@link #refusing} stages the failure itself: while it runs, a connection asked for after
 * the answer started is refused the way a full pool refuses one.
 *
 * <p>This class is in the test tree and is found by the application's component scan there; the
 * application itself has no such thing.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class AfterTheAnswerStarted extends OncePerRequestFilter {

    private static final ThreadLocal<HttpServletResponse> ANSWER = new ThreadLocal<>();
    private static final Queue<String> FOUND = new ConcurrentLinkedQueue<>();
    private static volatile boolean refusing;

    /** Every place a request asked for a connection after its answer had started since the last call, and forgets them. */
    public static List<String> drain() {
        List<String> found = new ArrayList<>();
        for (String one = FOUND.poll(); one != null; one = FOUND.poll()) {
            found.add(one);
        }
        return found;
    }

    /** Runs the work with no database connection to be had once an answer has started, as with every connection in use. */
    public static <T> T refusing(Supplier<T> work) {
        refusing = true;
        try {
            return work.get();
        } finally {
            refusing = false;
        }
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        ANSWER.set(response);
        try {
            chain.doFilter(request, response);
        } finally {
            ANSWER.remove();
        }
    }

    /** Called by the watched pool for every connection asked for, before the pool is asked. */
    static void aConnectionIsAskedFor() throws SQLTransientConnectionException {
        HttpServletResponse answer = ANSWER.get();
        if (answer == null || !answer.isCommitted()) {
            return;
        }
        StringBuilder frames = new StringBuilder();
        for (StackTraceElement frame : new Throwable().getStackTrace()) {
            String type = frame.getClassName();
            if ((type.startsWith("org.apvgakasinay.") && !type.startsWith("org.apvgakasinay.support."))
                    || type.startsWith("org.springframework.session.") || type.startsWith("org.springframework.security.")
                    || type.startsWith("org.springframework.web.servlet.")) {
                frames.append("\n      at ").append(type.replaceAll("\\$\\$SpringCGLIB\\$\\$\\d+", "")).append('.').append(frame.getMethodName())
                        .append(':').append(frame.getLineNumber());
            }
        }
        if (refusing) {
            FOUND.add("staged: " + frames);
            throw new SQLTransientConnectionException("staged by the test: no connection is to be had after the answer has started");
        }
        FOUND.add("a request asked for a database connection after its answer had started" + frames);
    }
}
