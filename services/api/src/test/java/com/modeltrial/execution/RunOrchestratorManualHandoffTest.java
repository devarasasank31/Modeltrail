package com.modeltrial.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.modeltrial.config.ExecutionProperties;
import com.modeltrial.domain.Experiment;
import com.modeltrial.domain.ExperimentStatus;
import com.modeltrial.domain.ModelConfiguration;
import com.modeltrial.domain.ModelRun;
import com.modeltrial.domain.RunStatus;
import com.modeltrial.evaluation.TestOutputParser;
import com.modeltrial.experiment.RepositoryValidator;
import com.modeltrial.provider.ModelProvider;
import com.modeltrial.provider.ProviderExecutionResult;
import com.modeltrial.provider.ProviderRegistry;
import com.modeltrial.repository.BenchmarkMetricRepository;
import com.modeltrial.repository.BuildResultRepository;
import com.modeltrial.repository.CodeChangeRepository;
import com.modeltrial.repository.ExperimentRepository;
import com.modeltrial.repository.ModelRunRepository;
import com.modeltrial.repository.TestResultRepository;

/**
 * Pins the manual-run hand-off: while a human-in-the-loop run waits for the
 * operator, its worktree and log listeners must survive.
 *
 * <p>The regression: {@code execute()} cleaned up the worktree in its
 * {@code finally} on <em>every</em> path, including the one that returns to
 * wait for the operator — so the tree the operator was told to edit was
 * deleted seconds after "Worktree: /work/run-1" appeared in the log, and
 * marking the run complete always failed with "the worktree ... is missing".
 * The first end-to-end manual experiment hit exactly that.</p>
 */
@ExtendWith(MockitoExtension.class)
class RunOrchestratorManualHandoffTest {

    private static final String BASELINE = "abcdef1234567890abcdef1234567890abcdef12";

    @TempDir
    Path repositoryDir;

    @Mock
    ModelRunRepository runRepository;

    @Mock
    ExperimentRepository experimentRepository;

    @Mock
    TestResultRepository testResultRepository;

    @Mock
    BuildResultRepository buildResultRepository;

    @Mock
    CodeChangeRepository codeChangeRepository;

    @Mock
    BenchmarkMetricRepository metricRepository;

    @Mock
    GitWorktreeService gitWorktreeService;

    @Mock
    ProcessExecutor processExecutor;

    @Mock
    ValidationExecutor validationExecutor;

    @Mock
    TestOutputParser testOutputParser;

    @Mock
    ProviderRegistry providerRegistry;

    @Mock
    RunLogService logService;

    @Mock
    RepositoryValidator repositoryValidator;

    @Mock
    ModelProvider provider;

    private RunOrchestrator orchestrator;

    private Experiment experiment;

    private ModelRun run;

    private Path worktree;

    @BeforeEach
    void setUp() throws Exception {
        // Real record so cleanupWorktrees() == true: the test must fail if the
        // hand-off path reaches the cleanup code at all.
        ExecutionProperties properties = new ExecutionProperties(
                "/work", List.of(), 2, 300_000L, 60_000L, 1_000_000L,
                20_000, true, true);

        orchestrator = new RunOrchestrator(runRepository, experimentRepository,
                testResultRepository, buildResultRepository, codeChangeRepository,
                metricRepository, gitWorktreeService, processExecutor,
                validationExecutor, testOutputParser, providerRegistry, logService,
                repositoryValidator, properties);

        experiment = new Experiment();
        experiment.setId(1L);
        experiment.setName("Manual hand-off");
        experiment.setStatus(ExperimentStatus.RUNNING);
        experiment.setTaskTitle("Fix the seeded bug");
        experiment.setTaskDescription("Fix add() without changing the tests.");
        experiment.setRepositoryPath("/repos/sample");
        experiment.setExecutionConsent(true);

        ModelConfiguration configuration = new ModelConfiguration();
        configuration.setId(10L);
        configuration.setProvider("manual");
        configuration.setModelIdentifier("human-baseline");
        configuration.setDisplayName("Human");

        run = new ModelRun();
        run.setId(1L);
        run.setExperiment(experiment);
        run.setModelConfiguration(configuration);
        run.setStatus(RunStatus.QUEUED);
        run.setAttempt(1);
        run.setBaselineCommit(BASELINE);
        run.setQueuedAt(Instant.now());

        worktree = Files.createDirectory(repositoryDir.resolve("run-1"));

        when(runRepository.findById(1L)).thenReturn(Optional.of(run));
        when(experimentRepository.findById(1L)).thenReturn(Optional.of(experiment));
        when(repositoryValidator.validateRepositoryPath("/repos/sample"))
                .thenReturn(repositoryDir);
        when(gitWorktreeService.createWorktree(any(Path.class), anyLong(), anyString()))
                .thenReturn(worktree);
        when(providerRegistry.require("manual")).thenReturn(provider);
        when(provider.getProviderName()).thenReturn("manual");
        when(provider.getDisplayName()).thenReturn("Manual");
        when(provider.executeTask(any()))
                .thenReturn(new ProviderExecutionResult(null, false, false,
                        "Manual run prepared.", "", null, null, null, null, true));
    }

    @Test
    @DisplayName("a run waiting for its operator keeps the worktree and listeners")
    void manualWaitHandsOffInsteadOfCleaningUp() throws Exception {
        orchestrator.execute(1L);

        // The regression itself: the worktree must still be on disk — it is
        // the operator's workspace and executeManualValidation's input.
        assertThat(worktree).isDirectory();
        verify(gitWorktreeService, never()).removeWorktree(any(), any());
        // The wait is not terminal: dropping SSE listeners here would cut the
        // live view off for the whole manual phase.
        verify(logService, never()).forget(1L);

        assertThat(run.getStatus()).isEqualTo(RunStatus.RUNNING);
        assertThat(run.getStatusDetail()).isEqualTo("Waiting for manual completion");
        assertThat(run.getWorktreePath()).isEqualTo(worktree.toString());
        // Validation must not have started: the operator has not finished.
        verify(validationExecutor, never())
                .validate(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("a run that reaches a terminal state still cleans up")
    void terminalRunStillCleansUp() throws Exception {
        when(provider.executeTask(any()))
                .thenReturn(ProviderExecutionResult.failure("provider exploded"));
        when(runRepository.findByExperimentIdOrderByIdAsc(1L)).thenReturn(List.of(run));

        orchestrator.execute(1L);

        assertThat(run.getStatus()).isEqualTo(RunStatus.FAILED);
        assertThat(run.getErrorMessage()).isEqualTo("provider exploded");
        // The hand-off flag must not disable cleanup for ordinary paths.
        verify(gitWorktreeService).removeWorktree(any(Path.class), any(Path.class));
        verify(logService).forget(1L);
    }
}
