package com.candor.ai;

import java.util.List;

import com.candor.matching.MatchDraft;

/**
 * The application's only door to the language model. Callers get typed
 * results; how they are produced (which provider, which model, which prompt)
 * stays behind this interface, and tests replace it with a fake.
 *
 * <p>Every method is a slow network call (seconds to a minute). Never call
 * one inside a database transaction.
 */
public interface AiGateway {

    boolean isConfigured();

    AiResponse<JobAdDetails> extractJobDetails(String jobAdText);

    AiResponse<MatchDraft> analyzeMatch(MatchRequest request);

    AiResponse<CoverLetterDraft> writeCoverLetter(CoverLetterRequest request);

    record MatchRequest(String cvText, String jobAdText, String role, String company, String language) {
    }

    /**
     * @param verifiedMatches required requirements already verified against the CV
     *                        ("React (CV: "built dashboards in React")"), the strongest selling points
     */
    record CoverLetterRequest(String cvText, String jobAdText, String role, String company,
                              CoverLetterOptions options, List<String> verifiedMatches) {
    }

    record AiResponse<T>(T value, AiUsage usage) {
    }

    record AiUsage(String model, long inputTokens, long outputTokens) {
    }
}
