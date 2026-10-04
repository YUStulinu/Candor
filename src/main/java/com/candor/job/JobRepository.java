package com.candor.job;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Every query names the owning user; row-level security is the second line of defence, not the first. */
public interface JobRepository extends JpaRepository<JobApplication, UUID> {

    Optional<JobApplication> findByIdAndUserId(UUID id, UUID userId);

    List<JobApplication> findByUserIdAndStatusOrderBySortOrder(UUID userId, JobStatus status);

    List<JobApplication> findByUserIdOrderByCreatedAt(UUID userId);

    long countByUserId(UUID userId);

    @Query("SELECT min(j.sortOrder) FROM JobApplication j WHERE j.userId = :userId AND j.status = :status")
    Optional<Double> findTopSortOrder(@Param("userId") UUID userId, @Param("status") JobStatus status);

    /**
     * Records which CV a job was last analysed with. A bulk update skips the
     * optimistic version check on purpose: it must not conflict with the user
     * editing the job's notes at the same moment.
     */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE JobApplication j SET j.cvId = :cvId WHERE j.id = :id AND j.userId = :userId")
    int linkCv(@Param("id") UUID id, @Param("userId") UUID userId, @Param("cvId") UUID cvId);
}
