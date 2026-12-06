package com.modeltrial.execution.web;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.springframework.data.domain.Page;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.modeltrial.api.ApiException;
import com.modeltrial.api.ApiResponse;
import com.modeltrial.domain.BenchmarkMetric;
import com.modeltrial.domain.BuildResult;
import com.modeltrial.domain.CodeChange;
import com.modeltrial.domain.LogStreamType;
import com.modeltrial.domain.ModelRun;
import com.modeltrial.domain.RunLog;
import com.modeltrial.domain.RunStatus;
import com.modeltrial.domain.TestResult;
import com.modeltrial.evaluation.DiffAnalyzer;
import com.modeltrial.execution.GitWorktreeService;
import com.modeltrial.execution.RunLogService;
import com.modeltrial.execution.RunService;
import com.modeltrial.repository.BenchmarkMetricRepository;
import com.modeltrial.repository.BuildResultRepository;
import com.modeltrial.repository.CodeChangeRepository;
import com.modeltrial.repository.ModelRunRepository;
import com.modeltrial.repository.TestResultRepository;

/**
 * Run lifecycle, logs and diff endpoints.
 *
 * <p>Log and diff reads are paged and streamed rather than loaded without limit,
 * so a run that produced megabytes of output stays browsable.</p>
 */
@RestController
@RequestMapping("/api")
public class RunController {

    private static final long SSE_TIMEOUT_MS = 30 * 60 * 1000L;

    private final RunService runService;
    private final ModelRunRepository runRepository;
    private final RunLogService logService;
    private final TestResultRepository testResultRepository;
    private final BuildResultRepository buildResultRepository;
    private final CodeChangeRepository codeChangeRepository;
    private final BenchmarkMetricRepository metricRepository;
    private final GitWorktreeService gitWorktreeService;

    public RunController(RunService runService,
                         ModelRunRepository runRepository,
                         RunLogService logService,
                         TestResultRepository testResultRepository,
                         BuildResultRepository buildResultRepository,
                         CodeChangeRepository codeChangeRepository,
                         BenchmarkMetricRepository metricRepository,
                         GitWorktreeService gitWorktreeService) {
        this.runService = runService;
        this.runRepository = runRepository;
        this.logService = logService;
        this.testResultRepository = testResultRepository;
        this.buildResultRepository = buildResultRepository;
        this.codeChangeRepository = codeChangeRepository;
        this.metricRepository = metricRepository;
        this.gitWorktreeService = gitWorktreeService;
    }

    // ---- DTOs ----

    public record RunDetail(
            Long id,
            Long experimentId,
            String experimentName,
            Long modelConfigurationId,
            String provider,
            String modelIdentifier,
            String displayName,
            RunStatus status,
            int attempt,
            String statusDetail,
            String errorMessage,
            String baselineCommit,
            String resultCommit,
            String worktreePath,
            Instant queuedAt,
            Instant startedAt,
            Instant completedAt,
            Long durationMs,
            Integer exitCode,
            boolean cancelRequested,
            TestDetail tests,
            BuildDetail build,
            List<ChangeDetail> changes,
            List<MetricDetail> metrics
    ) {}

    public record TestDetail(
            Integer totalTests, Integer passedTests, Integer failedTests,
            Integer skippedTests, Long durationMs, Integer exitCode,
            TestResult.ParserStatus parserStatus, String parserName,
            boolean rawOutputAvailable, boolean rawOutputTruncated,
            Double passRate
    ) {}

    public record BuildDetail(
            Boolean success, Long durationMs, Integer exitCode, String command,
            Boolean lintSuccess, Long lintDurationMs, Integer lintExitCode,
            Integer lintFindings, boolean outputAvailable
    ) {}

    public record ChangeDetail(
            String filePath, com.modeltrial.domain.ChangeType changeType,
            int additions, int deletions, String category
    ) {}

    public record MetricDetail(
            String metricName, Double metricValue, String availability,
            String evidenceSource, String unavailableReason
    ) {}

    public record LogPage(
            List<LogLine> lines, long total, int page, int size
    ) {}

    public record LogLine(
            Long id, long seq, String stream, String message, Instant timestamp
    ) {}

    public record DiffResponse(
            Long runId, String baselineCommit, String unifiedDiff,
            List<ChangeDetail> changes, boolean available, String reason
    ) {}

    public record ManualCompleteRequest(String notes) {}

    // ---- endpoints ----

    @PostMapping("/experiments/{experimentId}/runs")
    public ResponseEntity<ApiResponse<List<RunDetail>>> launch(
            @PathVariable Long experimentId) {
        List<ModelRun> runs = runService.launch(experimentId);
        return ResponseEntity.ok(ApiResponse.ok(
                runs.stream().map(this::toDetail).toList()));
    }

    @GetMapping("/experiments/{experimentId}/runs")
    public ResponseEntity<ApiResponse<List<RunDetail>>> listForExperiment(
            @PathVariable Long experimentId) {
        List<RunDetail> runs = runRepository.findByExperimentIdOrderByIdAsc(experimentId)
                .stream().map(this::toDetail).toList();
        return ResponseEntity.ok(ApiResponse.ok(runs));
    }

    @GetMapping("/runs/{id}")
    public ResponseEntity<ApiResponse<RunDetail>> get(@PathVariable Long id) {
        return ResponseEntity.ok(ApiResponse.ok(toDetail(runService.require(id))));
    }

    @PostMapping("/runs/{id}/cancel")
    public ResponseEntity<ApiResponse<RunDetail>> cancel(@PathVariable Long id) {
        return ResponseEntity.ok(ApiResponse.ok(toDetail(runService.cancel(id))));
    }

    @PostMapping("/runs/{id}/retry")
    public ResponseEntity<ApiResponse<RunDetail>> retry(@PathVariable Long id) {
        return ResponseEntity.ok(ApiResponse.ok(toDetail(runService.retry(id))));
    }

    @PostMapping("/runs/{id}/complete")
    public ResponseEntity<ApiResponse<RunDetail>> completeManual(
            @PathVariable Long id,
            @RequestBody(required = false) ManualCompleteRequest request) {
        String notes = request == null ? null : request.notes();
        return ResponseEntity.ok(ApiResponse.ok(toDetail(runService.completeManual(id, notes))));
    }

    /**
     * Paged, searchable log read. Page size is clamped so a client cannot request
     * an unbounded payload.
     */
    @GetMapping("/runs/{id}/logs")
    public ResponseEntity<ApiResponse<LogPage>> logs(
            @PathVariable Long id,
            @RequestParam(required = false) LogStreamType stream,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "200") int size) {

        runService.require(id);
        Page<RunLog> result = logService.page(id, stream, search, page,
                Math.min(size, 500));
        List<LogLine> lines = result.getContent().stream()
                .map(l -> new LogLine(l.getId(), l.getSeq(), l.getStreamType().name(),
                        l.getMessage(), l.getTimestamp()))
                .toList();
        return ResponseEntity.ok(ApiResponse.ok(
                new LogPage(lines, result.getTotalElements(), result.getNumber(),
                        result.getSize()),
                ApiResponse.PageMeta.of(result.getNumber(), result.getSize(),
                        result.getTotalElements())));
    }

    /**
     * Live log stream (Server-Sent Events).
     *
     * <p>Replays existing lines first (bounded by {@code sinceSeq}), then pushes
     * new ones until the run is terminal or the client disconnects, so a browser
     * never misses output produced between polls.</p>
     */
    @GetMapping(value = "/runs/{id}/logs/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamLogs(
            @PathVariable Long id,
            @RequestParam(defaultValue = "0") long sinceSeq,
            @RequestParam(required = false) LogStreamType stream,
            @RequestParam(required = false) String search) {

        ModelRun run = runService.require(id);
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);

        // Replay what the client has not seen yet.
        for (RunLog line : logService.after(id, stream, search, sinceSeq, 1000)) {
            send(emitter, line);
        }

        Runnable unsubscribe = logService.subscribe(id, event -> {
            if (stream != null && !stream.name().equals(event.stream())) {
                return;
            }
            if (search != null && !search.isBlank()
                    && !event.message().toLowerCase()
                        .contains(search.toLowerCase())) {
                return;
            }
            try {
                emitter.send(SseEmitter.event()
                        .id(String.valueOf(event.seq()))
                        .name("log")
                        .data(toSsePayload(event)));
            } catch (Exception e) {
                emitter.completeWithError(e);
            }
        });

        emitter.onCompletion(unsubscribe);
        emitter.onTimeout(unsubscribe);
        emitter.onError(e -> unsubscribe.run());

        // Push an initial status frame so the client knows where things stand.
        try {
            emitter.send(SseEmitter.event()
                    .name("status")
                    .data(Map.of("runId", id, "status", run.getStatus().name(),
                            "terminal", run.getStatus().isTerminal())));
        } catch (Exception e) {
            emitter.completeWithError(e);
        }

        if (run.getStatus().isTerminal()) {
            // Nothing more will arrive; close so the client stops retrying.
            emitter.complete();
        }
        return emitter;
    }

    @GetMapping("/runs/{id}/diff")
    public ResponseEntity<ApiResponse<DiffResponse>> diff(@PathVariable Long id) {
        ModelRun run = runService.require(id);
        String baseline = run.getBaselineCommit();

        if (baseline == null) {
            return ResponseEntity.ok(ApiResponse.ok(new DiffResponse(
                    id, null, "", List.of(), false,
                    "This run never reached a baseline commit.")));
        }
        if (run.getWorktreePath() == null) {
            return ResponseEntity.ok(ApiResponse.ok(new DiffResponse(
                    id, baseline, "", loadChanges(id), false,
                    "The worktree for this run has been cleaned up. Diff statistics "
                            + "are available under 'changes'.")));
        }

        java.nio.file.Path worktree = java.nio.file.Path.of(run.getWorktreePath());
        if (!java.nio.file.Files.isDirectory(worktree)) {
            return ResponseEntity.ok(ApiResponse.ok(new DiffResponse(
                    id, baseline, "", loadChanges(id), false,
                    "The worktree for this run no longer exists on disk. "
                            + "Diff statistics are available under 'changes'.")));
        }

        try {
            String diff = gitWorktreeService.unifiedDiff(worktree, baseline);
            List<ChangeDetail> changes = loadChanges(id);
            return ResponseEntity.ok(ApiResponse.ok(new DiffResponse(
                    id, baseline, diff == null ? "" : diff, changes, true, null)));
        } catch (RuntimeException e) {
            return ResponseEntity.ok(ApiResponse.ok(new DiffResponse(
                    id, baseline, "", loadChanges(id), false,
                    "The diff could not be computed for this run.")));
        }
    }

    /** Persisted per-file change stats, available even after the worktree is gone. */
    private List<ChangeDetail> loadChanges(Long id) {
        return codeChangeRepository
                .findByRunIdOrderByFilePathAsc(id).stream()
                .map(this::toChange)
                .toList();
    }

    /** Raw test output, only ever read on demand rather than in list queries. */
    @GetMapping("/runs/{id}/logs/raw-test-output")
    public ResponseEntity<ApiResponse<Map<String, Object>>> rawTestOutput(
            @PathVariable Long id) {
        runService.require(id);
        TestResult result = testResultRepository.findByRunId(id).orElse(null);
        if (result == null || result.getRawOutput() == null) {
            return ResponseEntity.ok(ApiResponse.ok(Map.of(
                    "available", false,
                    "reason", "No raw test output was captured for this run.")));
        }
        return ResponseEntity.ok(ApiResponse.ok(Map.of(
                "available", true,
                "truncated", result.isRawOutputTruncated(),
                "parserStatus", result.getParserStatus().name(),
                "output", result.getRawOutput())));
    }

    // ---- mapping ----

    private RunDetail toDetail(ModelRun run) {
        TestResult test = testResultRepository.findByRunId(run.getId()).orElse(null);
        BuildResult build = buildResultRepository.findByRunId(run.getId()).orElse(null);
        List<ChangeDetail> changes = codeChangeRepository
                .findByRunIdOrderByFilePathAsc(run.getId()).stream()
                .map(this::toChange)
                .toList();
        List<MetricDetail> metrics = metricRepository.findByRunId(run.getId()).stream()
                .map(this::toMetric)
                .toList();

        TestDetail testDetail = test == null ? null : new TestDetail(
                test.getTotalTests(), test.getPassedTests(), test.getFailedTests(),
                test.getSkippedTests(), test.getDurationMs(), test.getExitCode(),
                test.getParserStatus(), test.getParserName(),
                test.getRawOutput() != null, test.isRawOutputTruncated(),
                test.passRate());

        BuildDetail buildDetail = build == null ? null : new BuildDetail(
                build.getSuccess(), build.getDurationMs(), build.getExitCode(),
                build.getCommand(), build.getLintSuccess(), build.getLintDurationMs(),
                build.getLintExitCode(), build.getLintFindings(),
                build.getOutput() != null);

        ModelRun full = run;
        var configuration = run.getModelConfiguration();
        var experiment = run.getExperiment();

        return new RunDetail(
                run.getId(),
                experiment.getId(),
                experiment.getName(),
                configuration.getId(),
                configuration.getProvider(),
                configuration.getModelIdentifier(),
                configuration.getDisplayName(),
                run.getStatus(),
                run.getAttempt(),
                run.getStatusDetail(),
                run.getErrorMessage(),
                run.getBaselineCommit(),
                run.getResultCommit(),
                run.getWorktreePath(),
                run.getQueuedAt(),
                run.getStartedAt(),
                run.getCompletedAt(),
                run.resolveDurationMs(),
                run.getExitCode(),
                run.isCancelRequested(),
                testDetail,
                buildDetail,
                changes,
                metrics
        );
    }

    private ChangeDetail toChange(CodeChange change) {
        return new ChangeDetail(change.getFilePath(), change.getChangeType(),
                change.getAdditions(), change.getDeletions(), change.getCategory());
    }

    private MetricDetail toMetric(BenchmarkMetric metric) {
        return new MetricDetail(metric.getMetricName(), metric.getMetricValue(),
                metric.getAvailability().name(), metric.getEvidenceSource(),
                metric.getUnavailableReason());
    }

    private void send(SseEmitter emitter, RunLog line) {
        try {
            emitter.send(SseEmitter.event()
                    .id(String.valueOf(line.getSeq()))
                    .name("log")
                    .data(new LogLine(line.getId(), line.getSeq(),
                            line.getStreamType().name(), line.getMessage(),
                            line.getTimestamp())));
        } catch (Exception e) {
            emitter.completeWithError(e);
        }
    }

    private LogEventPayload toSsePayload(RunLogService.LogEvent event) {
        return new LogEventPayload(event.runId(), event.seq(), event.stream(),
                event.message(), event.timestamp());
    }

    record LogEventPayload(Long runId, long seq, String stream, String message,
                           Instant timestamp) {}
}
