package com.modeltrial.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * ProcessExecutor tests against real child processes.
 *
 * <p>These verify the safety properties the engine depends on: no shell is
 * involved, output is bounded, timeouts terminate the child, cancellation is
 * honoured, and the child environment does not inherit the host one.</p>
 */
class ProcessExecutorTest {

    @TempDir
    Path tempDir;

    private final ProcessExecutor executor = new ProcessExecutor();

    private ProcessExecutor.ProcessOutcome run(List<String> command, long timeoutMs,
                                               long maxOutput, ProcessExecutor.CancellationCheck cancelled)
            throws Exception {
        return executor.run(command, tempDir, timeoutMs, maxOutput, List.of(),
                null, cancelled);
    }

    // ---- platform helpers ----

    private static List<String> echo(String text) {
        return List.of(isWindows() ? "cmd.exe" : "sh",
                isWindows() ? "/c" : "-c",
                isWindows() ? "echo " + text : "echo " + text);
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }

    /** A command that sleeps, portable across Windows and POSIX. */
    private static List<String> sleepCommand(int seconds) {
        if (isWindows()) {
            return List.of("ping", "-n", String.valueOf(seconds + 1), "127.0.0.1");
        }
        return List.of("sleep", String.valueOf(seconds));
    }

    // ---- tests ----

    @Test
    @DisplayName("a successful command reports its exit code and stdout")
    void capturesOutputAndExitCode() throws Exception {
        ProcessExecutor.ProcessOutcome outcome =
                run(echo("hello-modeltrial"), 30_000, 65_536, null);

        assertThat(outcome.timedOut()).isFalse();
        assertThat(outcome.cancelled()).isFalse();
        assertThat(outcome.exitCode()).isZero();
        assertThat(outcome.stdout()).contains("hello-modeltrial");
        assertThat(outcome.outputTruncated()).isFalse();
        assertThat(outcome.durationMs()).isGreaterThanOrEqualTo(0);
    }

    @Test
    @DisplayName("a failing command reports a non-zero exit code, not an exception")
    void capturesFailureExitCode() throws Exception {
        List<String> command = isWindows()
                ? List.of("cmd.exe", "/c", "exit 7")
                : List.of("sh", "-c", "exit 7");

        ProcessExecutor.ProcessOutcome outcome = run(command, 30_000, 65_536, null);

        assertThat(outcome.exitCode()).isEqualTo(7);
        assertThat(outcome.timedOut()).isFalse();
    }

    @Test
    @DisplayName("shell metacharacters reach the program verbatim as one argument")
    void metacharactersAreNotInterpreted() throws Exception {
        // The subject is `node`, not a shell: whatever argv it prints is what
        // ProcessExecutor handed over. If any shell were involved, "; echo
        // INJECTED" would have been split or executed before node saw it.
        String payload = "a; echo INJECTED | rm -rf / $(whoami)";
        List<String> command = List.of(
                "node", "-e",
                "process.stdout.write(process.argv[1])",
                payload);

        ProcessExecutor.ProcessOutcome outcome = run(command, 30_000, 65_536, null);

        assertThat(outcome.exitCode()).isZero();
        assertThat(outcome.stdout()).contains(payload);
        assertThat(outcome.stdout().split("INJECTED", -1)).hasSize(2);
    }

    @Test
    @DisplayName("a command exceeding its timeout is terminated")
    void timeoutTerminatesProcess() throws Exception {
        long start = System.currentTimeMillis();

        ProcessExecutor.ProcessOutcome outcome =
                run(sleepCommand(30), 1_500, 65_536, null);

        long elapsed = System.currentTimeMillis() - start;

        assertThat(outcome.timedOut()).isTrue();
        // A terminated child either reports no code or a non-zero one; it must
        // never report success.
        assertThat(outcome.exitCode() == null || outcome.exitCode() != 0).isTrue();
        // Must return near the deadline, not after the 30s child finishes.
        assertThat(elapsed).isLessThan(20_000);
    }

    @Test
    @DisplayName("cancellation stops the child promptly")
    void cancellationStopsProcess() throws Exception {
        AtomicBoolean cancelled = new AtomicBoolean(false);
        Thread canceller = new Thread(() -> {
            try {
                Thread.sleep(500);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            cancelled.set(true);
        });
        canceller.setDaemon(true);
        long start = System.currentTimeMillis();
        canceller.start();

        ProcessExecutor.ProcessOutcome outcome =
                run(sleepCommand(30), 60_000, 65_536, cancelled::get);

        long elapsed = System.currentTimeMillis() - start;

        assertThat(outcome.cancelled()).isTrue();
        assertThat(outcome.timedOut()).isFalse();
        assertThat(elapsed).isLessThan(20_000);
    }

    @Test
    @DisplayName("output is capped at the configured byte budget")
    void outputIsCapped() throws Exception {
        // Print far more than the cap; the child must not exhaust memory.
        List<String> command = isWindows()
                ? List.of("cmd.exe", "/c",
                        "for /L %i in (1,1,5000) do @echo xxxxxxxxxxxxxxxxxxxxxxxxxx")
                : List.of("sh", "-c",
                        "i=0; while [ $i -lt 5000 ]; do echo "
                                + "xxxxxxxxxxxxxxxxxxxxxxxxxxxxxx; i=$((i+1)); done");

        ProcessExecutor.ProcessOutcome outcome = run(command, 60_000, 4_096, null);

        assertThat(outcome.outputTruncated()).isTrue();
        assertThat(outcome.stdout().length()).isLessThanOrEqualTo(4_096);
    }

    @Test
    @DisplayName("live line callbacks receive output as it arrives")
    void streamsLinesToCallback() throws Exception {
        List<String> received = new ArrayList<>();
        List<String> command = isWindows()
                ? List.of("cmd.exe", "/c", "echo one & echo two")
                : List.of("sh", "-c", "echo one; echo two");

        executor.run(command, tempDir, 30_000, 65_536, List.of(),
                (stream, line) -> received.add(stream + ":" + line), null);

        assertThat(received).anyMatch(s -> s.contains("one"));
        assertThat(received).anyMatch(s -> s.contains("two"));
    }

    @Test
    @DisplayName("the child environment does not inherit host variables")
    void environmentIsNotInherited() throws Exception {
        // Set a marker in this JVM's environment is not possible, so instead
        // assert that a variable only present in the parent shell is absent.
        List<String> command = isWindows()
                ? List.of("cmd.exe", "/c", "if defined MAVEN_OPTS (echo LEAK) else (echo CLEAN)")
                : List.of("sh", "-c",
                        "if [ -n \"$MAVEN_OPTS\" ]; then echo LEAK; else echo CLEAN; fi");

        ProcessExecutor.ProcessOutcome outcome = run(command, 30_000, 65_536, null);

        // The host has MAVEN_OPTS set globally; the child must not see it.
        assertThat(outcome.stdout()).contains("CLEAN");
        assertThat(outcome.stdout()).doesNotContain("LEAK");
    }

    @Test
    @DisplayName("an allow-listed variable IS passed through to the child")
    void allowListedVariableIsPassed() throws Exception {
        List<String> command = isWindows()
                ? List.of("cmd.exe", "/c", "if defined PATH (echo HAS_PATH) else (echo NO_PATH)")
                : List.of("sh", "-c",
                        "if [ -n \"$PATH\" ]; then echo HAS_PATH; else echo NO_PATH; fi");

        ProcessExecutor.ProcessOutcome outcome = executor.run(
                command, tempDir, 30_000, 65_536, List.of("PATH"), null, null);

        assertThat(outcome.stdout()).contains("HAS_PATH");
    }

    @Test
    @DisplayName("an empty command is rejected immediately")
    void emptyCommandRejected() {
        assertThatThrownBy(() -> executor.run(List.of(), tempDir, 1_000, 1_024,
                List.of(), null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("must not be empty");
    }

    @Test
    @DisplayName("a non-existent executable fails without hanging")
    void missingExecutableFails() {
        assertThatThrownBy(() -> executor.run(
                List.of("definitely-not-a-real-binary-xyz"), tempDir, 5_000, 1_024,
                List.of(), null, null))
                .isInstanceOf(java.io.IOException.class);
    }

    @Test
    @DisplayName("child environment never contains null keys or values")
    void childEnvironmentHasNoNulls() {
        // Regression: the JDK rejects null environment values with a
        // NullPointerException on Linux, where SYSTEMROOT/COMSPEC/TEMP/TMP
        // are not set. Only existing variables may be copied through.
        java.util.Map<String, String> env = ProcessExecutor.childEnvironment(
                List.of("PATH", "SYSTEMROOT", "COMSPEC", "TEMP", "TMP", "", " "));
        assertThat(env).isNotEmpty();
        env.forEach((key, value) -> {
            assertThat(key).as("key").isNotNull();
            assertThat(value).as("value for key %s", key).isNotNull();
        });
        assertThat(env).containsKeys("PATH", "HOME", "LANG");
    }

    @Test
    @DisplayName("a working directory outside the cwd is honoured")
    void workingDirectoryIsHonoured() throws Exception {
        Files.writeString(tempDir.resolve("marker.txt"), "here");

        List<String> command = isWindows()
                ? List.of("cmd.exe", "/c", "if exist marker.txt (echo FOUND) else (echo MISSING)")
                : List.of("sh", "-c", "if [ -f marker.txt ]; then echo FOUND; else echo MISSING; fi");

        ProcessExecutor.ProcessOutcome outcome = run(command, 30_000, 65_536, null);

        assertThat(outcome.stdout()).contains("FOUND");
    }

    @Test
    @DisplayName("large but legal output is captured fully under the cap")
    void outputUnderCapIsNotTruncated() throws Exception {
        List<String> command = isWindows()
                ? List.of("cmd.exe", "/c", "echo abcdefghijklmnopqrstuvwxyz")
                : List.of("sh", "-c", "echo abcdefghijklmnopqrstuvwxyz");

        ProcessExecutor.ProcessOutcome outcome = run(command, 30_000, 65_536, null);

        assertThat(outcome.outputTruncated()).isFalse();
        assertThat(outcome.stdout()).contains("abcdefghijklmnopqrstuvwxyz");
    }

    @Test
    @DisplayName("stderr is captured separately from stdout")
    void capturesStderrSeparately() throws Exception {
        List<String> command = isWindows()
                ? List.of("cmd.exe", "/c", "echo oops 1>&2")
                : List.of("sh", "-c", "echo oops 1>&2");

        ProcessExecutor.ProcessOutcome outcome = run(command, 30_000, 65_536, null);

        assertThat(outcome.stderr()).contains("oops");
    }
}
