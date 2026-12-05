package com.modeltrial.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.modeltrial.api.ApiException;
import com.modeltrial.config.ExecutionProperties;

/**
 * Worktree lifecycle tests against a real temporary Git repository.
 *
 * <p>These tests create their own repository under {@code @TempDir}; they never
 * touch the ModelTrial repository itself.</p>
 */
class GitWorktreeServiceTest {

    @TempDir
    Path tempDir;

    private Path repository;
    private Path workRoot;
    private GitWorktreeService service;

    @BeforeEach
    void setUp() throws Exception {
        repository = tempDir.resolve("repo");
        Files.createDirectories(repository);
        Files.writeString(repository.resolve("README.md"), "# fixture\n");
        Files.writeString(repository.resolve("app.js"), "console.log(1);\n");

        git("init");
        git("add", ".");
        git("-c", "user.name=ModelTrialTest", "-c",
                "user.email=test@modeltrial.local", "commit", "-m", "initial");

        workRoot = tempDir.resolve("worktrees");
        service = new GitWorktreeService(new ExecutionProperties(
                workRoot.toString(), List.of(tempDir.toString()), 1, 60_000, 60_000,
                1024 * 1024, 1000, true, false));
    }

    @AfterEach
    void tearDown() {
        // Best-effort: remove any worktrees this test created.
        try (var stream = Files.list(workRoot)) {
            for (Path path : stream.toList()) {
                try {
                    service.removeWorktree(repository, path);
                } catch (RuntimeException ignored) {
                    // best effort
                }
            }
        } catch (Exception ignored) {
            // work root may not exist
        }
    }

    @Test
    @DisplayName("resolves the current branch tip to a full 40-character hash")
    void resolvesBranchToFullHash() {
        String commit = service.resolveBaseCommit(repository, "HEAD", null);

        assertThat(commit).matches("^[0-9a-f]{40}$");
    }

    @Test
    @DisplayName("an explicit base commit wins over the branch name")
    void explicitCommitWins() {
        String fromBranch = service.resolveBaseCommit(repository, "HEAD", null);
        String explicit = service.resolveBaseCommit(repository, "HEAD", fromBranch);

        assertThat(explicit).isEqualTo(fromBranch);
    }

    @Test
    @DisplayName("a non-existent base commit is rejected, not silently ignored")
    void rejectsUnknownCommit() {
        assertThatThrownBy(() -> service.resolveBaseCommit(repository, "HEAD",
                "deadbeefdeadbeefdeadbeefdeadbeefdeadbeef"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("does not exist");
    }

    @Test
    @DisplayName("a malformed base commit hash is rejected")
    void rejectsMalformedCommit() {
        assertThatThrownBy(() -> service.resolveBaseCommit(repository, "HEAD",
                "not-a-hash; rm -rf /"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("not a valid commit hash");
    }

    @Test
    @DisplayName("a branch that does not exist is rejected")
    void rejectsUnknownBranch() {
        assertThatThrownBy(() -> service.resolveBaseCommit(repository,
                "no-such-branch", null))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("Could not resolve branch");
    }

    @Test
    @DisplayName("creates an isolated worktree checked out at the baseline commit")
    void createsWorktreeAtBaseline() throws Exception {
        String baseline = service.resolveBaseCommit(repository, "HEAD", null);

        Path worktree = service.createWorktree(repository, 1L, baseline);

        assertThat(worktree).isDirectory();
        assertThat(worktree).startsWith(workRoot.toAbsolutePath().normalize());
        assertThat(Files.exists(worktree.resolve("README.md"))).isTrue();
        assertThat(service.resolveBaseCommit(worktree, "HEAD", null)).isEqualTo(baseline);
    }

    @Test
    @DisplayName("edits in one worktree never reach the source repository")
    void worktreeEditsDoNotLeak() throws Exception {
        String baseline = service.resolveBaseCommit(repository, "HEAD", null);
        Path first = service.createWorktree(repository, 1L, baseline);
        Path second = service.createWorktree(repository, 2L, baseline);

        Files.writeString(first.resolve("app.js"), "MUTATED BY MODEL ONE\n");
        Files.writeString(second.resolve("only-in-second.txt"), "model two\n");

        // The source working tree is untouched.
        String sourceContent = Files.readString(repository.resolve("app.js"));
        assertThat(sourceContent).doesNotContain("MUTATED BY MODEL ONE");
        assertThat(Files.exists(repository.resolve("only-in-second.txt"))).isFalse();

        // The two worktrees cannot see each other's edits.
        assertThat(Files.readString(second.resolve("app.js")))
                .doesNotContain("MUTATED BY MODEL ONE");
        assertThat(Files.exists(first.resolve("only-in-second.txt"))).isFalse();
    }

    @Test
    @DisplayName("both worktrees start from the same commit")
    void worktreesShareBaseline() throws Exception {
        String baseline = service.resolveBaseCommit(repository, "HEAD", null);
        Path first = service.createWorktree(repository, 1L, baseline);
        Path second = service.createWorktree(repository, 2L, baseline);

        assertThat(headOf(first)).isEqualTo(headOf(second));
        assertThat(headOf(first)).isEqualTo(baseline);
    }

    @Test
    @DisplayName("diff stats count insertions, deletions and new files")
    void collectsDiffStats() throws Exception {
        String baseline = service.resolveBaseCommit(repository, "HEAD", null);
        Path worktree = service.createWorktree(repository, 1L, baseline);

        Files.writeString(worktree.resolve("app.js"), "console.log(1);\nconsole.log(2);\n");
        Files.writeString(worktree.resolve("new-file.txt"), "brand new\n");

        List<GitWorktreeService.NumStat> stats = service.diffStats(worktree, baseline);

        assertThat(stats).isNotEmpty();
        GitWorktreeService.NumStat modified = stats.stream()
                .filter(s -> s.path().equals("app.js")).findFirst().orElse(null);
        GitWorktreeService.NumStat added = stats.stream()
                .filter(s -> s.path().equals("new-file.txt")).findFirst().orElse(null);

        assertThat(modified).isNotNull();
        assertThat(modified.added()).isGreaterThanOrEqualTo(1);
        assertThat(added).isNotNull();
        assertThat(added.added()).isGreaterThanOrEqualTo(1);
    }

    @Test
    @DisplayName("unified diff is empty when nothing changed")
    void emptyDiffWhenUnchanged() throws Exception {
        String baseline = service.resolveBaseCommit(repository, "HEAD", null);
        Path worktree = service.createWorktree(repository, 1L, baseline);

        assertThat(service.unifiedDiff(worktree, baseline)).isEmpty();
    }

    @Test
    @DisplayName("committing worktree state returns a hash and is idempotent")
    void commitsWorktreeState() throws Exception {
        String baseline = service.resolveBaseCommit(repository, "HEAD", null);
        Path worktree = service.createWorktree(repository, 1L, baseline);

        assertThat(service.commitWorktreeState(worktree, "no change")).isNull();

        Files.writeString(worktree.resolve("app.js"), "changed\n");
        String result = service.commitWorktreeState(worktree, "model result");

        assertThat(result).matches("^[0-9a-f]{40}$");
        assertThat(result).isNotEqualTo(baseline);
        // Committing again with nothing new returns null.
        assertThat(service.commitWorktreeState(worktree, "again")).isNull();
    }

    @Test
    @DisplayName("cleanup removes the worktree and its metadata")
    void cleanupRemovesWorktree() throws Exception {
        String baseline = service.resolveBaseCommit(repository, "HEAD", null);
        Path worktree = service.createWorktree(repository, 7L, baseline);
        Files.writeString(worktree.resolve("dirty.txt"), "still here\n");

        service.removeWorktree(repository, worktree);

        assertThat(Files.exists(worktree)).isFalse();
    }

    @Test
    @DisplayName("removing a path outside the work root is refused")
    void refusesCleanupOutsideWorkRoot() throws Exception {
        Path outside = tempDir.resolve("important-user-data");
        Files.createDirectories(outside);
        Files.writeString(outside.resolve("keep.txt"), "precious\n");

        service.removeWorktree(repository, outside);

        assertThat(Files.exists(outside.resolve("keep.txt"))).isTrue();
    }

    @Test
    @DisplayName("creating a worktree twice for the same run replaces the old one")
    void recreatingWorktreeReplacesOld() throws Exception {
        String baseline = service.resolveBaseCommit(repository, "HEAD", null);
        Path first = service.createWorktree(repository, 3L, baseline);
        Files.writeString(first.resolve("stale.txt"), "stale\n");

        Path again = service.createWorktree(repository, 3L, baseline);

        assertThat(again).isEqualTo(first);
        assertThat(Files.exists(first.resolve("stale.txt"))).isFalse();
    }

    // ---- helpers ----

    private String headOf(Path dir) {
        try {
            ProcessBuilder builder = new ProcessBuilder(
                    "git", "rev-parse", "HEAD");
            builder.directory(dir.toFile());
            builder.redirectErrorStream(true);
            Process process = builder.start();
            String output = new String(process.getInputStream().readAllBytes());
            process.waitFor();
            return output.trim();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void git(String... args) throws Exception {
        List<String> command = new java.util.ArrayList<>(List.of("git"));
        command.addAll(List.of(args));
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.directory(repository.toFile());
        builder.redirectErrorStream(true);
        Process process = builder.start();
        process.getInputStream().readAllBytes();
        if (!process.waitFor(30, java.util.concurrent.TimeUnit.SECONDS)
                || process.exitValue() != 0) {
            throw new IllegalStateException("git " + String.join(" ", args) + " failed");
        }
    }
}
