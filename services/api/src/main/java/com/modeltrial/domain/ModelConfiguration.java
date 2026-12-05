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
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * A model selected for an experiment, plus the provider configuration it needs.
 *
 * <p>Secrets are never persisted here: {@code configurationReference} stores only
 * non-sensitive references (e.g. the <em>name</em> of the environment variable that
 * holds the API key), never the value itself.</p>
 */
@Entity
@Table(
        name = "model_configurations",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_model_config_experiment_model",
                columnNames = {"experiment_id", "provider", "model_identifier"}
        ),
        indexes = @Index(name = "idx_model_config_experiment", columnList = "experiment_id")
)
public class ModelConfiguration {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "experiment_id", nullable = false)
    private Experiment experiment;

    @Column(nullable = false, length = 60)
    private String provider;

    @Column(nullable = false, length = 255)
    private String modelIdentifier;

    @Column(nullable = false, length = 200)
    private String displayName;

    /** Per-model timeout; falls back to the experiment timeout when null. */
    private Long executionTimeoutMs;

    /**
     * JSON map of non-secret configuration references (baseUrl, apiKeyEnvVar,
     * executable path, …). Secret values are stored masked or not at all.
     */
    @Column(columnDefinition = "text")
    private String configurationReference;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Experiment getExperiment() { return experiment; }
    public void setExperiment(Experiment experiment) { this.experiment = experiment; }

    public String getProvider() { return provider; }
    public void setProvider(String provider) { this.provider = provider; }

    public String getModelIdentifier() { return modelIdentifier; }
    public void setModelIdentifier(String modelIdentifier) { this.modelIdentifier = modelIdentifier; }

    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }

    public Long getExecutionTimeoutMs() { return executionTimeoutMs; }
    public void setExecutionTimeoutMs(Long executionTimeoutMs) { this.executionTimeoutMs = executionTimeoutMs; }

    public String getConfigurationReference() { return configurationReference; }
    public void setConfigurationReference(String configurationReference) {
        this.configurationReference = configurationReference;
    }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
