package com.candor.task;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.candor.ai.AiException;
import com.candor.support.ApiClient;
import com.candor.support.IntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/** The AI work, end to end through the queue, with the provider faked. */
class AiTaskQueueIT extends IntegrationTest {

    @AfterEach
    void releaseHeldCalls() {
        ai.release();
    }

    @Test
    void anAnalysisRunsInTheBackgroundAndItsClaimsAreVerified() {
        ApiClient client = newUser();
        uploadCv(client);
        String jobId = createJob(client, "Acme");

        ApiClient.Response accepted = client.post("/api/jobs/" + jobId + "/analysis", Map.of("language", "en"));
        assertThat(accepted.status()).isEqualTo(202);
        assertThat(accepted.header("Location")).isEqualTo("/api/tasks/" + accepted.text("id"));

        JsonNode task = client.awaitTask(accepted.text("id"));
        assertThat(task.path("status").asString()).isEqualTo("succeeded");
        assertThat(task.path("result").path("score").asInt()).isPositive();

        JsonNode analysis = client.get("/api/jobs/" + jobId).body().path("analysis");
        Map<String, JsonNode> byName = new java.util.HashMap<>();
        analysis.path("requirements").forEach(r -> byName.put(r.path("name").asString(), r));
        assertThat(byName.get("Docker").path("status").asString()).as("the fake missed it; the CV has it").isEqualTo("match");
        assertThat(byName.get("Kubernetes").path("status").asString()).as("invented evidence").isEqualTo("partial");
        assertThat(byName.get("Kubernetes").path("evidence").asString()).isEmpty();
        assertThat(analysis.path("summaryUncheckedNumbers").toString()).isEqualTo("[\"9\"]");
        assertThat(analysis.path("staleReasons")).isEmpty();
        // required 3+3, preferred 0.5 of 1 -> 6.5 / 7
        assertThat(analysis.path("score").asInt()).isEqualTo(93);

        JsonNode card = client.get("/api/board").body().path("jobs").get(0);
        assertThat(card.path("analysis").path("score").asInt()).isEqualTo(93);
    }

    @Test
    void askingAgainWhileItRunsReturnsTheSameTaskInsteadOfPayingTwice() {
        ApiClient client = newUser();
        uploadCv(client);
        String jobId = createJob(client, "Acme");
        ai.hold();

        String first = client.post("/api/jobs/" + jobId + "/analysis", Map.of()).text("id");
        String second = client.post("/api/jobs/" + jobId + "/analysis", Map.of()).text("id");
        ai.release();

        assertThat(second).isEqualTo(first);
        assertThat(client.awaitTask(first).path("status").asString()).isEqualTo("succeeded");
        assertThat(ai.calls()).isEqualTo(1);
    }

    @Test
    void temporaryFailuresAreRetriedWithBackOff() {
        ApiClient client = newUser();
        uploadCv(client);
        String jobId = createJob(client, "Acme");
        ai.failNext(AiException.retryable("ai_overloaded", "The AI service is overloaded. Retrying.", null, null));
        ai.failNext(AiException.retryable("ai_rate_limited", "Busy. Retrying.", null, null));

        JsonNode task = client.awaitTask(client.post("/api/jobs/" + jobId + "/analysis", Map.of()).text("id"));

        assertThat(task.path("status").asString()).isEqualTo("succeeded");
        assertThat(task.path("attempts").asInt()).isEqualTo(3);
        assertThat(task.path("error").isNull()).as("the error of a failed attempt is cleared on success").isTrue();
    }

    @Test
    void aPermanentFailureEndsTheTaskAtOnceWithAReadableMessage() {
        ApiClient client = newUser();
        uploadCv(client);
        String jobId = createJob(client, "Acme");
        ai.failNext(AiException.permanent("ai_refused", "The AI declined to process this request.", null));

        JsonNode task = client.awaitTask(client.post("/api/jobs/" + jobId + "/analysis", Map.of()).text("id"));

        assertThat(task.path("status").asString()).isEqualTo("failed");
        assertThat(task.path("attempts").asInt()).isEqualTo(1);
        assertThat(task.path("error").path("code").asString()).isEqualTo("ai_refused");
        assertThat(task.path("error").path("message").asString()).isEqualTo("The AI declined to process this request.");
        assertThat(client.get("/api/jobs/" + jobId).body().path("analysis").isNull()).isTrue();
    }

    @Test
    void retriesStopAfterTheLastAttempt() {
        ApiClient client = newUser();
        uploadCv(client);
        String jobId = createJob(client, "Acme");
        for (int i = 0; i < 4; i++) {
            ai.failNext(AiException.retryable("ai_unreachable", "Could not reach the AI service. Retrying.", null, null));
        }

        JsonNode task = client.awaitTask(client.post("/api/jobs/" + jobId + "/analysis", Map.of()).text("id"));

        assertThat(task.path("status").asString()).isEqualTo("failed");
        assertThat(task.path("attempts").asInt()).isEqualTo(4);
        assertThat(task.path("error").path("code").asString()).isEqualTo("ai_unreachable");
    }

    @Test
    void oneUserCannotHoardTheQueue() {
        ApiClient client = newUser();
        uploadCv(client);
        ai.hold();
        List<String> tasks = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            tasks.add(client.post("/api/jobs/" + createJob(client, "Co " + i) + "/analysis", Map.of()).text("id"));
        }

        ApiClient.Response fourth = client.post("/api/jobs/" + createJob(client, "Co 4") + "/analysis", Map.of());

        assertThat(fourth.status()).isEqualTo(429);
        assertThat(fourth.code()).isEqualTo("too_many_active_tasks");
        assertThat(fourth.header("Retry-After")).isNotNull();
        ai.release();
        tasks.forEach(id -> assertThat(client.awaitTask(id).path("status").asString()).isEqualTo("succeeded"));
    }

    @Test
    void aTaskStillWaitingInTheQueueCanBeCancelled() {
        // Fill all four worker slots with held calls, so the next task has to wait in the queue.
        ai.hold();
        ApiClient busy = newUser();
        uploadCv(busy);
        for (int i = 0; i < 3; i++) {
            busy.post("/api/jobs/" + createJob(busy, "Busy " + i) + "/analysis", Map.of());
        }
        ApiClient client = newUser();
        uploadCv(client);
        client.post("/api/jobs/" + createJob(client, "Running") + "/analysis", Map.of());
        String waitingJob = createJob(client, "Waiting");
        String waiting = client.post("/api/jobs/" + waitingJob + "/cover-letter/generate", Map.of("options", Map.of())).text("id");
        client.awaitTask(waiting, t -> true); // let the dispatcher see the full slots

        ApiClient.Response cancelled = client.post("/api/tasks/" + waiting + "/cancel", null);

        assertThat(cancelled.status()).as(cancelled.body().toString()).isEqualTo(200);
        assertThat(cancelled.text("status")).isEqualTo("cancelled");
        ai.release();
    }

    @Test
    void readsDetailsFromAJobAdWithoutSavingAnything() {
        ApiClient client = newUser();

        ApiClient.Response accepted = client.post("/api/jobs/extract-details", Map.of("text", JOB_AD));
        JsonNode task = client.awaitTask(accepted.text("id"));

        assertThat(task.path("result").path("company").asString()).isEqualTo("Acme");
        assertThat(task.path("result").path("workMode").asString()).isEqualTo("hybrid");
        assertThat(client.get("/api/board").body().path("jobs")).isEmpty();
    }

    @Test
    void aCoverLetterIsSavedAndItsFiguresChecked() {
        ApiClient client = newUser();
        uploadCv(client);
        String jobId = createJob(client, "Acme");

        JsonNode task = client.awaitTask(client.post("/api/jobs/" + jobId + "/cover-letter/generate",
                Map.of("options", Map.of("tone", "warm", "notes", "Ships 2 releases a week"))).text("id"));
        JsonNode letter = client.get("/api/jobs/" + jobId).body().path("coverLetter");

        assertThat(task.path("status").asString()).isEqualTo("succeeded");
        assertThat(letter.path("letter").asString()).contains("40 teams");
        assertThat(letter.path("uncheckedNumbers")).as("40 is in the CV").isEmpty();
        assertThat(letter.path("options").path("tone").asString()).isEqualTo("warm");

        ApiClient.Response edited = client.put("/api/jobs/" + jobId + "/cover-letter",
                Map.of("subject", "Hi", "letter", "I led 12 people."));
        assertThat(edited.body().path("uncheckedNumbers").toString()).isEqualTo("[\"12\"]");
    }

    @Test
    void editingTheJobAdOrTheCvMarksTheAnalysisOutOfDate() {
        ApiClient client = newUser();
        String cvId = uploadCv(client);
        String jobId = createJob(client, "Acme");
        client.awaitTask(client.post("/api/jobs/" + jobId + "/analysis", Map.of()).text("id"));

        client.patch("/api/jobs/" + jobId, Map.of("description", JOB_AD + " Also Go."));
        client.patch("/api/cvs/" + cvId, Map.of("text", CV_TEXT + "\nAlso Go."));

        JsonNode stale = client.get("/api/jobs/" + jobId).body().path("analysis").path("staleReasons");
        assertThat(stale.toString()).contains("the job ad was edited").contains("the CV text was changed");

        client.delete("/api/cvs/" + cvId);
        JsonNode afterDelete = client.get("/api/jobs/" + jobId).body().path("analysis");
        assertThat(afterDelete.path("cvId").isNull()).isTrue();
        assertThat(afterDelete.path("staleReasons").toString()).contains("the CV it used was deleted");
    }

    @Test
    void aiRequestsNeedACvAndAJobAd() {
        ApiClient client = newUser();
        String jobWithoutAd = client.post("/api/jobs", Map.of("company", "Acme")).text("id");

        ApiClient.Response noCv = client.post("/api/jobs/" + createJob(client, "Beta") + "/analysis", Map.of());
        uploadCv(client);
        ApiClient.Response noAd = client.post("/api/jobs/" + jobWithoutAd + "/analysis", Map.of());

        assertThat(noCv.code()).isEqualTo("no_cv");
        assertThat(noAd.code()).isEqualTo("missing_description");
        assertThat(ai.calls()).isZero();
    }
}
