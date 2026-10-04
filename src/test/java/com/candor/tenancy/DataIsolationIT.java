package com.candor.tenancy;

import java.util.Map;
import java.util.UUID;

import com.candor.support.ApiClient;
import com.candor.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * One user must never see or touch another user's data — checked twice: through
 * the API (application-level filtering), and directly in PostgreSQL with
 * deliberately unfiltered SQL (row-level security, the second layer).
 */
class DataIsolationIT extends IntegrationTest {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate transactions;

    @Test
    void anotherUsersJobsAndCvsAreInvisibleThroughTheApi() {
        ApiClient alice = newUser();
        ApiClient bob = newUser();
        String jobId = createJob(alice, "Alice Corp");
        String cvId = uploadCv(alice);

        assertThat(bob.get("/api/jobs/" + jobId).status()).isEqualTo(404);
        assertThat(bob.patch("/api/jobs/" + jobId, Map.of("company", "Hacked")).status()).isEqualTo(404);
        assertThat(bob.put("/api/jobs/" + jobId + "/position", Map.of("status", "offer", "index", 0)).status()).isEqualTo(404);
        assertThat(bob.delete("/api/jobs/" + jobId).status()).isEqualTo(404);
        assertThat(bob.get("/api/cvs/" + cvId).status()).isEqualTo(404);
        assertThat(bob.delete("/api/cvs/" + cvId).status()).isEqualTo(404);
        assertThat(bob.post("/api/jobs/" + jobId + "/analysis", Map.of()).status()).isEqualTo(404);
        assertThat(bob.get("/api/board").body().path("jobs")).isEmpty();

        assertThat(alice.get("/api/jobs/" + jobId).text("company")).as("untouched").isEqualTo("Alice Corp");
    }

    @Test
    void aUserCannotAttachSomeoneElsesCvToTheirJob() {
        ApiClient alice = newUser();
        ApiClient bob = newUser();
        String aliceCv = uploadCv(alice);
        String bobJob = createJob(bob, "Bob Corp");

        ApiClient.Response response = bob.patch("/api/jobs/" + bobJob, Map.of("cvId", aliceCv));

        assertThat(response.status()).isEqualTo(404);
    }

    @Test
    void anotherUsersAiTasksAreInvisible() {
        ApiClient alice = newUser();
        uploadCv(alice);
        String jobId = createJob(alice, "Alice Corp");
        String taskId = alice.post("/api/jobs/" + jobId + "/analysis", Map.of()).text("id");

        ApiClient bob = newUser();
        assertThat(bob.get("/api/tasks/" + taskId).status()).isEqualTo(404);
        assertThat(bob.post("/api/tasks/" + taskId + "/cancel", null).status()).isEqualTo(404);
    }

    @Test
    void rowLevelSecurityHidesOtherUsersRowsEvenFromUnfilteredSql() {
        ApiClient alice = newUser();
        ApiClient bob = newUser();
        createJob(alice, "Alice Corp");
        createJob(bob, "Bob Corp");
        UUID bobId = UUID.fromString(bob.get("/api/auth/me").text("id"));

        // No WHERE clause at all — only the policy stands between Bob and Alice's rows.
        String everyCompany = "SELECT string_agg(company, ',') FROM job_applications";
        String seenByBob = TenantContext.callAs(bobId, () -> transactions.execute(s ->
                jdbc.sql(everyCompany).query(String.class).single()));

        assertThat(seenByBob).isEqualTo("Bob Corp");
    }

    @Test
    void userDataCannotBeReadWithoutAScopeAtAll() {
        createJob(newUser(), "Somebody's Corp");

        // Neither inside a transaction without a scope, nor outside any transaction: both fail loudly.
        assertThatThrownBy(() -> transactions.execute(s ->
                jdbc.sql("SELECT count(*) FROM job_applications").query(Long.class).single()))
                .isInstanceOf(DataAccessException.class)
                .rootCause().hasMessageContaining("No tenant scope");
        assertThatThrownBy(() -> jdbc.sql("SELECT count(*) FROM cvs").query(Long.class).single())
                .isInstanceOf(DataAccessException.class)
                .rootCause().hasMessageContaining("No tenant scope");
    }

    @Test
    void rowLevelSecurityRefusesWritingRowsForAnotherUser() {
        ApiClient alice = newUser();
        ApiClient bob = newUser();
        UUID aliceId = UUID.fromString(alice.get("/api/auth/me").text("id"));
        UUID bobId = UUID.fromString(bob.get("/api/auth/me").text("id"));

        assertThatThrownBy(() -> TenantContext.runAs(bobId, () -> transactions.executeWithoutResult(s ->
                jdbc.sql("""
                        INSERT INTO job_applications (id, user_id, company, status, sort_order, created_at, updated_at)
                        VALUES (gen_random_uuid(), :owner, 'Planted', 'saved', 0, now(), now())
                        """).param("owner", aliceId).update())))
                .isInstanceOf(DataAccessException.class)
                .rootCause().hasMessageContaining("violates row-level security policy");
    }

    @Test
    void theScopeDoesNotLeakIntoTheNextTransactionOnAPooledConnection() {
        ApiClient bob = newUser();
        createJob(bob, "Bob Corp");
        UUID bobId = UUID.fromString(bob.get("/api/auth/me").text("id"));

        // Ten scoped transactions, then unscoped ones: with a pool of 10 these reuse the same connections.
        for (int i = 0; i < 10; i++) {
            TenantContext.runAs(bobId, () -> transactions.executeWithoutResult(s ->
                    jdbc.sql("SELECT count(*) FROM job_applications").query(Long.class).single()));
        }
        for (int i = 0; i < 10; i++) {
            assertThatThrownBy(() -> transactions.execute(s ->
                    jdbc.sql("SELECT count(*) FROM job_applications").query(Long.class).single()))
                    .as("Bob's scope must not survive on the pooled connection")
                    .rootCause().hasMessageContaining("No tenant scope");
        }
    }
}
