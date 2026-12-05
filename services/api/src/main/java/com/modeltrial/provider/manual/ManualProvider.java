package com.modeltrial.provider.manual;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.modeltrial.provider.ModelProvider;
import com.modeltrial.provider.ProviderCapabilities;
import com.modeltrial.provider.ProviderException;
import com.modeltrial.provider.ProviderExecutionResult;
import com.modeltrial.provider.ProviderTask;
import com.modeltrial.provider.ProviderValidationResult;

/**
 * Provider for runs a human performs by hand.
 *
 * <p>This is the fallback that keeps ModelTrial useful with no AI API configured:
 * the engine still creates the isolated worktree, captures the task prompt for
 * the user to paste into any agent, and then waits for the user to apply the
 * change and mark the run complete. Validation, diffing and metrics run exactly
 * as they do for automated providers.</p>
 *
 * <p>Manual runs never report token usage or cost, because none is observed.</p>
 */
@Component
public class ManualProvider implements ModelProvider {

    public static final String PROVIDER_NAME = "manual";

    /** How long the engine waits for a human before the run times out. */
    public static final String KEY_WAIT_TIMEOUT_MS = "waitTimeoutMs";

    @Override
    public String getProviderName() {
        return PROVIDER_NAME;
    }

    @Override
    public String getDisplayName() {
        return "Manual (human-in-the-loop)";
    }

    @Override
    public ProviderCapabilities getCapabilities() {
        return ProviderCapabilities.manual();
    }

    @Override
    public ProviderValidationResult validateConfiguration(Map<String, String> configuration) {
        Map<String, String> masked = new LinkedHashMap<>();
        String wait = configuration.get(KEY_WAIT_TIMEOUT_MS);
        masked.put(KEY_WAIT_TIMEOUT_MS, wait == null || wait.isBlank() ? "1800000" : wait.trim());
        if (wait != null && !wait.isBlank()) {
            try {
                long value = Long.parseLong(wait.trim());
                if (value <= 0) {
                    return ProviderValidationResult.invalid(
                            List.of("The manual wait timeout must be a positive number of "
                                    + "milliseconds."), masked);
                }
            } catch (NumberFormatException e) {
                return ProviderValidationResult.invalid(
                        List.of("The manual wait timeout must be a number of milliseconds."),
                        masked);
            }
        }
        return ProviderValidationResult.ok(masked);
    }

    @Override
    public ProviderExecutionResult executeTask(ProviderTask task) throws ProviderException {
        // Nothing to execute: the orchestrator treats this as "waiting for a
        // human". The prompt is surfaced to the user by the run detail screen.
        task.logSink().accept("SYSTEM",
                "Manual run prepared. Apply the task in the worktree, then mark the run "
                        + "complete to start validation.");
        task.logSink().accept("SYSTEM",
                "Worktree: " + task.workingDirectory().toAbsolutePath());

        if (task.cancellation().isCancelled()) {
            return ProviderExecutionResult.cancelled("Cancelled before manual execution began.");
        }

        return new ProviderExecutionResult(
                null, false, false, "", "", null,
                null, null, null,
                true /* requiresManualCompletion */);
    }

    /** Builds the copyable prompt shown to the human operator. */
    public static String buildPromptText(String taskTitle, String taskDescription) {
        StringBuilder builder = new StringBuilder();
        builder.append("Task: ").append(taskTitle == null ? "" : taskTitle).append("\n\n");
        if (taskDescription != null && !taskDescription.isBlank()) {
            builder.append(taskDescription.trim()).append("\n");
        }
        return builder.toString();
    }

    /** Configuration keys accepted by the manual provider. */
    public static List<String> supportedKeys() {
        return new ArrayList<>(List.of(KEY_WAIT_TIMEOUT_MS));
    }

    /** Worktree path helper kept here so callers do not import Path unnecessarily. */
    static Path requireDirectory(Path path) {
        if (path == null) {
            throw new IllegalArgumentException("working directory is required");
        }
        return path;
    }
}
