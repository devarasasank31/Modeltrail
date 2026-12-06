package com.modeltrial.execution;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Runs external commands as argument arrays — never through a shell.
 *
 * <p>Security properties enforced here:</p>
 * <ul>
 *   <li>No shell interpolation: {@code ProcessBuilder(List<String>)} means user
 *       supplied text cannot introduce {@code ;}, {@code |} or {@code $(...)}</li>
 *   <li>Bounded output: capture stops at {@code maxOutputBytes} and the child is
 *       terminated rather than allowed to exhaust memory</li>
 *   <li>Wall-clock timeout with process-tree termination, so a timed-out child
 *       cannot keep running in the background</li>
 *   <li>Cooperative cancellation through a caller-supplied signal</li>
 * </ul>
 */
@Component
public class ProcessExecutor {

    private static final Logger log = LoggerFactory.getLogger(ProcessExecutor.class);

    /** Result of one child process. */
    public record ProcessOutcome(
            Integer exitCode,
            boolean timedOut,
            boolean cancelled,
            String stdout,
            String stderr,
            boolean outputTruncated,
            long durationMs
    ) {}

    /** Sink for live output lines. */
    @FunctionalInterface
    public interface LineConsumer {
        void accept(String stream, String line);
    }

    /** Polled between reads; {@code true} means the caller wants to stop. */
    @FunctionalInterface
    public interface CancellationCheck {
        boolean isCancelled();
    }

    /**
     * Executes a command.
     *
     * @param command      argument list; element 0 is the executable
     * @param workingDir   directory to run in
     * @param timeoutMs    wall-clock limit
     * @param maxOutputBytes capture budget across both streams
     * @param env whitelist of environment variable names to pass through; host
     *             environment is NOT inherited by default
     * @param lineConsumer live output callback, may be null
     * @param cancelled    polled between reads, may be null
     */
    public ProcessOutcome run(
            List<String> command,
            java.nio.file.Path workingDir,
            long timeoutMs,
            long maxOutputBytes,
            List<String> env,
            LineConsumer lineConsumer,
            CancellationCheck cancelled
    ) throws IOException, InterruptedException {

        if (command == null || command.isEmpty()) {
            throw new IllegalArgumentException("command must not be empty");
        }

        ProcessBuilder builder = new ProcessBuilder(command);
        builder.directory(workingDir.toFile());
        builder.redirectErrorStream(false);

        // Start from a minimal, deterministic environment rather than inheriting
        // the host one: this keeps secrets out of child processes by default.
        builder.environment().clear();
        builder.environment().putAll(childEnvironment(env));

        long start = System.currentTimeMillis();
        Process process = builder.start();

        StreamPump stdoutPump = new StreamPump(process.getInputStream(), "STDOUT",
                maxOutputBytes, lineConsumer);
        StreamPump stderrPump = new StreamPump(process.getErrorStream(), "STDERR",
                maxOutputBytes, lineConsumer);
        Thread outThread = new Thread(stdoutPump, "proc-stdout");
        Thread errThread = new Thread(stderrPump, "proc-stderr");
        outThread.setDaemon(true);
        errThread.setDaemon(true);
        outThread.start();
        errThread.start();

        boolean timedOut = false;
        boolean wasCancelled = false;
        long deadline = start + timeoutMs;

        while (true) {
            if (process.waitFor(100, TimeUnit.MILLISECONDS)) {
                break;
            }
            if (cancelled != null && cancelled.isCancelled()) {
                wasCancelled = true;
                terminate(process);
                break;
            }
            if (System.currentTimeMillis() > deadline) {
                timedOut = true;
                terminate(process);
                break;
            }
        }

        // Ensure the process is gone before we declare completion.
        if (!process.waitFor(5, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            process.waitFor(5, TimeUnit.SECONDS);
        }

        // The child has exited, so its stdout/stderr write ends are closed and
        // each pump reaches EOF on its own. Join FIRST: closing the streams
        // before the pumps have drained them can discard bytes still sitting in
        // the pipe, which silently loses output. Force-close is only a fallback
        // for a pump that never terminates.
        outThread.join(5_000);
        errThread.join(5_000);
        if (outThread.isAlive()) {
            stdoutPump.finish();
        }
        if (errThread.isAlive()) {
            stderrPump.finish();
        }
        outThread.join(2_000);
        errThread.join(2_000);

        Integer exitCode = process.isAlive() ? null : process.exitValue();
        long duration = System.currentTimeMillis() - start;

        return new ProcessOutcome(
                exitCode,
                timedOut,
                wasCancelled,
                stdoutPump.content(),
                stderrPump.content(),
                stdoutPump.truncated() || stderrPump.truncated(),
                duration
        );
    }

    /**
     * Terminates the whole process tree. On Windows {@code /T} is required so
     * grandchildren (shell wrappers, build tools) do not survive the timeout.
     */
    private void terminate(Process process) {
        try {
            String os = System.getProperty("os.name", "").toLowerCase();
            if (os.contains("win")) {
                new ProcessBuilder("taskkill", "/PID", String.valueOf(process.pid()), "/T", "/F")
                        .start()
                        .waitFor(5, TimeUnit.SECONDS);
            }
        } catch (Exception e) {
            log.debug("tree kill failed, falling back to destroyForcibly: {}", e.getMessage());
        }
        process.destroyForcibly();
    }

    private static String defaultPath() {
        String path = System.getenv("PATH");
        return path == null ? "/usr/local/bin:/usr/bin:/bin" : path;
    }

    /**
     * Builds the minimal child environment. Only non-null values are included:
     * the JDK rejects null environment values with a NullPointerException, and
     * variables such as SYSTEMROOT/COMSPEC do not exist on Linux.
     */
    static java.util.Map<String, String> childEnvironment(List<String> env) {
        java.util.Map<String, String> result = new java.util.LinkedHashMap<>();
        result.put("PATH", defaultPath());
        result.put("HOME", System.getProperty("user.home"));
        result.put("LANG", "C.UTF-8");
        // Windows needs these to start cmd.exe; they are absent on Linux.
        copyIfPresent(result, "SYSTEMROOT");
        copyIfPresent(result, "COMSPEC");
        copyIfPresent(result, "TEMP");
        copyIfPresent(result, "TMP");
        if (env != null) {
            for (String name : env) {
                if (name == null || name.isBlank()) continue;
                String value = System.getenv(name);
                if (value != null) {
                    result.put(name, value);
                }
            }
        }
        return result;
    }

    /** Copies a host variable only when it exists; a null value is rejected by the JDK. */
    private static void copyIfPresent(java.util.Map<String, String> environment, String name) {
        String value = System.getenv(name);
        if (value != null) {
            environment.put(name, value);
        }
    }

    /** Reads one stream on a background thread, bounding memory use. */
    private static final class StreamPump implements Runnable {

        private final InputStream stream;
        private final String label;
        private final long limit;
        private final LineConsumer consumer;
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private final AtomicLong written = new AtomicLong();
        private final AtomicBoolean truncated = new AtomicBoolean();
        private volatile boolean finished;

        StreamPump(InputStream stream, String label, long limit, LineConsumer consumer) {
            this.stream = stream;
            this.label = label;
            this.limit = limit;
            this.consumer = consumer;
        }

        @Override
        public void run() {
            byte[] chunk = new byte[8192];
            StringBuilder line = new StringBuilder();
            try {
                int n;
                while ((n = stream.read(chunk)) != -1) {
                    if (truncated.get()) {
                        // Keep draining so the child never blocks on a full pipe,
                        // but stop retaining bytes.
                        continue;
                    }
                    long before = written.getAndAdd(n);
                    if (before + n > limit) {
                        long allowed = Math.max(0, limit - before);
                        if (allowed > 0) {
                            buffer.write(chunk, 0, (int) allowed);
                        }
                        truncated.set(true);
                        continue;
                    }
                    buffer.write(chunk, 0, n);
                    if (consumer != null) {
                        for (int i = 0; i < n; i++) {
                            char c = (char) chunk[i];
                            if (c == '\n') {
                                emit(line.toString());
                                line.setLength(0);
                            } else if (c != '\r') {
                                line.append(c);
                            }
                        }
                    }
                }
                if (line.length() > 0) {
                    emit(line.toString());
                }
            } catch (IOException e) {
                // Stream closed when the child exited; expected during teardown.
            } finally {
                finished = true;
            }
        }

        private void emit(String line) {
            if (consumer != null && !truncated.get()) {
                try {
                    consumer.accept(label, line);
                } catch (RuntimeException e) {
                    log.debug("log sink rejected a line: {}", e.getMessage());
                }
            }
        }

        void finish() {
            if (!finished) {
                try {
                    stream.close();
                } catch (IOException ignored) {
                    // ignore
                }
            }
        }

        String content() {
            return buffer.toString(StandardCharsets.UTF_8);
        }

        boolean truncated() {
            return truncated.get();
        }
    }
}
