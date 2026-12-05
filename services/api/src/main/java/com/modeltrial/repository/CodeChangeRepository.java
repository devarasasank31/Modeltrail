package com.modeltrial.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.modeltrial.domain.CodeChange;

public interface CodeChangeRepository extends JpaRepository<CodeChange, Long> {

    List<CodeChange> findByRunIdOrderByFilePathAsc(Long runId);

    long countByRunId(Long runId);

    @Query("select coalesce(sum(c.additions), 0) from CodeChange c where c.run.id = :runId")
    long sumAdditions(@Param("runId") Long runId);

    @Query("select coalesce(sum(c.deletions), 0) from CodeChange c where c.run.id = :runId")
    long sumDeletions(@Param("runId") Long runId);

    void deleteByRunId(Long runId);
}
