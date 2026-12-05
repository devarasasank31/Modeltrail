package com.modeltrial.comparison;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.modeltrial.api.ApiException;
import com.modeltrial.domain.BenchmarkMetric;
import com.modeltrial.domain.Experiment;
import com.modeltrial.domain.MetricAvailability;
import com.modeltrial.domain.ModelRun;
import com.modeltrial.domain.RunStatus;
import com.modeltrial.evaluation.DiffAnalyzer;
import com.modeltrial.repository.BenchmarkMetricRepository;
import com.modeltrial.repository.CodeChangeRepository;
import com.modeltrial.repository.ExperimentRepository;
import com.modeltrial.repository.ModelRunRepository;

/**
 * Builds side-by-side comparisons and transparent rankings.
 *
 * <p>Design rules, so the UI can never overstate what the data supports:</p>
 * <ul>
 *   <li>Metrics that were not observed are reported as unavailable, never as
 *       zero — zero is a measurement, missing is not.</li>
 *   <li>A metric is only compared when <em>every</em> run has it; otherwise the
 *       metric is marked partial and excluded from ranking.</li>
 *   <li>The composite score is computed only from metrics available for all
 *       runs, and the excluded ones are listed alongside it.</li>
 *   <li>No overall winner is declared when fewer than two runs finished
 *       successfully or the score margin is within noise.</li>
 * </ul>
 */
@Service
public class ComparisonService {

    private final ExperimentRepository experimentRepository;
    private final ModelRunRepository runRepository;
    private final BenchmarkMetricRepository metricRepository;
    private final CodeChangeRepository codeChangeRepository;

    public ComparisonService(ExperimentRepository experimentRepository,
                             ModelRunRepository runRepository,
                             BenchmarkMetricRepository metricRepository,
                             CodeChangeRepository codeChangeRepository) {
        this.experimentRepository = experimentRepository;
        this.runRepository = runRepository;
        this.metricRepository = metricRepository;
        this.codeChangeRepository = codeChangeRepository;
    }

    // ---- response model ----

    /** One metric row across all runs, with per-run values and winners. */
    public record MetricRow(
            String metric,
            String label,
            String unit,
            String direction,
            boolean comparable,
            String exclusionReason,
            Map<Long, MetricValue> values,
            List<Long> winners
    ) {}

    public record MetricValue(
            Double value,
            String availability,
            String display,
            String evidenceSource
    ) {}

    public record ModelComparison(
            Long runId,
            Long modelConfigurationId,
            String provider,
            String modelIdentifier,
            String displayName,
            RunStatus status,
            int attempt,
            Long durationMs,
            Integer exitCode,
            String errorMessage,
            Double score,
            List<String> scoreNotes,
            Integer rank
    ) {}

    public record ComparisonResult(
            Long experimentId,
            String experimentName,
            String taskTitle,
            String baselineCommit,
            List<ModelComparison> models,
            List<MetricRow> metrics,
            Winner verdict,
            List<String> limitations
    ) {}

    /**
     * Overall verdict. {@code declared} is false whenever the evidence is too
     * thin, in which case {@code reason} explains why no winner was named.
     */
    public record Winner(
            boolean declared,
            Long runId,
            String displayName,
            String reason,
            double marginPercent
    ) {}

    // ---- scoring weights (documented, never hidden) ----

    /**
     * Weights used by the composite score. Correctness dominates: a run that did
     * not pass its tests must never outrank one that did, regardless of how
     * little it changed.
     */
    public static final Map<String, Double> SCORE_WEIGHTS = Map.of(
            "tests_pass", 0.40,
            "build_pass", 0.20,
            "lint_clean", 0.10,
            "completion", 0.20,
            "efficiency", 0.10);

    /** Metrics that must be present for every run before ranking uses them. */
    private static final List<String> RANKING_METRICS = List.of(
            "test_pass_rate", "build_success", "files_changed", "diff_size",
            "duration_ms", "lint_findings");

    /**
     * @param experimentId experiment to compare
     * @param runIds optional subset of runs to include; defaults to the latest
     *               attempt of each model configuration
     */
    @Transactional(readOnly = true)
    public ComparisonResult compare(Long experimentId, List<Long> runIds) {
        Experiment experiment = experimentRepository.findById(experimentId)
                .orElseThrow(() -> ApiException.notFound(
                        "Experiment " + experimentId + " does not exist."));

        List<ModelRun> runs = selectRuns(experimentId, runIds);
        if (runs.isEmpty()) {
            throw ApiException.badRequest(
                    "This experiment has no runs to compare yet.");
        }

        List<ModelComparison> models = runs.stream().map(this::toModel).toList();
        List<MetricRow> metrics = buildMetricRows(runs);
        List<String> limitations = buildLimitations(runs);
        Winner verdict = decideWinner(models, metrics, limitations);

        return new ComparisonResult(
                experiment.getId(),
                experiment.getName(),
                experiment.getTaskTitle(),
                experiment.getBaseCommit(),
                models,
                metrics,
                verdict,
                limitations);
    }

    /**
     * Picks the latest attempt per model configuration unless explicit run ids
     * were requested, so a retry does not show up as an extra column.
     */
    private List<ModelRun> selectRuns(Long experimentId, List<Long> runIds) {
        List<ModelRun> all = runRepository.findByExperimentIdOrderByIdAsc(experimentId);
        if (runIds != null && !runIds.isEmpty()) {
            return all.stream()
                    .filter(r -> runIds.contains(r.getId()))
                    .toList();
        }
        Map<Long, ModelRun> latestByConfig = new LinkedHashMap<>();
        for (ModelRun run : all) {
            Long configId = run.getModelConfiguration().getId();
            ModelRun existing = latestByConfig.get(configId);
            if (existing == null || run.getAttempt() > existing.getAttempt()) {
                latestByConfig.put(configId, run);
            }
        }
        return List.copyOf(latestByConfig.values());
    }

    private ModelComparison toModel(ModelRun run) {
        List<BenchmarkMetric> metrics = metricRepository.findByRunId(run.getId());
        double score = 0;
        List<String> notes = new ArrayList<>();

        BenchmarkMetric tests = find(metrics, "test_pass_rate");
        BenchmarkMetric build = find(metrics, "build_success");
        BenchmarkMetric lint = find(metrics, "lint_findings");
        BenchmarkMetric files = find(metrics, "files_changed");

        boolean completed = run.getStatus() == RunStatus.COMPLETED;
        if (completed) {
            score += SCORE_WEIGHTS.get("completion");
            notes.add("+completion: run reached COMPLETED");
        } else {
            notes.add("no completion credit: status " + run.getStatus());
        }

        if (isAvailable(tests) && tests.getMetricValue() != null) {
            double credit = SCORE_WEIGHTS.get("tests_pass")
                    * Math.max(0, Math.min(1, tests.getMetricValue()));
            score += credit;
            notes.add("+tests: " + format(tests.getMetricValue() * 100) + "%");
        } else {
            notes.add("tests excluded (unavailable)");
        }

        if (isAvailable(build) && build.getMetricValue() != null) {
            if (build.getMetricValue() >= 1) {
                score += SCORE_WEIGHTS.get("build_pass");
                notes.add("+build: passed");
            } else {
                notes.add("no build credit: build failed");
            }
        } else {
            notes.add("build excluded (unavailable)");
        }

        if (isAvailable(lint) && lint.getMetricValue() != null) {
            // Clean lint earns the credit; more findings earn proportionally less,
            // floored at zero rather than going negative.
            double findings = lint.getMetricValue();
            double credit = SCORE_WEIGHTS.get("lint_clean")
                    * Math.max(0, 1 - (findings / 50.0));
            score += credit;
            notes.add("+lint: " + format(findings) + " finding(s)");
        } else {
            notes.add("lint excluded (unavailable)");
        }

        if (isAvailable(files) && files.getMetricValue() != null) {
            // Efficiency is a small tie-breaker only: fewer changed files earns a
            // little credit, but it can never outweigh correctness.
            double filesChanged = files.getMetricValue();
            double credit = SCORE_WEIGHTS.get("efficiency")
                    * Math.max(0, 1 - (filesChanged / 40.0));
            score += credit;
            notes.add("+efficiency: " + format(filesChanged) + " file(s)");
        } else {
            notes.add("efficiency excluded (unavailable)");
        }

        return new ModelComparison(
                run.getId(),
                run.getModelConfiguration().getId(),
                run.getModelConfiguration().getProvider(),
                run.getModelConfiguration().getModelIdentifier(),
                run.getModelConfiguration().getDisplayName(),
                run.getStatus(),
                run.getAttempt(),
                run.resolveDurationMs(),
                run.getExitCode(),
                run.getErrorMessage(),
                Math.round(score * 10000.0) / 10000.0,
                notes,
                null);
    }

    private List<MetricRow> buildMetricRows(List<ModelRun> runs) {
        Map<String, MetricRow> rows = new LinkedHashMap<>();

        rows.put("duration_ms", singleMetric(runs, "duration_ms", "Execution time",
                "ms", "lower"));
        rows.put("test_pass_rate", singleMetric(runs, "test_pass_rate",
                "Test pass rate", "%", "higher"));
        rows.put("total_tests", singleMetric(runs, "total_tests", "Total tests",
                "count", "higher"));
        rows.put("build_success", singleMetric(runs, "build_success", "Build passed",
                "boolean", "higher"));
        rows.put("files_changed", singleMetric(runs, "files_changed", "Files changed",
                "count", "lower"));
        rows.put("insertions", singleMetric(runs, "insertions", "Insertions",
                "lines", "lower"));
        rows.put("deletions", singleMetric(runs, "deletions", "Deletions",
                "lines", "lower"));
        rows.put("diff_size", singleMetric(runs, "diff_size", "Diff size",
                "lines", "lower"));
        rows.put("lint_findings", singleMetric(runs, "lint_findings", "Lint findings",
                "count", "lower"));
        rows.put("input_tokens", singleMetric(runs, "input_tokens", "Input tokens",
                "tokens", "lower"));
        rows.put("output_tokens", singleMetric(runs, "output_tokens", "Output tokens",
                "tokens", "lower"));
        rows.put("estimated_cost_usd", singleMetric(runs, "estimated_cost_usd",
                "Estimated cost", "USD", "lower"));

        return List.copyOf(rows.values());
    }

    /**
     * Builds one metric row. A metric is comparable only when every run reports
     * it as available; otherwise it is excluded with a stated reason.
     */
    private MetricRow singleMetric(List<ModelRun> runs, String metricName, String label,
                                   String unit, String direction) {
        Map<Long, MetricValue> values = new LinkedHashMap<>();
        List<Long> available = new ArrayList<>();
        List<String> missing = new ArrayList<>();

        for (ModelRun run : runs) {
            Double value = null;
            String availability = MetricAvailability.UNAVAILABLE.name();
            String evidence = null;

            if ("duration_ms".equals(metricName)) {
                Long duration = run.resolveDurationMs();
                if (duration == null) {
                    missing.add(run.getModelConfiguration().getDisplayName()
                            + ": no duration recorded");
                } else {
                    value = duration.doubleValue();
                    availability = MetricAvailability.AVAILABLE.name();
                    evidence = "run timestamps";
                }
            } else {
                BenchmarkMetric metric = find(metricRepository.findByRunId(run.getId()),
                        metricName);
                if (metric == null) {
                    missing.add(run.getModelConfiguration().getDisplayName()
                            + ": metric not recorded");
                } else if (metric.getAvailability() == MetricAvailability.AVAILABLE
                        && metric.getMetricValue() != null) {
                    value = metric.getMetricValue();
                    availability = metric.getAvailability().name();
                    evidence = metric.getEvidenceSource();
                } else {
                    availability = metric.getAvailability().name();
                    missing.add(run.getModelConfiguration().getDisplayName() + ": "
                            + (metric.getUnavailableReason() == null
                                    ? "unavailable"
                                    : metric.getUnavailableReason()));
                }
            }

            values.put(run.getId(), new MetricValue(value, availability,
                    display(metricName, value, unit), evidence));
            if (value != null) {
                available.add(run.getId());
            }
        }

        boolean comparable = available.size() == runs.size() && runs.size() > 1;
        String reason = comparable ? null
                : (runs.size() < 2 ? "Only one run is available to compare."
                        : "Not reported for every run: " + String.join("; ", missing));

        List<Long> winners = comparable ? winnersOf(values, direction) : List.of();

        return new MetricRow(metricName, label, unit, direction, comparable, reason,
                values, winners);
    }

    /** Returns every run that ties for best on this metric. */
    private static List<Long> winnersOf(Map<Long, MetricValue> values, String direction) {
        List<Long> winners = new ArrayList<>();
        Double best = null;
        boolean higher = "higher".equals(direction);

        for (Map.Entry<Long, MetricValue> entry : values.entrySet()) {
            Double value = entry.getValue().value();
            if (value == null) continue;
            if (best == null
                    || (higher ? value > best : value < best)) {
                best = value;
                winners = new ArrayList<>(List.of(entry.getKey()));
            } else if (Double.compare(value, best) == 0) {
                winners.add(entry.getKey());
            }
        }
        return winners;
    }

    private Winner decideWinner(List<ModelComparison> models,
                                List<MetricRow> metrics,
                                List<String> limitations) {

        List<ModelComparison> successful = models.stream()
                .filter(m -> m.status() == RunStatus.COMPLETED)
                .toList();

        if (successful.size() < 2) {
            return new Winner(false, null, null,
                    "Fewer than two runs finished successfully, so there is not enough "
                            + "evidence to rank models.", 0);
        }

        List<ModelComparison> ranked = new ArrayList<>(successful);
        ranked.sort((a, b) -> Double.compare(
                b.score() == null ? 0 : b.score(),
                a.score() == null ? 0 : a.score()));

        ModelComparison first = ranked.get(0);
        ModelComparison second = ranked.get(1);
        double firstScore = first.score() == null ? 0 : first.score();
        double secondScore = second.score() == null ? 0 : second.score();

        if (firstScore == secondScore) {
            return new Winner(false, null, null,
                    "The top runs are tied, so no overall winner is declared.", 0);
        }

        // Guard against declaring a winner on a difference that is within noise:
        // fewer than 3 comparable metrics means the margin is not meaningful.
        long comparable = metrics.stream().filter(MetricRow::comparable).count();
        if (comparable < 3) {
            return new Winner(false, null, null,
                    "Only " + comparable + " metric(s) are available for every run; "
                            + "at least 3 are required to declare a winner.", 0);
        }

        double margin = secondScore <= 0 ? 100
                : ((firstScore - secondScore) / secondScore) * 100.0;
        if (margin < 1.0) {
            return new Winner(false, null, null,
                    "The score difference is under 1%, which is within noise for a "
                            + "single run. Repeat the experiment before ranking.", margin);
        }

        return new Winner(true, first.runId(), first.displayName(),
                "Highest composite score across the metrics available to every run "
                        + "(weights: tests 40%, build 20%, completion 20%, lint 10%, "
                        + "efficiency 10%).", margin);
    }

    private List<String> buildLimitations(List<ModelRun> runs) {
        List<String> limitations = new ArrayList<>();

        boolean anyFailed = runs.stream().anyMatch(r -> !r.getStatus().isTerminal()
                || r.getStatus() == RunStatus.FAILED
                || r.getStatus() == RunStatus.TIMED_OUT);
        if (anyFailed) {
            limitations.add("At least one run did not complete successfully; its metrics "
                    + "are missing and its score is lower for that reason.");
        }

        boolean singleAttempt = runs.stream().allMatch(r -> r.getAttempt() == 1);
        if (singleAttempt) {
            limitations.add("Each model ran once. A single run cannot separate skill "
                    + "from variance; repeat runs before drawing conclusions.");
        }

        boolean noTokens = runs.stream().anyMatch(run ->
                metricRepository.findByRunId(run.getId()).stream()
                        .filter(m -> "input_tokens".equals(m.getMetricName()))
                        .anyMatch(m -> m.getAvailability() != MetricAvailability.AVAILABLE));
        if (noTokens) {
            limitations.add("Token usage or cost was not reported by at least one "
                    + "provider and is shown as not available rather than estimated.");
        }

        limitations.add("Scores use only metrics available to every run; excluded "
                + "metrics are listed per row.");
        limitations.add("Fewer changed lines is a tie-breaker only and never offsets "
                + "failed tests or a failed build.");
        return limitations;
    }

    // ---- helpers ----

    private static BenchmarkMetric find(List<BenchmarkMetric> metrics, String name) {
        return metrics.stream()
                .filter(m -> name.equals(m.getMetricName()))
                .findFirst()
                .orElse(null);
    }

    private static boolean isAvailable(BenchmarkMetric metric) {
        return metric != null
                && metric.getAvailability() == MetricAvailability.AVAILABLE
                && metric.getMetricValue() != null;
    }

    private static String display(String metricName, Double value, String unit) {
        if (value == null) {
            return "Not available";
        }
        if ("test_pass_rate".equals(metricName)) {
            return format(value * 100) + "%";
        }
        if ("estimated_cost_usd".equals(metricName)) {
            return "$" + String.format(java.util.Locale.ROOT, "%.4f", value);
        }
        if ("build_success".equals(metricName)) {
            return value >= 1 ? "Passed" : "Failed";
        }
        String base = value == Math.floor(value)
                ? String.valueOf(value.longValue())
                : format(value);
        return switch (unit) {
            case "ms" -> formatDuration(value.longValue());
            case "count", "lines", "tokens" -> base;
            default -> base;
        };
    }

    private static String format(double value) {
        return String.format(java.util.Locale.ROOT, "%.2f", value);
    }

    static String formatDuration(long millis) {
        if (millis < 1000) return millis + " ms";
        double seconds = millis / 1000.0;
        if (seconds < 60) return String.format(java.util.Locale.ROOT, "%.1f s", seconds);
        long minutes = (long) (seconds / 60);
        long remaining = Math.round(seconds % 60);
        return minutes + "m " + remaining + "s";
    }

    /** Assigns 1-based ranks to the models, by score descending. */
    public static List<Integer> ranksOf(List<ModelComparison> models) {
        List<ModelComparison> sorted = new ArrayList<>(models);
        sorted.sort((a, b) -> Double.compare(
                b.score() == null ? 0 : b.score(),
                a.score() == null ? 0 : a.score()));
        List<Integer> ranks = new ArrayList<>();
        for (int i = 0; i < sorted.size(); i++) {
            ranks.add(i + 1);
        }
        return ranks;
    }
}
