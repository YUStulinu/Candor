package com.candor.cv;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Every query names the owning user. Row-level security would stop a query
 * that forgot to, but the application doesn't rely on that alone.
 */
public interface CvRepository extends JpaRepository<Cv, UUID> {

    Optional<Cv> findByIdAndUserId(UUID id, UUID userId);

    List<Cv> findByUserIdOrderByCreatedAt(UUID userId);

    Optional<Cv> findFirstByUserIdAndIsDefaultTrue(UUID userId);

    Optional<Cv> findFirstByUserIdOrderByCreatedAt(UUID userId);

    long countByUserId(UUID userId);

    /** The list without the CV texts — up to 60,000 characters each that the board never shows. */
    @Query("""
            SELECT new com.candor.cv.CvSummary(c.id, c.label, c.filename, c.health, c.isDefault,
                                                       c.createdAt, c.updatedAt)
              FROM Cv c WHERE c.userId = :userId ORDER BY c.createdAt
            """)
    List<CvSummary> summaries(@Param("userId") UUID userId);

    /** Clears the current default first, so the one-default-per-user index never sees two at once. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Cv c SET c.isDefault = false WHERE c.userId = :userId AND c.isDefault = true")
    int clearDefault(@Param("userId") UUID userId);

    @Query("SELECT c.textHash FROM Cv c WHERE c.id = :id AND c.userId = :userId")
    Optional<String> findTextHash(@Param("id") UUID id, @Param("userId") UUID userId);
}
