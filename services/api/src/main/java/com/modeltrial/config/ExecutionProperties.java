package com.modeltrial.config;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration for the execution engine.
 *
 * <p>All values are environment-overridable through {@code MODELTRIAL_*} variables so
 * that deployments never need to edit source files.</p>
 */
@ConfigurationProperties(prefix = "modeltrial.execution")
public record ExecutionProperties(

        /** Root directory in which isolated worktrees are created. Must be owned by ModelTrial. */
        String workRoot,

        /** Absolute paths (or path prefixes) of repositories the engine is allowed to touch. */
        List<String> allowedRepositoryRoots,

        /** Maximum number of model runs executing concurrently. */
        int maxConcurrentRuns,

        /** Hard wall-clock timeout for a single model run, in milliseconds. */
        long defaultTimeoutMs,

        /** Hard wall-clock timeout for a single validation command, in milliseconds. */
        long validationTimeoutMs,

        /** Maximum bytes captured from a single process before output is truncated. */
        long maxOutputBytes,

        /** Maximum number of log lines persisted per run. */
        int maxLogLines,

        /** Whether to delete worktrees after a run reaches a terminal state. */
        boolean cleanupWorktrees,

        /** Require explicit consent (stored on the experiment) before executing code. */
        boolean requireConsent
) {

    public ExecutionProperties {
        if (workRoot == null || workRoot.isBlank()) {
            workRoot = System.getProperty("user.home") + "/.modeltrial/worktrees";
        }
        if (allowedRepositoryRoots == null) {
            allowedRepositoryRoots = List.of();
        }
        if (maxConcurrentRuns <= 0) {
            maxConcurrentRuns = 2;
        }
        if (defaultTimeoutMs <= 0) {
            defaultTimeoutMs = Duration.ofMinutes(15).toMillis();
        }
        if (validationTimeoutMs <= 0) {
            validationTimeoutMs = Duration.ofMinutes(10).toMillis();
        }
        if (maxOutputBytes <= 0) {
            maxOutputBytes = 5L * 1024 * 1024;
        }
        if (maxLogLines <= 0) {
            maxLogLines = 20_000;
        }
    }
}
