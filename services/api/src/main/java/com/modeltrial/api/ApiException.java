package com.modeltrial.api;

/**
 * Base class for errors that map to a specific HTTP status and a stable
 * machine-readable code.
 *
 * <p>Subclasses deliberately carry no raw provider or process output: messages are
 * written so they are safe to return to a client and to log.</p>
 */
public abstract class ApiException extends RuntimeException {

    private final int status;
    private final String code;

    protected ApiException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    protected ApiException(int status, String code, String message, Throwable cause) {
        super(message, cause);
        this.status = status;
        this.code = code;
    }

    public int getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }

    public static ApiException notFound(String message) {
        return new NotFoundException(message);
    }

    public static ApiException badRequest(String message) {
        return new BadRequestException(message);
    }

    public static ApiException conflict(String message) {
        return new ConflictException(message);
    }

    public static ApiException forbidden(String message) {
        return new ForbiddenException(message);
    }

    public static class NotFoundException extends ApiException {
        public NotFoundException(String message) {
            super(404, "NOT_FOUND", message);
        }
    }

    public static class BadRequestException extends ApiException {
        public BadRequestException(String message) {
            super(400, "BAD_REQUEST", message);
        }
    }

    public static class ConflictException extends ApiException {
        public ConflictException(String message) {
            super(409, "CONFLICT", message);
        }
    }

    public static class ForbiddenException extends ApiException {
        public ForbiddenException(String message) {
            super(403, "FORBIDDEN", message);
        }
    }

    /**
     * Server-side failure whose message is safe to return to a client (it never
     * embeds a command line, path outside the work root, or environment value).
     */
    public static class InternalException extends ApiException {
        public InternalException(String code, String message) {
            super(500, code, message);
        }

        public InternalException(String code, String message, Throwable cause) {
            super(500, code, message, cause);
        }
    }
}
