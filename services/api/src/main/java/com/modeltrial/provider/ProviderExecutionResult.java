package com.modeltrial.provider;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Result of executing a task through a {@link ModelProvider}.
 *
 * @param exitCode        process exit code, or {@code null} when the provider did
 *                        not run a process (e.g. manual mode)
 * @param timedOut        whether the provider hit its timeout
 * @param cancelled       whether the run was cancelled
 * @param output          combined standard output captured from the provider
 * @param errorOutput     combined standard error captured from the provider
 * @param errorMessage    human-readable failure summary, {@code null} on success
 * @param inputTokens     input tokens reported by the provider, {@code null} if not reported
 * @param outputTokens    output tokens reported by the provider, {@code null} if not reported
 * @param estimatedCostUsd provider-reported or price-derived cost, {@code null} if unknown
 * @param requiresManualCompletion whether the caller must wait for a human to finish
 * @param patch           unified diff a text-only provider returned, to be applied
 *                        with {@code git apply}; {@code null} when the provider
 *                        edited the worktree itself
 */
public record ProviderExecutionResult(
        Integer exitCode,
        boolean timedOut,
        boolean cancelled,
        String output,
        String errorOutput,
        String errorMessage,
        Long inputTokens,
        Long outputTokens,
        Double estimatedCostUsd,
        boolean requiresManualCompletion,
        String patch
) {

    public ProviderExecutionResult(Integer exitCode, boolean timedOut, boolean cancelled,
                                   String output, String errorOutput, String errorMessage,
                                   Long inputTokens, Long outputTokens, Double estimatedCostUsd,
                                   boolean requiresManualCompletion) {
        this(exitCode, timedOut, cancelled, output, errorOutput, errorMessage,
                inputTokens, outputTokens, estimatedCostUsd, requiresManualCompletion, null);
    }

    public boolean isSuccess() {
        return !timedOut && !cancelled && errorMessage == null
                && (exitCode == null || exitCode == 0);
    }

    public static ProviderExecutionResult failure(String message) {
        return new ProviderExecutionResult(1, false, false, "", "", message,
                null, null, null, false);
    }

    public static ProviderExecutionResult timeout(String message) {
        return new ProviderExecutionResult(null, true, false, "", "", message,
                null, null, null, false);
    }

    public static ProviderExecutionResult cancelled(String message) {
        return new ProviderExecutionResult(null, false, true, "", "", message,
                null, null, null, false);
    }
}
