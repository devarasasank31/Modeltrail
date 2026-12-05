package com.modeltrial.domain;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * One execution of one model configuration inside an experiment.
 */
@Entity
@Table(
        name = "model_runs",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_model_runs_config_attempt",
                columnNames = {"model_configuration_id", "attempt"}
        ),
        indexes = {
                @Index(name = "idx_model_runs_experiment_status", columnList = "experiment_id, status"),
                @Index(name = "idx_model_runs_status", columnList = "status")
        }
)
public class ModelRun {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "experiment_id", nullable = false)
    private Experiment experiment;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "model_configuration_id", nullable = false)
    private ModelConfiguration modelConfiguration;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private RunStatus status = RunStatus.PENDING;

    /** 1 for the first execution of a configuration, incremented on retry. */
    @Column(nullable = false)
    private int attempt = 1;

    /** Absolute path of the isolated worktree this run executed in. */
    @Column(length = 1000)
    private String worktreePath;

    @Column(length = 64)
    private String baselineCommit;

    /** Commit created inside the worktree after the model finished, if any. */
    @Column(length = 64)
    private String resultCommit;

    private Instant queuedAt;
    private Instant startedAt;
    private Instant completedAt;
    private Long durationMs;

    private Integer exitCode;

    @Column(columnDefinition = "text")
    private String errorMessage;

    /** Process-level phase message, e.g. "validation timed out". */
    @Column(length = 500)
    private String statusDetail;

    @Column(nullable = false)
    private boolean cancelRequested = false;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
        updatedAt = createdAt;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Experiment getExperiment() { return experiment; }
    public void setExperiment(Experiment experiment) { this.experiment = experiment; }

    public ModelConfiguration getModelConfiguration() { return modelConfiguration; }
    public void setModelConfiguration(ModelConfiguration modelConfiguration) {
        this.modelConfiguration = modelConfiguration;
    }

    public RunStatus getStatus() { return status; }
    public void setStatus(RunStatus status) { this.status = status; }

    public int getAttempt() { return attempt; }
    public void setAttempt(int attempt) { this.attempt = attempt; }

    public String getWorktreePath() { return worktreePath; }
    public void setWorktreePath(String worktreePath) { this.worktreePath = worktreePath; }

    public String getBaselineCommit() { return baselineCommit; }
    public void setBaselineCommit(String baselineCommit) { this.baselineCommit = baselineCommit; }

    public String getResultCommit() { return resultCommit; }
    public void setResultCommit(String resultCommit) { this.resultCommit = resultCommit; }

    public Instant getQueuedAt() { return queuedAt; }
    public void setQueuedAt(Instant queuedAt) { this.queuedAt = queuedAt; }

    public Instant getStartedAt() { return startedAt; }
    public void setStartedAt(Instant startedAt) { this.startedAt = startedAt; }

    public Instant getCompletedAt() { return completedAt; }
    public void setCompletedAt(Instant completedAt) { this.completedAt = completedAt; }

    public Long getDurationMs() { return durationMs; }
    public void setDurationMs(Long durationMs) { this.durationMs = durationMs; }

    public Integer getExitCode() { return exitCode; }
    public void setExitCode(Integer exitCode) { this.exitCode = exitCode; }

    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }

    public String getStatusDetail() { return statusDetail; }
    public void setStatusDetail(String statusDetail) { this.statusDetail = statusDetail; }

    public boolean isCancelRequested() { return cancelRequested; }
    public void setCancelRequested(boolean cancelRequested) { this.cancelRequested = cancelRequested; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }

    /** Computes elapsed time, preferring the persisted duration. */
    public Long resolveDurationMs() {
        if (durationMs != null) {
            return durationMs;
        }
        if (startedAt != null && completedAt != null) {
            return completedAt.toEpochMilli() - startedAt.toEpochMilli();
        }
        return null;
    }
}
