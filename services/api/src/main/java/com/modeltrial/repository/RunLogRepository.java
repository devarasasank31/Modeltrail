package com.modeltrial.repository;

import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.modeltrial.domain.LogStreamType;
import com.modeltrial.domain.RunLog;

public interface RunLogRepository extends JpaRepository<RunLog, Long> {

    Page<RunLog> findByRunIdOrderBySeqAsc(Long runId, Pageable pageable);

    long countByRunId(Long runId);

    /** Latest sequence number already persisted for a run; 0 when there are none. */
    @Query("select coalesce(max(l.seq), 0) from RunLog l where l.run.id = :runId")
    long maxSeqForRun(@Param("runId") Long runId);

    /**
     * Paged log lines for a run.
     *
     * <p>{@code pattern} comes from {@link LikePatterns#of(String)} and is bound
     * as a plain String. Building it inside the query with
     * {@code concat('%', :search, '%')} would make Hibernate bind the nullable
     * parameter without a usable type, and PostgreSQL would reject
     * {@code lower(concat(...))} — so the same defect that broke the experiment
     * list would break {@code GET /api/runs/{id}/logs}.</p>
     */
    @Query("""
            select l from RunLog l
            where l.run.id = :runId
              and (:stream is null or l.streamType = :stream)
              and (:pattern is null or lower(l.message) like :pattern)
            order by l.seq asc
            """)
    Page<RunLog> search(
            @Param("runId") Long runId,
            @Param("stream") LogStreamType stream,
            @Param("pattern") String pattern,
            Pageable pageable);

    /** Same filters as {@link #search}, restricted to lines after {@code afterSeq}. */
    @Query("""
            select l from RunLog l
            where l.run.id = :runId
              and (:stream is null or l.streamType = :stream)
              and (:pattern is null or lower(l.message) like :pattern)
              and l.seq > :afterSeq
            order by l.seq asc
            """)
    List<RunLog> findAfter(
            @Param("runId") Long runId,
            @Param("stream") LogStreamType stream,
            @Param("pattern") String pattern,
            @Param("afterSeq") long afterSeq,
            Pageable pageable);

    void deleteByRunId(Long runId);
}
