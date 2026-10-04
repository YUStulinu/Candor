package com.candor.workspace;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.candor.support.ApiClient;
import com.candor.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

class JobBoardIT extends IntegrationTest {

    @Test
    void applyingStampsTheDateAndSchedulesAFollowUp() {
        ApiClient client = newUser();
        LocalDate today = LocalDate.now(ZoneOffset.UTC);

        JsonNode job = client.post("/api/jobs", Map.of("company", "Acme", "status", "applied")).body();

        assertThat(job.path("appliedOn").asString()).isEqualTo(today.toString());
        assertThat(job.path("followUpOn").asString()).isEqualTo(today.plusDays(7).toString());
        assertThat(job.path("history").size()).isEqualTo(1);
    }

    @Test
    void movesAreRecordedAndKeepTheDatesTheUserSet() {
        ApiClient client = newUser();
        String id = client.post("/api/jobs", Map.of("company", "Acme", "appliedOn", "2026-01-15")).text("id");

        client.put("/api/jobs/" + id + "/position", Map.of("status", "applied", "index", 0));
        JsonNode job = client.put("/api/jobs/" + id + "/position", Map.of("status", "interview", "index", 0)).body();

        assertThat(job.path("appliedOn").asString()).as("kept, not overwritten").isEqualTo("2026-01-15");
        List<String> history = new ArrayList<>();
        job.path("history").forEach(h -> history.add(h.path("status").asString()));
        assertThat(history).containsExactly("saved", "applied", "interview");
        assertThat(client.get("/api/board").body().path("funnel").path("interviewed").asInt()).isEqualTo(1);
    }

    @Test
    void cardsLandWhereTheyAreDroppedAndTheColumnRenumbersWhenItRunsOutOfRoom() {
        ApiClient client = newUser();
        String a = client.post("/api/jobs", Map.of("company", "A")).text("id");
        String b = client.post("/api/jobs", Map.of("company", "B")).text("id");
        String c = client.post("/api/jobs", Map.of("company", "C")).text("id");
        assertThat(column(client, "saved")).as("new cards go on top").containsExactly("C", "B", "A");

        // Drop A between C and B over and over: every drop halves the gap until a renumber is needed.
        for (int i = 0; i < 60; i++) {
            String mover = i % 2 == 0 ? a : c;
            client.put("/api/jobs/" + mover + "/position", Map.of("status", "saved", "index", 1));
        }

        assertThat(column(client, "saved")).hasSize(3).doesNotHaveDuplicates();
        client.put("/api/jobs/" + b + "/position", Map.of("status", "saved", "index", 0));
        assertThat(column(client, "saved").getFirst()).isEqualTo("B");
        client.put("/api/jobs/" + b + "/position", Map.of("status", "saved", "index", 99));
        assertThat(column(client, "saved").getLast()).isEqualTo("B");
    }

    @Test
    void invalidInputIsRejectedWithFieldMessages() {
        ApiClient client = newUser();

        ApiClient.Response noTitle = client.post("/api/jobs", Map.of("location", "Cluj"));
        ApiClient.Response scriptLink = client.post("/api/jobs", Map.of("company", "X", "link", "javascript:alert(1)"));
        ApiClient.Response badDate = client.post("/api/jobs", Map.of("company", "X", "appliedOn", "2026-02-31"));
        ApiClient.Response badStatus = client.post("/api/jobs", Map.of("company", "X", "status", "hired"));

        assertThat(noTitle.code()).isEqualTo("missing_title");
        assertThat(scriptLink.code()).isEqualTo("validation_failed");
        assertThat(scriptLink.body().path("errors").get(0).path("field").asString()).isEqualTo("link");
        assertThat(badDate.code()).isEqualTo("invalid_date");
        assertThat(badStatus.status()).isEqualTo(400);
    }

    @Test
    void responsesCarrySecurityHeadersAndARequestId() {
        ApiClient.Response response = newUser().get("/api/board");

        assertThat(response.header("Content-Security-Policy")).contains("default-src 'self'").contains("frame-ancestors 'none'");
        assertThat(response.header("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(response.header("X-Request-Id")).isNotBlank();
    }

    private static List<String> column(ApiClient client, String status) {
        List<String> companies = new ArrayList<>();
        client.get("/api/board").body().path("jobs").forEach(j -> {
            if (j.path("status").asString().equals(status)) {
                companies.add(j.path("company").asString());
            }
        });
        return companies;
    }
}
