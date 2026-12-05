package com.modeltrial.experiment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.modeltrial.api.ApiException;
import com.modeltrial.config.ExecutionProperties;

/**
 * RepositoryValidator is the primary defence against path traversal and
 * arbitrary-code execution, so its refusals are pinned down here.
 *
 * <p>All fixtures live under {@code @TempDir}; the ModelTrial repository itself
 * is never touched.</p>
 */
class RepositoryValidatorTest {

    @TempDir
    Path tempDir;

    private Path allowedRoot;
    private Path repoInside;
    private RepositoryValidator validator;

    @BeforeEach
    void setUp() throws Exception {
        allowedRoot = tempDir.resolve("allowed");
        Files.createDirectories(allowedRoot);

        repoInside = allowedRoot.resolve("project");
        Files.createDirectories(repoInside.resolve(".git"));
        Files.writeString(repoInside.resolve("README.md"), "# fixture\n");

        ExecutionProperties properties = new ExecutionProperties(
                tempDir.resolve("work").toString(),
                List.of(allowedRoot.toString()),
                1, 60_000, 60_000, 1024 * 1024, 1000, true, false);
        validator = new RepositoryValidator(properties);
    }

    @Test
    @DisplayName("an allow-listed Git repository is accepted and normalised")
    void acceptsAllowListedRepository() {
        Path result = validator.validateRepositoryPath(repoInside.toString());

        assertThat(result).isEqualTo(repoInside.toAbsolutePath().normalize());
    }

    @Test
    @DisplayName("traversal that resolves inside the allow-list is accepted")
    void traversalResolvingInsideIsAccepted() throws Exception {
        Path nested = allowedRoot.resolve("a").resolve("b");
        Files.createDirectories(nested);
        Files.createDirectories(nested.resolve(".git"));

        // ".../a/b/../b" normalises back to ".../a/b", which is still allowed.
        Path result = validator.validateRepositoryPath(
                allowedRoot + "/a/b/../b");

        assertThat(result).isEqualTo(nested.toAbsolutePath().normalize());
    }

    @Test
    @DisplayName("a null or blank path is rejected")
    void rejectsBlank() {
        assertThatThrownBy(() -> validator.validateRepositoryPath(null))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("required");
        assertThatThrownBy(() -> validator.validateRepositoryPath("   "))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("required");
    }

    @Test
    @DisplayName("a relative path is rejected")
    void rejectsRelativePath() {
        assertThatThrownBy(() -> validator.validateRepositoryPath("some/relative/path"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("absolute");
    }

    @Test
    @DisplayName("a path that does not exist is rejected")
    void rejectsMissingPath() {
        assertThatThrownBy(() -> validator.validateRepositoryPath(
                allowedRoot.resolve("does-not-exist").toString()))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("does not exist");
    }

    @Test
    @DisplayName("a directory that is not a Git repository is rejected")
    void rejectsNonGitDirectory() throws Exception {
        Path plain = allowedRoot.resolve("not-a-repo");
        Files.createDirectories(plain);

        assertThatThrownBy(() -> validator.validateRepositoryPath(plain.toString()))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("not a Git repository");
    }

    @Test
    @DisplayName("a repository outside the allow-list is rejected")
    void rejectsOutsideAllowList() throws Exception {
        Path outside = tempDir.resolve("outside-repo");
        Files.createDirectories(outside.resolve(".git"));

        assertThatThrownBy(() -> validator.validateRepositoryPath(outside.toString()))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("outside the configured allow-list");
    }

    @Test
    @DisplayName("traversal escaping the allow-list is rejected")
    void rejectsTraversalEscapingAllowList() throws Exception {
        // A real directory + .git, reached only via "..", so the failure can
        // only come from the allow-list check rather than the existence check.
        Path escapeTarget = tempDir.resolve("escape-repo");
        Files.createDirectories(escapeTarget.resolve(".git"));
        String sneaky = repoInside + "/.." + java.io.File.separator + ".."
                + java.io.File.separator + "escape-repo";

        assertThatThrownBy(() -> validator.validateRepositoryPath(sneaky))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("outside the configured allow-list");
    }

    @Test
    @DisplayName("an empty allow-list rejects everything, with a config hint")
    void emptyAllowListRejectsEverything() throws Exception {
        RepositoryValidator strict = new RepositoryValidator(new ExecutionProperties(
                tempDir.resolve("work").toString(),
                List.of(),
                1, 60_000, 60_000, 1024 * 1024, 1000, true, false));

        assertThatThrownBy(() -> strict.validateRepositoryPath(repoInside.toString()))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("MODELTRIAL_ALLOWED_REPO_ROOTS");
    }

    @Test
    @DisplayName("a sibling directory with a shared prefix is not allow-listed")
    void sharedPrefixSiblingIsRejected() throws Exception {
        // "allowed-extra" starts with the same characters as "allowed" but is a
        // different directory, so startsWith on the raw string would wrongly pass.
        Path sibling = tempDir.resolve("allowed-extra").resolve("project");
        Files.createDirectories(sibling.resolve(".git"));

        assertThatThrownBy(() -> validator.validateRepositoryPath(sibling.toString()))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("outside the configured allow-list");
    }

    @Test
    @DisplayName("worktree cleanup is refused outside the work root")
    void refusesWorktreeOutsideWorkRoot() {
        Path outside = tempDir.resolve("important");

        assertThatThrownBy(() -> validator.validateWorktreePath(outside))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("outside the ModelTrial work directory");
    }

    @Test
    @DisplayName("worktree cleanup is allowed inside the work root")
    void allowsWorktreeInsideWorkRoot() {
        Path inside = tempDir.resolve("work").resolve("run-1");

        assertThat(validator.validateWorktreePath(inside))
                .isEqualTo(inside.toAbsolutePath().normalize());
    }

    @Test
    @DisplayName("a workroot that is a prefix of another path is still refused")
    void workRootPrefixIsNotEnough() {
        // "/tmp/work" vs "/tmp/work-evil": startsWith on strings would pass,
        // but Path.startsWith treats them as distinct directories.
        Path evil = tempDir.resolve("work-evil").resolve("run-1");

        assertThatThrownBy(() -> validator.validateWorktreePath(evil))
                .isInstanceOf(ApiException.class);
    }
}
