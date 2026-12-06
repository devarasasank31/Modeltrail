package com.modeltrial.execution;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.modeltrial.api.ApiException;
import com.modeltrial.domain.Experiment;
import com.modeltrial.domain.ExperimentStatus;
import com.modeltrial.domain.LogStreamType;
import com.modeltrial.domain.ModelConfiguration;
import com.modeltrial.domain.ModelRun;
import com.modeltrial.domain.RunStatus;
import com.modeltrial.experiment.RepositoryValidator;
import com.modeltrial.repository.ExperimentRepository;
import com.modeltrial.repository.ModelRunRepository;
import com.modeltrial.repository.TestResultRepository;

/**
 * Launching, cancelling and retrying runs.
 *
 * <p>Launching resolves the baseline commit <em>once</em> and stamps it on every
 * run, which is what guarantees all models start from an identical revision even
 * if the branch moves afterwards.</p>
 */
@Service
public class RunService {

    private static final Logger log = LoggerFactory.getLogger(RunService.class);

    private static final List<RunStatus> NON_TERMINAL = List.of(
            RunStatus.PENDING, RunStatus.QUEUED, RunStatus.PREPARING,
            RunStatus.RUNNING, RunStatus.VALIDATING);

    private final ExperimentRepository experimentRepository;
    private final ModelRunRepository runRepository;
    private final TestResultRepository testResultRepository;
    private final GitWorktreeService gitWorktreeService;
    private final RunScheduler scheduler;
    private final RunOrchestrator orchestrator;
    private final RunLogService logService;
    private final RepositoryValidator repositoryValidator;

    public RunService(ExperimentRepository experimentRepository,
                      ModelRunRepository runRepository,
                      TestResultRepository testResultRepository,
                      GitWorktreeService gitWorktreeService,
                      RunScheduler scheduler,
                      RunOrchestrator orchestrator,
                      RunLogService logService,
                      RepositoryValidator repositoryValidator) {
        this.experimentRepository = experimentRepository;
        this.runRepository = runRepository;
        this.testResultRepository = testResultRepository;
        this.gitWorktreeService = gitWorktreeService;
        this.scheduler = scheduler;
        this.orchestrator = orchestrator;
        this.logService = logService;
        this.repositoryValidator = repositoryValidator;
    }

    /**
     * Creates one run per model configuration and queues them for execution.
     *
     * @return the created runs, in configuration order
     */
    @Transactional
    public List<ModelRun> launch(Long experimentId) {
        Experiment experiment = experimentRepository.findById(experimentId)
                .orElseThrow(() -> ApiException.notFound(
                        "Experiment " + experimentId + " does not exist."));

        if (experiment.getStatus() == ExperimentStatus.RUNNING) {
            throw ApiException.conflict(
                    "This experiment is already running. Wait for it to finish or cancel it.");
        }
        if (experiment.getModelConfigurations().isEmpty()) {
            throw ApiException.badRequest(
                    "Add at least one model configuration before launching.");
        }
        if (!experiment.isExecutionConsent()) {
            throw ApiException.forbidden(
                    "Explicit consent is required before repository code can be executed. "
                            + "Enable 'I understand this executes local code' and save the "
                            + "experiment first.");
        }

        // Validate the repository and resolve the shared baseline up front so a
        // bad path fails before any run is queued.
        java.nio.file.Path repository =
                repositoryValidator.validateRepositoryPath(experiment.getRepositoryPath());
        String baseline = gitWorktreeService.resolveBaseCommit(
                repository, experiment.getBaseBranch(), experiment.getBaseCommit());
        experiment.setBaseCommit(baseline);
        experiment.setStatus(ExperimentStatus.RUNNING);
        experimentRepository.save(experiment);

        // A relaunch supersedes stale non-terminal runs defensively.
        for (ModelRun stale : runRepository.findByExperimentIdOrderByIdAsc(experimentId)) {
            if (stale.getStatus().isTerminal()) {
                continue;
            }
            stale.setStatus(RunStatus.CANCELLED);
            stale.setErrorMessage("Superseded by a relaunch");
            stale.setCompletedAt(Instant.now());
            runRepository.save(stale);
        }

        List<ModelRun> created = new ArrayList<>();
        for (ModelConfiguration configuration : experiment.getModelConfigurations()) {
            ModelRun run = new ModelRun();
            run.setExperiment(experiment);
            run.setModelConfiguration(configuration);
            run.setStatus(RunStatus.QUEUED);
            run.setBaselineCommit(baseline);
            run.setQueuedAt(Instant.now());
            run.setAttempt(nextAttempt(configuration.getId()));
            final ModelRun queued = runRepository.save(run);
            created.add(queued);

            logService.append(queued, LogStreamType.SYSTEM,
                    "Queued " + configuration.getDisplayName()
                            + " at baseline " + baseline.substring(0, Math.min(12, baseline.length())));

            long timeout = configuration.getExecutionTimeoutMs() != null
                    ? configuration.getExecutionTimeoutMs()
                    : experiment.getMaxExecutionTimeMs();
            final long runTimeout = timeout;
            submitAfterCommit(queued.getId(), runTimeout,
                    () -> orchestrator.execute(queued.getId()));
        }
        return created;
    }

    /**
     * Requests cancellation. Queued runs are cancelled immediately; running runs
     * get a cooperative flag plus a hard interrupt.
     */
    @Transactional
    public ModelRun cancel(Long runId) {
        ModelRun run = require(runId);
        if (run.getStatus().isTerminal()) {
            throw ApiException.conflict(
                    "This run has already finished (" + run.getStatus() + ").");
        }
        run.setCancelRequested(true);
        if (run.getStatus() == RunStatus.PENDING || run.getStatus() == RunStatus.QUEUED) {
            run.setStatus(RunStatus.CANCELLED);
            run.setErrorMessage("Cancelled before execution started");
            run.setCompletedAt(Instant.now());
            run.setDurationMs(0L);
        } else {
            run.setStatusDetail("Cancellation requested");
        }
        runRepository.save(run);
        logService.append(run, LogStreamType.SYSTEM, "Cancellation requested.");
        scheduler.cancel(runId);
        return run;
    }

    /**
     * Retries a terminal run as a new attempt with the same configuration.
     *
     * @return the new run
     */
    @Transactional
    public ModelRun retry(Long runId) {
        ModelRun source = require(runId);
        if (!source.getStatus().isTerminal()) {
            throw ApiException.conflict("Only finished runs can be retried.");
        }
        Experiment experiment = source.getExperiment();
        if (!experiment.isExecutionConsent()) {
            throw ApiException.forbidden("Consent is required before executing code.");
        }

        java.nio.file.Path repository =
                repositoryValidator.validateRepositoryPath(experiment.getRepositoryPath());
        String baseline = gitWorktreeService.resolveBaseCommit(
                repository, experiment.getBaseBranch(), experiment.getBaseCommit());

        ModelRun retry = new ModelRun();
        retry.setExperiment(experiment);
        retry.setModelConfiguration(source.getModelConfiguration());
        retry.setStatus(RunStatus.QUEUED);
        retry.setBaselineCommit(baseline);
        retry.setQueuedAt(Instant.now());
        retry.setAttempt(nextAttempt(source.getModelConfiguration().getId()));
        final ModelRun queuedRetry = runRepository.save(retry);

        experiment.setStatus(ExperimentStatus.RUNNING);
        experimentRepository.save(experiment);

        logService.append(queuedRetry, LogStreamType.SYSTEM,
                "Retry of run " + source.getId() + " (attempt " + queuedRetry.getAttempt() + ").");

        long timeout = source.getModelConfiguration().getExecutionTimeoutMs() != null
                ? source.getModelConfiguration().getExecutionTimeoutMs()
                : experiment.getMaxExecutionTimeMs();
        final long retryTimeout = timeout;
        submitAfterCommit(queuedRetry.getId(), retryTimeout,
                () -> orchestrator.execute(queuedRetry.getId()));
        return queuedRetry;
    }

    /**
     * Marks a manual run complete so validation can start.
     *
     * <p>Operator-supplied notes are recorded as log lines; no file content is
     * accepted from the client, because the change is read from the worktree.</p>
     */
    @Transactional
    public ModelRun completeManual(Long runId, String notes) {
        ModelRun run = require(runId);
        if (run.getStatus().isTerminal()) {
            throw ApiException.conflict("This run has already finished.");
        }
        if (run.getStatus() != RunStatus.PREPARING
                && run.getStatus() != RunStatus.RUNNING
                && run.getStatus() != RunStatus.QUEUED) {
            throw ApiException.conflict(
                    "Only a prepared manual run can be marked complete.");
        }
        if (run.getWorktreePath() == null) {
            throw ApiException.conflict("The worktree for this run is not ready yet.");
        }

        logService.append(run, LogStreamType.SYSTEM,
                "Marked complete by the operator."
                        + (notes == null || notes.isBlank() ? "" : " Notes: " + notes.trim()));

        // Hand the run straight to the validation phase.
        run.setStatus(RunStatus.VALIDATING);
        run.setStatusDetail("Manual completion accepted");
        run.setCancelRequested(false);
        runRepository.save(run);

        Experiment experiment = run.getExperiment();
        submitAfterCommit(run.getId(), experiment.getMaxExecutionTimeMs(),
                () -> orchestrator.executeManualValidation(run.getId()));
        return run;
    }

    public ModelRun require(Long runId) {
        return runRepository.findById(runId)
                .orElseThrow(() -> ApiException.notFound(
                        "Run " + runId + " does not exist."));
    }

    /**
     * Hands a run to the execution scheduler once the current transaction has
     * committed.
     *
     * <p>Every caller is a transactional method that has just written the run
     * row (and, for manual completion, the status change authorising the
     * work). The orchestrator reads through its own connection, so an eager
     * submission could reach it before that commit landed: it found no such
     * run, logged "run N no longer exists; skipping execution" and returned,
     * leaving the run QUEUED forever. That is exactly what the first
     * end-to-end experiment hit -- both launched runs stalled with no
     * worktree, while every unit and integration test stayed green because
     * none of them started an execution. Deferring to after commit means the
     * row is always visible before anyone is told to execute it. With no
     * transaction active there is nothing to wait for, so it submits at
     * once.</p>
     */
    private void submitAfterCommit(Long runId, long timeoutMs, Runnable body) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            submitNow(runId, timeoutMs, body);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        submitNow(runId, timeoutMs, body);
                    }
                });
    }

    /** Performs the actual submission and handles a pool that is shutting down. */
    private void submitNow(Long runId, long timeoutMs, Runnable body) {
        boolean accepted = scheduler.submit(runId, timeoutMs, () -> {
            body.run();
            return null;
        });
        if (!accepted) {
            rejectRun(runId);
        }
    }

    /**
     * Marks a run the scheduler refused as failed.
     *
     * <p>Called after commit, so it reads and writes through the repository's
     * own transaction rather than the caller's, which no longer exists.</p>
     */
    private void rejectRun(Long runId) {
        runRepository.findById(runId).ifPresent(run -> {
            run.setStatus(RunStatus.FAILED);
            run.setErrorMessage("The execution scheduler is shutting down.");
            run.setCompletedAt(Instant.now());
            runRepository.save(run);
        });
    }

    private int nextAttempt(Long configurationId) {
        int max = 0;
        // Attempts are unique per configuration; scan its runs to find the next.
        for (ModelRun run : runRepository.findAll()) {
            if (run.getModelConfiguration() != null
                    && configurationId.equals(run.getModelConfiguration().getId())) {
                max = Math.max(max, run.getAttempt());
            }
        }
        return max + 1;
    }
}
