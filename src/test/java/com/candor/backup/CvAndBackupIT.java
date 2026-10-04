package com.candor.backup;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import com.candor.common.Hashing;
import com.candor.support.ApiClient;
import com.candor.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

class CvAndBackupIT extends IntegrationTest {

    @Test
    void theFirstCvBecomesTheDefaultAndDeletingItPromotesTheNext() {
        ApiClient client = newUser();
        String first = uploadCv(client);
        String second = uploadCv(client);

        assertThat(client.get("/api/cvs/" + first).body().path("isDefault").asBoolean()).isTrue();
        client.patch("/api/cvs/" + second, Map.of("isDefault", true));
        assertThat(client.get("/api/cvs/" + first).body().path("isDefault").asBoolean()).isFalse();

        client.delete("/api/cvs/" + second);
        assertThat(client.get("/api/cvs/" + first).body().path("isDefault").asBoolean()).isTrue();
    }

    @Test
    void aRenamedFileIsRejected() {
        ApiClient.Response response = newUser().upload("/api/cvs", "cv.pdf",
                "plain text pretending".getBytes(StandardCharsets.UTF_8), Map.of());

        assertThat(response.status()).isEqualTo(400);
        assertThat(response.code()).isEqualTo("invalid_file");
    }

    @Test
    void anExportRestoresIntoAnotherAccountWithNewIds() {
        ApiClient alice = newUser();
        uploadCv(alice);
        String jobId = createJob(alice, "Acme");
        alice.put("/api/jobs/" + jobId + "/position", Map.of("status", "applied", "index", 0));
        alice.awaitTask(alice.post("/api/jobs/" + jobId + "/analysis", Map.of()).text("id"));

        ApiClient.Response export = alice.get("/api/backup/export");
        assertThat(export.header("Content-Disposition")).contains("attachment").contains("candor-backup-");
        byte[] file = export.raw().body();

        ApiClient bob = newUser();
        JsonNode summary = bob.upload("/api/backup/import", "backup.json", file, Map.of()).body();
        assertThat(summary.path("jobs").asInt()).isEqualTo(1);
        assertThat(summary.path("cvs").asInt()).isEqualTo(1);
        assertThat(summary.path("analyses").asInt()).isEqualTo(1);

        JsonNode bobJob = bob.get("/api/board").body().path("jobs").get(0);
        assertThat(bobJob.path("id").asString()).as("fresh id, never the file's").isNotEqualTo(jobId);
        JsonNode detail = bob.get("/api/jobs/" + bobJob.path("id").asString()).body();
        assertThat(detail.path("status").asString()).isEqualTo("applied");
        assertThat(detail.path("history").size()).isEqualTo(2);
        assertThat(detail.path("analysis").path("staleReasons")).as("CV and ad came along unchanged").isEmpty();
        assertThat(detail.path("cvId").asString()).isEqualTo(bob.get("/api/board").body().path("cvs").get(0).path("id").asString());

        assertThat(alice.get("/api/jobs/" + jobId).status()).as("the original is untouched").isEqualTo(200);
    }

    @Test
    void importsABackupFromTheOriginalSingleUserJobTrail() throws IOException {
        byte[] legacy = legacyBackup();
        ApiClient client = newUser();

        JsonNode summary = client.upload("/api/backup/import", "candor-backup.json", legacy, Map.of()).body();

        assertThat(summary.path("jobs").asInt()).isEqualTo(2);
        assertThat(summary.path("cvs").asInt()).isEqualTo(1);
        assertThat(summary.path("analyses").asInt()).isEqualTo(2);
        assertThat(summary.path("coverLetters").asInt()).isEqualTo(1);

        JsonNode board = client.get("/api/board").body();
        String current = null;
        String outdated = null;
        for (JsonNode job : board.path("jobs")) {
            if (job.path("company").asString().equals("Current Co")) current = job.path("id").asString();
            if (job.path("company").asString().equals("Outdated Co")) outdated = job.path("id").asString();
        }
        JsonNode currentJob = client.get("/api/jobs/" + current).body();
        assertThat(currentJob.path("analysis").path("score").asInt()).isEqualTo(73);
        assertThat(currentJob.path("analysis").path("staleReasons"))
                .as("old fingerprints still match the texts, so the analysis is current").isEmpty();
        assertThat(currentJob.path("appliedOn").asString()).isEqualTo("2025-09-20");
        assertThat(currentJob.path("coverLetter").path("options").path("tone").asString()).isEqualTo("warm");

        JsonNode outdatedJob = client.get("/api/jobs/" + outdated).body();
        assertThat(outdatedJob.path("analysis").path("staleReasons").toString()).contains("the job ad was edited");
    }

    @Test
    void notABackupIsRejectedPolitely() {
        ApiClient client = newUser();

        ApiClient.Response wrongApp = client.upload("/api/backup/import", "x.json",
                "{\"app\":\"something-else\"}".getBytes(StandardCharsets.UTF_8), Map.of());
        ApiClient.Response notJson = client.upload("/api/backup/import", "x.json",
                "not json".getBytes(StandardCharsets.UTF_8), Map.of());

        assertThat(wrongApp.code()).isEqualTo("invalid_backup");
        assertThat(notJson.code()).isEqualTo("invalid_backup");
    }

    @Test
    void uploadsAreRateLimitedPerUser() {
        ApiClient client = newUser();
        byte[] cv = CV_TEXT.getBytes(StandardCharsets.UTF_8);
        int lastStatus = 0;
        for (int i = 0; i < 21; i++) {
            ApiClient.Response response = client.upload("/api/cvs", "cv.txt", cv, Map.of());
            lastStatus = response.status();
            if (i == 20) {
                assertThat(response.code()).isEqualTo("rate_limited");
                assertThat(response.header("Retry-After")).isNotNull();
            }
        }
        assertThat(lastStatus).isEqualTo(429);
    }

    /** The fixture, with the texts' djb2 fingerprints filled in the way the old app computed them. */
    private byte[] legacyBackup() throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/legacy-jobtrail-backup.json")) {
            String template = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            JsonNode root = json.readTree(template);
            String cvText = root.path("cvs").get(0).path("text").asString();
            String currentAd = root.path("jobs").get(0).path("description").asString();
            return template
                    .replace("${CV_HASH}", Hashing.legacyDjb2Base36(cvText))
                    .replace("${AD_HASH}", Hashing.legacyDjb2Base36(currentAd))
                    .getBytes(StandardCharsets.UTF_8);
        }
    }
}
