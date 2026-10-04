package com.candor.analysis;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.candor.matching.MatchResult;

/**
 * An analysis as the API returns it: the verified result's fields at the top
 * level, plus where it came from and — computed fresh on every read — why it
 * might be out of date ("the job ad was edited", "the CV text was changed").
 */
public record AnalysisView(
        @JsonUnwrapped MatchResult result,
        UUID cvId,
        String cvLabel,
        String language,
        Instant createdAt,
        List<String> staleReasons) {
}
