package com.candor.job;

import com.candor.ai.JobAdDetails;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ExtractJobHandlerTest {

    @Test
    void keepsOnlyValuesTheJobFormAccepts() {
        JobAdDetails raw = new JobAdDetails("  Acme  ", "R".repeat(300), "Cluj", "Hybrid-ish", null, "senior", "EN");

        JobAdDetails clean = ExtractJobHandler.sanitize(raw);

        assertThat(clean.company()).isEqualTo("Acme");
        assertThat(clean.role()).hasSize(160);
        assertThat(clean.workMode()).as("unknown work mode dropped").isEmpty();
        assertThat(clean.salary()).isEmpty();
        assertThat(clean.seniority()).isEqualTo("senior");
        assertThat(clean.language()).isEqualTo("en");
    }
}
