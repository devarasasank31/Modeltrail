package com.modeltrial.provider;

import java.util.List;
import java.util.Map;

/**
 * Validation outcome for a provider configuration.
 *
 * <p>Messages are written to be safe to display: a bad API key is reported as
 * "the configured key is missing or malformed", never echoed back.</p>
 *
 * @param valid    whether the configuration can be used
 * @param problems human-readable, secret-free problems
 * @param maskedConfiguration the configuration with any sensitive value masked,
 *                            safe to persist and return over the API
 */
public record ProviderValidationResult(
        boolean valid,
        List<String> problems,
        Map<String, String> maskedConfiguration
) {

    public ProviderValidationResult {
        problems = problems == null ? List.of() : List.copyOf(problems);
        maskedConfiguration = maskedConfiguration == null
                ? Map.of() : Map.copyOf(maskedConfiguration);
    }

    public static ProviderValidationResult ok(Map<String, String> masked) {
        return new ProviderValidationResult(true, List.of(), masked);
    }

    public static ProviderValidationResult invalid(List<String> problems,
                                                   Map<String, String> masked) {
        return new ProviderValidationResult(false, problems, masked);
    }
}
