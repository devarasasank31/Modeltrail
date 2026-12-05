package com.modeltrial.evaluation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.modeltrial.domain.ChangeType;
import com.modeltrial.execution.GitWorktreeService.NumStat;

/**
 * Turns raw {@code git diff --numstat} rows into per-file change records and
 * aggregate statistics.
 *
 * <p>Categories are coarse and purely path-based, so they are explainable rather
 * than a black-box judgement: SOURCE, TEST, DOCS, CONFIG, BUILD, OTHER.</p>
 */
public final class DiffAnalyzer {

    private DiffAnalyzer() {}

    /** One changed file with its diff statistics. */
    public record FileChange(
            String path,
            ChangeType changeType,
            int additions,
            int deletions,
            String category
    ) {}

    /** Aggregated view over every changed file. */
    public record DiffSummary(
            int filesChanged,
            int filesAdded,
            int filesRemoved,
            int filesModified,
            int insertions,
            int deletions,
            int diffSize,
            Map<String, Integer> filesByCategory
    ) {}

    private static final Pattern ADDED_MARKER = Pattern.compile("^\\bnew file mode\\b");

    /**
     * Classifies a path into a coarse category from its extension and directory.
     */
    public static String categorize(String path) {
        if (path == null || path.isBlank()) {
            return "OTHER";
        }
        String normalized = path.replace('\\', '/').toLowerCase();
        String name = normalized.contains("/")
                ? normalized.substring(normalized.lastIndexOf('/') + 1) : normalized;

        if (name.equals("readme.md") || name.equals("license") || name.startsWith("license.")
                || name.startsWith("changelog") || normalized.startsWith("docs/")
                || normalized.endsWith(".md")) {
            return "DOCS";
        }
        if (name.equals("pom.xml") || name.equals("build.gradle")
                || name.equals("build.gradle.kts") || name.equals("package.json")
                || name.equals("makefile") || name.equals("dockerfile")
                || normalized.startsWith("docker/") || normalized.endsWith(".gradle")
                || normalized.endsWith(".gradle.kts") || normalized.endsWith(".mvn/")) {
            return "BUILD";
        }
        if (normalized.startsWith("test/") || normalized.startsWith("tests/")
                || normalized.startsWith("src/test/") || normalized.contains("/test/")
                || normalized.contains("/__tests__/") || name.endsWith(".test.js")
                || name.endsWith(".test.ts") || name.endsWith(".test.tsx")
                || name.endsWith(".spec.js") || name.endsWith(".spec.ts")
                || name.endsWith(".spec.tsx") || name.startsWith("test_")
                || name.endsWith("_test.go") || name.endsWith("test.java")
                || name.endsWith("tests.java")) {
            return "TEST";
        }
        if (name.endsWith(".yml") || name.endsWith(".yaml") || name.endsWith(".json")
                || name.endsWith(".toml") || name.endsWith(".ini") || name.endsWith(".cfg")
                || name.endsWith(".properties") || name.endsWith(".env")
                || name.startsWith(".gitignore") || name.startsWith(".editorconfig")
                || name.endsWith(".xml")) {
            return "CONFIG";
        }
        if (name.endsWith(".java") || name.endsWith(".kt") || name.endsWith(".ts")
                || name.endsWith(".tsx") || name.endsWith(".js") || name.endsWith(".jsx")
                || name.endsWith(".py") || name.endsWith(".go") || name.endsWith(".rs")
                || name.endsWith(".c") || name.endsWith(".h") || name.endsWith(".cpp")
                || name.endsWith(".hpp") || name.endsWith(".cs") || name.endsWith(".rb")
                || name.endsWith(".php") || name.endsWith(".swift") || name.endsWith(".scala")
                || name.endsWith(".sh") || name.endsWith(".sql") || name.endsWith(".vue")
                || name.endsWith(".svelte") || name.endsWith(".html") || name.endsWith(".css")
                || name.endsWith(".scss") || normalized.startsWith("src/")) {
            return "SOURCE";
        }
        return "OTHER";
    }

    /**
     * Classifies a change as ADDED / REMOVED / MODIFIED from numstat conventions:
     * a brand-new file reports {@code 0} additions only for an empty file, so we
     * instead rely on the caller passing git's status. When the status is not
     * known, {@code 0/0} plus the given hint decides.
     */
    public static ChangeType classify(NumStat stat, String gitStatus) {
        if (gitStatus != null && !gitStatus.isBlank()) {
            char code = gitStatus.trim().charAt(0);
            if (code == 'A') return ChangeType.ADDED;
            if (code == 'D') return ChangeType.REMOVED;
            if (code == 'R') return ChangeType.RENAMED;
            return ChangeType.MODIFIED;
        }
        if (stat.added() > 0 && stat.deleted() == 0) {
            // Ambiguous on its own; treat pure-insertion as modified unless the
            // caller already told us it is a new file.
            return ChangeType.MODIFIED;
        }
        return ChangeType.MODIFIED;
    }

    /**
     * Builds per-file records from numstat rows plus a porcelain status listing.
     *
     * @param stats  rows from {@code git diff --numstat}
     * @param status output of {@code git status --porcelain}, may be empty
     */
    public static List<FileChange> toFileChanges(List<NumStat> stats, String status) {
        Map<String, Character> statusByPath = parsePorcelain(status);
        List<FileChange> changes = new ArrayList<>();
        for (NumStat stat : stats) {
            char statusCode = statusByPath.getOrDefault(stat.path(), 'M');
            ChangeType type = changeTypeFromStatus(statusCode);
            changes.add(new FileChange(
                    stat.path(),
                    type,
                    stat.added(),
                    stat.deleted(),
                    categorize(stat.path())));
        }
        return changes;
    }

    /** Aggregates per-file changes into a summary. */
    public static DiffSummary summarize(List<FileChange> changes) {
        int added = 0;
        int removed = 0;
        int modified = 0;
        int insertions = 0;
        int deletions = 0;
        Map<String, Integer> byCategory = new LinkedHashMap<>();

        for (FileChange change : changes) {
            switch (change.changeType()) {
                case ADDED -> added++;
                case REMOVED -> removed++;
                default -> modified++;
            }
            insertions += change.additions();
            deletions += change.deletions();
            byCategory.merge(change.category(), 1, Integer::sum);
        }
        return new DiffSummary(
                changes.size(),
                added,
                removed,
                modified,
                insertions,
                deletions,
                insertions + deletions,
                byCategory);
    }

    /** Parses {@code git status --porcelain} into a path → status-code map. */
    static Map<String, Character> parsePorcelain(String status) {
        Map<String, Character> result = new LinkedHashMap<>();
        if (status == null || status.isBlank()) {
            return result;
        }
        for (String line : status.split("\n")) {
            if (line.length() < 4) continue;
            char code = line.charAt(0);
            if (code == ' ') {
                code = line.charAt(1);
            }
            String path = line.substring(3).trim();
            // Rename entries look like "old -> new"; keep the new name.
            int arrow = path.lastIndexOf(" -> ");
            if (arrow >= 0) {
                path = path.substring(arrow + 4);
            }
            path = path.replace("\"", "");
            result.put(path, code);
        }
        return result;
    }

    private static ChangeType changeTypeFromStatus(char code) {
        return switch (code) {
            case 'A' -> ChangeType.ADDED;
            case 'D' -> ChangeType.REMOVED;
            case 'R' -> ChangeType.RENAMED;
            default -> ChangeType.MODIFIED;
        };
    }
}
