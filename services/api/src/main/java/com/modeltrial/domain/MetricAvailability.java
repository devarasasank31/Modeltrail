package com.modeltrial.domain;

/**
 * Whether a benchmark metric was actually observed during a run.
 *
 * <p>ModelTrial never fabricates numbers: anything not measured is explicitly
 * marked {@link #UNAVAILABLE} and rendered as "Not available" in the UI.</p>
 */
public enum MetricAvailability {
    /** Measured directly from execution evidence. */
    AVAILABLE,
    /** Could not be measured (provider did not report it, parsing failed, …). */
    UNAVAILABLE,
    /** Not applicable to this provider or configuration. */
    NOT_APPLICABLE
}
