package com.modeltrial.experiment.dto;

import java.time.Instant;
import java.util.List;

import com.modeltrial.domain.ExperimentStatus;
import com.modeltrial.domain.RunStatus;

/**
 * Request payloads for creating and updating an experiment.
 *
 * <p>Validation messages are written to be actionable rather than generic, since
 * the wizard surfaces them inline.</p>
 */
public final class ExperimentDtos {

    private ExperimentDtos() {}

    public record ModelConfigurationRequest(
            String provider,
            String modelIdentifier,
            String displayName,
            Long executionTimeoutMs,
            String configurationReference
    ) {}

    public record ExperimentRequest(
            String name,
            String description,
            String taskTitle,
            String taskDescription,
            String repositoryPath,
            String baseBranch,
            String baseCommit,
            String testCommand,
            String buildCommand,
            String lintCommand,
            String customValidationCommand,
            Long maxExecutionTimeMs,
            Long maxOutputBytes,
            Boolean executionConsent,
            List<ModelConfigurationRequest> modelConfigurations
    ) {}

    public record ModelConfigurationResponse(
            Long id,
            String provider,
            String modelIdentifier,
            String displayName,
            Long executionTimeoutMs,
            String configurationReference
    ) {}

    public record RunSummary(
            Long id,
            Long modelConfigurationId,
            String displayName,
            String provider,
            String modelIdentifier,
            RunStatus status,
            int attempt,
            Instant startedAt,
            Instant completedAt,
            Long durationMs,
            String statusDetail,
            String errorMessage
    ) {}

    public record ExperimentResponse(
            Long id,
            String name,
            String description,
            String taskTitle,
            String taskDescription,
            String repositoryPath,
            String baseBranch,
            String baseCommit,
            ExperimentStatus status,
            boolean executionConsent,
            String testCommand,
            String buildCommand,
            String lintCommand,
            String customValidationCommand,
            long maxExecutionTimeMs,
            long maxOutputBytes,
            Instant createdAt,
            Instant updatedAt,
            List<ModelConfigurationResponse> modelConfigurations,
            List<RunSummary> runs,
            long runCount
    ) {}

    /** Compact row shape used by the history table and dashboard. */
    public record ExperimentSummary(
            Long id,
            String name,
            String taskTitle,
            ExperimentStatus status,
            String repositoryPath,
            int modelCount,
            long runCount,
            long completedRunCount,
            Instant createdAt,
            Instant updatedAt
    ) {}
}
