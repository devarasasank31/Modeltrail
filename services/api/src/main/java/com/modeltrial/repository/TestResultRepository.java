package com.modeltrial.repository;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.modeltrial.domain.TestResult;

public interface TestResultRepository extends JpaRepository<TestResult, Long> {

    Optional<TestResult> findByRunId(Long runId);

    void deleteByRunId(Long runId);
}
