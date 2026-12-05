package com.modeltrial.domain;

/**
 * Source stream for a persisted log line.
 */
public enum LogStreamType {
    /** High-level orchestration events (phase transitions, preparation steps). */
    SYSTEM,
    /** Standard output of the model process. */
    STDOUT,
    /** Standard error of the model process. */
    STDERR,
    /** Standard output of a validation command. */
    VALIDATION_OUT,
    /** Standard error of a validation command. */
    VALIDATION_ERR
}
