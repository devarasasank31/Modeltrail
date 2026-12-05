package com.modeltrial.repository;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.modeltrial.domain.BuildResult;

public interface BuildResultRepository extends JpaRepository<BuildResult, Long> {

    Optional<BuildResult> findByRunId(Long runId);

    void deleteByRunId(Long runId);
}
