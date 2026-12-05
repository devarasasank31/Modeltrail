package com.modeltrial.provider;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Everything a provider needs in order to execute one task.
 *
 * @param workingDirectory isolated worktree the provider must operate in
 * @param taskPrompt        full task text (title + instructions) to hand to the model
 * @param providerName      provider key, e.g. {@code opencode}
 * @param modelIdentifier   model key, e.g. {@code anthropic/claude-sonnet-4}
 * @param timeoutMs         wall-clock budget for this run
 * @param maxOutputBytes    cap on captured output
 * @param configuration     non-secret configuration references (baseUrl,
 *                          apiKeyEnvVar, executable, …). Secret values are never
 *                          placed here; providers resolve them from the
 *                          environment themselves.
 * @param logSink           callback for streaming output lines as they arrive
 * @param cancellation      polled between output reads; {@code true} means stop
 */
public record ProviderTask(
        Path workingDirectory,
        String taskPrompt,
        String providerName,
        String modelIdentifier,
        long timeoutMs,
        long maxOutputBytes,
        Map<String, String> configuration,
        LogSink logSink,
        CancellationSignal cancellation
) {

    /** Receives one output line from a provider process. */
    @FunctionalInterface
    public interface LogSink {
        void accept(String stream, String line);
    }

    /** Polled by providers to honour cancellation without blocking on the process. */
    @FunctionalInterface
    public interface CancellationSignal {
        boolean isCancelled();
    }
}
