package com.modeltrial.domain;

/**
 * Lifecycle state of an experiment.
 */
public enum ExperimentStatus {
    /** Created but never launched. */
    DRAFT,
    /** At least one run has been enqueued. */
    RUNNING,
    /** Every run reached a terminal state. */
    COMPLETED,
    /** Every run reached a terminal state and at least one failed. */
    FAILED,
    /** Deleted or aborted by the user; kept for auditability. */
    ARCHIVED
}
