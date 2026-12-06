package com.modeltrial.api;

import java.net.URI;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;

/**
 * Translates every exception into the unified {@link ApiResponse} error envelope.
 *
 * <p>Responses deliberately omit stack traces, raw process output and any
 * environment value; unexpected failures are logged server-side with the full
 * cause and reported to the client as a generic message.</p>
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ApiResponse<Void>> handleApi(ApiException ex, HttpServletRequest request) {
        if (ex.getStatus() >= 500) {
            log.error("API error {} on {} {}", ex.getCode(), request.getMethod(), request.getRequestURI(), ex);
        } else {
            log.debug("API error {} on {}: {}", ex.getCode(), request.getRequestURI(), ex.getMessage());
        }
        return respond(ex.getStatus(), ex.getCode(), ex.getMessage(), request);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleValidation(
            MethodArgumentNotValidException ex, HttpServletRequest request) {

        List<ApiError.FieldError> fieldErrors = ex.getBindingResult().getFieldErrors().stream()
                .map(this::toFieldError)
                .toList();
        ApiError error = ApiError.of("VALIDATION_FAILED",
                "One or more fields are invalid.", fieldErrors, path(request));
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ApiResponse.failure(error));
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiResponse<Void>> handleConstraint(
            ConstraintViolationException ex, HttpServletRequest request) {

        List<ApiError.FieldError> fieldErrors = ex.getConstraintViolations().stream()
                .map(v -> new ApiError.FieldError(
                        v.getPropertyPath() == null ? "" : v.getPropertyPath().toString(),
                        v.getMessage()))
                .toList();
        ApiError error = ApiError.of("VALIDATION_FAILED",
                "One or more fields are invalid.", fieldErrors, path(request));
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ApiResponse.failure(error));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    public ResponseEntity<ApiResponse<Void>> handleMalformed(
            Exception ex, HttpServletRequest request) {
        return respond(400, "MALFORMED_REQUEST",
                "The request body or parameter could not be read.", request);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleMethod(
            HttpRequestMethodNotSupportedException ex, HttpServletRequest request) {
        return respond(405, "METHOD_NOT_ALLOWED",
                "Method " + ex.getMethod() + " is not supported for this endpoint.", request);
    }

    /**
     * A body whose declared media type no endpoint consumes (for example
     * {@code application/xml} on a JSON-only API).
     *
     * <p>Without this handler the exception fell through to {@link #handleUnexpected}
     * and came back as a 500, telling the caller the server was broken when in fact
     * the request was simply not understood. The media type is echoed back because
     * it arrived in the request header -- it is caller-supplied data, not server
     * state, so it is safe to repeat and useful for fixing the call.</p>
     */
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleUnsupportedMediaType(
            HttpMediaTypeNotSupportedException ex, HttpServletRequest request) {
        MediaType sent = ex.getContentType();
        String message = sent == null
                ? "The request media type is not supported by this endpoint."
                : "Media type '" + sent + "' is not supported by this endpoint.";
        return respond(415, "UNSUPPORTED_MEDIA_TYPE", message, request);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNoResource(
            NoResourceFoundException ex, HttpServletRequest request) {
        return respond(404, "NOT_FOUND", "The requested resource does not exist.", request);
    }

    /**
     * Last-resort handler. The cause is logged in full but never returned, so an
     * internal path, command line or environment value cannot leak to a client.
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleUnexpected(
            Exception ex, HttpServletRequest request) {
        log.error("Unhandled error on {} {}", request.getMethod(), request.getRequestURI(), ex);
        return respond(500, "INTERNAL_ERROR", "An unexpected error occurred.", request);
    }

    private ApiError.FieldError toFieldError(FieldError error) {
        String field = error.getField();
        // Reject a field that failed a nested-path binding by its leaf name only.
        int dot = field.lastIndexOf('.');
        if (dot >= 0) {
            field = field.substring(dot + 1);
        }
        return new ApiError.FieldError(field, error.getDefaultMessage());
    }

    private ResponseEntity<ApiResponse<Void>> respond(
            int status, String code, String message, HttpServletRequest request) {
        ApiError error = ApiError.of(code, message, path(request));
        return ResponseEntity.status(status).body(ApiResponse.failure(error));
    }

    private String path(HttpServletRequest request) {
        URI uri = URI.create(request.getRequestURI());
        return uri.getPath();
    }
}
