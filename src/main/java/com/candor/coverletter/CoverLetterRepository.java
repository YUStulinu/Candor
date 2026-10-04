package com.candor.coverletter;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface CoverLetterRepository extends JpaRepository<CoverLetter, UUID> {

    Optional<CoverLetter> findByJobIdAndUserId(UUID jobId, UUID userId);

    List<CoverLetter> findByUserId(UUID userId);
}
