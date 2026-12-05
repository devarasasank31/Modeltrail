package com.modeltrial.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.modeltrial.domain.ModelRun;
import com.modeltrial.domain.RunStatus;

public interface ModelRunRepository extends JpaRepository<ModelRun, Long> {

    List<ModelRun> findByExperimentIdOrderByIdAsc(Long experimentId);

    Page<ModelRun> findByExperimentId(Long experimentId, Pageable pageable);

    Optional<ModelRun> findByIdAndExperimentId(Long id, Long experimentId);

    long countByExperimentId(Long experimentId);

    long countByExperimentIdAndStatus(Long experimentId, RunStatus status);

    List<ModelRun> findByStatusIn(List<RunStatus> statuses);

    @Query("select r from ModelRun r where r.status in :statuses order by r.queuedAt asc")
    List<ModelRun> findQueued(@Param("statuses") List<RunStatus> statuses);

    @Query("""
            select r from ModelRun r
            where (:experimentId is null or r.experiment.id = :experimentId)
              and (:status is null or r.status = :status)
            order by r.id desc
            """)
    Page<ModelRun> search(
            @Param("experimentId") Long experimentId,
            @Param("status") RunStatus status,
            Pageable pageable);

    @Query("select count(r) from ModelRun r where r.status = :status")
    long countByStatus(@Param("status") RunStatus status);

    List<ModelRun> findByStatus(RunStatus status);

    @Query("select r from ModelRun r join r.modelConfiguration mc where mc.modelIdentifier = :model order by r.completedAt desc")
    List<ModelRun> findByModelIdentifier(@Param("model") String model);

    /** Runs that never reached a terminal state; used by restart recovery. */
    List<ModelRun> findByStatusInAndCancelRequestedFalse(List<RunStatus> statuses);
}
