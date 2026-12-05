package com.modeltrial.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.modeltrial.domain.Experiment;
import com.modeltrial.domain.ExperimentStatus;

public interface ExperimentRepository extends JpaRepository<Experiment, Long> {

    Optional<Experiment> findByNameIgnoreCase(String name);

    long countByStatus(ExperimentStatus status);

    @Query("""
            select e from Experiment e
            where (:status is null or e.status = :status)
              and (:search is null or lower(e.name) like lower(concat('%', :search, '%'))
                                  or lower(e.taskTitle) like lower(concat('%', :search, '%')))
              and (:from is null or e.createdAt >= :from)
              and (:to is null or e.createdAt <= :to)
            order by e.createdAt desc
            """)
    Page<Experiment> search(
            @Param("status") ExperimentStatus status,
            @Param("search") String search,
            @Param("from") Instant from,
            @Param("to") Instant to,
            Pageable pageable);

    @Query("select count(e) from Experiment e where e.createdAt >= :from")
    long countCreatedSince(@Param("from") Instant from);

    /** Experiments that are mid-flight; used by restart recovery. */
    List<Experiment> findByStatus(ExperimentStatus status);
}
