package com.modeltrial.evaluation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.modeltrial.domain.ChangeType;
import com.modeltrial.execution.GitWorktreeService.NumStat;

class DiffAnalyzerTest {

    private static NumStat stat(String added, String deleted, String path) {
        return new NumStat(added, deleted, path);
    }

    // ---- categorisation ----

    @Test
    @DisplayName("source files are categorised as SOURCE")
    void categorizesSource() {
        assertThat(DiffAnalyzer.categorize("src/main/java/App.java")).isEqualTo("SOURCE");
        assertThat(DiffAnalyzer.categorize("src/index.ts")).isEqualTo("SOURCE");
        assertThat(DiffAnalyzer.categorize("lib/parser.py")).isEqualTo("SOURCE");
        assertThat(DiffAnalyzer.categorize("main.go")).isEqualTo("SOURCE");
    }

    @Test
    @DisplayName("test files are categorised as TEST, not SOURCE")
    void categorizesTest() {
        assertThat(DiffAnalyzer.categorize("src/test/java/AppTest.java")).isEqualTo("TEST");
        assertThat(DiffAnalyzer.categorize("tests/test_calc.py")).isEqualTo("TEST");
        assertThat(DiffAnalyzer.categorize("src/calc.test.js")).isEqualTo("TEST");
        assertThat(DiffAnalyzer.categorize("src/calc.spec.ts")).isEqualTo("TEST");
        assertThat(DiffAnalyzer.categorize("__tests__/app.test.tsx")).isEqualTo("TEST");
    }

    @Test
    @DisplayName("documentation is categorised as DOCS")
    void categorizesDocs() {
        assertThat(DiffAnalyzer.categorize("README.md")).isEqualTo("DOCS");
        assertThat(DiffAnalyzer.categorize("docs/guide.md")).isEqualTo("DOCS");
        assertThat(DiffAnalyzer.categorize("CHANGELOG.md")).isEqualTo("DOCS");
        assertThat(DiffAnalyzer.categorize("LICENSE")).isEqualTo("DOCS");
    }

    @Test
    @DisplayName("build files are categorised as BUILD")
    void categorizesBuild() {
        assertThat(DiffAnalyzer.categorize("pom.xml")).isEqualTo("BUILD");
        assertThat(DiffAnalyzer.categorize("package.json")).isEqualTo("BUILD");
        assertThat(DiffAnalyzer.categorize("Dockerfile")).isEqualTo("BUILD");
        assertThat(DiffAnalyzer.categorize("build.gradle.kts")).isEqualTo("BUILD");
        assertThat(DiffAnalyzer.categorize("Makefile")).isEqualTo("BUILD");
    }

    @Test
    @DisplayName("configuration files are categorised as CONFIG")
    void categorizesConfig() {
        assertThat(DiffAnalyzer.categorize("src/main/resources/application.yml"))
                .isEqualTo("CONFIG");
        assertThat(DiffAnalyzer.categorize(".gitignore")).isEqualTo("CONFIG");
        assertThat(DiffAnalyzer.categorize("config/settings.toml")).isEqualTo("CONFIG");
    }

    @Test
    @DisplayName("unknown paths fall back to OTHER, and null is safe")
    void categorizesUnknown() {
        assertThat(DiffAnalyzer.categorize("assets/logo.png")).isEqualTo("OTHER");
        assertThat(DiffAnalyzer.categorize(null)).isEqualTo("OTHER");
        assertThat(DiffAnalyzer.categorize("  ")).isEqualTo("OTHER");
    }

    @Test
    @DisplayName("categorisation is case-insensitive and separator-agnostic")
    void categorizationIsNormalized() {
        assertThat(DiffAnalyzer.categorize("SRC\\MAIN\\App.JAVA")).isEqualTo("SOURCE");
        assertThat(DiffAnalyzer.categorize("ReadMe.MD")).isEqualTo("DOCS");
    }

    // ---- porcelain status parsing ----

    @Test
    @DisplayName("porcelain status maps codes to change types")
    void parsesPorcelainStatus() {
        var parsed = DiffAnalyzer.parsePorcelain(
                " M src/App.java\n"
                        + "A  new.txt\n"
                        + "D  gone.txt\n"
                        + "R  old.txt -> renamed.txt\n"
                        + "?? untracked.txt\n");

        assertThat(parsed.get("src/App.java")).isEqualTo('M');
        assertThat(parsed.get("new.txt")).isEqualTo('A');
        assertThat(parsed.get("gone.txt")).isEqualTo('D');
        assertThat(parsed.get("renamed.txt")).isEqualTo('R');
        assertThat(parsed.get("untracked.txt")).isEqualTo('?');
    }

    @Test
    @DisplayName("renamed entries keep the destination path")
    void renameKeepsDestination() {
        var parsed = DiffAnalyzer.parsePorcelain("R  a/old.txt -> b/new.txt\n");

        assertThat(parsed).containsKey("b/new.txt");
        assertThat(parsed).doesNotContainKey("a/old.txt");
    }

    @Test
    @DisplayName("blank or malformed status input is handled safely")
    void handlesBlankStatus() {
        assertThat(DiffAnalyzer.parsePorcelain(null)).isEmpty();
        assertThat(DiffAnalyzer.parsePorcelain("")).isEmpty();
        assertThat(DiffAnalyzer.parsePorcelain("xy")).isEmpty();
    }

    // ---- file changes ----

    @Test
    @DisplayName("numstat rows become file changes with their categories")
    void buildsFileChanges() {
        List<DiffAnalyzer.FileChange> changes = DiffAnalyzer.toFileChanges(
                List.of(stat("12", "3", "src/App.java"),
                        stat("5", "0", "README.md"),
                        stat("0", "0", "src/AppTest.java")),
                " M src/App.java\nA  README.md\n M src/AppTest.java\n");

        assertThat(changes).hasSize(3);
        assertThat(changes.get(0).category()).isEqualTo("SOURCE");
        assertThat(changes.get(0).additions()).isEqualTo(12);
        assertThat(changes.get(0).deletions()).isEqualTo(3);
        assertThat(changes.get(0).changeType()).isEqualTo(ChangeType.MODIFIED);
        assertThat(changes.get(1).changeType()).isEqualTo(ChangeType.ADDED);
        assertThat(changes.get(2).category()).isEqualTo("TEST");
    }

    @Test
    @DisplayName("a numstat row absent from status defaults to MODIFIED")
    void missingStatusDefaultsToModified() {
        List<DiffAnalyzer.FileChange> changes = DiffAnalyzer.toFileChanges(
                List.of(stat("1", "1", "src/App.java")), "");

        assertThat(changes.get(0).changeType()).isEqualTo(ChangeType.MODIFIED);
    }

    @Test
    @DisplayName("binary files reported as '-' count as zero lines, not garbage")
    void binaryFileCountsZero() {
        NumStat binary = stat("-", "-", "assets/logo.png");

        assertThat(binary.added()).isZero();
        assertThat(binary.deleted()).isZero();
    }

    @Test
    @DisplayName("malformed counts fall back to zero instead of throwing")
    void malformedCountsAreZero() {
        NumStat broken = stat("abc", "", "x.txt");

        assertThat(broken.added()).isZero();
        assertThat(broken.deleted()).isZero();
    }

    // ---- summarisation ----

    @Test
    @DisplayName("summary totals insertions, deletions and categories")
    void summarizes() {
        List<DiffAnalyzer.FileChange> changes = List.of(
                new DiffAnalyzer.FileChange("a.java", ChangeType.ADDED, 10, 0, "SOURCE"),
                new DiffAnalyzer.FileChange("b.md", ChangeType.MODIFIED, 5, 2, "DOCS"),
                new DiffAnalyzer.FileChange("c.java", ChangeType.REMOVED, 0, 7, "SOURCE"));

        DiffAnalyzer.DiffSummary summary = DiffAnalyzer.summarize(changes);

        assertThat(summary.filesChanged()).isEqualTo(3);
        assertThat(summary.filesAdded()).isEqualTo(1);
        assertThat(summary.filesRemoved()).isEqualTo(1);
        assertThat(summary.filesModified()).isEqualTo(1);
        assertThat(summary.insertions()).isEqualTo(15);
        assertThat(summary.deletions()).isEqualTo(9);
        assertThat(summary.diffSize()).isEqualTo(24);
        assertThat(summary.filesByCategory()).containsEntry("SOURCE", 2);
        assertThat(summary.filesByCategory()).containsEntry("DOCS", 1);
    }

    @Test
    @DisplayName("an empty change set summarises to zeros, not nulls")
    void summarizesEmpty() {
        DiffAnalyzer.DiffSummary summary = DiffAnalyzer.summarize(List.of());

        assertThat(summary.filesChanged()).isZero();
        assertThat(summary.insertions()).isZero();
        assertThat(summary.deletions()).isZero();
        assertThat(summary.diffSize()).isZero();
        assertThat(summary.filesByCategory()).isEmpty();
    }

    @Test
    @DisplayName("a run that changed nothing reports an empty summary")
    void unchangedRunHasNoChanges() {
        List<DiffAnalyzer.FileChange> changes = DiffAnalyzer.toFileChanges(List.of(), "");

        assertThat(changes).isEmpty();
        assertThat(DiffAnalyzer.summarize(changes).filesChanged()).isZero();
    }
}
