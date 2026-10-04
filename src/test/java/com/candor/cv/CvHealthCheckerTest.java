package com.candor.cv;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CvHealthCheckerTest {

    @Test
    void recognizesContactDetailsAndRomanianHeadings() {
        String cv = """
                Ana Pop
                ana.pop@example.ro | +40 712 345 678 | linkedin.com/in/anapop
                Experiență profesională
                Educație
                Competențe
                """ + "cuvânt ".repeat(200);

        CvHealth health = CvHealthChecker.check(cv);

        assertThat(health.hasEmail()).isTrue();
        assertThat(health.hasPhone()).isTrue();
        assertThat(health.hasLinkedIn()).isTrue();
        assertThat(health.sections()).containsExactly("experience", "education", "skills");
        assertThat(health.warnings()).isEmpty();
    }

    @Test
    void warnsAboutWhatAnAtsWouldMiss() {
        CvHealth health = CvHealthChecker.check("Ana Pop. Some projects.");

        assertThat(health.words()).isEqualTo(4);
        assertThat(health.warnings())
                .anyMatch(w -> w.startsWith("Very little text"))
                .anyMatch(w -> w.startsWith("No email"))
                .anyMatch(w -> w.startsWith("No phone"))
                .anyMatch(w -> w.contains("\"Skills\""));
    }

    @Test
    void warnsAboutVeryLongCvs() {
        assertThat(CvHealthChecker.check("word ".repeat(1400)).warnings()).anyMatch(w -> w.contains("1400 words"));
    }
}
