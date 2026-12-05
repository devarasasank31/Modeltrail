package com.modeltrial.execution;

import java.time.Instant;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.modeltrial.domain.Experiment;
import com.modeltrial.domain.ExperimentStatus;
import com.modeltrial.domain.LogStreamType;
import com.modeltrial.domain.ModelRun;
import com.modeltrial.domain.RunStatus;
import com.modeltrial.repository.ExperimentRepository;
import com.modeltrial.repository.ModelRunRepository;

/**
 * Reconciles run state after a backend restart.
 *
 * <p>Runs that were mid-flight when the process died cannot be resumed safely —
 * their worktree state is unknown and re-running a provider could incur cost.
 * Instead they are moved to a terminal state with an explicit reason and remain
 * retryable, so the system always reaches a consistent, explainable state and no
 * run is left stuck in {@code RUNNING} forever.</p>
 *
 * <p>Runs that were merely {@code QUEUED} and never started are re-dispatched,
 * since nothing has been spent on them yet.</p>
 */
@Component
public class RestartRecovery implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(RestartRecovery.class);

    private static final List<RunStatus> IN_FLIGHT = List.of(
            RunStatus.PREPARING, RunStatus.RUNNING, RunStatus.VALIDATING);

    private final ModelRunRepository runRepository;
    private final ExperimentRepository experimentRepository;
    private final RunLogService logService;
    private final RunScheduler scheduler;
    private final RunOrchestrator orchestrator;

    public RestartRecovery(ModelRunRepository runRepository,
                           ExperimentRepository experimentRepository,
                           RunLogService logService,
                           RunScheduler scheduler,
                           RunOrchestrator orchestrator) {
        this.runRepository = runRepository;
        this.experimentRepository = experimentRepository;
        this.logService = logService;
        this.scheduler = scheduler;
        this.orchestrator = orchestrator;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        recoverInFlightRuns();
        requeuePendingRuns();
    }

    private void recoverInFlightRuns() {
        List<ModelRun> inFlight = runRepository.findByStatusIn(IN_FLIGHT);
        for (ModelRun run : inFlight) {
            log.warn("run {} was {} at shutdown; marking FAILED for retry",
                    run.getId(), run.getStatus());
            run.setStatus(RunStatus.FAILED);
            run.setErrorMessage(
                    "The backend restarted while this run was in progress. Retry it.");
            run.setStatusDetail("Interrupted by restart");
            run.setCompletedAt(Instant.now());
            if (run.getStartedAt() != null) {
                run.setDurationMs(run.getCompletedAt().toEpochMilli()
                        - run.getStartedAt().toEpochMilli());
            }
            runRepository.save(run);
            try {
                logService.append(run, LogStreamType.SYSTEM,
                        "Run was interrupted by a backend restart and is ready to retry.");
            } catch (RuntimeException e) {
                log.debug("could not write recovery log for run {}: {}",
                        run.getId(), e.getMessage());
            }
        }
        if (!inFlight.isEmpty()) {
            log.info("recovered {} interrupted run(s)", inFlight.size());
        }
    }

    private void requeuePendingRuns() {
        List<ModelRun> pending = runRepository.findByStatus(RunStatus.QUEUED);
        for (ModelRun run : pending) {
            Experiment experiment = run.getExperiment();
            if (experiment == null || !experiment.isExecutionConsent()) {
                run.setStatus(RunStatus.CANCELLED);
                run.setErrorMessage("Consent was withdrawn before execution started.");
                run.setCompletedAt(Instant.now());
                runRepository.save(run);
                continue;
            }
            if (!scheduler.isExecuting(run.getId())) {
                log.info("re-dispatching queued run {} after restart", run.getId());
                long timeout = run.getModelConfiguration().getExecutionTimeoutMs() != null
                        ? run.getModelConfiguration().getExecutionTimeoutMs()
                        : experiment.getMaxExecutionTimeMs();
                final long runTimeout = timeout;
                final Long runId = run.getId();
                scheduler.submit(runId, runTimeout, () -> {
                    orchestrator.execute(runId);
                    return null;
                });
            }
        }
        if (!pending.isEmpty()) {
            log.info("re-dispatched {} queued run(s)", pending.size());
        }
    }
}
