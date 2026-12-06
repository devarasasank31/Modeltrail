package com.modeltrial.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.modeltrial.domain.Experiment;
import com.modeltrial.domain.ExperimentStatus;
import com.modeltrial.domain.ModelConfiguration;
import com.modeltrial.domain.ModelRun;
import com.modeltrial.domain.RunStatus;
import com.modeltrial.experiment.RepositoryValidator;
import com.modeltrial.repository.ExperimentRepository;
import com.modeltrial.repository.ModelRunRepository;
import com.modeltrial.repository.TestResultRepository;

/**
 * Verifies that runs reach the scheduler only after the transaction that
 * created them has committed.
 *
 * <p>The regression this pins down: launching used to submit to the scheduler
 * from inside the transaction, so the orchestrator's own connection raced the
 * commit, found no run, and both runs of the first end-to-end experiment sat
 * in {@code QUEUED} forever while every other test stayed green. The tests
 * simulate the commit boundary by driving the registered synchronizations'
 * {@code afterCommit} directly — the same hook Spring invokes when the
 * transaction commits — and assert nothing was submitted before it.</p>
 */
@ExtendWith(MockitoExtension.class)
class RunServiceTest {

    @Mock
    ExperimentRepository experimentRepository;

    @Mock
    ModelRunRepository runRepository;

    @Mock
    TestResultRepository testResultRepository;

    @Mock
    GitWorktreeService gitWorktreeService;

    @Mock
    RunScheduler scheduler;

    @Mock
    RunOrchestrator orchestrator;

    @Mock
    RunLogService logService;

    @Mock
    RepositoryValidator repositoryValidator;

    private RunService service;

    private Experiment experiment;

    @BeforeEach
    void setUp() {
        service = new RunService(experimentRepository, runRepository,
                testResultRepository, gitWorktreeService, scheduler,
                orchestrator, logService, repositoryValidator);

        ModelConfiguration configuration = new ModelConfiguration();
        configuration.setId(10L);
        configuration.setProvider("manual");
        configuration.setModelIdentifier("human-baseline");
        configuration.setDisplayName("Human");

        experiment = new Experiment();
        experiment.setId(1L);
        experiment.setName("Launch race");
        experiment.setStatus(ExperimentStatus.DRAFT);
        experiment.setExecutionConsent(true);
        experiment.setRepositoryPath("/repos/sample");
        experiment.setBaseBranch("HEAD");
        experiment.setMaxExecutionTimeMs(900_000L);
        experiment.setModelConfigurations(List.of(configuration));

        when(experimentRepository.findById(1L))
                .thenReturn(Optional.of(experiment));
        when(repositoryValidator.validateRepositoryPath("/repos/sample"))
                .thenReturn(Path.of("/repos/sample"));
        when(gitWorktreeService.resolveBaseCommit(
                Path.of("/repos/sample"), "HEAD", null))
                .thenReturn("abcdef1234567890abcdef1234567890abcdef12");
        when(runRepository.findByExperimentIdOrderByIdAsc(1L))
                .thenReturn(List.of());
        when(runRepository.findAll()).thenReturn(List.of());
        when(runRepository.save(any(ModelRun.class))).thenAnswer(invocation -> {
            ModelRun run = invocation.getArgument(0);
            if (run.getId() == null) {
                run.setId(42L);
            }
            return run;
        });
        when(scheduler.submit(anyLong(), anyLong(), any())).thenReturn(true);
    }

    @AfterEach
    void tearDown() {
        // A failed assertion must not leak synchronization state into the next
        // test on this thread.
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    /** Mimics the commit boundary: run every registered hook, as Spring does. */
    private static void commitTransaction() {
        for (TransactionSynchronization synchronization
                : TransactionSynchronizationManager.getSynchronizations()) {
            synchronization.afterCommit();
        }
        TransactionSynchronizationManager.clearSynchronization();
    }

    @Test
    @DisplayName("a launch does not reach the scheduler before the commit")
    void launchSubmitsOnlyAfterCommit() {
        TransactionSynchronizationManager.initSynchronization();

        List<ModelRun> runs = service.launch(1L);

        // The run row exists only inside this transaction; an eager submit
        // would let the orchestrator's own connection miss it entirely.
        verify(scheduler, never()).submit(anyLong(), anyLong(), any());

        commitTransaction();

        verify(scheduler).submit(eq(42L), eq(900_000L), any());
        assertThat(runs).hasSize(1);
        assertThat(runs.get(0).getStatus()).isEqualTo(RunStatus.QUEUED);
        assertThat(runs.get(0).getBaselineCommit())
                .isEqualTo("abcdef1234567890abcdef1234567890abcdef12");
    }

    @Test
    @DisplayName("without a transaction the submission still happens")
    void launchSubmitsImmediatelyWithoutATransaction() {
        service.launch(1L);

        verify(scheduler).submit(eq(42L), eq(900_000L), any());
    }

    @Test
    @DisplayName("a scheduler that refuses the run fails it after the commit")
    void rejectedSubmissionFailsTheRun() {
        when(scheduler.submit(anyLong(), anyLong(), any())).thenReturn(false);
        ModelRun persisted = new ModelRun();
        persisted.setId(42L);
        when(runRepository.findById(42L)).thenReturn(Optional.of(persisted));

        TransactionSynchronizationManager.initSynchronization();
        service.launch(1L);
        commitTransaction();

        verify(scheduler).submit(eq(42L), anyLong(), any());
        assertThat(persisted.getStatus()).isEqualTo(RunStatus.FAILED);
        assertThat(persisted.getErrorMessage()).contains("shutting down");
        assertThat(persisted.getCompletedAt()).isNotNull();
        verify(runRepository).save(persisted);
    }
}
