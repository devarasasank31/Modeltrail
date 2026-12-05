package com.modeltrial.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.modeltrial.domain.BenchmarkMetric;

public interface BenchmarkMetricRepository extends JpaRepository<BenchmarkMetric, Long> {

    List<BenchmarkMetric> findByRunId(Long runId);

    Optional<BenchmarkMetric> findByRunIdAndMetricName(Long runId, String metricName);

    void deleteByRunId(Long runId);
}
