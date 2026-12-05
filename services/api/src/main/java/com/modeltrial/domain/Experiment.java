package com.modeltrial.domain;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.OneToMany;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * A benchmark experiment: one coding task applied to several AI models.
 */
@Entity
@Table(
        name = "experiments",
        uniqueConstraints = @UniqueConstraint(name = "uk_experiments_name", columnNames = "name"),
        indexes = @Index(name = "idx_experiments_status_created", columnList = "status, created_at")
)
public class Experiment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 200)
    private String name;

    @Column(length = 2000)
    private String description;

    @Column(nullable = false, length = 300)
    private String taskTitle;

    @Column(nullable = false, columnDefinition = "text")
    private String taskDescription;

    @Column(nullable = false, length = 1000)
    private String repositoryPath;

    @Column(nullable = false, length = 255)
    private String baseBranch;

    /** Resolved commit hash every model run starts from. May be null until resolved. */
    @Column(length = 64)
    private String baseCommit;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ExperimentStatus status = ExperimentStatus.DRAFT;

    /** Explicit consent required before any repository code is executed. */
    @Column(nullable = false)
    private boolean executionConsent = false;

    // ---- Validation configuration ----

    @Column(length = 1000)
    private String testCommand;

    @Column(length = 1000)
    private String buildCommand;

    @Column(length = 1000)
    private String lintCommand;

    @Column(length = 1000)
    private String customValidationCommand;

    /** Hard ceiling for the whole run in milliseconds. */
    @Column(nullable = false)
    private long maxExecutionTimeMs = 900_000L;

    /** Maximum bytes captured from any single process. */
    @Column(nullable = false)
    private long maxOutputBytes = 5_242_880L;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    @OneToMany(mappedBy = "experiment", cascade = CascadeType.ALL, orphanRemoval = true,
            fetch = FetchType.LAZY)
    private List<ModelConfiguration> modelConfigurations = new ArrayList<>();

    @OneToMany(mappedBy = "experiment", cascade = CascadeType.ALL, orphanRemoval = true,
            fetch = FetchType.LAZY)
    private List<ModelRun> runs = new ArrayList<>();

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
        updatedAt = createdAt;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    // ---- Accessors ----

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public String getTaskTitle() { return taskTitle; }
    public void setTaskTitle(String taskTitle) { this.taskTitle = taskTitle; }

    public String getTaskDescription() { return taskDescription; }
    public void setTaskDescription(String taskDescription) { this.taskDescription = taskDescription; }

    public String getRepositoryPath() { return repositoryPath; }
    public void setRepositoryPath(String repositoryPath) { this.repositoryPath = repositoryPath; }

    public String getBaseBranch() { return baseBranch; }
    public void setBaseBranch(String baseBranch) { this.baseBranch = baseBranch; }

    public String getBaseCommit() { return baseCommit; }
    public void setBaseCommit(String baseCommit) { this.baseCommit = baseCommit; }

    public ExperimentStatus getStatus() { return status; }
    public void setStatus(ExperimentStatus status) { this.status = status; }

    public boolean isExecutionConsent() { return executionConsent; }
    public void setExecutionConsent(boolean executionConsent) { this.executionConsent = executionConsent; }

    public String getTestCommand() { return testCommand; }
    public void setTestCommand(String testCommand) { this.testCommand = testCommand; }

    public String getBuildCommand() { return buildCommand; }
    public void setBuildCommand(String buildCommand) { this.buildCommand = buildCommand; }

    public String getLintCommand() { return lintCommand; }
    public void setLintCommand(String lintCommand) { this.lintCommand = lintCommand; }

    public String getCustomValidationCommand() { return customValidationCommand; }
    public void setCustomValidationCommand(String customValidationCommand) {
        this.customValidationCommand = customValidationCommand;
    }

    public long getMaxExecutionTimeMs() { return maxExecutionTimeMs; }
    public void setMaxExecutionTimeMs(long maxExecutionTimeMs) { this.maxExecutionTimeMs = maxExecutionTimeMs; }

    public long getMaxOutputBytes() { return maxOutputBytes; }
    public void setMaxOutputBytes(long maxOutputBytes) { this.maxOutputBytes = maxOutputBytes; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }

    public List<ModelConfiguration> getModelConfigurations() { return modelConfigurations; }
    public void setModelConfigurations(List<ModelConfiguration> modelConfigurations) {
        this.modelConfigurations = modelConfigurations;
    }

    public List<ModelRun> getRuns() { return runs; }
    public void setRuns(List<ModelRun> runs) { this.runs = runs; }

    public void addModelConfiguration(ModelConfiguration configuration) {
        configuration.setExperiment(this);
        modelConfigurations.add(configuration);
    }
}
