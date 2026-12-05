package com.modeltrial.dashboard;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.modeltrial.domain.Experiment;
import com.modeltrial.domain.ExperimentStatus;
import com.modeltrial.domain.MetricAvailability;
import com.modeltrial.domain.ModelRun;
import com.modeltrial.domain.RunStatus;
import com.modeltrial.domain.TestResult;
import com.modeltrial.repository.BenchmarkMetricRepository;
import com.modeltrial.repository.ExperimentRepository;
import com.modeltrial.repository.ModelRunRepository;
import com.modeltrial.repository.TestResultRepository;

/**
 * Dashboard aggregates computed from persisted data only.
 *
 * <p>Nothing here is estimated or defaulted: a value that cannot be derived from
 * stored evidence is reported as {@code null} and the UI renders it as "Not
 * available". Averages skip runs that have no measurement rather than treating
 * the missing value as zero.</p>
 */
@Service
public class DashboardService {

    private final ExperimentRepository experimentRepository;
    private final ModelRunRepository runRepository;
    private final TestResultRepository testResultRepository;
    private final BenchmarkMetricRepository metricRepository;

    public DashboardService(ExperimentRepository experimentRepository,
                            ModelRunRepository runRepository,
                            TestResultRepository testResultRepository,
                            BenchmarkMetricRepository metricRepository) {
        this.experimentRepository = experimentRepository;
        this.runRepository = runRepository;
        this.testResultRepository = testResultRepository;
        this.metricRepository = metricRepository;
    }

    // ---- response model ----

    public record DashboardStats(
            long totalExperiments,
            long completedExperiments,
            long runningExperiments,
            long totalRuns,
            long successfulRuns,
            long failedRuns,
            Double averageTestPassRate,
            int testPassRateSampleSize,
            Long averageDurationMs,
            int durationSampleSize,
            List<ModelFrequency> topModels,
            List<RecentExperiment> recentExperiments,
            List<LatestResult> latestResults
    ) {}

    public record ModelFrequency(
            String provider, String modelIdentifier, String displayName, long runCount
    ) {}

    public record RecentExperiment(
            Long id, String name, String taskTitle, ExperimentStatus status,
            int modelCount, long runCount, Instant createdAt, Instant updatedAt
    ) {}

    public record LatestResult(
            Long experimentId, String experimentName, Long runId, String displayName,
            RunStatus status, Double testPassRate, Long durationMs, Instant completedAt
    ) {}

    // ---- computation ----

    @Transactional(readOnly = true)
    public DashboardStats stats() {
        List<Experiment> experiments = experimentRepository.findAll();
        List<ModelRun> runs = runRepository.findAll();

        long totalExperiments = experiments.size();
        long completed = experiments.stream()
                .filter(e -> e.getStatus() == ExperimentStatus.COMPLETED).count();
        long running = experiments.stream()
                .filter(e -> e.getStatus() == ExperimentStatus.RUNNING).count();

        long totalRuns = runs.size();
        long successful = runs.stream()
                .filter(r -> r.getStatus() == RunStatus.COMPLETED).count();
        long failed = runs.stream().filter(r ->
                r.getStatus() == RunStatus.FAILED
                        || r.getStatus() == RunStatus.TIMED_OUT).count();

        // Average pass rate: only runs whose test output was actually parsed.
        List<Double> passRates = new ArrayList<>();
        for (ModelRun run : runs) {
            TestResult test = testResultRepository.findByRunId(run.getId()).orElse(null);
            if (test != null && test.getParserStatus() == TestResult.ParserStatus.PARSED) {
                Double rate = test.passRate();
                if (rate != null) {
                    passRates.add(rate);
                }
            }
        }
        Double averagePassRate = passRates.isEmpty() ? null
                : passRates.stream().mapToDouble(Double::doubleValue).average().orElse(0);

        // Average duration: only runs that actually started and finished.
        List<Long> durations = runs.stream()
                .map(ModelRun::resolveDurationMs)
                .filter(d -> d != null && d > 0)
                .toList();
        Long averageDuration = durations.isEmpty() ? null
                : Math.round(durations.stream().mapToLong(Long::longValue).average()
                        .orElse(0));

        return new DashboardStats(
                totalExperiments,
                completed,
                running,
                totalRuns,
                successful,
                failed,
                averagePassRate,
                passRates.size(),
                averageDuration,
                durations.size(),
                topModels(runs),
                recentExperiments(),
                latestResults(runs));
    }

    private List<ModelFrequency> topModels(List<ModelRun> runs) {
        Map<String, ModelFrequency> counts = new LinkedHashMap<>();
        Map<String, Integer> rawCounts = new LinkedHashMap<>();

        for (ModelRun run : runs) {
            String provider = run.getModelConfiguration().getProvider();
            String model = run.getModelConfiguration().getModelIdentifier();
            String key = provider + "\u0000" + model;
            rawCounts.merge(key, 1, Integer::sum);
            counts.putIfAbsent(key, new ModelFrequency(provider, model,
                    run.getModelConfiguration().getDisplayName(), 0));
        }

        List<ModelFrequency> result = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : rawCounts.entrySet()) {
            ModelFrequency frequency = counts.get(entry.getKey());
            result.add(new ModelFrequency(frequency.provider(), frequency.modelIdentifier(),
                    frequency.displayName(), entry.getValue()));
        }
        result.sort(Comparator.comparingLong(ModelFrequency::runCount).reversed());
        return result.size() > 5 ? result.subList(0, 5) : result;
    }

    private List<RecentExperiment> recentExperiments() {
        List<Experiment> recent = experimentRepository
                .findAll(PageRequest.of(0, 8, org.springframework.data.domain.Sort
                        .by(org.springframework.data.domain.Sort.Direction.DESC, "createdAt")))
                .getContent();

        return recent.stream().map(experiment -> new RecentExperiment(
                experiment.getId(),
                experiment.getName(),
                experiment.getTaskTitle(),
                experiment.getStatus(),
                experiment.getModelConfigurations().size(),
                runRepository.countByExperimentId(experiment.getId()),
                experiment.getCreatedAt(),
                experiment.getUpdatedAt())).toList();
    }

    private List<LatestResult> latestResults(List<ModelRun> runs) {
        return runs.stream()
                .filter(r -> r.getCompletedAt() != null)
                .sorted(Comparator.comparing(ModelRun::getCompletedAt).reversed())
                .limit(8)
                .map(run -> {
                    TestResult test = testResultRepository.findByRunId(run.getId())
                            .orElse(null);
                    Double passRate = test != null
                            && test.getParserStatus() == TestResult.ParserStatus.PARSED
                            ? test.passRate() : null;
                    return new LatestResult(
                            run.getExperiment().getId(),
                            run.getExperiment().getName(),
                            run.getId(),
                            run.getModelConfiguration().getDisplayName(),
                            run.getStatus(),
                            passRate,
                            run.resolveDurationMs(),
                            run.getCompletedAt());
                })
                .toList();
    }
}
