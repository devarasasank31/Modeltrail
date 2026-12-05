package com.modeltrial.provider;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.modeltrial.api.ApiException;

/**
 * Registry of available {@link ModelProvider} implementations.
 *
 * <p>Providers are discovered as Spring beans and kept independent of each other;
 * adding a new provider requires no change here.</p>
 */
@Component
public class ProviderRegistry {

    private final Map<String, ModelProvider> providers = new LinkedHashMap<>();

    public ProviderRegistry(List<ModelProvider> discovered) {
        for (ModelProvider provider : discovered) {
            providers.put(provider.getProviderName(), provider);
        }
    }

    public Optional<ModelProvider> find(String providerName) {
        if (providerName == null) return Optional.empty();
        return Optional.ofNullable(providers.get(providerName.trim()));
    }

    /** @throws ApiException when the provider key is unknown */
    public ModelProvider require(String providerName) {
        return find(providerName).orElseThrow(() -> ApiException.badRequest(
                "Unknown provider '" + providerName + "'. Available providers: "
                        + String.join(", ", providers.keySet())));
    }

    public List<ModelProvider> all() {
        return List.copyOf(providers.values());
    }

    public List<String> providerNames() {
        return List.copyOf(providers.keySet());
    }
}
