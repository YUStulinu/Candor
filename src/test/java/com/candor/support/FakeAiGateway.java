package com.candor.support;

import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.candor.ai.AiException;
import com.candor.ai.AiGateway;
import com.candor.ai.CoverLetterDraft;
import com.candor.ai.JobAdDetails;
import com.candor.matching.MatchDraft;
import com.candor.matching.MatchDraft.RequirementClaim;

/**
 * Stands in for Claude in the integration tests. By default it answers
 * instantly with plausible drafts; a test can script failures ({@link #failNext})
 * or hold calls until it says so ({@link #hold}), to test retries and quotas.
 */
public class FakeAiGateway implements AiGateway {

    private final ConcurrentLinkedDeque<AiException> failures = new ConcurrentLinkedDeque<>();
    private final AtomicInteger calls = new AtomicInteger();
    private volatile CountDownLatch gate;

    public void reset() {
        failures.clear();
        calls.set(0);
        release();
    }

    /** The next call throws this; queue several for several calls. */
    public void failNext(AiException e) {
        failures.add(e);
    }

    /** Calls block until {@link #release()}. */
    public void hold() {
        gate = new CountDownLatch(1);
    }

    public void release() {
        CountDownLatch g = gate;
        gate = null;
        if (g != null) {
            g.countDown();
        }
    }

    public int calls() {
        return calls.get();
    }

    @Override
    public boolean isConfigured() {
        return true;
    }

    @Override
    public AiResponse<JobAdDetails> extractJobDetails(String jobAdText) {
        before();
        return respond(new JobAdDetails("Acme", "Backend Engineer", "Cluj", "hybrid", "", "mid", "en"));
    }

    @Override
    public AiResponse<MatchDraft> analyzeMatch(MatchRequest request) {
        before();
        return respond(new MatchDraft(
                List.of(new RequirementClaim("Java", "hard_skill", "required", "match", "Java", List.of()),
                        new RequirementClaim("Docker", "tool", "required", "missing", "", List.of()),
                        new RequirementClaim("Kubernetes", "tool", "preferred", "match", "ran Kubernetes clusters", List.of())),
                List.of("Solid Java background"), List.of(), List.of(),
                "Backend developer with 9 years of Java.", List.of()));
    }

    @Override
    public AiResponse<CoverLetterDraft> writeCoverLetter(CoverLetterRequest request) {
        before();
        return respond(new CoverLetterDraft("Application", "Dear Hiring Team,\n\nI built APIs used by 40 teams.\n\nAna"));
    }

    private void before() {
        calls.incrementAndGet();
        CountDownLatch g = gate;
        if (g != null) {
            try {
                g.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        AiException failure = failures.poll();
        if (failure != null) {
            throw failure;
        }
    }

    private static <T> AiResponse<T> respond(T value) {
        return new AiResponse<>(value, new AiUsage("fake-model", 100, 50));
    }
}
