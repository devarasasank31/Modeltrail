package com.modeltrial.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.modeltrial.domain.ModelRun;
import com.modeltrial.domain.RunStatus;

public interface ModelRunRepository extends JpaRepository<ModelRun, Long> {

    /**
     * Fetches runs with their experiment and configuration already loaded.
     *
     * <p>Run mapping (controller DTOs, comparison, reports) reads
     * {@code run.getExperiment().getName()} and
     * {@code run.getModelConfiguration().getDisplayName()} after the session has
     * closed — {@code spring.jpa.open-in-view} is deliberately off, so there is
     * no session at render time. Both associations are declared LAZY, so
     * without this graph every non-empty result set failed with
     * {@code LazyInitializationException} and a 500. Empty lists never touched
     * a proxy, which is why the integration suite missed it until a real
     * experiment had runs.</p>
     */
    @EntityGraph(attributePaths = {"experiment", "modelConfiguration"})
    List<ModelRun> findByExperimentIdOrderByIdAsc(Long experimentId);

    /**
     * Single-run reads map the same associations outside a session, so the
     * graph applies here too — {@code GET /api/runs/{id}} and every lifecycle
     * action pass through this lookup.
     */
    @Override
    @EntityGraph(attributePaths = {"experiment", "modelConfiguration"})
    Optional<ModelRun> findById(Long id);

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

    /**
     * Removes every run of an experiment in a single statement.
     *
     * <p>Called explicitly before the experiment itself is deleted. Each run
     * holds a {@code NOT NULL} foreign key to its {@code ModelConfiguration},
     * and both the configuration and the run are cascaded from the same
     * parent — so Hibernate may delete the configuration first and then try to
     * null out {@code model_runs.model_configuration_id}, which the schema
     * forbids. That turned {@code DELETE /api/experiments/{id}} into a 500 for
     * any experiment that already had runs. Removing the runs up front leaves
     * nothing for that null-out to touch; every remaining child table already
     * declares {@code ON DELETE CASCADE} back to these rows, so the database
     * finishes the job.</p>
     */
    @Modifying
    @Query("delete from ModelRun r where r.experiment.id = :experimentId")
    void deleteByExperimentId(@Param("experimentId") Long experimentId);
}
