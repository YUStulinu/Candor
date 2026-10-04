package com.candor.matching;

import org.junit.jupiter.api.Test;

import static com.candor.matching.TextMatching.containsTerm;
import static com.candor.matching.TextMatching.normalize;
import static com.candor.matching.TextMatching.numbersNotIn;
import static com.candor.matching.TextMatching.snippetAppearsIn;
import static org.assertj.core.api.Assertions.assertThat;

class TextMatchingTest {

    @Test
    void matchesTechnicalTermsWithPunctuationAndRespectsWordBoundaries() {
        String cv = normalize("Experience with C++, C# and ASP.NET. JavaScript and Node.js. CI/CD pipelines.");

        assertThat(containsTerm(cv, "C++")).isTrue();
        assertThat(containsTerm(cv, "C#")).isTrue();
        assertThat(containsTerm(cv, ".NET")).isTrue();
        assertThat(containsTerm(cv, "Node.js")).isTrue();
        assertThat(containsTerm(cv, "CI/CD")).isTrue();
        assertThat(containsTerm(cv, "Java")).as("\"Java\" must not match inside \"JavaScript\"").isFalse();
        assertThat(containsTerm(cv, "Python")).isFalse();
    }

    @Test
    void findsATermThatAlsoOccursInsideALongerWordEarlier() {
        // The first occurrence of "java" is inside "javascript"; the second one is a real match.
        assertThat(containsTerm(normalize("JavaScript, then Java 21"), "Java")).isTrue();
    }

    @Test
    void neverMatchesSingleCharacters() {
        assertThat(containsTerm(normalize("R and C programming"), "R")).isFalse();
    }

    @Test
    void ignoresRomanianDiacritics() {
        String cv = normalize("Experiență profesională. Engleză avansată. Competențe: SQL");

        assertThat(containsTerm(cv, "experienta")).isTrue();
        assertThat(containsTerm(cv, "Engleza")).isTrue();
        assertThat(containsTerm(cv, "Competente")).isTrue();
        assertThat(normalize("Știință și Tehnologie")).isEqualTo("stiinta si tehnologie");
    }

    @Test
    void normalizesDashesQuotesAndWhitespace() {
        assertThat(normalize("Team lead — it’s   done\n")).isEqualTo("team lead - it's done");
        assertThat(normalize(null)).isEmpty();
    }

    @Test
    void acceptsRealQuotesFromTheCvAndRejectsInventedOnes() {
        String cv = normalize("Built a React dashboard used by 40 internal teams.");

        assertThat(snippetAppearsIn(cv, "React dashboard used by 40 internal teams")).isTrue();
        assertThat(snippetAppearsIn(cv, "Led a team of 12 engineers at Google")).isFalse();
    }

    @Test
    void toleratesSmallDifferencesInsideAQuote() {
        String cv = normalize("Designed REST APIs\nfor payment processing and invoicing.");

        assertThat(snippetAppearsIn(cv, "Designed REST APIs for payment processing")).isTrue();
    }

    @Test
    void flagsNumbersThatDoNotAppearInTheSource() {
        String cv = "Dashboard used by 40 teams, cut time by 30%. English (C1). 2022–2024.";

        assertThat(numbersNotIn("4+ years; 40 teams; 30% faster", cv)).containsExactly("4");
        assertThat(numbersNotIn("English B2, Web3 projects", cv)).as("digits inside words are ignored").isEmpty();
        assertThat(numbersNotIn("2.5 years", "about 2,5 years")).as("decimal separators are interchangeable").isEmpty();
        assertThat(numbersNotIn("in 2022 and 2023", cv)).containsExactly("2023");
    }
}
