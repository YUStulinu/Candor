package com.candor.job;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface StatusChangeRepository extends JpaRepository<StatusChange, Long> {

    List<StatusChange> findByJobIdAndUserIdOrderByChangedAtAscIdAsc(UUID jobId, UUID userId);

    List<StatusChange> findByUserIdAndJobIdIn(UUID userId, Collection<UUID> jobIds);

    List<StatusChange> findByUserIdOrderByChangedAtAscIdAsc(UUID userId);
}
