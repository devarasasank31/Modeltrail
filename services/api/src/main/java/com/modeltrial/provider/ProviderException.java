package com.modeltrial.provider;

/**
 * Raised when a provider cannot execute a task for a configuration-level reason.
 *
 * <p>The message is always safe to persist and display: it never embeds a
 * command line containing credentials or raw environment output.</p>
 */
public class ProviderException extends Exception {

    public enum Kind {
        /** Configuration is missing or invalid. */
        CONFIGURATION,
        /** The provider executable or endpoint could not be reached. */
        UNAVAILABLE,
        /** The provider process failed. */
        EXECUTION,
        /** The provider's output could not be interpreted. */
        MALFORMED_OUTPUT
    }

    private final Kind kind;

    public ProviderException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public ProviderException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public Kind getKind() {
        return kind;
    }
}
