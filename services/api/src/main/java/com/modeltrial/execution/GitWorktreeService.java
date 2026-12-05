package com.modeltrial.execution;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.modeltrial.api.ApiException;
import com.modeltrial.config.ExecutionProperties;

/**
 * Git operations for the execution engine, all performed with argument arrays.
 *
 * <p>Worktrees give every model an isolated, identical starting point: each run
 * gets its own directory checked out at the same base commit, so one model's
 * edits can never leak into another's.</p>
 *
 * <p>Cleanup is restricted to directories under the ModelTrial work root
 * ({@link ExecutionProperties#workRoot()}), so a malformed path can never delete
 * user files.</p>
 */
@Component
public class GitWorktreeService {

    private static final Logger log = LoggerFactory.getLogger(GitWorktreeService.class);

    private static final Pattern COMMIT_SHA = Pattern.compile("^[0-9a-fA-F]{7,40}$");
    private static final Pattern BRANCH_NAME = Pattern.compile("^[A-Za-z0-9._/-]{1,255}$");

    private final ExecutionProperties properties;

    public GitWorktreeService(ExecutionProperties properties) {
        this.properties = properties;
    }

    /** Normalised absolute path of the configured work root. */
    public Path workRoot() {
        return Path.of(properties.workRoot()).toAbsolutePath().normalize();
    }

    /**
     * Resolves the commit every run of an experiment must start from.
     *
     * @param baseBranch branch name, or {@code HEAD}
     * @param baseCommit explicit commit; when present it wins and must exist
     * @return a full 40-character commit hash
     */
    public String resolveBaseCommit(Path repository, String baseBranch, String baseCommit) {
        if (baseCommit != null && !baseCommit.isBlank()) {
            String commit = baseCommit.trim();
            if (!COMMIT_SHA.matcher(commit).matches()) {
                throw ApiException.badRequest("The base commit is not a valid commit hash.");
            }
            // gitOrNull (not git): an unknown hash must produce the specific
            // "does not exist" error below, not a generic GIT_ERROR.
            String resolved = gitOrNull(repository, "rev-parse", "--verify",
                    commit + "^{commit}");
            if (resolved == null || !COMMIT_SHA.matcher(resolved).matches()) {
                throw ApiException.badRequest(
                        "The base commit does not exist in this repository.");
            }
            return resolved;
        }

        String branch = (baseBranch == null || baseBranch.isBlank()) ? "HEAD" : baseBranch.trim();
        if (!BRANCH_NAME.matcher(branch).matches()) {
            throw ApiException.badRequest("The base branch name contains illegal characters.");
        }
        String ref = branch.equals("HEAD") ? "HEAD" : "refs/heads/" + branch;
        String resolved = gitOrNull(repository, "rev-parse", "--verify", ref);
        if (resolved == null) {
            // Fall back to a plain name so tags and remote branches also resolve.
            resolved = gitOrNull(repository, "rev-parse", "--verify", branch);
        }
        if (resolved == null) {
            throw ApiException.badRequest(
                    "Could not resolve branch '" + branch + "' in the repository.");
        }
        return resolved;
    }

    /** Verifies the working tree is usable and reports whether it is dirty. */
    public boolean isWorkingTreeClean(Path repository) {
        String status = git(repository, "status", "--porcelain");
        return status.isBlank();
    }

    /**
     * Creates an isolated worktree at {@code workRoot/run-<runId>} checked out at
     * {@code commit}, on a detached HEAD so no branch in the user's repository is
     * touched.
     *
     * @return the worktree path
     */
    public Path createWorktree(Path repository, long runId, String commit) {
        Path root = workRoot();
        try {
            Files.createDirectories(root);
        } catch (IOException e) {
            throw new ApiException.InternalException("WORKTREE_ERROR",
                    "Could not create the ModelTrial work directory.");
        }

        Path worktree = root.resolve("run-" + runId);
        deleteRecursivelyIfPresent(worktree);

        // Removing the directory alone leaves stale metadata under
        // .git/worktrees/, which makes the next `worktree add` fail with
        // "already exists". Prune first so re-running the same run id works.
        runGitOrNull(repository, "worktree", "prune");

        // Detached HEAD at the exact base commit: identical starting point for
        // every model, and no branch in the user's repo is created or moved.
        runGit(repository, "worktree", "add", "--detach",
                worktree.toAbsolutePath().toString(), commit);

        if (!Files.isDirectory(worktree)) {
            throw new ApiException.InternalException("WORKTREE_ERROR",
                    "Git worktree creation reported success but the directory is missing.");
        }
        return worktree;
    }

    /** Removes a worktree and its metadata, refusing anything outside the work root. */
    public void removeWorktree(Path repository, Path worktree) {
        Path normalized = worktree.toAbsolutePath().normalize();
        if (!normalized.startsWith(workRoot())) {
            log.warn("Refusing to remove a path outside the work root: {}", normalized);
            return;
        }
        if (!Files.exists(normalized)) {
            return;
        }
        try {
            // `git worktree remove` refuses if the tree is dirty, which is the
            // normal case after a model edit, so prune first and then delete the
            // directory ourselves — still confined to the work root.
            runGitOrNull(repository, "worktree", "remove", "--force",
                    normalized.toString());
        } catch (RuntimeException e) {
            log.debug("git worktree remove failed, falling back to delete: {}",
                    e.getMessage());
        }
        try {
            runGitOrNull(repository, "worktree", "prune");
        } catch (RuntimeException e) {
            log.debug("git worktree prune failed: {}", e.getMessage());
        }
        deleteRecursivelyIfPresent(normalized);
    }

    /**
     * Collects {@code git diff --numstat} between the baseline commit and the
     * current worktree state (staged + unstaged + untracked).
     *
     * @return one {@link NumStat} per changed path
     */
    public List<NumStat> diffStats(Path worktree, String baselineCommit) {
        // Stage everything first so untracked and deleted files appear in the diff.
        runGitOrNull(worktree, "add", "--all");
        String numstat = gitOrNull(worktree, "diff", "--cached", "--numstat",
                "--no-renames", baselineCommit);
        if (numstat == null || numstat.isBlank()) {
            return List.of();
        }
        List<NumStat> results = new ArrayList<>();
        for (String line : numstat.split("\n")) {
            if (line.isBlank()) continue;
            String[] parts = line.split("\t", 3);
            if (parts.length < 3) continue;
            results.add(new NumStat(parts[0], parts[1], parts[2]));
        }
        return results;
    }

    /** Full unified diff of the current worktree state against the baseline. */
    public String unifiedDiff(Path worktree, String baselineCommit) {
        runGitOrNull(worktree, "add", "--all");
        String diff = gitOrNull(worktree, "diff", "--cached", "--no-ext-diff",
                "--unified=3", baselineCommit);
        return diff == null ? "" : diff;
    }

    /**
     * Commits the current worktree state so the run has a durable result commit.
     * The commit is created only inside the detached worktree; nothing is pushed.
     *
     * @return the new commit hash, or {@code null} when nothing changed
     */
    public String commitWorktreeState(Path worktree, String message) {
        runGitOrNull(worktree, "add", "--all");
        String status = gitOrNull(worktree, "status", "--porcelain");
        if (status == null || status.isBlank()) {
            return null;
        }
        runGit(worktree, "-c", "user.name=ModelTrial", "-c",
                "user.email=modeltrial@localhost", "commit", "--no-verify",
                "-m", message == null ? "ModelTrial run result" : message);
        String head = gitOrNull(worktree, "rev-parse", "HEAD");
        return isCommit(head) ? head : null;
    }

    /** Deletes every registered worktree under the work root (startup hygiene). */
    public int cleanupOrphanedWorktrees(Path repository) {
        Path root = workRoot();
        if (!Files.isDirectory(root)) {
            return 0;
        }
        int removed = 0;
        try (var stream = Files.list(root)) {
            for (Path candidate : stream.toList()) {
                if (!Files.isDirectory(candidate)) continue;
                try {
                    removeWorktree(repository, candidate);
                    removed++;
                } catch (RuntimeException e) {
                    log.debug("orphan cleanup skipped {}: {}", candidate, e.getMessage());
                }
            }
        } catch (IOException e) {
            log.debug("could not list work root: {}", e.getMessage());
        }
        return removed;
    }

    // ---- internals ----

    /** One row of {@code git diff --numstat}. */
    public record NumStat(String additions, String deletions, String path) {
        public int added() {
            return parse(additions);
        }

        public int deleted() {
            return parse(deletions);
        }

        private static int parse(String value) {
            if (value == null || value.isBlank() || value.equals("-")) return 0;
            try {
                return Integer.parseInt(value.trim());
            } catch (NumberFormatException e) {
                return 0;
            }
        }
    }

    static boolean isCommit(String value) {
        return value != null && COMMIT_SHA.matcher(value).matches();
    }

    private String git(Path dir, String... args) {
        String result = gitOrNull(dir, args);
        if (result == null) {
            throw new ApiException.InternalException("GIT_ERROR",
                    "Git command failed while running the benchmark.");
        }
        return result;
    }

    private String gitOrNull(Path dir, String... args) {
        try {
            return runGitOrNull(dir, args);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * Runs git in {@code dir} and returns trimmed stdout, or {@code null} if the
     * command failed. Never uses a shell.
     */
    private String runGitOrNull(Path dir, String... args) {
        List<String> command = new ArrayList<>();
        command.add("git");
        for (String arg : args) {
            command.add(arg);
        }
        try {
            ProcessBuilder builder = new ProcessBuilder(command);
            builder.directory(dir.toFile());
            builder.redirectErrorStream(true);
            Process process = builder.start();
            String output = new String(process.getInputStream().readAllBytes(),
                    StandardCharsets.UTF_8);
            boolean finished = process.waitFor(60, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                return null;
            }
            if (process.exitValue() != 0) {
                log.debug("git {} failed: {}", String.join(" ", args),
                        output.lines().findFirst().orElse("").trim());
                return null;
            }
            return output.trim();
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.debug("git {} could not run: {}", String.join(" ", args), e.getMessage());
            return null;
        }
    }

    /** For commands where failure must surface as an error, not a null. */
    private void runGit(Path dir, String... args) {
        if (runGitOrNull(dir, args) == null) {
            throw new ApiException.InternalException("GIT_ERROR",
                    "Git command '" + args[0] + "' failed while preparing the run.");
        }
    }

    private void deleteRecursivelyIfPresent(Path target) {
        if (!Files.exists(target)) return;
        try (var walk = Files.walk(target)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException e) {
                    log.debug("could not delete {}: {}", p, e.getMessage());
                }
            });
        } catch (IOException e) {
            log.debug("could not walk {}: {}", target, e.getMessage());
        }
    }
}
