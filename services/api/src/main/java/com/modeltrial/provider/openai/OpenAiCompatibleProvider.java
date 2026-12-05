package com.modeltrial.provider.openai;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.modeltrial.provider.ModelProvider;
import com.modeltrial.provider.ProviderCapabilities;
import com.modeltrial.provider.ProviderException;
import com.modeltrial.provider.ProviderExecutionResult;
import com.modeltrial.provider.ProviderTask;
import com.modeltrial.provider.ProviderValidationResult;

/**
 * Provider for any OpenAI-compatible {@code /chat/completions} endpoint.
 *
 * <p>Credentials are resolved from an environment variable <em>name</em> held in
 * configuration — the value itself is never persisted, never logged and never
 * returned by the API. It is injected into the child request directly from
 * {@link System#getenv(String)} at execution time.</p>
 *
 * <p>Honest limitation, stated plainly: a bare chat-completions endpoint returns
 * text, not a working-tree edit. This provider therefore asks the model to
 * return a <em>unified diff</em> and applies it with {@code git apply}. If the
 * model does not return a usable patch the run fails with a clear error rather
 * than pretending work was done. It also does not run tools, so it is a weaker
 * agent than the OpenCode provider.</p>
 */
@Component
public class OpenAiCompatibleProvider implements ModelProvider {

    public static final String PROVIDER_NAME = "openai-compatible";

    public static final String KEY_BASE_URL = "baseUrl";
    public static final String KEY_API_KEY_ENV = "apiKeyEnvVar";
    public static final String KEY_MODEL = "model";

    private static final Logger log = LoggerFactory.getLogger(OpenAiCompatibleProvider.class);

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(20))
            .build();

    @Override
    public String getProviderName() {
        return PROVIDER_NAME;
    }

    @Override
    public String getDisplayName() {
        return "OpenAI-compatible API";
    }

    @Override
    public ProviderCapabilities getCapabilities() {
        return new ProviderCapabilities(
                true,
                true,
                true,
                true,
                false,
                List.of(
                        "Sends the task to an OpenAI-compatible /chat/completions endpoint and "
                                + "applies the returned unified diff with git apply.",
                        "No tool use: the model cannot run tests or inspect the repo itself.",
                        "Token usage and cost come from the response `usage` block when present."));
    }

    @Override
    public ProviderValidationResult validateConfiguration(Map<String, String> configuration) {
        Map<String, String> masked = new LinkedHashMap<>();
        String baseUrl = configuration.get(KEY_BASE_URL);
        String envName = configuration.get(KEY_API_KEY_ENV);
        String model = configuration.get(KEY_MODEL);

        masked.put(KEY_BASE_URL, baseUrl == null ? "" : baseUrl.trim());
        masked.put(KEY_API_KEY_ENV, envName == null ? "" : envName.trim());
        masked.put(KEY_MODEL, model == null ? "" : model.trim());

        List<String> problems = new ArrayList<>();

        if (baseUrl == null || baseUrl.isBlank()) {
            problems.add("A base URL is required (for example https://api.openai.com/v1).");
        } else {
            try {
                URI uri = URI.create(baseUrl.trim());
                if (!"http".equals(uri.getScheme()) && !"https".equals(uri.getScheme())) {
                    problems.add("The base URL must use http or https.");
                }
            } catch (IllegalArgumentException e) {
                problems.add("The base URL is not a valid URL.");
            }
        }

        if (model == null || model.isBlank()) {
            problems.add("A model identifier is required.");
        }

        if (envName != null && !envName.isBlank()) {
            if (!envName.trim().matches("[A-Za-z_][A-Za-z0-9_]*")) {
                problems.add("The API key environment variable name must be a valid "
                        + "environment variable name.");
            } else if (System.getenv(envName.trim()) == null
                    || System.getenv(envName.trim()).isBlank()) {
                // Report presence only — never the value.
                problems.add("The environment variable '" + envName.trim()
                        + "' is not set in the server process.");
            }
        }

        return problems.isEmpty()
                ? ProviderValidationResult.ok(masked)
                : ProviderValidationResult.invalid(problems, masked);
    }

    @Override
    public ProviderExecutionResult executeTask(ProviderTask task) throws ProviderException {
        Map<String, String> config = task.configuration();
        String baseUrl = trimToNull(config.get(KEY_BASE_URL));
        String envName = trimToNull(config.get(KEY_API_KEY_ENV));
        String model = trimToNull(config.get(KEY_MODEL));

        if (baseUrl == null || model == null) {
            throw new ProviderException(ProviderException.Kind.CONFIGURATION,
                    "The OpenAI-compatible provider needs a base URL and a model.");
        }

        String apiKey = null;
        if (envName != null) {
            apiKey = System.getenv(envName);
            if (apiKey == null || apiKey.isBlank()) {
                throw new ProviderException(ProviderException.Kind.CONFIGURATION,
                        "The environment variable '" + envName + "' holding the API key "
                                + "is not set in the server process.");
            }
        }

        task.logSink().accept("SYSTEM", "Sending task to " + baseUrl + " (model " + model + ")");

        String prompt = task.taskPrompt();
        String body = buildRequestBody(model, prompt);

        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/chat/completions"))
                .timeout(Duration.ofMillis(Math.max(1000, task.timeoutMs())))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        if (apiKey != null) {
            // Header only; the key is never written to a log or a record.
            requestBuilder.header("Authorization", "Bearer " + apiKey);
        }

        final HttpResponse<String> response;
        try {
            response = client.send(requestBuilder.build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new ProviderException(ProviderException.Kind.UNAVAILABLE,
                    "The endpoint could not be reached: " + e.getClass().getSimpleName(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ProviderExecutionResult.cancelled(
                    "Cancelled while waiting for the API response.");
        }

        if (response.statusCode() == 401 || response.statusCode() == 403) {
            throw new ProviderException(ProviderException.Kind.CONFIGURATION,
                    "The endpoint rejected the credentials (HTTP " + response.statusCode() + ").");
        }
        if (response.statusCode() >= 400) {
            // Body may echo the prompt; keep only the status to stay safe.
            throw new ProviderException(ProviderException.Kind.EXECUTION,
                    "The endpoint returned HTTP " + response.statusCode() + ".");
        }

        ParsedResponse parsed = parseResponse(response.body());
        if (parsed == null) {
            throw new ProviderException(ProviderException.Kind.MALFORMED_OUTPUT,
                    "The endpoint response could not be interpreted.");
        }

        task.logSink().accept("STDOUT", parsed.text());

        if (parsed.text().isBlank()) {
            return new ProviderExecutionResult(0, false, false, "", "",
                    "The model returned an empty response.", null, null, null, false);
        }

        String patch = extractDiff(parsed.text());
        if (patch == null || patch.isBlank()) {
            return new ProviderExecutionResult(0, false, false, parsed.text(), "",
                    "The model did not return a unified diff, so no changes could be applied.",
                    parsed.inputTokens(), parsed.outputTokens(), parsed.costUsd(), false);
        }

        return new ProviderExecutionResult(0, false, false, parsed.text(), "",
                null, parsed.inputTokens(), parsed.outputTokens(), parsed.costUsd(), false,
                patch);
    }

    // ---- request / response shaping ----

    static String buildRequestBody(String model, String prompt) {
        // Escaping is deliberately conservative: JSON string escaping for the few
        // characters that matter, applied to a fixed template.
        String escaped = prompt
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
        return "{\"model\":\"" + escapeJson(model) + "\","
                + "\"messages\":[{\"role\":\"user\",\"content\":\"" + escaped + "\"}],"
                + "\"temperature\":0}";
    }

    private static String escapeJson(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    /** Pulls the first fenced or bare unified diff out of a model response. */
    static String extractDiff(String text) {
        if (text == null) return null;
        int fence = text.indexOf("```diff");
        if (fence >= 0) {
            int start = text.indexOf('\n', fence);
            int end = text.indexOf("```", start < 0 ? fence : start);
            if (start >= 0 && end > start) {
                return text.substring(start + 1, end).trim();
            }
        }
        int plainFence = text.indexOf("```");
        if (plainFence >= 0) {
            int start = text.indexOf('\n', plainFence);
            int end = text.indexOf("```", start < 0 ? plainFence : start);
            if (start >= 0 && end > start) {
                String inner = text.substring(start + 1, end);
                if (inner.startsWith("diff --git") || inner.contains("\n@@")) {
                    return inner.trim();
                }
            }
        }
        int diffStart = text.indexOf("diff --git");
        if (diffStart >= 0) {
            return text.substring(diffStart).trim();
        }
        if (text.contains("\n@@") || text.startsWith("@@")) {
            return text.trim();
        }
        return null;
    }

    /**
     * Extracts text, token usage and cost from an OpenAI-shaped chat response.
     * Returns {@code null} when the payload has no recognizable content.
     */
    static ParsedResponse parseResponse(String json) {
        if (json == null || json.isBlank()) return null;
        String content = extractChoicesContent(json);
        if (content == null) return null;
        Long in = extractLong(json, "\"prompt_tokens\":");
        Long out = extractLong(json, "\"completion_tokens\":");
        // OpenAI reports no cost; some compatible servers do. Only read an explicit
        // figure — never derive one from a price list we do not have.
        Double cost = extractDouble(json, "\"cost\":");
        return new ParsedResponse(content, in, out, cost);
    }

    static String extractChoicesContent(String json) {
        int contentIndex = json.indexOf("\"content\":");
        if (contentIndex < 0) return null;
        int start = json.indexOf('"', contentIndex + 10);
        if (start < 0) return null;
        start++;
        StringBuilder builder = new StringBuilder();
        for (int i = start; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == '\\' && i + 1 < json.length()) {
                char next = json.charAt(++i);
                switch (next) {
                    case 'n' -> builder.append('\n');
                    case 't' -> builder.append('\t');
                    case 'r' -> builder.append('\r');
                    case '"' -> builder.append('"');
                    case '\\' -> builder.append('\\');
                    case '/' -> builder.append('/');
                    case 'u' -> {
                        if (i + 4 < json.length()) {
                            try {
                                builder.append((char) Integer.parseInt(
                                        json.substring(i + 1, i + 5), 16));
                                i += 4;
                            } catch (NumberFormatException e) {
                                builder.append(next);
                            }
                        }
                    }
                    default -> builder.append(next);
                }
            } else if (c == '"') {
                break;
            } else {
                builder.append(c);
            }
        }
        return builder.toString();
    }

    static Long extractLong(String json, String marker) {
        int index = json.indexOf(marker);
        if (index < 0) return null;
        int start = index + marker.length();
        int end = start;
        while (end < json.length() && Character.isDigit(json.charAt(end))) {
            end++;
        }
        if (end == start) return null;
        try {
            return Long.parseLong(json.substring(start, end));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static Double extractDouble(String json, String marker) {
        int index = json.indexOf(marker);
        if (index < 0) return null;
        int start = index + marker.length();
        int end = start;
        while (end < json.length()
                && (Character.isDigit(json.charAt(end)) || json.charAt(end) == '.'
                    || json.charAt(end) == '-' || json.charAt(end) == 'e'
                    || json.charAt(end) == 'E' || json.charAt(end) == '+')) {
            end++;
        }
        if (end == start) return null;
        try {
            return Double.parseDouble(json.substring(start, end));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    record ParsedResponse(String text, Long inputTokens, Long outputTokens, Double costUsd) {}
}
