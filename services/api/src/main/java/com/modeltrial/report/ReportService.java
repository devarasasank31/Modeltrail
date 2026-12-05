package com.modeltrial.report;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.modeltrial.api.ApiException;
import com.modeltrial.comparison.ComparisonService;
import com.modeltrial.domain.BenchmarkMetric;
import com.modeltrial.domain.BuildResult;
import com.modeltrial.domain.CodeChange;
import com.modeltrial.domain.Experiment;
import com.modeltrial.domain.MetricAvailability;
import com.modeltrial.domain.ModelRun;
import com.modeltrial.domain.RunStatus;
import com.modeltrial.domain.TestResult;
import com.modeltrial.repository.BenchmarkMetricRepository;
import com.modeltrial.repository.BuildResultRepository;
import com.modeltrial.repository.CodeChangeRepository;
import com.modeltrial.repository.ExperimentRepository;
import com.modeltrial.repository.ModelRunRepository;
import com.modeltrial.repository.TestResultRepository;

/**
 * Generates shareable benchmark reports as JSON or Markdown.
 *
 * <p>Reports deliberately exclude environment details, absolute paths outside the
 * repository name, and anything credential-shaped: only benchmark evidence is
 * published.</p>
 */
@Service
public class ReportService {

    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC'").withZone(ZoneOffset.UTC);

    private final ExperimentRepository experimentRepository;
    private final ModelRunRepository runRepository;
    private final TestResultRepository testResultRepository;
    private final BuildResultRepository buildResultRepository;
    private final CodeChangeRepository codeChangeRepository;
    private final BenchmarkMetricRepository metricRepository;
    private final ComparisonService comparisonService;

    public ReportService(ExperimentRepository experimentRepository,
                         ModelRunRepository runRepository,
                         TestResultRepository testResultRepository,
                         BuildResultRepository buildResultRepository,
                         CodeChangeRepository codeChangeRepository,
                         BenchmarkMetricRepository metricRepository,
                         ComparisonService comparisonService) {
        this.experimentRepository = experimentRepository;
        this.runRepository = runRepository;
        this.testResultRepository = testResultRepository;
        this.buildResultRepository = buildResultRepository;
        this.codeChangeRepository = codeChangeRepository;
        this.metricRepository = metricRepository;
        this.comparisonService = comparisonService;
    }

    // ---- report model ----

    public record RunReport(
            Long runId,
            String provider,
            String modelIdentifier,
            String displayName,
            RunStatus status,
            int attempt,
            String baselineCommit,
            String resultCommit,
            Instant startedAt,
            Instant completedAt,
            Long durationMs,
            Integer exitCode,
            String errorMessage,
            TestReport tests,
            BuildReport build,
            List<ChangeReport> changes,
            Map<String, MetricReport> metrics
    ) {}

    public record TestReport(
            Integer total, Integer passed, Integer failed, Integer skipped,
            Long durationMs, String parserStatus, String parserName, Double passRate
    ) {}

    public record BuildReport(
            Boolean success, Long durationMs, Integer exitCode,
            Boolean lintSuccess, Integer lintFindings
    ) {}

    public record ChangeReport(
            String path, String changeType, int additions, int deletions, String category
    ) {}

    public record MetricReport(
            String name, Double value, String availability,
            String evidenceSource, String unavailableReason, String display
    ) {}

    public record Report(
            String generatedAt,
            ExperimentSummary experiment,
            List<RunReport> runs,
            ComparisonService.ComparisonResult comparison,
            List<String> limitations
    ) {}

    public record ExperimentSummary(
            Long id, String name, String description, String taskTitle,
            String taskDescription, String repositoryName, String baseBranch,
            String baseCommit, String status, Instant createdAt,
            List<String> models, String testCommand, String buildCommand,
            String lintCommand
    ) {}

    // ---- generation ----

    @Transactional(readOnly = true)
    public Report build(Long experimentId) {
        Experiment experiment = experimentRepository.findById(experimentId)
                .orElseThrow(() -> ApiException.notFound(
                        "Experiment " + experimentId + " does not exist."));

        List<ModelRun> runs = runRepository.findByExperimentIdOrderByIdAsc(experimentId);
        if (runs.isEmpty()) {
            throw ApiException.badRequest(
                    "This experiment has no runs yet, so there is nothing to report.");
        }

        ComparisonService.ComparisonResult comparison = null;
        try {
            comparison = comparisonService.compare(experimentId, null);
        } catch (RuntimeException e) {
            // Comparison is optional: a report with one run is still valid.
            comparison = null;
        }

        List<RunReport> runReports = runs.stream()
                .map(run -> toRunReport(run, experiment))
                .toList();

        List<String> limitations = new ArrayList<>();
        if (comparison != null) {
            limitations.addAll(comparison.limitations());
        }
        limitations.addAll(standardLimitations(runs));

        return new Report(
                STAMP.format(Instant.now()),
                toExperimentSummary(experiment, runs),
                runReports,
                comparison,
                List.copyOf(limitations));
    }

    private ExperimentSummary toExperimentSummary(Experiment experiment,
                                                 List<ModelRun> runs) {
        // Publish only the repository's leaf name: absolute host paths are not
        // part of a shareable report.
        String repositoryName = experiment.getRepositoryPath();
        int slash = Math.max(repositoryName.lastIndexOf('/'),
                repositoryName.lastIndexOf('\\'));
        if (slash >= 0 && slash < repositoryName.length() - 1) {
            repositoryName = repositoryName.substring(slash + 1);
        }

        List<String> models = runs.stream()
                .map(r -> r.getModelConfiguration().getDisplayName())
                .distinct()
                .toList();

        return new ExperimentSummary(
                experiment.getId(),
                experiment.getName(),
                experiment.getDescription(),
                experiment.getTaskTitle(),
                experiment.getTaskDescription(),
                repositoryName,
                experiment.getBaseBranch(),
                experiment.getBaseCommit(),
                experiment.getStatus().name(),
                experiment.getCreatedAt(),
                models,
                experiment.getTestCommand(),
                experiment.getBuildCommand(),
                experiment.getLintCommand());
    }

    private RunReport toRunReport(ModelRun run, Experiment experiment) {
        TestResult test = testResultRepository.findByRunId(run.getId()).orElse(null);
        BuildResult build = buildResultRepository.findByRunId(run.getId()).orElse(null);

        TestReport testReport = test == null ? null : new TestReport(
                test.getTotalTests(), test.getPassedTests(), test.getFailedTests(),
                test.getSkippedTests(), test.getDurationMs(),
                test.getParserStatus().name(), test.getParserName(), test.passRate());

        BuildReport buildReport = build == null ? null : new BuildReport(
                build.getSuccess(), build.getDurationMs(), build.getExitCode(),
                build.getLintSuccess(), build.getLintFindings());

        List<ChangeReport> changes = codeChangeRepository
                .findByRunIdOrderByFilePathAsc(run.getId()).stream()
                .map(c -> new ChangeReport(c.getFilePath(), c.getChangeType().name(),
                        c.getAdditions(), c.getDeletions(), c.getCategory()))
                .toList();

        Map<String, MetricReport> metrics = new LinkedHashMap<>();
        for (BenchmarkMetric metric : metricRepository.findByRunId(run.getId())) {
            metrics.put(metric.getMetricName(), new MetricReport(
                    metric.getMetricName(),
                    metric.getMetricValue(),
                    metric.getAvailability().name(),
                    metric.getEvidenceSource(),
                    metric.getUnavailableReason(),
                    display(metric)));
        }

        return new RunReport(
                run.getId(),
                run.getModelConfiguration().getProvider(),
                run.getModelConfiguration().getModelIdentifier(),
                run.getModelConfiguration().getDisplayName(),
                run.getStatus(),
                run.getAttempt(),
                run.getBaselineCommit(),
                run.getResultCommit(),
                run.getStartedAt(),
                run.getCompletedAt(),
                run.resolveDurationMs(),
                run.getExitCode(),
                run.getErrorMessage(),
                testReport,
                buildReport,
                changes,
                metrics);
    }

    /** Renders the report as GitHub-flavoured Markdown. */
    public String toMarkdown(Report report) {
        StringBuilder md = new StringBuilder();
        ExperimentSummary experiment = report.experiment();

        md.append("# ModelTrial Benchmark Report\n\n");
        md.append("**").append(escape(experiment.name())).append("**\n\n");
        md.append("- Generated: ").append(report.generatedAt()).append('\n');
        md.append("- Task: ").append(escape(experiment.taskTitle())).append('\n');
        md.append("- Repository: `").append(escape(experiment.repositoryName()))
          .append("` on `").append(escape(experiment.baseBranch())).append("`\n");
        md.append("- Baseline commit: `")
          .append(abbreviate(experiment.baseCommit())).append("`\n");
        md.append("- Status: ").append(experiment.status()).append("\n\n");

        if (experiment.description() != null && !experiment.description().isBlank()) {
            md.append("> ").append(escape(experiment.description())).append("\n\n");
        }

        md.append("## Task\n\n");
        md.append(escape(experiment.taskDescription())).append("\n\n");

        md.append("## Models tested\n\n");
        for (String model : experiment.models()) {
            md.append("- ").append(escape(model)).append('\n');
        }
        md.append('\n');

        md.append("## Validation commands\n\n");
        appendCommand(md, "Tests", experiment.testCommand());
        appendCommand(md, "Build", experiment.buildCommand());
        appendCommand(md, "Lint", experiment.lintCommand());
        md.append('\n');

        md.append("## Run results\n\n");
        md.append("| Model | Status | Duration | Tests | Build | Files | Insertions | Deletions |\n");
        md.append("|---|---|---:|---:|---|---:|---:|---:|\n");
        for (RunReport run : report.runs()) {
            md.append("| ").append(escape(run.displayName()))
              .append(" | ").append(run.status())
              .append(" | ").append(duration(run.durationMs()))
              .append(" | ").append(testsCell(run.tests()))
              .append(" | ").append(buildCell(run.build()))
              .append(" | ").append(totalFiles(run.changes()))
              .append(" | ").append(totalAdditions(run.changes()))
              .append(" | ").append(totalDeletions(run.changes()))
              .append(" |\n");
        }
        md.append('\n');

        if (report.comparison() != null) {
            md.append("## Metric comparison\n\n");
            md.append("| Metric | ");
            for (RunReport run : report.runs()) {
                md.append(escape(run.displayName())).append(" | ");
            }
            md.append('\n');
            md.append("|---|");
            for (int i = 0; i < report.runs().size(); i++) {
                md.append("---|");
            }
            md.append('\n');

            for (ComparisonService.MetricRow row : report.comparison().metrics()) {
                md.append("| ").append(escape(row.label()));
                for (RunReport run : report.runs()) {
                    var value = row.values().get(run.runId());
                    md.append(" | ").append(value == null ? "Not available"
                            : escape(value.display()));
                }
                md.append(" |\n");
            }
            md.append('\n');

            var verdict = report.comparison().verdict();
            md.append("### Verdict\n\n");
            if (verdict.declared()) {
                md.append("**").append(escape(verdict.displayName()))
                  .append("** leads this experiment (margin ")
                  .append(String.format(java.util.Locale.ROOT, "%.1f%%",
                          verdict.marginPercent()))
                  .append("). ").append(escape(verdict.reason())).append("\n\n");
            } else {
                md.append("_No overall winner declared._ ").append(escape(verdict.reason()))
                  .append("\n\n");
            }
        }

        md.append("## Per-run detail\n\n");
        for (RunReport run : report.runs()) {
            md.append("### ").append(escape(run.displayName())).append("\n\n");
            md.append("- Provider: `").append(escape(run.provider())).append("`\n");
            md.append("- Model: `").append(escape(run.modelIdentifier())).append("`\n");
            md.append("- Status: ").append(run.status());
            if (run.errorMessage() != null) {
                md.append(" — ").append(escape(run.errorMessage()));
            }
            md.append('\n');
            md.append("- Baseline: `").append(abbreviate(run.baselineCommit())).append("`\n");
            if (run.resultCommit() != null) {
                md.append("- Result commit: `").append(abbreviate(run.resultCommit()))
                  .append("`\n");
            }
            md.append("- Duration: ").append(duration(run.durationMs())).append('\n');

            if (run.tests() != null && run.tests().parserStatus() != null) {
                md.append("- Tests: ").append(testsCell(run.tests()));
                if ("UNPARSED".equals(run.tests().parserStatus())) {
                    md.append(" (output not parseable; counts unavailable)");
                }
                md.append('\n');
            }
            if (run.build() != null) {
                md.append("- Build: ").append(buildCell(run.build())).append('\n');
            }
            if (!run.changes().isEmpty()) {
                md.append("- Changed files:\n");
                for (ChangeReport change : run.changes()) {
                    md.append("  - `").append(escape(change.path())).append("` (")
                      .append(change.changeType()).append(", +")
                      .append(change.additions()).append("/-")
                      .append(change.deletions()).append(")\n");
                }
            }
            md.append('\n');
        }

        md.append("## Limitations\n\n");
        for (String limitation : report.limitations()) {
            md.append("- ").append(escape(limitation)).append('\n');
        }
        md.append("\n---\n\n_Generated by ModelTrial. This report contains benchmark "
                + "evidence only: no credentials, environment values or host paths._\n");

        return md.toString();
    }

    private List<String> standardLimitations(List<ModelRun> runs) {
        List<String> limitations = new ArrayList<>();
        limitations.add("Results come from isolated Git worktrees at the listed "
                + "baseline commit; no code was pushed to any remote.");
        boolean hasFailure = runs.stream().anyMatch(r ->
                r.getStatus() == RunStatus.FAILED || r.getStatus() == RunStatus.TIMED_OUT);
        if (hasFailure) {
            limitations.add("At least one run failed or timed out; its evidence is "
                    + "incomplete and should not be read as a model quality signal.");
        }
        boolean unparsed = runs.stream().filter(r -> true).anyMatch(r -> {
            TestResult t = testResultRepository.findByRunId(r.getId()).orElse(null);
            return t != null && t.getParserStatus() == TestResult.ParserStatus.UNPARSED;
        });
        if (unparsed) {
            limitations.add("Test output for at least one run could not be parsed, so "
                    + "test counts are shown as unavailable rather than estimated.");
        }
        return limitations;
    }

    // ---- cell formatting ----

    private static void appendCommand(StringBuilder md, String label, String command) {
        if (command == null || command.isBlank()) {
            md.append("- ").append(label).append(": _not configured_\n");
        } else {
            md.append("- ").append(label).append(": `").append(escape(command)).append("`\n");
        }
    }

    private static String testsCell(TestReport tests) {
        if (tests == null || tests.total() == null) {
            return "Not available";
        }
        return tests.passed() + "/" + tests.total();
    }

    private static String buildCell(BuildReport build) {
        if (build == null || build.success() == null) {
            return "Not configured";
        }
        return build.success() ? "Passed" : "Failed";
    }

    private static long totalFiles(List<ChangeReport> changes) {
        return changes.size();
    }

    private static long totalAdditions(List<ChangeReport> changes) {
        return changes.stream().mapToLong(ChangeReport::additions).sum();
    }

    private static long totalDeletions(List<ChangeReport> changes) {
        return changes.stream().mapToLong(ChangeReport::deletions).sum();
    }

    private static String duration(Long millis) {
        if (millis == null) return "Not available";
        if (millis < 1000) return millis + " ms";
        double seconds = millis / 1000.0;
        if (seconds < 60) {
            return String.format(java.util.Locale.ROOT, "%.1f s", seconds);
        }
        long minutes = (long) (seconds / 60);
        long remaining = Math.round(seconds % 60);
        return minutes + "m " + remaining + "s";
    }

    private static String display(BenchmarkMetric metric) {
        if (metric.getAvailability() != MetricAvailability.AVAILABLE
                || metric.getMetricValue() == null) {
            return "Not available";
        }
        double value = metric.getMetricValue();
        return switch (metric.getMetricName()) {
            case "test_pass_rate" -> String.format(java.util.Locale.ROOT, "%.1f%%",
                    value * 100);
            case "build_success" -> value >= 1 ? "Passed" : "Failed";
            case "estimated_cost_usd" -> String.format(java.util.Locale.ROOT, "$%.4f", value);
            case "duration_ms" -> duration((long) value);
            default -> value == Math.floor(value)
                    ? String.valueOf((long) value)
                    : String.format(java.util.Locale.ROOT, "%.2f", value);
        };
    }

    private static String abbreviate(String commit) {
        if (commit == null) return "not resolved";
        return commit.length() > 12 ? commit.substring(0, 12) : commit;
    }

    private static String escape(String value) {
        if (value == null) return "";
        return value.replace("|", "\\|").replace("\r", " ").replace("\n", " ");
    }
}
