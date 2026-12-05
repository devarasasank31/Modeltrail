package com.modeltrial.domain;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/**
 * Outcome of the build (and, when configured, lint) command for a run.
 */
@Entity
@Table(name = "build_results", indexes = @Index(name = "idx_build_results_run", columnList = "run_id"))
public class BuildResult {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "run_id", nullable = false, unique = true)
    private ModelRun run;

    /** Null when no build command was configured. */
    private Boolean success;

    private Long durationMs;
    private Integer exitCode;

    @Column(length = 1000)
    private String command;

    @Column(columnDefinition = "text")
    private String output;

    @Column(nullable = false)
    private boolean outputTruncated = false;

    /** Lint outcome, captured separately so build and lint stay independent. */
    private Boolean lintSuccess;

    private Long lintDurationMs;
    private Integer lintExitCode;

    /** Number of lint findings when the lint output could be parsed. */
    private Integer lintFindings;

    @Column(columnDefinition = "text")
    private String lintOutput;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public ModelRun getRun() { return run; }
    public void setRun(ModelRun run) { this.run = run; }

    public Boolean getSuccess() { return success; }
    public void setSuccess(Boolean success) { this.success = success; }

    public Long getDurationMs() { return durationMs; }
    public void setDurationMs(Long durationMs) { this.durationMs = durationMs; }

    public Integer getExitCode() { return exitCode; }
    public void setExitCode(Integer exitCode) { this.exitCode = exitCode; }

    public String getCommand() { return command; }
    public void setCommand(String command) { this.command = command; }

    public String getOutput() { return output; }
    public void setOutput(String output) { this.output = output; }

    public boolean isOutputTruncated() { return outputTruncated; }
    public void setOutputTruncated(boolean outputTruncated) { this.outputTruncated = outputTruncated; }

    public Boolean getLintSuccess() { return lintSuccess; }
    public void setLintSuccess(Boolean lintSuccess) { this.lintSuccess = lintSuccess; }

    public Long getLintDurationMs() { return lintDurationMs; }
    public void setLintDurationMs(Long lintDurationMs) { this.lintDurationMs = lintDurationMs; }

    public Integer getLintExitCode() { return lintExitCode; }
    public void setLintExitCode(Integer lintExitCode) { this.lintExitCode = lintExitCode; }

    public Integer getLintFindings() { return lintFindings; }
    public void setLintFindings(Integer lintFindings) { this.lintFindings = lintFindings; }

    public String getLintOutput() { return lintOutput; }
    public void setLintOutput(String lintOutput) { this.lintOutput = lintOutput; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
