package com.modeltrial.provider;

import java.util.Map;

/**
 * A pluggable execution backend for one kind of AI model provider.
 *
 * <p>Implementations must be independent of one another and must never hardcode
 * credentials: secrets are resolved from the environment at execution time and
 * are never logged, persisted or returned by the API.</p>
 */
public interface ModelProvider {

    /** Stable provider key used in the database, e.g. {@code opencode}. */
    String getProviderName();

    /** Human-readable name shown in the UI. */
    String getDisplayName();

    /** What this provider can and cannot contribute to a benchmark. */
    ProviderCapabilities getCapabilities();

    /**
     * Checks that a configuration is usable.
     *
     * @param configuration non-secret references plus, transiently, any values the
     *                      caller supplied; the returned map is always masked
     */
    ProviderValidationResult validateConfiguration(Map<String, String> configuration);

    /**
     * Executes the task inside the given working directory.
     *
     * <p>Implementations must respect {@link ProviderTask#timeoutMs()} and
     * {@link ProviderTask#cancellation()}, must stream output through
     * {@link ProviderTask#logSink()}, and must not push anything to a remote.</p>
     */
    ProviderExecutionResult executeTask(ProviderTask task) throws ProviderException;
}
