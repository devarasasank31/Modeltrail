package com.modeltrial.provider.opencode;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.modeltrial.execution.ProcessExecutor;
import com.modeltrial.provider.ModelProvider;
import com.modeltrial.provider.ProviderCapabilities;
import com.modeltrial.provider.ProviderException;
import com.modeltrial.provider.ProviderExecutionResult;
import com.modeltrial.provider.ProviderTask;
import com.modeltrial.provider.ProviderValidationResult;

/**
 * Adapter for the locally installed OpenCode CLI.
 *
 * <p>The command line used here was verified against the installed binary
 * (v2.4.1) rather than assumed:</p>
 *
 * <pre>
 * opencode run --format json --auto --model &lt;provider/model&gt; "&lt;message&gt;"
 * </pre>
 *
 * <p>Verified behaviour:</p>
 * <ul>
 *   <li>stdout is <em>newline-delimited JSON</em>, one event per line</li>
 *   <li>exit code {@code 0} on success, {@code 1} on failure</li>
 *   <li>a failure emits {@code {"type":"error","error":{...}}} as the last event</li>
 *   <li>{@code step_finish} events carry {@code cost} and
 *       {@code tokens:{input,output,reasoning,cache}}</li>
 * </ul>
 *
 * <p>No undocumented flags are used. The host environment is not inherited: the
 * child only receives the variables {@link ProcessExecutor} whitelists, so an API
 * key sitting in the shell environment is not leaked unless the caller
 * explicitly allow-lists it.</p>
 */
@Component
public class OpenCodeProvider implements ModelProvider {

    private static final Logger log = LoggerFactory.getLogger(OpenCodeProvider.class);

    static final String PROVIDER_NAME = "opencode";

    /** Configuration keys understood by this provider (all non-secret). */
    public static final String KEY_EXECUTABLE = "executable";
    public static final String KEY_AGENT = "agent";
    public static final String KEY_AUTO_APPROVE = "autoApprove";

    private final ProcessExecutor processExecutor;

    public OpenCodeProvider(ProcessExecutor processExecutor) {
        this.processExecutor = processExecutor;
    }

    @Override
    public String getProviderName() {
        return PROVIDER_NAME;
    }

    @Override
    public String getDisplayName() {
        return "OpenCode (local CLI)";
    }

    @Override
    public ProviderCapabilities getCapabilities() {
        return new ProviderCapabilities(
                true,
                true,
                true,
                true,
                true,
                List.of(
                        "Runs the locally installed opencode binary inside the isolated worktree.",
                        "Token usage and cost are read from step_finish events when the CLI reports them.",
                        "Requires opencode to be authenticated (opencode auth) before running."));
    }

    @Override
    public ProviderValidationResult validateConfiguration(Map<String, String> configuration) {
        Map<String, String> masked = new LinkedHashMap<>();
        masked.put(KEY_EXECUTABLE, configuration.getOrDefault(KEY_EXECUTABLE, "opencode"));
        masked.put(KEY_AGENT, configuration.getOrDefault(KEY_AGENT, ""));
        masked.put(KEY_AUTO_APPROVE, configuration.getOrDefault(KEY_AUTO_APPROVE, "true"));

        List<String> problems = new ArrayList<>();
        String executable = masked.get(KEY_EXECUTABLE);
        if (executable == null || executable.isBlank()) {
            problems.add("The opencode executable path must not be empty.");
        }
        if (!detect(executable, 5_000)) {
            problems.add("The opencode executable could not be run. Install it with "
                    + "`npm i -g @opencode/cli` or set the executable path explicitly.");
        }
        return problems.isEmpty()
                ? ProviderValidationResult.ok(masked)
                : ProviderValidationResult.invalid(problems, masked);
    }

    @Override
    public ProviderExecutionResult executeTask(ProviderTask task) throws ProviderException {
        Map<String, String> config = task.configuration();
        String executable = firstNonBlank(config.get(KEY_EXECUTABLE), "opencode");
        String agent = config.get(KEY_AGENT);
        String autoApprove = firstNonBlank(config.get(KEY_AUTO_APPROVE), "true");

        List<String> command = new ArrayList<>();
        command.add(executable);
        command.add("run");
        command.add("--format");
        command.add("json");
        if (Boolean.parseBoolean(autoApprove)) {
            // `--auto` only approves permissions that are not explicitly denied;
            // it does not disable the permission model.
            command.add("--auto");
        }
        if (task.modelIdentifier() != null && !task.modelIdentifier().isBlank()) {
            command.add("--model");
            command.add(task.modelIdentifier().trim());
        }
        if (agent != null && !agent.isBlank()) {
            command.add("--agent");
            command.add(agent.trim());
        }
        command.add("--");
        // Everything after `--` is the message, so model-controlled text can never
        // be reinterpreted as a flag.
        command.add(task.taskPrompt());

        if (!Files.isDirectory(task.workingDirectory())) {
            throw new ProviderException(ProviderException.Kind.CONFIGURATION,
                    "The working directory for this run does not exist.");
        }

        final StringBuilder stdout = new StringBuilder();
        final StringBuilder stderr = new StringBuilder();
        final long[] tokenIn = {0L};
        final long[] tokenOut = {0L};
        final double[] cost = {0L};
        final boolean[] sawError = {false};
        final String[] errorMessage = {null};

        ProcessExecutor.LineConsumer collector = (stream, line) -> {
            if ("STDERR".equals(stream)) {
                if (stderr.length() < task.maxOutputBytes()) {
                    stderr.append(line).append('\n');
                }
                task.logSink().accept("STDERR", line);
                return;
            }
            if (stdout.length() < task.maxOutputBytes()) {
                stdout.append(line).append('\n');
            }
            task.logSink().accept("STDOUT", line);
            parseEvent(line, tokenIn, tokenOut, cost, sawError, errorMessage);
        };

        final ProcessExecutor.ProcessOutcome outcome;
        try {
            outcome = processExecutor.run(
                    command,
                    task.workingDirectory(),
                    task.timeoutMs(),
                    task.maxOutputBytes(),
                    List.of(),          // no host environment by default
                    collector,
                    task.cancellation()::isCancelled);
        } catch (IOException e) {
            throw new ProviderException(ProviderException.Kind.UNAVAILABLE,
                    "The opencode executable could not be started: " + safeIoMessage(e), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ProviderExecutionResult.cancelled("Run interrupted while waiting for opencode.");
        }

        if (outcome.cancelled()) {
            return ProviderExecutionResult.cancelled("Cancelled while opencode was running.");
        }
        if (outcome.timedOut()) {
            return ProviderExecutionResult.timeout(
                    "opencode exceeded the configured timeout of " + task.timeoutMs() + " ms.");
        }

        Long in = tokenIn[0] > 0 ? tokenIn[0] : null;
        Long out = tokenOut[0] > 0 ? tokenOut[0] : null;
        Double usd = cost[0] > 0 ? cost[0] : null;

        Integer exitCode = outcome.exitCode();
        boolean failed = sawError[0] || (exitCode != null && exitCode != 0);

        if (failed) {
            String message = errorMessage[0] != null ? errorMessage[0]
                    : "opencode exited with code " + exitCode + ".";
            return new ProviderExecutionResult(exitCode, false, false,
                    stdout.toString(), stderr.toString(), message, in, out, usd, false);
        }

        return new ProviderExecutionResult(exitCode, false, false,
                stdout.toString(), stderr.toString(), null, in, out, usd, false);
    }

    /**
     * Reads the two fields ModelTrial cares about from one NDJSON line:
     * the error event and the step_finish token/cost block.
     */
    static void parseEvent(String line,
                           long[] tokenIn, long[] tokenOut, double[] cost,
                           boolean[] sawError, String[] errorMessage) {
        String trimmed = line == null ? "" : line.trim();
        if (trimmed.isEmpty() || trimmed.charAt(0) != '{') {
            return;
        }
        // Cheap targeted extraction rather than a full JSON parse: the event
        // stream can be large and we only need these known fields.
        if (trimmed.contains("\"type\":\"error\"")) {
            sawError[0] = true;
            String message = extractAfter(trimmed, "\"message\":\"");
            errorMessage[0] = message == null
                    ? "opencode reported an error event."
                    : unescape(message);
            return;
        }
        if (trimmed.contains("\"type\":\"step_finish\"")) {
            Long in = extractLong(trimmed, "\"input\":");
            Long out = extractLong(trimmed, "\"output\":");
            if (in != null) tokenIn[0] += in;
            if (out != null) tokenOut[0] += out;
            Double c = extractDouble(trimmed, "\"cost\":");
            if (c != null) cost[0] += c;
        }
    }

    /**
     * Detects whether an opencode executable can actually be started.
     *
     * @return true when the binary ran and answered {@code --version}
     */
    public boolean detect(String executable, long timeoutMs) {
        if (executable == null || executable.isBlank()) {
            return false;
        }
        try {
            ProcessBuilder builder = new ProcessBuilder(executable, "--version");
            builder.redirectErrorStream(true);
            Process process = builder.start();
            // Drain so a chatty child cannot block on a full pipe.
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                while (reader.readLine() != null) {
                    // discard
                }
            }
            if (!process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                return false;
            }
            return process.exitValue() == 0;
        } catch (IOException e) {
            log.debug("opencode detection failed for '{}': {}", executable, e.getMessage());
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    // ---- helpers ----

    private static String extractAfter(String text, String marker) {
        int index = text.indexOf(marker);
        if (index < 0) return null;
        int start = index + marker.length();
        int end = text.indexOf('"', start);
        return end < 0 ? text.substring(start) : text.substring(start, end);
    }

    private static Long extractLong(String text, String marker) {
        int index = text.indexOf(marker);
        if (index < 0) return null;
        int start = index + marker.length();
        int end = start;
        while (end < text.length() && (Character.isDigit(text.charAt(end)) || text.charAt(end) == '-')) {
            end++;
        }
        if (end == start) return null;
        try {
            return Long.parseLong(text.substring(start, end));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Double extractDouble(String text, String marker) {
        int index = text.indexOf(marker);
        if (index < 0) return null;
        int start = index + marker.length();
        int end = start;
        while (end < text.length()
                && (Character.isDigit(text.charAt(end)) || text.charAt(end) == '-'
                    || text.charAt(end) == '.' || text.charAt(end) == 'e'
                    || text.charAt(end) == 'E' || text.charAt(end) == '+')) {
            end++;
        }
        if (end == start) return null;
        try {
            return Double.parseDouble(text.substring(start, end));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String unescape(String value) {
        return value.replace("\\\"", "\"").replace("\\n", " ").replace("\\\\", "\\");
    }

    private static String safeIoMessage(IOException e) {
        String message = e.getMessage();
        if (message == null) return "I/O error";
        // Never echo a full command line; IOException messages on Windows embed it.
        int newline = message.indexOf('\n');
        String first = newline < 0 ? message : message.substring(0, newline);
        return first.length() > 200 ? first.substring(0, 200) : first;
    }

    private static String firstNonBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}
