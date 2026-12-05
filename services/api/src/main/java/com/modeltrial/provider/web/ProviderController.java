package com.modeltrial.provider.web;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.modeltrial.api.ApiResponse;
import com.modeltrial.provider.ModelProvider;
import com.modeltrial.provider.ProviderRegistry;
import com.modeltrial.provider.ProviderValidationResult;

/**
 * Provider discovery and configuration validation endpoints.
 *
 * <p>Responses only ever contain masked configuration: {@code validate}
 * deliberately echoes back a map in which any credential-looking value has been
 * replaced, so a key can neither be read back nor leaked into a log.</p>
 */
@RestController
@RequestMapping("/api/providers")
public class ProviderController {

    private final ProviderRegistry registry;

    public ProviderController(ProviderRegistry registry) {
        this.registry = registry;
    }

    public record ProviderSummary(
            String provider,
            String displayName,
            boolean automated,
            boolean producesCodeChanges,
            boolean reportsTokenUsage,
            boolean reportsCost,
            boolean supportsLiveOutput,
            List<String> notes
    ) {}

    public record ValidateRequest(
            String provider,
            Map<String, String> configuration
    ) {}

    public record ValidateResponse(
            String provider,
            boolean valid,
            List<String> problems,
            Map<String, String> maskedConfiguration
    ) {}

    @GetMapping
    public ResponseEntity<ApiResponse<List<ProviderSummary>>> list() {
        List<ProviderSummary> summaries = registry.all().stream()
                .map(this::toSummary)
                .toList();
        return ResponseEntity.ok(ApiResponse.ok(summaries));
    }

    @PostMapping("/validate")
    public ResponseEntity<ApiResponse<ValidateResponse>> validate(
            @RequestBody ValidateRequest request) {

        ModelProvider provider = registry.require(request.provider());
        Map<String, String> configuration = request.configuration() == null
                ? Map.of() : request.configuration();
        ProviderValidationResult result = provider.validateConfiguration(configuration);

        ValidateResponse response = new ValidateResponse(
                provider.getProviderName(),
                result.valid(),
                result.problems(),
                result.maskedConfiguration());
        return ResponseEntity.ok(ApiResponse.ok(response));
    }

    private ProviderSummary toSummary(ModelProvider provider) {
        var capabilities = provider.getCapabilities();
        return new ProviderSummary(
                provider.getProviderName(),
                provider.getDisplayName(),
                capabilities.automated(),
                capabilities.producesCodeChanges(),
                capabilities.reportsTokenUsage(),
                capabilities.reportsCost(),
                capabilities.supportsLiveOutput(),
                capabilities.notes());
    }
}
