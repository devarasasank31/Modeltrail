package com.modeltrial.execution;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.modeltrial.config.ExecutionProperties;
import com.modeltrial.domain.Experiment;
import com.modeltrial.domain.ModelRun;
import com.modeltrial.domain.RunStatus;

/**
 * Executes the validation phase of a run: test, build, lint and any custom
 * command, each as an argument array with its own timeout and output cap.
 *
 * <p>Validation runs in the run's worktree, so it sees exactly the state the
 * model left behind. A failing validation command fails the run: a run is never
 * reported as completed while a configured check is still red.</p>
 */
@Component
public class ValidationExecutor {

    private static final Logger log = LoggerFactory.getLogger(ValidationExecutor.class);

    /** Outcome of one validation command. */
    public record CommandOutcome(
            String command,
            Integer exitCode,
            boolean timedOut,
            boolean cancelled,
            boolean skipped,
            long durationMs,
            String output,
            boolean outputTruncated
    ) {}

    /** Everything the validation phase produced. */
    public record ValidationOutcome(
            CommandOutcome test,
            CommandOutcome build,
            CommandOutcome lint,
            CommandOutcome custom,
            boolean anyTimedOut,
            boolean anyCancelled
    ) {}

    private final ProcessExecutor processExecutor;
    private final ExecutionProperties properties;

    public ValidationExecutor(ProcessExecutor processExecutor,
                              ExecutionProperties properties) {
        this.processExecutor = processExecutor;
        this.properties = properties;
    }

    /**
     * Runs every configured validation command in sequence.
     *
     * <p>Commands stop at the first timeout or cancellation; a normal non-zero
     * exit does <em>not</em> stop the remaining commands, because the report
     * benefits from knowing build and lint state even when tests fail.</p>
     */
    public ValidationOutcome validate(Experiment experiment, Path worktree,
                                      ModelRun run,
                                      RunLogSink sink,
                                      Cancellation cancellation) {

        long budget = experiment.getMaxExecutionTimeMs() > 0
                ? experiment.getMaxExecutionTimeMs()
                : properties.defaultTimeoutMs();
        long perCommand = Math.min(properties.validationTimeoutMs(), budget);
        long outputCap = experiment.getMaxOutputBytes() > 0
                ? experiment.getMaxOutputBytes()
                : properties.maxOutputBytes();

        CommandOutcome test = runCommand(experiment.getTestCommand(), "test",
                worktree, perCommand, outputCap, sink, cancellation);
        if (test.timedOut() || test.cancelled()) {
            return new ValidationOutcome(test, skipped(test), skipped(test), skipped(test),
                    test.timedOut(), test.cancelled());
        }

        CommandOutcome build = runCommand(experiment.getBuildCommand(), "build",
                worktree, perCommand, outputCap, sink, cancellation);
        if (build.timedOut() || build.cancelled()) {
            return new ValidationOutcome(test, build, skipped(test), skipped(test),
                    build.timedOut(), build.cancelled());
        }

        CommandOutcome lint = runCommand(experiment.getLintCommand(), "lint",
                worktree, perCommand, outputCap, sink, cancellation);
        if (lint.timedOut() || lint.cancelled()) {
            return new ValidationOutcome(test, build, lint, skipped(test),
                    lint.timedOut(), lint.cancelled());
        }

        CommandOutcome custom = runCommand(experiment.getCustomValidationCommand(), "custom",
                worktree, perCommand, outputCap, sink, cancellation);

        return new ValidationOutcome(test, build, lint, custom,
                custom.timedOut(), custom.cancelled());
    }

    private static CommandOutcome skipped(CommandOutcome other) {
        return new CommandOutcome(other.command(), null, false, false, true, 0, "", false);
    }

    /**
     * Runs one validation command.
     *
     * @param label phase name used for log stream classification
     */
    CommandOutcome runCommand(String rawCommand, String label, Path worktree,
                              long timeoutMs, long outputCap,
                              RunLogSink sink, Cancellation cancellation) {
        if (rawCommand == null || rawCommand.isBlank()) {
            return new CommandOutcome(null, null, false, false, true, 0, "", false);
        }

        List<String> argv = CommandSplitter.split(rawCommand.trim());
        if (argv.isEmpty()) {
            return new CommandOutcome(rawCommand, null, false, false, true, 0, "", false);
        }

        sink.accept("SYSTEM", "Running " + label + ": " + redact(argv));
        sink.accept("SYSTEM", "Working directory: " + worktree.getFileName());

        final ProcessExecutor.ProcessOutcome outcome;
        try {
            outcome = processExecutor.run(
                    argv,
                    worktree,
                    timeoutMs,
                    outputCap,
                    List.of(),
                    (stream, line) -> sink.accept(
                            "STDERR".equals(stream) ? "VALIDATION_ERR" : "VALIDATION_OUT",
                            line),
                    cancellation::isCancelled);
        } catch (java.io.IOException e) {
            sink.accept("VALIDATION_ERR",
                    "Could not start the " + label + " command: "
                            + e.getClass().getSimpleName());
            return new CommandOutcome(rawCommand, 127, false, false, false, 0,
                    e.getClass().getSimpleName(), false);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new CommandOutcome(rawCommand, null, false, true, false, 0, "", false);
        }

        if (outcome.timedOut()) {
            sink.accept("VALIDATION_ERR",
                    "The " + label + " command exceeded " + timeoutMs + " ms and was stopped.");
        } else if (outcome.cancelled()) {
            sink.accept("SYSTEM", "The " + label + " command was cancelled.");
        } else {
            sink.accept("SYSTEM", "The " + label + " command exited with code "
                    + outcome.exitCode() + ".");
        }

        return new CommandOutcome(
                rawCommand,
                outcome.exitCode(),
                outcome.timedOut(),
                outcome.cancelled(),
                false,
                outcome.durationMs(),
                trim(outcome.stdout(), outcome.stderr(), outputCap),
                outcome.outputTruncated());
    }

    /** Joins stdout and stderr, capped at {@code cap} bytes overall. */
    private static String trim(String stdout, String stderr, long cap) {
        StringBuilder builder = new StringBuilder();
        if (stdout != null && !stdout.isBlank()) {
            builder.append(stdout);
        }
        if (stderr != null && !stderr.isBlank()) {
            if (builder.length() > 0) builder.append('\n');
            builder.append(stderr);
        }
        String combined = builder.toString();
        if (combined.length() <= cap) {
            return combined;
        }
        return combined.substring(0, (int) Math.min(combined.length(), cap));
    }

    /**
     * Renders a command for display without leaking anything sensitive: only the
     * argument vector joined with spaces is shown, and no environment value.
     */
    static String redact(List<String> argv) {
        return String.join(" ", argv);
    }

    /** Callback used to emit validation log lines. */
    @FunctionalInterface
    public interface RunLogSink {
        void accept(String stream, String message);
    }

    /** Cancellation handle for the validation phase. */
    @FunctionalInterface
    public interface Cancellation {
        boolean isCancelled();
    }
}
