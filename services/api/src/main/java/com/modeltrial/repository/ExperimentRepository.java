package com.modeltrial.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.modeltrial.domain.Experiment;
import com.modeltrial.domain.ExperimentStatus;

public interface ExperimentRepository extends JpaRepository<Experiment, Long> {

    Optional<Experiment> findByNameIgnoreCase(String name);

    long countByStatus(ExperimentStatus status);

    /**
     * Filtered, paged experiment list.
     *
     * <p>{@code pattern} comes from {@link LikePatterns#of(String)}: a complete,
     * already-lowercased pattern such as {@code %term%}, or {@code null} for "no
     * text filter". It is deliberately not assembled inside this query — see
     * {@link LikePatterns} for why.</p>
     *
     * <p>{@code from} and {@code to} must never be {@code null}. Binding a null
     * {@code Instant} inside {@code (:from is null or ...)} makes Hibernate send
     * the parameter with no usable type, and PostgreSQL answers
     * {@code could not determine data type of parameter} — turning the ordinary,
     * unfiltered {@code GET /api/experiments} into a 500. Supplying a real bound
     * keeps the parameter typed <em>and</em> keeps the predicate sargable, so a
     * {@code created_at} range filter can still use an index. An absent filter
     * is expressed with {@link #lowerBound(Instant)} / {@link #upperBound(Instant)},
     * whose sentinels sit outside every real experiment window and therefore
     * match every row instead of restricting the range.</p>
     */
    @Query("""
            select e from Experiment e
            where (:status is null or e.status = :status)
              and (:pattern is null
                   or lower(e.name) like :pattern
                   or lower(e.taskTitle) like :pattern)
              and e.createdAt >= :from
              and e.createdAt <= :to
            order by e.createdAt desc
            """)
    Page<Experiment> search(
            @Param("status") ExperimentStatus status,
            @Param("pattern") String pattern,
            @Param("from") Instant from,
            @Param("to") Instant to,
            Pageable pageable);

    /**
     * Lower bound used when the caller supplies no {@code from} filter. The
     * epoch precedes every possible {@code created_at}, so
     * {@code createdAt >= NO_LOWER_BOUND} is true for every row.
     */
    Instant NO_LOWER_BOUND = Instant.EPOCH;

    /**
     * Upper bound used when the caller supplies no {@code to} filter. It is far
     * in the future but well inside PostgreSQL's timestamp range (which extends
     * to year 294276), so it can never overflow or be truncated.
     */
    Instant NO_UPPER_BOUND = Instant.parse("9999-12-31T23:59:59Z");

    /** Normalises an optional {@code from} filter; {@code null} means "no lower bound". */
    static Instant lowerBound(Instant from) {
        return from == null ? NO_LOWER_BOUND : from;
    }

    /** Normalises an optional {@code to} filter; {@code null} means "no upper bound". */
    static Instant upperBound(Instant to) {
        return to == null ? NO_UPPER_BOUND : to;
    }

    /**
     * Loads one experiment together with its model configurations.
     *
     * <p>{@code spring.jpa.open-in-view} is off, so the persistence context is
     * closed before the controller maps the entity. Reading a lazy collection
     * afterwards throws {@code LazyInitializationException} and turns
     * {@code GET /api/experiments/{id}} into a 500, so every path that builds an
     * {@code ExperimentResponse} has to fetch the collection while the session
     * is still open.</p>
     */
    @EntityGraph(attributePaths = "modelConfigurations")
    @Query("select e from Experiment e where e.id = :id")
    Optional<Experiment> findWithConfigurations(@Param("id") Long id);

    @Query("select count(e) from Experiment e where e.createdAt >= :from")
    long countCreatedSince(@Param("from") Instant from);

    /** Experiments that are mid-flight; used by restart recovery. */
    List<Experiment> findByStatus(ExperimentStatus status);
}
