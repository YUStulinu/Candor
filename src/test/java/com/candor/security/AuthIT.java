package com.candor.security;

import java.util.Map;

import com.candor.support.ApiClient;
import com.candor.support.IntegrationTest;
import com.candor.tenancy.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;

class AuthIT extends IntegrationTest {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate transactions;

    @Test
    void registrationLogsInAndStoresAnArgon2Hash() {
        String email = uniqueEmail();
        ApiClient client = newUser(email.toUpperCase());

        ApiClient.Response me = client.get("/api/auth/me");
        assertThat(me.status()).isEqualTo(200);
        assertThat(me.text("email")).as("emails are stored normalized").isEqualTo(email);
        assertThat(client.hasSessionCookie()).isTrue();

        String hash = jdbc.sql("SELECT password_hash FROM users WHERE email = ?").param(email).query(String.class).single();
        assertThat(hash).startsWith("{argon2}$argon2id$").doesNotContain(PASSWORD);
    }

    @Test
    void anEmailCanOnlyRegisterOnce() {
        String email = uniqueEmail();
        newUser(email);

        ApiClient.Response again = anonymous().post("/api/auth/register",
                Map.of("email", email, "password", PASSWORD, "displayName", "Someone"));

        assertThat(again.status()).isEqualTo(409);
        assertThat(again.code()).isEqualTo("email_taken");
    }

    @Test
    void weakPasswordsAndBadInputAreRejectedWithReadableMessages() {
        ApiClient client = anonymous();

        ApiClient.Response weak = client.post("/api/auth/register",
                Map.of("email", uniqueEmail(), "password", "1234567890", "displayName", "X"));
        ApiClient.Response invalid = client.post("/api/auth/register",
                Map.of("email", "not-an-email", "password", PASSWORD, "displayName", "X"));

        assertThat(weak.status()).isEqualTo(400);
        assertThat(weak.code()).isEqualTo("weak_password");
        assertThat(invalid.status()).isEqualTo(400);
        assertThat(invalid.text("detail")).isEqualTo("Enter a valid email address.");
    }

    @Test
    void wrongPasswordAndUnknownEmailGetTheSameAnswer() {
        String email = uniqueEmail();
        newUser(email);

        ApiClient.Response wrongPassword = anonymous().post("/api/auth/login",
                Map.of("email", email, "password", "not the password"));
        ApiClient.Response unknown = anonymous().post("/api/auth/login",
                Map.of("email", uniqueEmail(), "password", "not the password"));

        assertThat(wrongPassword.status()).isEqualTo(401);
        assertThat(unknown.status()).isEqualTo(401);
        assertThat(wrongPassword.text("detail")).isEqualTo(unknown.text("detail"));
        assertThat(wrongPassword.code()).isEqualTo(unknown.code()).isEqualTo("invalid_credentials");
    }

    @Test
    void theAccountLocksAfterRepeatedFailures() {
        String email = uniqueEmail();
        newUser(email);
        ApiClient attacker = anonymous();
        for (int i = 0; i < 5; i++) {
            attacker.post("/api/auth/login", Map.of("email", email, "password", "guess " + i));
        }

        ApiClient.Response correctButLocked = anonymous().post("/api/auth/login",
                Map.of("email", email, "password", PASSWORD));

        assertThat(correctButLocked.status()).as("even the right password is refused while locked").isEqualTo(401);
        jdbc.sql("UPDATE users SET locked_until = now() - interval '1 second' WHERE email = ?").param(email).update();
        assertThat(anonymous().post("/api/auth/login", Map.of("email", email, "password", PASSWORD)).status())
                .as("works again once the lock has expired").isEqualTo(200);
    }

    @Test
    void writesWithoutTheCsrfTokenAreRefused() {
        ApiClient client = newUser();

        ApiClient.Response response = client.postWithoutCsrf("/api/jobs", Map.of("company", "Acme"));

        assertThat(response.status()).isEqualTo(403);
        assertThat(response.code()).isEqualTo("csrf_invalid");
    }

    @Test
    void apiCallsWithoutASessionGet401NotARedirect() {
        ApiClient.Response response = anonymous().get("/api/board");

        assertThat(response.status()).isEqualTo(401);
        assertThat(response.code()).isEqualTo("unauthenticated");
    }

    @Test
    void logoutEndsTheSession() {
        ApiClient client = newUser();

        assertThat(client.post("/api/auth/logout", null).status()).isEqualTo(204);
        assertThat(client.get("/api/auth/me").status()).isEqualTo(401);
    }

    @Test
    void changingThePasswordSignsOutOtherDevicesOnly() {
        String email = uniqueEmail();
        ApiClient laptop = newUser(email);
        ApiClient phone = anonymous();
        assertThat(phone.post("/api/auth/login", Map.of("email", email, "password", PASSWORD)).status()).isEqualTo(200);

        ApiClient.Response change = laptop.post("/api/auth/password",
                Map.of("currentPassword", PASSWORD, "newPassword", "a brand new passphrase"));

        assertThat(change.status()).isEqualTo(204);
        assertThat(laptop.get("/api/auth/me").status()).as("this device stays logged in").isEqualTo(200);
        assertThat(phone.get("/api/auth/me").status()).as("the other device is signed out").isEqualTo(401);
        assertThat(anonymous().post("/api/auth/login", Map.of("email", email, "password", "a brand new passphrase"))
                .status()).isEqualTo(200);
    }

    @Test
    void deletingTheAccountRemovesEverythingItOwns() {
        String email = uniqueEmail();
        ApiClient client = newUser(email);
        String jobId = createJob(client, "Acme");
        uploadCv(client);
        String userId = client.get("/api/auth/me").text("id");

        ApiClient.Response wrong = client.post("/api/auth/delete-account", Map.of("password", "nope nope nope"));
        ApiClient.Response deleted = client.post("/api/auth/delete-account", Map.of("password", PASSWORD));

        assertThat(wrong.status()).isEqualTo(400);
        assertThat(deleted.status()).isEqualTo(204);
        assertThat(client.get("/api/auth/me").status()).isEqualTo(401);
        assertThat(jdbc.sql("SELECT count(*) FROM users WHERE email = ?").param(email).query(Long.class).single()).isZero();
        // Looking across users needs the system scope (row-level security), in a transaction.
        long leftovers = TenantContext.callAsSystem(() -> transactions.execute(status -> jdbc.sql("""
                SELECT (SELECT count(*) FROM job_applications WHERE user_id = CAST(:u AS uuid))
                     + (SELECT count(*) FROM cvs WHERE user_id = CAST(:u AS uuid))
                     + (SELECT count(*) FROM job_status_history WHERE job_id = CAST(:j AS uuid))
                """).param("u", userId).param("j", jobId).query(Long.class).single()));
        assertThat(leftovers).isZero();
    }
}
