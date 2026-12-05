package com.modeltrial.execution;

import java.util.LinkedHashMap;
import java.util.Map;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Reads the non-secret configuration JSON stored on a {@code ModelConfiguration}.
 *
 * <p>Values here are references (base URLs, executable paths, environment
 * variable <em>names</em>) — never credential values. Any value that looks like a
 * secret is dropped defensively before it can reach a log or a response.</p>
 */
public final class ProviderConfigurationParser {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final String[] SECRET_HINTS = {
        "apikey", "api_key", "api-key", "secret", "token", "password",
        "passwd", "credential", "authorization", "privatekey", "private_key"
    };

    private ProviderConfigurationParser() {}

    /**
     * @param json stored configuration reference, may be null or blank
     * @return parsed map with secret-looking entries removed; empty map on any
     *         parse failure so a malformed value never breaks a run
     */
    public static Map<String, String> parse(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, String> raw = MAPPER.readValue(json,
                    new TypeReference<LinkedHashMap<String, String>>() {});
            Map<String, String> sanitized = new LinkedHashMap<>();
            for (Map.Entry<String, String> entry : raw.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null) {
                    continue;
                }
                if (looksSecret(entry.getKey())) {
                    continue;
                }
                sanitized.put(entry.getKey(), entry.getValue());
            }
            return sanitized;
        } catch (com.fasterxml.jackson.core.JsonProcessingException | RuntimeException e) {
            return Map.of();
        }
    }

    /** @return true when the key name suggests it holds a credential */
    public static boolean looksSecret(String key) {
        String normalized = key.toLowerCase().replaceAll("[^a-z0-9]", "");
        for (String hint : SECRET_HINTS) {
            String needle = hint.replaceAll("[^a-z0-9]", "");
            if (normalized.contains(needle)) {
                return true;
            }
        }
        return false;
    }
}
