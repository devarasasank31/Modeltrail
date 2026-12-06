package com.modeltrial.execution;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.modeltrial.api.ApiException;
import com.modeltrial.config.ExecutionProperties;
import com.modeltrial.domain.BenchmarkMetric;
import com.modeltrial.domain.BuildResult;
import com.modeltrial.domain.ChangeType;
import com.modeltrial.domain.CodeChange;
import com.modeltrial.domain.Experiment;
import com.modeltrial.domain.LogStreamType;
import com.modeltrial.domain.MetricAvailability;
import com.modeltrial.domain.ModelConfiguration;
import com.modeltrial.domain.ModelRun;
import com.modeltrial.domain.RunStatus;
import com.modeltrial.domain.TestResult;
import com.modeltrial.evaluation.DiffAnalyzer;
import com.modeltrial.evaluation.ParsedTestResults;
import com.modeltrial.evaluation.TestOutputParser;
import com.modeltrial.experiment.RepositoryValidator;
import com.modeltrial.provider.ModelProvider;
import com.modeltrial.provider.ProviderException;
import com.modeltrial.provider.ProviderExecutionResult;
import com.modeltrial.provider.ProviderRegistry;
import com.modeltrial.provider.ProviderTask;
import com.modeltrial.repository.BenchmarkMetricRepository;
import com.modeltrial.repository.BuildResultRepository;
import com.modeltrial.repository.CodeChangeRepository;
import com.modeltrial.repository.ExperimentRepository;
import com.modeltrial.repository.ModelRunRepository;
import com.modeltrial.repository.TestResultRepository;

/**
 * Drives a single model run from {@code QUEUED} to a terminal state.
 *
 * <p>The lifecycle is strictly ordered — prepare → run → validate → evaluate —
 * and a run is only reported {@link RunStatus#COMPLETED} after the model process
 * <em>and</em> every configured validation command have finished successfully.
 * Any timeout, cancellation or failure lands in a terminal state with the reason
 * recorded.</p>
 *
 * <p>Every run gets its own worktree created from the shared baseline commit, so
 * no model can observe another's edits.</p>
 */
@Service
public class RunOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(RunOrchestrator.class);

    private final ModelRunRepository runRepository;
    private final ExperimentRepository experimentRepository;
    private final TestResultRepository testResultRepository;
    private final BuildResultRepository buildResultRepository;
    private final CodeChangeRepository codeChangeRepository;
    private final BenchmarkMetricRepository metricRepository;
    private final GitWorktreeService gitWorktreeService;
    private final ProcessExecutor processExecutor;
    private final ValidationExecutor validationExecutor;
    private final TestOutputParser testOutputParser;
    private final ProviderRegistry providerRegistry;
    private final RunLogService logService;
    private final RepositoryValidator repositoryValidator;
    private final ExecutionProperties properties;

    public RunOrchestrator(ModelRunRepository runRepository,
                           ExperimentRepository experimentRepository,
                           TestResultRepository testResultRepository,
                           BuildResultRepository buildResultRepository,
                           CodeChangeRepository codeChangeRepository,
                           BenchmarkMetricRepository metricRepository,
                           GitWorktreeService gitWorktreeService,
                           ProcessExecutor processExecutor,
                           ValidationExecutor validationExecutor,
                           TestOutputParser testOutputParser,
                           ProviderRegistry providerRegistry,
                           RunLogService logService,
                           RepositoryValidator repositoryValidator,
                           ExecutionProperties properties) {
        this.runRepository = runRepository;
        this.experimentRepository = experimentRepository;
        this.testResultRepository = testResultRepository;
        this.buildResultRepository = buildResultRepository;
        this.codeChangeRepository = codeChangeRepository;
        this.metricRepository = metricRepository;
        this.gitWorktreeService = gitWorktreeService;
        this.processExecutor = processExecutor;
        this.validationExecutor = validationExecutor;
        this.testOutputParser = testOutputParser;
        this.providerRegistry = providerRegistry;
        this.logService = logService;
        this.repositoryValidator = repositoryValidator;
        this.properties = properties;
    }

    /**
     * Executes one run to completion on the calling thread.
     *
     * <p>This method never throws: every failure path records a terminal status so
     * a run cannot be left stuck in a non-terminal state.</p>
     */
    public void execute(Long runId) {
        ModelRun run = runRepository.findById(runId).orElse(null);
        if (run == null) {
            log.warn("run {} no longer exists; skipping execution", runId);
            return;
        }
        if (run.getStatus().isTerminal()) {
            log.info("run {} already terminal ({}); skipping", runId, run.getStatus());
            return;
        }

        Experiment experiment = experimentRepository.findById(run.getExperiment().getId())
                .orElse(null);
        if (experiment == null) {
            fail(run, "The experiment for this run no longer exists.");
            return;
        }

        Path worktree = null;
        Path repository = null;
        boolean handOffToOperator = false;
        try {
            // ---- PREPARING -------------------------------------------------
            transition(run, RunStatus.PREPARING, "Preparing isolated worktree");
            repository = Path.of(experiment.getRepositoryPath()).toAbsolutePath().normalize();
            repositoryValidator.validateRepositoryPath(experiment.getRepositoryPath());

            String baseline = run.getBaselineCommit();
            if (baseline == null || baseline.isBlank()) {
                baseline = gitWorktreeService.resolveBaseCommit(
                        repository, experiment.getBaseBranch(), experiment.getBaseCommit());
                run.setBaselineCommit(baseline);
            }
            if (run.getQueuedAt() == null) {
                run.setQueuedAt(Instant.now());
            }
            run.setStartedAt(Instant.now());
            runRepository.save(run);
            logService.append(run, LogStreamType.SYSTEM,
                    "Baseline commit " + abbreviate(baseline));

            worktree = gitWorktreeService.createWorktree(repository, run.getId(), baseline);
            run.setWorktreePath(worktree.toString());
            runRepository.save(run);
            logService.append(run, LogStreamType.SYSTEM,
                    "Worktree ready at " + worktree.getFileName());

            // ---- RUNNING ---------------------------------------------------
            ModelConfiguration configuration = run.getModelConfiguration();
            ProviderExecutionResult result = runProvider(experiment, configuration,
                    run, worktree, baseline);

            if (result.cancelled()) {
                finish(run, worktree, repository, RunStatus.CANCELLED,
                        "Cancelled by user", null, Instant.now());
                return;
            }
            if (result.timedOut()) {
                finish(run, worktree, repository, RunStatus.TIMED_OUT,
                        result.errorMessage(), null, Instant.now());
                return;
            }
            if (result.requiresManualCompletion()) {
                // The engine stops here; validation starts when the operator marks
                // the run complete via POST /api/runs/{id}/complete.
                run.setStatusDetail("Waiting for manual completion");
                run.setWorktreePath(worktree.toString());
                runRepository.save(run);
                logService.append(run, LogStreamType.SYSTEM,
                        "Manual run is waiting. Mark it complete to start validation.");
                // From here the worktree belongs to the operator: they have to
                // edit it, and executeManualValidation reads it back later.
                // Cleaning up below -- as every other exit path does -- deleted
                // the very tree the operator was told to work in, so marking
                // the run complete always failed with "the worktree ... is
                // missing". Hand off instead; executeManualValidation's own
                // finally removes it once the run reaches a terminal state.
                handOffToOperator = true;
                return;
            }
            if (!result.isSuccess()) {
                failDuringRun(run, worktree, repository, result);
                return;
            }

            // Provider returned a patch (text-only providers): apply it here.
            if (result.patch() != null && !result.patch().isBlank()) {
                if (!applyPatch(worktree, result.patch(), run)) {
                    fail(run, worktree, repository,
                            "The provider returned a patch that could not be applied.");
                    return;
                }
            }

            // ---- VALIDATING -------------------------------------------------
            transition(run, RunStatus.VALIDATING, "Running validation commands");
            ValidationExecutor.ValidationOutcome validation = validationExecutor.validate(
                    experiment, worktree, run,
                    (stream, message) -> logService.append(run, toStream(stream), message),
                    run::isCancelRequested);

            if (validation.anyCancelled()) {
                finish(run, worktree, repository, RunStatus.CANCELLED,
                        "Cancelled during validation", null, Instant.now());
                return;
            }
            if (validation.anyTimedOut()) {
                finish(run, worktree, repository, RunStatus.TIMED_OUT,
                        "A validation command exceeded its timeout", null, Instant.now());
                return;
            }

            persistResults(run, validation, repository, worktree);

            boolean testsOk = isTestsSuccessful(validation.test());
            boolean buildOk = validation.build().skipped() || isSuccessful(validation.build());
            boolean lintOk = validation.lint().skipped() || isSuccessful(validation.lint());
            boolean customOk = validation.custom().skipped() || isSuccessful(validation.custom());

            if (testsOk && buildOk && lintOk && customOk) {
                finish(run, worktree, repository, RunStatus.COMPLETED, null, null,
                        Instant.now());
            } else {
                String reason = !testsOk ? "Tests failed"
                        : !buildOk ? "Build failed"
                        : !lintOk ? "Lint failed"
                        : "Custom validation failed";
                finish(run, worktree, repository, RunStatus.FAILED, reason, null,
                        Instant.now());
            }

        } catch (ApiException e) {
            log.warn("run {} rejected: {}", runId, e.getMessage());
            fail(run, e.getMessage());
        } catch (RuntimeException e) {
            log.error("run {} failed unexpectedly", runId, e);
            fail(run, "An unexpected error occurred while executing this run.");
        } finally {
            // A run handed to the operator keeps its worktree and its log
            // listeners: the wait is not terminal, and the live view stays
            // attached until validation finishes.
            if (!handOffToOperator) {
                cleanupQuietly(repository, worktree);
                logService.forget(runId);
            }
        }
    }

    /**
     * Resumes a manual run: the operator has applied the change, so only the
     * validation and evaluation phases remain.
     *
     * <p>Shares the same strict ordering as {@link #execute(Long)} — a manual run
     * is never reported completed until every configured check has finished.</p>
     */
    public void executeManualValidation(Long runId) {
        ModelRun run = runRepository.findById(runId).orElse(null);
        if (run == null || run.getStatus().isTerminal()) {
            return;
        }
        Experiment experiment = experimentRepository.findById(run.getExperiment().getId())
                .orElse(null);
        if (experiment == null) {
            fail(run, "The experiment for this run no longer exists.");
            return;
        }

        Path worktree = run.getWorktreePath() == null ? null : Path.of(run.getWorktreePath());
        Path repository = Path.of(experiment.getRepositoryPath()).toAbsolutePath().normalize();
        try {
            if (worktree == null || !java.nio.file.Files.isDirectory(worktree)) {
                fail(run, "The worktree for this run is missing; retry the run.");
                return;
            }

            transition(run, RunStatus.VALIDATING, "Running validation commands");
            ValidationExecutor.ValidationOutcome validation = validationExecutor.validate(
                    experiment, worktree, run,
                    (stream, message) -> logService.append(run, toStream(stream), message),
                    run::isCancelRequested);

            if (validation.anyCancelled()) {
                finish(run, worktree, repository, RunStatus.CANCELLED,
                        "Cancelled during validation", null, Instant.now());
                return;
            }
            if (validation.anyTimedOut()) {
                finish(run, worktree, repository, RunStatus.TIMED_OUT,
                        "A validation command exceeded its timeout", null, Instant.now());
                return;
            }

            persistResults(run, validation, repository, worktree);

            boolean testsOk = isTestsSuccessful(validation.test());
            boolean buildOk = validation.build().skipped() || isSuccessful(validation.build());
            boolean lintOk = validation.lint().skipped() || isSuccessful(validation.lint());
            boolean customOk = validation.custom().skipped() || isSuccessful(validation.custom());

            if (testsOk && buildOk && lintOk && customOk) {
                finish(run, worktree, repository, RunStatus.COMPLETED, null, null,
                        Instant.now());
            } else {
                String reason = !testsOk ? "Tests failed"
                        : !buildOk ? "Build failed"
                        : !lintOk ? "Lint failed"
                        : "Custom validation failed";
                finish(run, worktree, repository, RunStatus.FAILED, reason, null,
                        Instant.now());
            }
        } catch (ApiException e) {
            fail(run, e.getMessage());
        } catch (RuntimeException e) {
            log.error("manual validation for run {} failed", runId, e);
            fail(run, "An unexpected error occurred while validating this run.");
        } finally {
            cleanupQuietly(repository, worktree);
            logService.forget(runId);
        }
    }

    // ---- provider phase ----------------------------------------------------

    private ProviderExecutionResult runProvider(Experiment experiment,
                                                ModelConfiguration configuration,
                                                ModelRun run, Path worktree,
                                                String baseline) {
        ModelProvider provider = providerRegistry.require(configuration.getProvider());

        long timeout = configuration.getExecutionTimeoutMs() != null
                ? configuration.getExecutionTimeoutMs()
                : Math.min(experiment.getMaxExecutionTimeMs(), properties.defaultTimeoutMs());

        String prompt = buildPrompt(experiment);

        Map<String, String> configurationMap =
                ProviderConfigurationParser.parse(configuration.getConfigurationReference());

        ProviderTask task = new ProviderTask(
                worktree,
                prompt,
                provider.getProviderName(),
                configuration.getModelIdentifier(),
                timeout,
                experiment.getMaxOutputBytes(),
                configurationMap,
                (stream, line) -> logService.append(run,
                        "STDERR".equals(stream) ? LogStreamType.STDERR : LogStreamType.STDOUT,
                        line),
                run::isCancelRequested);

        transition(run, RunStatus.RUNNING, "Executing " + provider.getDisplayName());
        logService.append(run, LogStreamType.SYSTEM,
                "Model " + configuration.getDisplayName() + " starting (timeout "
                        + timeout + " ms)");

        ProviderExecutionResult result;
        try {
            result = provider.executeTask(task);
        } catch (ProviderException e) {
            logService.append(run, LogStreamType.STDERR,
                    "Provider error: " + e.getMessage());
            return ProviderExecutionResult.failure(e.getMessage());
        } catch (RuntimeException e) {
            log.error("provider {} threw", provider.getProviderName(), e);
            return ProviderExecutionResult.failure(
                    "The provider failed unexpectedly (" + e.getClass().getSimpleName() + ").");
        }

        run.setExitCode(result.exitCode());
        runRepository.save(run);

        if (result.inputTokens() != null || result.outputTokens() != null) {
            persistTokenMetrics(run, result);
        }
        return result;
    }

    private static String buildPrompt(Experiment experiment) {
        StringBuilder builder = new StringBuilder();
        builder.append("Task: ").append(experiment.getTaskTitle()).append("\n\n");
        builder.append(experiment.getTaskDescription().trim()).append("\n\n");
        builder.append("Work only inside the current directory. Do not push or commit "
                + "to any remote.");
        return builder.toString();
    }

    private boolean applyPatch(Path worktree, String patch, ModelRun run) {
        try {
            Path patchFile = worktree.resolve(".modeltrial-patch.diff");
            java.nio.file.Files.writeString(patchFile, patch);
            ProcessExecutor.ProcessOutcome outcome = processExecutor.run(
                    List.of("git", "apply", "--whitespace=nowarn", patchFile.toString()),
                    worktree,
                    30_000,
                    262_144,
                    List.of(),
                    (stream, line) -> logService.append(run,
                            "STDERR".equals(stream) ? LogStreamType.STDERR
                                    : LogStreamType.STDOUT,
                            line),
                    () -> false);
            java.nio.file.Files.deleteIfExists(patchFile);
            boolean ok = outcome.exitCode() != null && outcome.exitCode() == 0;
            logService.append(run, LogStreamType.SYSTEM,
                    ok ? "Applied the provider patch."
                            : "The provider patch could not be applied.");
            return ok;
        } catch (Exception e) {
            log.debug("patch application failed: {}", e.getMessage());
            return false;
        }
    }

    // ---- persistence -------------------------------------------------------

    private void persistResults(ModelRun run,
                                ValidationExecutor.ValidationOutcome validation,
                                Path repository, Path worktree) {

        // Tests
        TestResult testResult = testResultRepository.findByRunId(run.getId())
                .orElseGet(() -> {
                    TestResult created = new TestResult();
                    created.setRun(run);
                    return created;
                });
        boolean testConfigured = validation.test().command() != null;
        boolean testRan = testConfigured && !validation.test().skipped();
        ParsedTestResults parsed = testOutputParser.parse(
                validation.test().output(),
                validation.test().exitCode(),
                testConfigured,
                testRan);
        testResult.setTotalTests(parsed.totalTests());
        testResult.setPassedTests(parsed.passedTests());
        testResult.setFailedTests(parsed.failedTests());
        testResult.setSkippedTests(parsed.skippedTests());
        testResult.setDurationMs(validation.test().durationMs() > 0
                ? validation.test().durationMs() : null);
        testResult.setExitCode(validation.test().exitCode());
        testResult.setParserStatus(toParserStatus(parsed.status()));
        testResult.setParserName(parsed.parserName());
        if (parsed.status() == ParsedTestResults.Status.UNPARSED) {
            String raw = validation.test().output();
            testResult.setRawOutput(truncate(raw, 20_000));
            testResult.setRawOutputTruncated(raw != null && raw.length() > 20_000);
        }
        testResultRepository.save(testResult);

        // Build / lint
        BuildResult buildResult = buildResultRepository.findByRunId(run.getId())
                .orElseGet(() -> {
                    BuildResult created = new BuildResult();
                    created.setRun(run);
                    return created;
                });
        if (validation.build().skipped()) {
            buildResult.setSuccess(null);
        } else {
            buildResult.setSuccess(isSuccessful(validation.build()));
            buildResult.setExitCode(validation.build().exitCode());
            buildResult.setDurationMs(validation.build().durationMs());
            buildResult.setCommand(validation.build().command());
            buildResult.setOutput(truncate(validation.build().output(), 20_000));
            buildResult.setOutputTruncated(validation.build().outputTruncated());
        }
        if (!validation.lint().skipped()) {
            buildResult.setLintSuccess(isSuccessful(validation.lint()));
            buildResult.setLintExitCode(validation.lint().exitCode());
            buildResult.setLintDurationMs(validation.lint().durationMs());
            buildResult.setLintOutput(truncate(validation.lint().output(), 20_000));
            buildResult.setLintFindings(countLintFindings(validation.lint().output()));
        }
        buildResultRepository.save(buildResult);

        // Code changes
        collectCodeChanges(run, repository, worktree);

        // Benchmark metrics
        persistBenchmarkMetrics(run, testResult, buildResult, validation);
    }

    private void collectCodeChanges(ModelRun run, Path repository, Path worktree) {
        try {
            String baseline = run.getBaselineCommit();
            List<GitWorktreeService.NumStat> stats =
                    gitWorktreeService.diffStats(worktree, baseline);
            String status = gitStatus(worktree);
            List<DiffAnalyzer.FileChange> changes = DiffAnalyzer.toFileChanges(stats, status);

            codeChangeRepository.deleteByRunId(run.getId());
            for (DiffAnalyzer.FileChange change : changes) {
                CodeChange entity = new CodeChange();
                entity.setRun(run);
                entity.setFilePath(change.path());
                entity.setChangeType(change.changeType());
                entity.setAdditions(change.additions());
                entity.setDeletions(change.deletions());
                entity.setCategory(change.category());
                codeChangeRepository.save(entity);
            }
            logService.append(run, LogStreamType.SYSTEM,
                    "Collected changes: " + changes.size() + " file(s)");

            String resultCommit = gitWorktreeService.commitWorktreeState(worktree,
                    "ModelTrial result for run " + run.getId());
            if (resultCommit != null) {
                run.setResultCommit(resultCommit);
                runRepository.save(run);
            }
        } catch (RuntimeException e) {
            log.warn("could not collect code changes for run {}: {}",
                    run.getId(), e.getMessage());
        }
    }

    private void persistBenchmarkMetrics(ModelRun run, TestResult testResult,
                                         BuildResult buildResult,
                                         ValidationExecutor.ValidationOutcome validation) {
        metricRepository.deleteByRunId(run.getId());

        long insertions = codeChangeRepository.sumAdditions(run.getId());
        long deletions = codeChangeRepository.sumDeletions(run.getId());
        long files = codeChangeRepository.countByRunId(run.getId());

        metricRepository.save(BenchmarkMetric.available(run, "files_changed",
                files, "git diff --numstat"));
        metricRepository.save(BenchmarkMetric.available(run, "insertions",
                insertions, "git diff --numstat"));
        metricRepository.save(BenchmarkMetric.available(run, "deletions",
                deletions, "git diff --numstat"));
        metricRepository.save(BenchmarkMetric.available(run, "diff_size",
                insertions + deletions, "git diff --numstat"));

        if (testResult.getParserStatus() == TestResult.ParserStatus.PARSED
                && testResult.passRate() != null) {
            metricRepository.save(BenchmarkMetric.available(run, "test_pass_rate",
                    testResult.passRate(), "test parser: " + testResult.getParserName()));
            metricRepository.save(BenchmarkMetric.available(run, "total_tests",
                    testResult.getTotalTests(), "test parser: " + testResult.getParserName()));
        } else {
            String reason = switch (testResult.getParserStatus()) {
                case NOT_CONFIGURED -> "No test command was configured.";
                case NOT_RUN -> "The test command did not run.";
                default -> "Test output could not be parsed; raw output is preserved.";
            };
            metricRepository.save(BenchmarkMetric.unavailable(run, "test_pass_rate", reason));
        }

        if (validation.build().skipped()) {
            metricRepository.save(newMetricNotApplicable(run, "build_success",
                    "No build command was configured."));
        } else {
            metricRepository.save(BenchmarkMetric.available(run, "build_success",
                    isSuccessful(validation.build()) ? 1 : 0, "build command exit code"));
        }

        if (validation.lint().skipped()) {
            metricRepository.save(newMetricNotApplicable(run, "lint_findings",
                    "No lint command was configured."));
        } else if (validation.lint().output() == null) {
            metricRepository.save(BenchmarkMetric.unavailable(run, "lint_findings",
                    "Lint output was empty."));
        } else {
            int findings = countLintFindings(validation.lint().output());
            metricRepository.save(BenchmarkMetric.available(run, "lint_findings",
                    findings, "lint output parse"));
        }

        // Token metrics were persisted at execution time when reported; record an
        // explicit unavailable marker otherwise so the UI can say "Not available".
        if (!metricRepository.findByRunId(run.getId()).stream()
                .anyMatch(m -> m.getMetricName().equals("input_tokens"))) {
            metricRepository.save(BenchmarkMetric.unavailable(run, "input_tokens",
                    "The provider did not report token usage."));
            metricRepository.save(BenchmarkMetric.unavailable(run, "output_tokens",
                    "The provider did not report token usage."));
            metricRepository.save(BenchmarkMetric.unavailable(run, "estimated_cost_usd",
                    "The provider did not report a cost."));
        }
    }

    private static BenchmarkMetric newMetricNotApplicable(ModelRun run, String name, String reason) {
        BenchmarkMetric metric = new BenchmarkMetric();
        metric.setRun(run);
        metric.setMetricName(name);
        metric.setAvailability(MetricAvailability.NOT_APPLICABLE);
        metric.setUnavailableReason(reason);
        return metric;
    }

    private void persistTokenMetrics(ModelRun run, ProviderExecutionResult result) {
        if (result.inputTokens() != null) {
            metricRepository.save(BenchmarkMetric.available(run, "input_tokens",
                    result.inputTokens(), "provider usage report"));
        }
        if (result.outputTokens() != null) {
            metricRepository.save(BenchmarkMetric.available(run, "output_tokens",
                    result.outputTokens(), "provider usage report"));
        }
        if (result.estimatedCostUsd() != null) {
            metricRepository.save(BenchmarkMetric.available(run, "estimated_cost_usd",
                    result.estimatedCostUsd(), "provider cost report"));
        }
    }

    // ---- terminal transitions ---------------------------------------------

    private void fail(ModelRun run, String message) {
        finish(run, null, null, RunStatus.FAILED, message, null, Instant.now());
    }

    private void fail(ModelRun run, Path worktree, Path repository, String message) {
        finish(run, worktree, repository, RunStatus.FAILED, message, null, Instant.now());
    }

    private void failDuringRun(ModelRun run, Path worktree, Path repository,
                               ProviderExecutionResult result) {
        finish(run, worktree, repository, RunStatus.FAILED, result.errorMessage(),
                null, Instant.now());
    }

    /**
     * Writes the terminal state, timestamps and duration, then updates the
     * parent experiment's aggregate status.
     */
    @Transactional
    protected void finish(ModelRun run, Path worktree, Path repository,
                          RunStatus status, String reason, String detail,
                          Instant completedAt) {
        run.setStatus(status);
        run.setCompletedAt(completedAt);
        if (run.getStartedAt() != null) {
            run.setDurationMs(completedAt.toEpochMilli() - run.getStartedAt().toEpochMilli());
        }
        if (reason != null) {
            run.setErrorMessage(reason);
        }
        if (detail != null) {
            run.setStatusDetail(detail);
        }
        runRepository.save(run);

        logService.append(run, LogStreamType.SYSTEM,
                "Run " + status + (reason == null ? "" : ": " + reason));

        updateExperimentStatus(run.getExperiment().getId());
    }

    private void transition(ModelRun run, RunStatus status, String detail) {
        run.setStatus(status);
        run.setStatusDetail(detail);
        runRepository.save(run);
        logService.append(run, LogStreamType.SYSTEM, detail);
    }

    private void updateExperimentStatus(Long experimentId) {
        Experiment experiment = experimentRepository.findById(experimentId).orElse(null);
        if (experiment == null) {
            return;
        }
        List<ModelRun> runs = runRepository.findByExperimentIdOrderByIdAsc(experimentId);
        if (runs.isEmpty() || runs.stream().anyMatch(r -> !r.getStatus().isTerminal())) {
            if (experiment.getStatus() != com.modeltrial.domain.ExperimentStatus.RUNNING) {
                experiment.setStatus(com.modeltrial.domain.ExperimentStatus.RUNNING);
                experimentRepository.save(experiment);
            }
            return;
        }
        boolean anyFailed = runs.stream().anyMatch(r ->
                r.getStatus() == RunStatus.FAILED || r.getStatus() == RunStatus.TIMED_OUT);
        experiment.setStatus(anyFailed
                ? com.modeltrial.domain.ExperimentStatus.FAILED
                : com.modeltrial.domain.ExperimentStatus.COMPLETED);
        experimentRepository.save(experiment);
    }

    private void cleanupQuietly(Path repository, Path worktree) {
        if (repository == null || worktree == null) {
            return;
        }
        if (!properties.cleanupWorktrees()) {
            return;
        }
        try {
            gitWorktreeService.removeWorktree(repository, worktree);
        } catch (RuntimeException e) {
            log.debug("worktree cleanup failed: {}", e.getMessage());
        }
    }

    // ---- helpers -----------------------------------------------------------

    private static boolean isSuccessful(ValidationExecutor.CommandOutcome outcome) {
        return !outcome.skipped() && !outcome.timedOut() && !outcome.cancelled()
                && outcome.exitCode() != null && outcome.exitCode() == 0;
    }

    private static boolean isTestsSuccessful(ValidationExecutor.CommandOutcome outcome) {
        if (outcome.skipped()) {
            return true;
        }
        return isSuccessful(outcome);
    }

    private static TestResult.ParserStatus toParserStatus(ParsedTestResults.Status status) {
        return switch (status) {
            case PARSED -> TestResult.ParserStatus.PARSED;
            case NOT_CONFIGURED -> TestResult.ParserStatus.NOT_CONFIGURED;
            case NOT_RUN -> TestResult.ParserStatus.NOT_RUN;
            default -> TestResult.ParserStatus.UNPARSED;
        };
    }

    private static LogStreamType toStream(String stream) {
        try {
            return LogStreamType.valueOf(stream);
        } catch (RuntimeException e) {
            return LogStreamType.VALIDATION_OUT;
        }
    }

    private static String gitStatus(Path worktree) {
        try {
            ProcessBuilder builder = new ProcessBuilder("git", "status", "--porcelain");
            builder.directory(worktree.toFile());
            builder.redirectErrorStream(true);
            Process process = builder.start();
            String output = new String(process.getInputStream().readAllBytes(),
                    java.nio.charset.StandardCharsets.UTF_8);
            process.waitFor(30, java.util.concurrent.TimeUnit.SECONDS);
            return output;
        } catch (Exception e) {
            return "";
        }
    }

    /** Counts lint findings from common linter summary lines; 0 when unclear. */
    static int countLintFindings(String output) {
        if (output == null || output.isBlank()) {
            return 0;
        }
        int findings = 0;
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("(?i)(\\d+)\\s+(?:problems?|errors?|warnings?|issues?)\\b")
                .matcher(output);
        int max = 0;
        while (matcher.find()) {
            try {
                max = Math.max(max, Integer.parseInt(matcher.group(1)));
            } catch (NumberFormatException ignored) {
                // ignore
            }
        }
        if (max > 0) {
            return max;
        }
        // Fall back to counting per-line markers used by eslint-style output.
        for (String line : output.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("error ") || trimmed.startsWith("warning ")
                    || trimmed.contains("  error  ") || trimmed.contains("  warning  ")) {
                findings++;
            }
        }
        return findings;
    }

    private static String truncate(String value, int max) {
        if (value == null) return null;
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static String abbreviate(String commit) {
        return commit != null && commit.length() > 12
                ? commit.substring(0, 12) : commit;
    }
}
