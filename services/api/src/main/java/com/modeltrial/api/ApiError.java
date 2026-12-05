package com.modeltrial.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Structured error payload returned for every failed request.
 *
 * @param code      stable machine-readable error code
 * @param message   human-readable summary; never contains secrets
 * @param fieldErrors per-field validation messages, present for 400 responses
 * @param timestamp when the error was produced
 * @param path      request path that produced the error
 */
public record ApiError(
        String code,
        String message,
        List<FieldError> fieldErrors,
        Instant timestamp,
        String path
) {

    public record FieldError(String field, String message) {}

    public static ApiError of(String code, String message, String path) {
        return new ApiError(code, message, List.of(), Instant.now(), path);
    }

    public static ApiError of(String code, String message, List<FieldError> fieldErrors, String path) {
        return new ApiError(code, message, fieldErrors == null ? List.of() : fieldErrors,
                Instant.now(), path);
    }

    /** Convenience view for logging: contains no request payload data. */
    public Map<String, Object> toLogMap() {
        return Map.of("code", code, "message", message, "path", path);
    }
}
