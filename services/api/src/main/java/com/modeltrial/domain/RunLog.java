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

/**
 * A single log line produced during a run.
 *
 * <p>Logs are written one row per line so that the API can page and search them
 * instead of loading an unbounded blob. The table is deliberately kept out of the
 * dashboard's query paths.</p>
 */
@Entity
@Table(
        name = "run_logs",
        indexes = @Index(name = "idx_run_logs_run_seq", columnList = "run_id, seq")
)
public class RunLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "run_id", nullable = false)
    private ModelRun run;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private LogStreamType streamType;

    @Column(nullable = false, columnDefinition = "text")
    private String message;

    /** Monotonic sequence number within the run, used for cursor pagination. */
    @Column(nullable = false)
    private long seq;

    @Column(nullable = false)
    private Instant timestamp;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
        if (timestamp == null) {
            timestamp = createdAt;
        }
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public ModelRun getRun() { return run; }
    public void setRun(ModelRun run) { this.run = run; }

    public LogStreamType getStreamType() { return streamType; }
    public void setStreamType(LogStreamType streamType) { this.streamType = streamType; }

    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }

    public long getSeq() { return seq; }
    public void setSeq(long seq) { this.seq = seq; }

    public Instant getTimestamp() { return timestamp; }
    public void setTimestamp(Instant timestamp) { this.timestamp = timestamp; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
