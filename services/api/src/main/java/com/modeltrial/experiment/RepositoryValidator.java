package com.modeltrial.experiment;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;

import org.springframework.stereotype.Component;

import com.modeltrial.api.ApiException;
import com.modeltrial.config.ExecutionProperties;

/**
 * Guards which filesystem paths the execution engine is allowed to touch.
 *
 * <p>This is the primary defence against path traversal and against accidentally
 * executing code from an arbitrary location: only absolute paths that resolve
 * inside an allow-listed repository root are accepted.</p>
 */
@Component
public class RepositoryValidator {

    private final ExecutionProperties properties;

    public RepositoryValidator(ExecutionProperties properties) {
        this.properties = properties;
    }

    /**
     * @return the normalised absolute path of the repository
     * @throws ApiException when the path is malformed, missing, not a directory,
     *                      not a Git repository, or outside the allow-list
     */
    public Path validateRepositoryPath(String repositoryPath) {
        if (repositoryPath == null || repositoryPath.isBlank()) {
            throw ApiException.badRequest("A repository path is required.");
        }

        final Path raw;
        try {
            raw = Path.of(repositoryPath.trim());
        } catch (InvalidPathException e) {
            throw ApiException.badRequest("The repository path is not a valid path.");
        }
        if (!raw.isAbsolute()) {
            throw ApiException.badRequest("The repository path must be absolute.");
        }

        final Path normalized;
        try {
            normalized = raw.normalize().toAbsolutePath().normalize();
        } catch (RuntimeException e) {
            throw ApiException.badRequest("The repository path could not be resolved.");
        }

        // Reject anything that still traverses after normalisation (belt and braces:
        // normalize() already collapses "..", this catches odd provider roots).
        if (normalized.toString().contains("..")) {
            throw ApiException.badRequest("The repository path must not contain '..'.");
        }

        if (!Files.isDirectory(normalized)) {
            throw ApiException.badRequest("The repository path does not exist or is not a directory.");
        }
        if (!Files.isDirectory(normalized.resolve(".git"))
                && !Files.isRegularFile(normalized.resolve(".git"))) {
            throw ApiException.badRequest(
                    "The repository path is not a Git repository (no .git found).");
        }

        requireAllowListed(normalized);
        return normalized;
    }

    /**
     * Verifies a worktree directory lives under the ModelTrial-owned work root.
     * Used before any cleanup so a stray path can never delete user files.
     */
    public Path validateWorktreePath(Path worktree) {
        Path workRoot = Path.of(properties.workRoot()).toAbsolutePath().normalize();
        Path normalized = worktree.toAbsolutePath().normalize();
        if (!normalized.startsWith(workRoot)) {
            throw ApiException.forbidden(
                    "Refusing to touch a path outside the ModelTrial work directory.");
        }
        return normalized;
    }

    private void requireAllowListed(Path repository) {
        java.util.List<String> roots = properties.allowedRepositoryRoots();
        if (roots.isEmpty()) {
            throw ApiException.forbidden(
                    "No repository roots are allow-listed. Set MODELTRIAL_ALLOWED_REPO_ROOTS "
                            + "to the directories that may be benchmarked.");
        }
        for (String root : roots) {
            if (root == null || root.isBlank()) {
                continue;
            }
            Path rootPath;
            try {
                rootPath = Path.of(root.trim()).toAbsolutePath().normalize();
            } catch (InvalidPathException e) {
                continue;
            }
            if (repository.startsWith(rootPath)) {
                return;
            }
        }
        throw ApiException.forbidden(
                "The repository is outside the configured allow-list "
                        + "(MODELTRIAL_ALLOWED_REPO_ROOTS).");
    }
}
