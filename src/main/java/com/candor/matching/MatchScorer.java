package com.candor.matching;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import com.candor.matching.MatchDraft.RequirementClaim;
import com.candor.matching.MatchDraft.RewriteClaim;
import com.candor.matching.MatchResult.Band;
import com.candor.matching.MatchResult.Breakdown;
import com.candor.matching.MatchResult.BulletSuggestion;
import com.candor.matching.MatchResult.Category;
import com.candor.matching.MatchResult.Gap;
import com.candor.matching.MatchResult.Importance;
import com.candor.matching.MatchResult.Requirement;
import com.candor.matching.MatchResult.Status;
import com.candor.matching.MatchResult.Tally;

import static com.candor.matching.TextMatching.containsTerm;
import static com.candor.matching.TextMatching.normalize;
import static com.candor.matching.TextMatching.numbersNotIn;
import static com.candor.matching.TextMatching.snippetAppearsIn;

/**
 * Turns the AI's claims into a result the user can trust.
 *
 * <ol>
 *   <li>The AI says "missing" but the term is literally in the CV: it overlooked
 *       it, so the requirement becomes a match.</li>
 *   <li>The AI says "match" but neither the term nor its quoted evidence is in
 *       the CV: the claim is unverified and is downgraded to "partial" with a
 *       note, rather than telling the user they have a skill they never wrote down.</li>
 *   <li>A quote that is not really in the CV is never displayed.</li>
 *   <li>The score is a fixed formula — required items weigh 3, nice-to-haves 1,
 *       partial coverage counts half — so the same inputs always give the same number.</li>
 * </ol>
 */
public final class MatchScorer {

    static final int REQUIRED_WEIGHT = 3;
    static final int PREFERRED_WEIGHT = 1;
    static final int MAX_ALIASES = 6;
    static final String NOTE_FOUND = "Found in your CV (the AI missed it).";
    static final String NOTE_UNCONFIRMED =
            "Could not confirm this in your CV text — check that it is actually written there.";
    static final String NOTE_PARTIAL_UNCONFIRMED =
            "Related experience claimed, but the quoted evidence was not found in your CV.";

    private MatchScorer() {
    }

    public static MatchResult score(MatchDraft draft, String cvText) {
        String normalizedCv = normalize(cvText);
        List<Requirement> requirements = verifyRequirements(orEmpty(draft.requirements()), normalizedCv);
        ScoreSummary summary = computeScore(requirements);

        List<String> keywordsToAdd = Stream.concat(
                        requirements.stream().filter(r -> r.status() == Status.MISSING && r.importance() == Importance.REQUIRED),
                        requirements.stream().filter(r -> r.status() == Status.MISSING && r.importance() == Importance.PREFERRED))
                .map(Requirement::name)
                .toList();

        String tailoredSummary = trim(draft.tailoredSummary());
        return new MatchResult(
                summary.score(),
                summary.band(),
                summary.breakdown(),
                requirements,
                keywordsToAdd,
                cleanList(draft.strengths(), 6),
                orEmpty(draft.gaps()).stream()
                        .filter(g -> g != null && !trim(g.requirement()).isEmpty())
                        .map(g -> new Gap(trim(g.requirement()), trim(g.advice())))
                        .limit(8)
                        .toList(),
                verifyRewrites(orEmpty(draft.bulletSuggestions()), normalizedCv),
                tailoredSummary,
                numbersNotIn(tailoredSummary, cvText),
                cleanList(draft.atsTips(), 5));
    }

    static List<Requirement> verifyRequirements(List<RequirementClaim> claims, String normalizedCv) {
        Set<String> seen = new HashSet<>();
        List<Requirement> verified = new ArrayList<>();

        for (RequirementClaim claim : claims) {
            if (claim == null || trim(claim.name()).isEmpty()) {
                continue;
            }
            String name = trim(claim.name());
            if (!seen.add(normalize(name))) {
                continue; // the model sometimes lists the same requirement twice
            }

            Status status = Status.parse(claim.status());
            List<String> aliases = orEmpty(claim.aliases()).stream()
                    .filter(Objects::nonNull).map(String::strip).filter(a -> !a.isEmpty())
                    .limit(MAX_ALIASES).toList();
            String evidence = status == Status.MISSING ? "" : trim(claim.evidence());

            Optional<String> literalTerm = Stream.concat(Stream.of(name), aliases.stream())
                    .filter(term -> containsTerm(normalizedCv, term))
                    .findFirst();
            boolean evidenceFound = !evidence.isEmpty() && snippetAppearsIn(normalizedCv, evidence);
            String note = "";

            if (status == Status.MISSING && literalTerm.isPresent()) {
                status = Status.MATCH;
                evidence = literalTerm.get();
                note = NOTE_FOUND;
            } else if (status == Status.MATCH && literalTerm.isEmpty() && !evidenceFound) {
                status = Status.PARTIAL;
                note = NOTE_UNCONFIRMED;
            } else if (status == Status.PARTIAL && literalTerm.isEmpty() && !evidenceFound) {
                note = NOTE_PARTIAL_UNCONFIRMED;
            }

            if (!evidence.isEmpty() && !evidenceFound && !evidence.equals(literalTerm.orElse(null))) {
                evidence = literalTerm.orElse(""); // never show a quote that isn't really in the CV
            }

            verified.add(new Requirement(name, Category.parse(claim.category()), Importance.parse(claim.importance()),
                    status, evidence, aliases, note));
        }
        return verified;
    }

    record ScoreSummary(int score, Band band, Breakdown breakdown) {
    }

    static ScoreSummary computeScore(List<Requirement> requirements) {
        double earned = 0;
        int possible = 0;
        int[] required = new int[4];  // total, match, partial, missing
        int[] preferred = new int[4];

        for (Requirement r : requirements) {
            int weight = r.importance() == Importance.REQUIRED ? REQUIRED_WEIGHT : PREFERRED_WEIGHT;
            double credit = switch (r.status()) {
                case MATCH -> 1.0;
                case PARTIAL -> 0.5;
                case MISSING -> 0.0;
            };
            possible += weight;
            earned += weight * credit;

            int[] tally = r.importance() == Importance.REQUIRED ? required : preferred;
            tally[0]++;
            tally[1 + r.status().ordinal()]++;
        }

        int score = possible == 0 ? 0 : (int) Math.round(earned / possible * 100);
        return new ScoreSummary(score, Band.forScore(score), new Breakdown(tally(required), tally(preferred)));
    }

    /** Keeps only rewrites whose "original" line really exists in the CV. */
    static List<BulletSuggestion> verifyRewrites(List<RewriteClaim> rewrites, String normalizedCv) {
        return rewrites.stream()
                .filter(r -> r != null && !trim(r.original()).isEmpty() && !trim(r.improved()).isEmpty())
                .filter(r -> snippetAppearsIn(normalizedCv, r.original()))
                .map(r -> new BulletSuggestion(trim(r.original()), trim(r.improved()), trim(r.reason())))
                .limit(6)
                .toList();
    }

    private static Tally tally(int[] counts) {
        return new Tally(counts[0], counts[1], counts[2], counts[3]);
    }

    private static List<String> cleanList(List<String> items, int max) {
        return orEmpty(items).stream().filter(Objects::nonNull).map(String::strip)
                .filter(s -> !s.isEmpty()).limit(max).toList();
    }

    private static <T> List<T> orEmpty(List<T> list) {
        return list == null ? List.of() : list;
    }

    private static String trim(String s) {
        return s == null ? "" : s.strip();
    }
}
