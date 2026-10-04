package com.candor.user;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface UserRepository extends JpaRepository<User, UUID> {

    Optional<User> findByEmail(String email);

    boolean existsByEmail(String email);

    /**
     * Counts a failed login and locks the account once the limit is reached —
     * in one UPDATE, so parallel guessing cannot lose increments and slip past the limit.
     */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE User u
               SET u.failedLoginAttempts = u.failedLoginAttempts + 1,
                   u.lockedUntil = CASE WHEN u.failedLoginAttempts + 1 >= :maxAttempts
                                        THEN :lockUntil ELSE u.lockedUntil END
             WHERE u.id = :id
            """)
    int recordFailedLogin(@Param("id") UUID id, @Param("maxAttempts") int maxAttempts,
                          @Param("lockUntil") Instant lockUntil);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE User u SET u.failedLoginAttempts = 0, u.lockedUntil = NULL WHERE u.id = :id")
    int resetFailedLogins(@Param("id") UUID id);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE User u SET u.passwordHash = :hash WHERE u.id = :id")
    int updatePasswordHash(@Param("id") UUID id, @Param("hash") String hash);
}
