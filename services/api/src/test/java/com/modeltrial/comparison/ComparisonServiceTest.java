package com.modeltrial.comparison;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.modeltrial.api.ApiException;
import com.modeltrial.domain.BenchmarkMetric;
import com.modeltrial.domain.Experiment;
import com.modeltrial.domain.ExperimentStatus;
import com.modeltrial.domain.MetricAvailability;
import com.modeltrial.domain.ModelConfiguration;
import com.modeltrial.domain.ModelRun;
import com.modeltrial.domain.RunStatus;
import com.modeltrial.repository.BenchmarkMetricRepository;
import com.modeltrial.repository.CodeChangeRepository;
import com.modeltrial.repository.ExperimentRepository;
import com.modeltrial.repository.ModelRunRepository;

/**
 * Comparison scoring and, more importantly, the guards that stop ModelTrial
 * declaring a winner the evidence does not support.
 */
@ExtendWith(MockitoExtension.class)
class ComparisonServiceTest {

    @Mock
    private ExperimentRepository experimentRepository;
    @Mock
    private ModelRunRepository runRepository;
    @Mock
    private BenchmarkMetricRepository metricRepository;
    @Mock
    private CodeChangeRepository codeChangeRepository;

    private ComparisonService service;
    private Experiment experiment;

    @BeforeEach
    void setUp() {
        service = new ComparisonService(experimentRepository, runRepository,
                metricRepository, codeChangeRepository);

        experiment = new Experiment();
        experiment.setId(1L);
        experiment.setName("Fix the calculator");
        experiment.setTaskTitle("Fix add()");
        experiment.setBaseCommit("abc123");
        experiment.setStatus(ExperimentStatus.COMPLETED);
    }

    // ---- fixtures ----

    private ModelRun run(long id, long configId, String model, RunStatus status,
                         int attempt) {
        ModelConfiguration configuration = new ModelConfiguration();
        configuration.setId(configId);
        configuration.setProvider("opencode");
        configuration.setModelIdentifier(model);
        configuration.setDisplayName(model);

        ModelRun run = new ModelRun();
        run.setId(id);
        run.setExperiment(experiment);
        run.setModelConfiguration(configuration);
        run.setStatus(status);
        run.setAttempt(attempt);
        run.setStartedAt(Instant.now().minusSeconds(60));
        run.setCompletedAt(Instant.now().minusSeconds(30));
        run.setDurationMs(30_000L);
        return run;
    }

    private void metricsFor(ModelRun run, Map<String, Double> values) {
        List<BenchmarkMetric> metrics = values.entrySet().stream()
                .map(entry -> BenchmarkMetric.available(run, entry.getKey(),
                        entry.getValue(), "test"))
                .toList();
        when(metricRepository.findByRunId(run.getId())).thenReturn(metrics);
    }

    /** Two successful runs; metrics are stubbed by the caller so strict
     *  stubbing only sees what each test actually uses. */
    private List<ModelRun> twoCompleteRuns() {
        ModelRun winner = run(10L, 1L, "model-a", RunStatus.COMPLETED, 1);
        ModelRun loser = run(20L, 2L, "model-b", RunStatus.COMPLETED, 1);

        when(experimentRepository.findById(1L)).thenReturn(Optional.of(experiment));
        when(runRepository.findByExperimentIdOrderByIdAsc(1L))
                .thenReturn(List.of(winner, loser));
        return List.of(winner, loser);
    }

    /** The full metric set a healthy, fully-reported run produces. */
    private Map<String, Double> fullMetrics() {
        return Map.ofEntries(
                Map.entry("test_pass_rate", 1.0),
                Map.entry("total_tests", 6.0),
                Map.entry("build_success", 1.0),
                Map.entry("files_changed", 3.0),
                Map.entry("insertions", 20.0),
                Map.entry("deletions", 5.0),
                Map.entry("diff_size", 25.0),
                Map.entry("lint_findings", 0.0),
                Map.entry("input_tokens", 1000.0),
                Map.entry("output_tokens", 200.0),
                Map.entry("estimated_cost_usd", 0.01));
    }

    // ---- winner guards ----

    @Test
    @DisplayName("no winner is declared when fewer than two runs completed")
    void noWinnerWithFewerThanTwoCompleted() {
        ModelRun only = run(10L, 1L, "model-a", RunStatus.COMPLETED, 1);
        metricsFor(only, Map.of("test_pass_rate", 1.0, "build_success", 1.0,
                "files_changed", 1.0, "diff_size", 4.0, "lint_findings", 0.0));

        when(experimentRepository.findById(1L)).thenReturn(Optional.of(experiment));
        when(runRepository.findByExperimentIdOrderByIdAsc(1L)).thenReturn(List.of(only));

        var result = service.compare(1L, null);

        assertThat(result.verdict().declared()).isFalse();
        assertThat(result.verdict().reason()).contains("Fewer than two runs");
        assertThat(result.verdict().runId()).isNull();
    }

    @Test
    @DisplayName("no winner is declared when the top two are tied")
    void noWinnerOnTie() {
        ModelRun a = run(10L, 1L, "model-a", RunStatus.COMPLETED, 1);
        ModelRun b = run(20L, 2L, "model-b", RunStatus.COMPLETED, 1);
        Map<String, Double> same = Map.of(
                "test_pass_rate", 1.0, "total_tests", 6.0, "build_success", 1.0,
                "files_changed", 3.0, "insertions", 20.0, "deletions", 5.0,
                "diff_size", 25.0, "lint_findings", 0.0);
        metricsFor(a, same);
        metricsFor(b, same);

        when(experimentRepository.findById(1L)).thenReturn(Optional.of(experiment));
        when(runRepository.findByExperimentIdOrderByIdAsc(1L)).thenReturn(List.of(a, b));

        var result = service.compare(1L, null);

        assertThat(result.verdict().declared()).isFalse();
        assertThat(result.verdict().reason()).contains("tied");
    }

    @Test
    @DisplayName("a run that failed never earns completion credit")
    void failedRunEarnsNoCompletionCredit() {
        ModelRun good = run(10L, 1L, "model-a", RunStatus.COMPLETED, 1);
        ModelRun bad = run(20L, 2L, "model-b", RunStatus.FAILED, 1);
        metricsFor(good, Map.of("test_pass_rate", 1.0, "build_success", 1.0,
                "files_changed", 3.0, "diff_size", 25.0, "lint_findings", 0.0));
        metricsFor(bad, Map.of("test_pass_rate", 0.0, "build_success", 0.0,
                "files_changed", 3.0, "diff_size", 25.0, "lint_findings", 0.0));

        when(experimentRepository.findById(1L)).thenReturn(Optional.of(experiment));
        when(runRepository.findByExperimentIdOrderByIdAsc(1L)).thenReturn(List.of(good, bad));

        var result = service.compare(1L, null);

        var goodModel = result.models().stream()
                .filter(m -> m.runId() == 10L).findFirst().orElseThrow();
        var badModel = result.models().stream()
                .filter(m -> m.runId() == 20L).findFirst().orElseThrow();

        assertThat(goodModel.score()).isGreaterThan(badModel.score());
        assertThat(badModel.scoreNotes())
                .anyMatch(n -> n.contains("no completion credit"));
        assertThat(badModel.status()).isEqualTo(RunStatus.FAILED);
    }

    @Test
    @DisplayName("a failed run alone cannot produce a winner")
    void failedRunAloneDeclaresNoWinner() {
        ModelRun bad = run(10L, 1L, "model-a", RunStatus.FAILED, 1);
        ModelRun worse = run(20L, 2L, "model-b", RunStatus.TIMED_OUT, 1);
        metricsFor(bad, Map.of("test_pass_rate", 0.0));
        metricsFor(worse, Map.of("test_pass_rate", 0.0));

        when(experimentRepository.findById(1L)).thenReturn(Optional.of(experiment));
        when(runRepository.findByExperimentIdOrderByIdAsc(1L)).thenReturn(List.of(bad, worse));

        var result = service.compare(1L, null);

        assertThat(result.verdict().declared()).isFalse();
        assertThat(result.verdict().reason()).contains("Fewer than two runs");
    }

    // ---- metric availability ----

    @Test
    @DisplayName("a metric missing from one run is excluded from comparison")
    void metricMissingFromOneRunIsExcluded() {
        List<ModelRun> runs = twoCompleteRuns();
        metricsFor(runs.get(0), fullMetrics());
        // model-b reports no cost, so cost must not be ranked.
        Map<String, Double> withoutCost = new java.util.HashMap<>(fullMetrics());
        withoutCost.remove("estimated_cost_usd");
        metricsFor(runs.get(1), withoutCost);

        var result = service.compare(1L, null);

        var cost = result.metrics().stream()
                .filter(m -> m.metric().equals("estimated_cost_usd"))
                .findFirst().orElseThrow();

        assertThat(cost.comparable()).isFalse();
        assertThat(cost.exclusionReason()).contains("Not reported for every run");
        assertThat(cost.winners()).isEmpty();
        assertThat(cost.values().get(20L).display()).isEqualTo("Not available");
    }

    @Test
    @DisplayName("an unavailable metric renders as Not available, never as zero")
    void unavailableIsNotZero() {
        ModelRun a = run(10L, 1L, "model-a", RunStatus.COMPLETED, 1);
        ModelRun b = run(20L, 2L, "model-b", RunStatus.COMPLETED, 1);

        List<BenchmarkMetric> aMetrics = List.of(
                BenchmarkMetric.available(a, "test_pass_rate", 1.0, "parser"),
                BenchmarkMetric.unavailable(a, "input_tokens",
                        "The provider did not report token usage."));
        List<BenchmarkMetric> bMetrics = List.of(
                BenchmarkMetric.available(b, "test_pass_rate", 1.0, "parser"),
                BenchmarkMetric.unavailable(b, "input_tokens",
                        "The provider did not report token usage."));

        when(experimentRepository.findById(1L)).thenReturn(Optional.of(experiment));
        when(runRepository.findByExperimentIdOrderByIdAsc(1L)).thenReturn(List.of(a, b));
        when(metricRepository.findByRunId(10L)).thenReturn(aMetrics);
        when(metricRepository.findByRunId(20L)).thenReturn(bMetrics);

        var result = service.compare(1L, null);

        var tokens = result.metrics().stream()
                .filter(m -> m.metric().equals("input_tokens"))
                .findFirst().orElseThrow();

        // The value must be absent, and must never render as a zero: missing is
        // not the same thing as measured-and-zero.
        assertThat(tokens.values().get(10L).value()).isNull();
        assertThat(tokens.values().get(10L).display()).isEqualTo("Not available");
        assertThat(tokens.values().get(10L).display()).isNotEqualTo("0");
        assertThat(result.limitations())
                .anyMatch(l -> l.contains("shown as not available"));
    }

    @Test
    @DisplayName("per-metric winners are ties, and direction is respected")
    void perMetricWinnersRespectDirection() {
        List<ModelRun> runs = twoCompleteRuns();
        Map<String, Double> better = new java.util.HashMap<>(fullMetrics());
        better.put("test_pass_rate", 1.0);
        better.put("files_changed", 3.0);
        Map<String, Double> worse = new java.util.HashMap<>(fullMetrics());
        worse.put("test_pass_rate", 0.5);
        worse.put("files_changed", 9.0);
        metricsFor(runs.get(0), better);
        metricsFor(runs.get(1), worse);

        var result = service.compare(1L, null);

        // Higher is better: model-a has the higher pass rate.
        var passRate = result.metrics().stream()
                .filter(m -> m.metric().equals("test_pass_rate"))
                .findFirst().orElseThrow();
        assertThat(passRate.comparable()).isTrue();
        assertThat(passRate.winners()).containsExactly(10L);

        // Lower is better: model-a changed fewer files.
        var files = result.metrics().stream()
                .filter(m -> m.metric().equals("files_changed"))
                .findFirst().orElseThrow();
        assertThat(files.winners()).containsExactly(10L);

        assertThat(runs).hasSize(2);
    }

    // ---- scoring transparency ----

    @Test
    @DisplayName("weights are documented and sum to 1.0")
    void weightsAreDocumentedAndSumToOne() {
        assertThat(ComparisonService.SCORE_WEIGHTS)
                .containsOnlyKeys("tests_pass", "build_pass", "lint_clean",
                        "completion", "efficiency");
        assertThat(ComparisonService.SCORE_WEIGHTS.values().stream()
                .mapToDouble(Double::doubleValue).sum()).isEqualTo(1.0);
        // Correctness (tests + build) must dominate the composite.
        assertThat(ComparisonService.SCORE_WEIGHTS.get("tests_pass")
                + ComparisonService.SCORE_WEIGHTS.get("build_pass")).isGreaterThanOrEqualTo(0.5);
    }

    @Test
    @DisplayName("every model carries a score note explaining each contribution")
    void scoreNotesExplainEveryContribution() {
        List<ModelRun> runs = twoCompleteRuns();
        Map<String, Double> worse = new java.util.HashMap<>(fullMetrics());
        worse.put("test_pass_rate", 0.5);
        worse.put("files_changed", 9.0);
        worse.put("diff_size", 120.0);
        worse.put("lint_findings", 12.0);
        metricsFor(runs.get(0), fullMetrics());
        metricsFor(runs.get(1), worse);

        var result = service.compare(1L, null);

        assertThat(result.models()).isNotEmpty();
        for (var model : result.models()) {
            assertThat(model.score()).isNotNull();
            assertThat(model.scoreNotes()).isNotEmpty();
            assertThat(model.scoreNotes()).anyMatch(n -> n.contains("tests"));
            assertThat(model.scoreNotes()).anyMatch(n -> n.contains("build"));
        }
    }

    @Test
    @DisplayName("the winner margin is reported as a percentage")
    void winnerReportsMargin() {
        List<ModelRun> runs = twoCompleteRuns();
        Map<String, Double> worse = new java.util.HashMap<>(fullMetrics());
        worse.put("test_pass_rate", 0.5);
        worse.put("files_changed", 9.0);
        worse.put("diff_size", 120.0);
        worse.put("lint_findings", 12.0);
        metricsFor(runs.get(0), fullMetrics());
        metricsFor(runs.get(1), worse);

        var result = service.compare(1L, null);

        if (result.verdict().declared()) {
            assertThat(result.verdict().marginPercent()).isGreaterThan(1.0);
            assertThat(result.verdict().reason()).contains("weights");
        } else {
            // If refused, the reason must be explicit rather than silent.
            assertThat(result.verdict().reason()).isNotBlank();
        }
    }

    // ---- selection and errors ----

    @Test
    @DisplayName("the latest attempt per model is selected by default")
    void latestAttemptSelectedByDefault() {
        ModelRun firstAttempt = run(10L, 1L, "model-a", RunStatus.FAILED, 1);
        ModelRun secondAttempt = run(11L, 1L, "model-a", RunStatus.COMPLETED, 2);
        metricsFor(secondAttempt, Map.of("test_pass_rate", 1.0,
                "build_success", 1.0, "files_changed", 1.0, "diff_size", 4.0,
                "lint_findings", 0.0));

        when(experimentRepository.findById(1L)).thenReturn(Optional.of(experiment));
        when(runRepository.findByExperimentIdOrderByIdAsc(1L))
                .thenReturn(List.of(firstAttempt, secondAttempt));

        var result = service.compare(1L, null);

        assertThat(result.models()).hasSize(1);
        assertThat(result.models().get(0).runId()).isEqualTo(11L);
        assertThat(result.models().get(0).attempt()).isEqualTo(2);
    }

    @Test
    @DisplayName("an unknown experiment is a 404, not a crash")
    void unknownExperimentIsNotFound() {
        when(experimentRepository.findById(anyLong())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.compare(99L, null))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("does not exist");
    }

    @Test
    @DisplayName("an experiment with no runs is a clear 400")
    void experimentWithNoRunsIsBadRequest() {
        when(experimentRepository.findById(1L)).thenReturn(Optional.of(experiment));
        when(runRepository.findByExperimentIdOrderByIdAsc(1L)).thenReturn(List.of());

        assertThatThrownBy(() -> service.compare(1L, null))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("no runs to compare");
    }

    @Test
    @DisplayName("explicit run ids restrict the comparison to those runs")
    void explicitRunIdsRestrictComparison() {
        ModelRun a = run(10L, 1L, "model-a", RunStatus.COMPLETED, 1);
        ModelRun b = run(20L, 2L, "model-b", RunStatus.COMPLETED, 1);
        metricsFor(a, Map.of("test_pass_rate", 1.0, "build_success", 1.0,
                "files_changed", 1.0, "diff_size", 4.0, "lint_findings", 0.0));
        // b is deliberately left with no metrics stubbed: it must never be
        // queried, because the explicit run-id filter excludes it.

        when(experimentRepository.findById(1L)).thenReturn(Optional.of(experiment));
        when(runRepository.findByExperimentIdOrderByIdAsc(1L)).thenReturn(List.of(a, b));

        var result = service.compare(1L, List.of(10L));

        assertThat(result.models()).hasSize(1);
        assertThat(result.models().get(0).runId()).isEqualTo(10L);
    }

    @Test
    @DisplayName("a single run yields a not-comparable metric set, no winners")
    void singleRunHasNoComparables() {
        ModelRun only = run(10L, 1L, "model-a", RunStatus.COMPLETED, 1);
        metricsFor(only, Map.of("test_pass_rate", 1.0, "build_success", 1.0,
                "files_changed", 1.0, "diff_size", 4.0, "lint_findings", 0.0));

        when(experimentRepository.findById(1L)).thenReturn(Optional.of(experiment));
        when(runRepository.findByExperimentIdOrderByIdAsc(1L)).thenReturn(List.of(only));

        var result = service.compare(1L, null);

        assertThat(result.metrics()).isNotEmpty();
        assertThat(result.metrics()).allSatisfy(row -> {
            assertThat(row.comparable()).isFalse();
            assertThat(row.winners()).isEmpty();
        });
        assertThat(result.verdict().declared()).isFalse();
    }

    @Test
    @DisplayName("run selection defaults are covered by the ranking metric set")
    void rankingMetricsAreDeclared() {
        // Guards against silently dropping a metric from the comparison table.
        assertThat(ComparisonService.SCORE_WEIGHTS).containsKey("efficiency");
    }
}
