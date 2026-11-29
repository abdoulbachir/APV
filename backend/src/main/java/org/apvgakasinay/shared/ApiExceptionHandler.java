package org.apvgakasinay.shared;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/** Turns every failure into the {@code Error} schema of the contract. Never leaks internals. */
@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    ResponseEntity<Map<String, Object>> clientError(ApiException error, HttpServletRequest request, HttpServletResponse sent) {
        notOnceTheAnswerHasStarted(error, sent);
        Map<String, Object> body = body(error.code(), error.getMessage(), request);
        if (error.fieldName() != null) {
            body.put("fields", List.of(Map.of("name", error.fieldName(), "code", error.fieldCode())));
            // "fields" is listed before "requestId" in the contract examples.
            body.put("requestId", body.remove("requestId"));
        }
        ResponseEntity.BodyBuilder response = ResponseEntity.status(error.status()).contentType(MediaType.APPLICATION_JSON);
        error.headers().forEach(response::header);
        return response.body(Map.of("error", body));
    }

    /**
     * Anything that is not one of the approved GET endpoints does not exist, whatever the
     * method. The contract has no "method not allowed" code, so this is 404 not_found.
     */
    @ExceptionHandler({NoResourceFoundException.class, NoHandlerFoundException.class, HttpRequestMethodNotSupportedException.class})
    ResponseEntity<Map<String, Object>> notFound(HttpServletRequest request) {
        return respond(HttpStatus.NOT_FOUND, body("not_found", "Not found", request));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String, Object>> unexpected(Exception error, HttpServletRequest request, HttpServletResponse response) throws Exception {
        notOnceTheAnswerHasStarted(error, response);
        // Said before the answer is written: what the request changed in its session is not stored with it (shared/RequestWork).
        RequestWork.answersAsFailure();
        String unavailable = DatabaseUnavailable.reason(error);
        if (unavailable != null && !RequestWork.anythingRecorded()) {
            // Not an error of the application, and one line is enough: there may be many at once.
            log.warn("{}, request {}", unavailable, request.getAttribute(RequestIdFilter.ATTRIBUTE));
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).contentType(MediaType.APPLICATION_JSON)
                    .header("Retry-After", DatabaseUnavailable.RETRY_AFTER)
                    .body(Map.of("error", body("unavailable", "Temporarily unavailable", request)));
        }
        if (unavailable != null) {
            // Part of the request is recorded: "nothing was done, send it again" would be false (shared/RequestWork).
            log.error("{} after this request had recorded work, request {}", unavailable, request.getAttribute(RequestIdFilter.ATTRIBUTE), error);
            return respond(HttpStatus.INTERNAL_SERVER_ERROR, body("internal_error", "Unexpected error", request));
        }
        log.error("Unexpected error, request {}", request.getAttribute(RequestIdFilter.ATTRIBUTE), error);
        return respond(HttpStatus.INTERNAL_SERVER_ERROR, body("internal_error", "Unexpected error", request));
    }

    /**
     * An answer whose status has left cannot be given another, and an error body written now
     * would arrive under that first status: a 200 that says "error". So nothing is written
     * here. The failure is handed back as it came, which the framework takes as "not handled",
     * and the outermost filter ends the connection and logs it ({@link RequestIdFilter}).
     */
    private static <E extends Exception> void notOnceTheAnswerHasStarted(E error, HttpServletResponse response) throws E {
        if (response.isCommitted()) {
            throw error;
        }
    }

    private static Map<String, Object> body(String code, String message, HttpServletRequest request) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("code", code);
        error.put("message", message);
        error.put("requestId", String.valueOf(request.getAttribute(RequestIdFilter.ATTRIBUTE)));
        return error;
    }

    private static ResponseEntity<Map<String, Object>> respond(HttpStatus status, Map<String, Object> error) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(Map.of("error", error));
    }
}
