package com.candor.analysis;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface JobAnalysisRepository extends JpaRepository<JobAnalysis, UUID> {

    Optional<JobAnalysis> findByJobIdAndUserId(UUID jobId, UUID userId);

    List<JobAnalysis> findByUserId(UUID userId);
}
