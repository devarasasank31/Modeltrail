package com.modeltrial.domain;

/**
 * Lifecycle state of a single model run.
 *
 * <p>A run only reports {@link #COMPLETED} after both the model process and every
 * configured validation command have reached a terminal state successfully.</p>
 */
public enum RunStatus {
    /** Persisted, not yet accepted by the scheduler. */
    PENDING,
    /** Accepted by the scheduler, waiting for a free execution slot. */
    QUEUED,
    /** Repository and worktree are being prepared. */
    PREPARING,
    /** The model process is executing. */
    RUNNING,
    /** Validation commands (test / build / lint) are executing. */
    VALIDATING,
    /** Terminal: model process and validation finished successfully. */
    COMPLETED,
    /** Terminal: model process or validation failed. */
    FAILED,
    /** Terminal: a configured timeout elapsed. */
    TIMED_OUT,
    /** Terminal: cancelled by the user. */
    CANCELLED;

    public boolean isTerminal() {
        return this == COMPLETED || this == FAILED || this == TIMED_OUT || this == CANCELLED;
    }
}
