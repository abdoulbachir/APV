package org.apvgakasinay.shared;

import org.springframework.http.HttpStatus;

/** An error the client caused, reported with the error envelope of the contract. */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    private final String fieldName;
    private final String fieldCode;

    private final java.util.Map<String, String> headers = new java.util.LinkedHashMap<>();
    private final java.util.List<java.util.Map<String, String>> fields = new java.util.ArrayList<>();

    private ApiException(HttpStatus status, String code, String message, String fieldName, String fieldCode) {
        super(message);
        this.status = status;
        this.code = code;
        this.fieldName = fieldName;
        this.fieldCode = fieldCode;
    }

    /** Any other error of the contract: a status, a machine-readable code and a developer message. */
    public static ApiException of(HttpStatus status, String code, String message) {
        return new ApiException(status, code, message, null, null);
    }

    /** Adds a response header, for example Retry-After or Allow. */
    public ApiException header(String name, String value) {
        headers.put(name, value);
        return this;
    }

    public java.util.Map<String, String> headers() {
        return headers;
    }

    /**
     * Names a field this error is about, with the contract's field code, for an error other than
     * a validation error (for example 409 {@code case_incomplete}, which names each missing field).
     */
    public ApiException field(String name, String fieldCode) {
        fields.add(java.util.Map.of("name", name, "code", fieldCode));
        return this;
    }

    /** Every field named, the one of a validation error first. */
    public java.util.List<java.util.Map<String, String>> fields() {
        java.util.List<java.util.Map<String, String>> all = new java.util.ArrayList<>();
        if (fieldName != null) {
            all.add(java.util.Map.of("name", fieldName, "code", fieldCode));
        }
        all.addAll(fields);
        return all;
    }

    /** 400 validation_error naming one query parameter. */
    public static ApiException invalid(String field, String fieldCode, String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, "validation_error", message, field, fieldCode);
    }

    /** 404 case_not_found. Deliberately the same for a draft and for a code that does not exist. */
    public static ApiException caseNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "case_not_found", "Case not found", null, null);
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }

    public String fieldName() {
        return fieldName;
    }

    public String fieldCode() {
        return fieldCode;
    }
}
