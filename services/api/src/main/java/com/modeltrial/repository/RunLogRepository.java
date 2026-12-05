package com.modeltrial.repository;

import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.modeltrial.domain.RunLog;

public interface RunLogRepository extends JpaRepository<RunLog, Long> {

    Page<RunLog> findByRunIdOrderBySeqAsc(Long runId, Pageable pageable);

    long countByRunId(Long runId);

    /** Latest sequence number already persisted for a run; 0 when there are none. */
    @Query("select coalesce(max(l.seq), 0) from RunLog l where l.run.id = :runId")
    long maxSeqForRun(@Param("runId") Long runId);

    @Query("""
            select l from RunLog l
            where l.run.id = :runId
              and (:stream is null or l.streamType = :stream)
              and (:search is null or lower(l.message) like lower(concat('%', :search, '%')))
            order by l.seq asc
            """)
    Page<RunLog> search(
            @Param("runId") Long runId,
            @Param("stream") com.modeltrial.domain.LogStreamType stream,
            @Param("search") String search,
            Pageable pageable);

    @Query("""
            select l from RunLog l
            where l.run.id = :runId
              and (:stream is null or l.streamType = :stream)
              and (:search is null or lower(l.message) like lower(concat('%', :search, '%')))
              and l.seq > :afterSeq
            order by l.seq asc
            """)
    List<RunLog> findAfter(
            @Param("runId") Long runId,
            @Param("stream") com.modeltrial.domain.LogStreamType stream,
            @Param("search") String search,
            @Param("afterSeq") long afterSeq,
            Pageable pageable);

    void deleteByRunId(Long runId);
}
