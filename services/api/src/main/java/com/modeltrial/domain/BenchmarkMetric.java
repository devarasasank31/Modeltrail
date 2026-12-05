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
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * A single named metric observed for a run, with an explicit availability state
 * and a pointer to the evidence it was derived from.
 */
@Entity
@Table(
        name = "benchmark_metrics",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_benchmark_metrics_run_name",
                columnNames = {"run_id", "metric_name"}
        ),
        indexes = @Index(name = "idx_benchmark_metrics_run", columnList = "run_id")
)
public class BenchmarkMetric {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "run_id", nullable = false)
    private ModelRun run;

    @Column(nullable = false, length = 80)
    private String metricName;

    private Double metricValue;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private MetricAvailability availability = MetricAvailability.AVAILABLE;

    /** Where the number came from, e.g. "git diff --numstat", "provider usage block". */
    @Column(length = 200)
    private String evidenceSource;

    /** Why a metric is unavailable, when {@link #availability} is not AVAILABLE. */
    @Column(length = 500)
    private String unavailableReason;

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

    public String getMetricName() { return metricName; }
    public void setMetricName(String metricName) { this.metricName = metricName; }

    public Double getMetricValue() { return metricValue; }
    public void setMetricValue(Double metricValue) { this.metricValue = metricValue; }

    public MetricAvailability getAvailability() { return availability; }
    public void setAvailability(MetricAvailability availability) { this.availability = availability; }

    public String getEvidenceSource() { return evidenceSource; }
    public void setEvidenceSource(String evidenceSource) { this.evidenceSource = evidenceSource; }

    public String getUnavailableReason() { return unavailableReason; }
    public void setUnavailableReason(String unavailableReason) {
        this.unavailableReason = unavailableReason;
    }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    public static BenchmarkMetric available(ModelRun run, String name, double value, String source) {
        BenchmarkMetric metric = new BenchmarkMetric();
        metric.setRun(run);
        metric.setMetricName(name);
        metric.setMetricValue(value);
        metric.setAvailability(MetricAvailability.AVAILABLE);
        metric.setEvidenceSource(source);
        return metric;
    }

    public static BenchmarkMetric unavailable(ModelRun run, String name, String reason) {
        BenchmarkMetric metric = new BenchmarkMetric();
        metric.setRun(run);
        metric.setMetricName(name);
        metric.setAvailability(MetricAvailability.UNAVAILABLE);
        metric.setUnavailableReason(reason);
        return metric;
    }
}
