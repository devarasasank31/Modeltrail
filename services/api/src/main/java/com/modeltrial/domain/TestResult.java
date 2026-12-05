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
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/**
 * Parsed test outcome for a run.
 *
 * <p>When a parser cannot interpret the output, the raw output is preserved and
 * {@link ParserStatus} is set to {@link ParserStatus#UNPARSED}; numeric fields stay
 * {@code null} rather than being guessed.</p>
 */
@Entity
@Table(name = "test_results", indexes = @Index(name = "idx_test_results_run", columnList = "run_id"))
public class TestResult {

    public enum ParserStatus {
        /** Output was parsed by a known format parser. */
        PARSED,
        /** Test command ran but its output could not be interpreted. */
        UNPARSED,
        /** No test command was configured for this experiment. */
        NOT_CONFIGURED,
        /** Test command did not run (run failed before validation). */
        NOT_RUN
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "run_id", nullable = false, unique = true)
    private ModelRun run;

    private Integer totalTests;
    private Integer passedTests;
    private Integer failedTests;
    private Integer skippedTests;
    private Long durationMs;
    private Integer exitCode;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ParserStatus parserStatus = ParserStatus.NOT_RUN;

    /** Which format produced the numbers, e.g. "junit-xml", "maven-surefire". */
    @Column(length = 60)
    private String parserName;

    /** Raw output retained for evidence when parsing fails (truncated). */
    @Column(columnDefinition = "text")
    private String rawOutput;

    /** Truncated flag for {@link #rawOutput}. */
    @Column(nullable = false)
    private boolean rawOutputTruncated = false;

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

    public Integer getTotalTests() { return totalTests; }
    public void setTotalTests(Integer totalTests) { this.totalTests = totalTests; }

    public Integer getPassedTests() { return passedTests; }
    public void setPassedTests(Integer passedTests) { this.passedTests = passedTests; }

    public Integer getFailedTests() { return failedTests; }
    public void setFailedTests(Integer failedTests) { this.failedTests = failedTests; }

    public Integer getSkippedTests() { return skippedTests; }
    public void setSkippedTests(Integer skippedTests) { this.skippedTests = skippedTests; }

    public Long getDurationMs() { return durationMs; }
    public void setDurationMs(Long durationMs) { this.durationMs = durationMs; }

    public Integer getExitCode() { return exitCode; }
    public void setExitCode(Integer exitCode) { this.exitCode = exitCode; }

    public ParserStatus getParserStatus() { return parserStatus; }
    public void setParserStatus(ParserStatus parserStatus) { this.parserStatus = parserStatus; }

    public String getParserName() { return parserName; }
    public void setParserName(String parserName) { this.parserName = parserName; }

    public String getRawOutput() { return rawOutput; }
    public void setRawOutput(String rawOutput) { this.rawOutput = rawOutput; }

    public boolean isRawOutputTruncated() { return rawOutputTruncated; }
    public void setRawOutputTruncated(boolean rawOutputTruncated) {
        this.rawOutputTruncated = rawOutputTruncated;
    }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    /**
     * @return pass ratio in {@code [0,1]}, or {@code null} when counts are unavailable.
     */
    public Double passRate() {
        if (totalTests == null || totalTests == 0 || passedTests == null) {
            return null;
        }
        return passedTests / (double) totalTests;
    }
}
