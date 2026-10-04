package com.candor.job;

import java.util.Locale;
import java.util.Set;

import com.candor.ai.AiGateway;
import com.candor.ai.AiGateway.AiResponse;
import com.candor.ai.JobAdDetails;
import com.candor.common.Choices;
import com.candor.task.AiTaskHandler;
import com.candor.task.AiTaskType;
import com.candor.task.ClaimedTask;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Reads company, role, location... from a pasted job ad. The result only pre-fills a form. */
@Component
class ExtractJobHandler implements AiTaskHandler {

    record Payload(String text) {
    }

    private static final Set<String> WORK_MODES = Set.of("remote", "hybrid", "onsite");
    private static final Set<String> SENIORITIES = Set.of("intern", "junior", "mid", "senior", "lead");

    private final AiGateway ai;
    private final JsonMapper json;

    ExtractJobHandler(AiGateway ai, JsonMapper json) {
        this.ai = ai;
        this.json = json;
    }

    @Override
    public AiTaskType type() {
        return AiTaskType.EXTRACT_JOB;
    }

    @Override
    public Prepared prepare(ClaimedTask task) {
        Payload payload = json.readValue(task.payload(), Payload.class);
        AiResponse<JobAdDetails> response = ai.extractJobDetails(payload.text());
        return new Prepared(sanitize(response.value()), response.usage(), () -> { });
    }

    /** Only values the job form accepts: known enums, trimmed and length-capped text. */
    static JobAdDetails sanitize(JobAdDetails raw) {
        String language = text(raw.language(), 5).toLowerCase(Locale.ROOT);
        return new JobAdDetails(
                text(raw.company(), 120),
                text(raw.role(), 160),
                text(raw.location(), 120),
                Choices.oneOf(raw.workMode(), WORK_MODES, ""),
                text(raw.salary(), 80),
                Choices.oneOf(raw.seniority(), SENIORITIES, ""),
                language.matches("[a-z]{2}") ? language : "");
    }

    private static String text(String value, int max) {
        if (value == null) {
            return "";
        }
        String s = value.strip();
        return s.length() <= max ? s : s.substring(0, max).strip();
    }
}
