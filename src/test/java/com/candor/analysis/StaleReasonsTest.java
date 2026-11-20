package com.candor.analysis;

import java.util.Optional;
import java.util.UUID;

import com.candor.common.Hashing;
import com.candor.cv.CvRepository;
import com.candor.job.JobApplication;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Why a saved analysis may no longer describe the current job ad and CV. */
class StaleReasonsTest {

    private final UUID user = UUID.randomUUID();
    private final UUID cvId = UUID.randomUUID();
    private final CvRepository cvs = mock(CvRepository.class);
    private final AnalysisService service = new AnalysisService(null, null, cvs, null, null);

    private JobApplication job(String description) {
        JobApplication job = mock(JobApplication.class);
        when(job.getDescription()).thenReturn(description);
        return job;
    }

    private JobAnalysis analysis(UUID cv, String jobText, String cvText) {
        JobAnalysis a = mock(JobAnalysis.class);
        when(a.getCvId()).thenReturn(cv);
        when(a.getJobTextHash()).thenReturn(Hashing.sha256Hex(jobText));
        when(a.getCvTextHash()).thenReturn(Hashing.sha256Hex(cvText));
        return a;
    }

    @Test
    void anUnchangedJobAndCvGiveNoReasons() {
        when(cvs.findTextHash(cvId, user)).thenReturn(Optional.of(Hashing.sha256Hex("cv text")));
        assertThat(service.staleReasons(user, job("job ad"), analysis(cvId, "job ad", "cv text"))).isEmpty();
    }

    @Test
    void anEditedJobAdAndAChangedCvAreBothReported() {
        when(cvs.findTextHash(cvId, user)).thenReturn(Optional.of(Hashing.sha256Hex("cv text, edited")));
        assertThat(service.staleReasons(user, job("job ad, edited"), analysis(cvId, "job ad", "cv text")))
                .containsExactly("the job ad was edited", "the CV text was changed");
    }

    @Test
    void aDeletedCvIsReported() {
        assertThat(service.staleReasons(user, job("job ad"), analysis(null, "job ad", "cv text")))
                .containsExactly("the CV it used was deleted");
    }
}
