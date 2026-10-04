package com.candor.support;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Base for tests that run the whole application — real HTTP, real security
 * filters, real PostgreSQL with row-level security, the real task queue — with
 * only the AI provider replaced by {@link FakeAiGateway}.
 *
 * <p>Every test registers its own fresh users, so tests never see each other's
 * data and need no cleanup, and the Spring context is shared by all of them.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "candor.queue.poll-interval=200ms",
        "candor.queue.retry-base-delay=100ms",
        "candor.queue.retry-max-delay=300ms",
        "candor.rate-limits.api.capacity=100000",
        "candor.rate-limits.auth.capacity=100000",
        "candor.rate-limits.ai.capacity=100000",
        "candor.security.argon2.memory-kib=8192",
        "candor.security.argon2.iterations=1",
        "management.server.port=0"
})
@Import(IntegrationTest.FakeAi.class)
@EnabledIf("com.candor.support.TestDatabase#available")
public abstract class IntegrationTest {

    @TestConfiguration(proxyBeanMethods = false)
    static class FakeAi {

        @Bean
        @Primary
        FakeAiGateway fakeAiGateway() {
            return new FakeAiGateway();
        }
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", TestDatabase::url);
        registry.add("spring.datasource.username", () -> TestDatabase.APP_USER);
        registry.add("spring.datasource.password", () -> TestDatabase.APP_PASSWORD);
        registry.add("spring.flyway.url", TestDatabase::url);
        registry.add("spring.flyway.user", TestDatabase::owner);
        registry.add("spring.flyway.password", TestDatabase::ownerPassword);
        registry.add("spring.flyway.placeholders.app_role", () -> TestDatabase.APP_USER);
    }

    @LocalServerPort
    protected int port;

    @Autowired
    protected JsonMapper json;

    @Autowired
    protected FakeAiGateway ai;

    @BeforeEach
    void resetFakeAi() {
        ai.reset();
    }

    protected ApiClient anonymous() {
        return new ApiClient(port, json);
    }

    /** A brand-new user, registered and logged in. */
    protected ApiClient newUser() {
        return newUser(uniqueEmail());
    }

    protected ApiClient newUser(String email) {
        ApiClient client = anonymous();
        ApiClient.Response response = client.post("/api/auth/register",
                Map.of("email", email, "password", PASSWORD, "displayName", "Test User"));
        assertThat(response.status()).as(response.body().toString()).isEqualTo(201);
        return client;
    }

    protected static final String PASSWORD = "a long enough passphrase";

    protected static String uniqueEmail() {
        return "user-" + UUID.randomUUID() + "@example.com";
    }

    protected static final String JOB_AD = """
            Acme is hiring a Backend Engineer. You will build services in Java and Spring Boot,
            store data in PostgreSQL and ship with Docker. Kubernetes experience is a plus.
            """;

    protected static final String CV_TEXT = """
            Ana Pop
            ana@example.com +40 712 345 678
            Experience
            Backend developer: Java, Spring Boot, PostgreSQL. Built APIs used by 40 teams.
            Education
            BSc Computer Science
            Skills
            Java, SQL, Docker
            """;

    /** Creates a job with a full job ad and returns its id. */
    protected String createJob(ApiClient client, String company) {
        ApiClient.Response response = client.post("/api/jobs",
                Map.of("company", company, "role", "Backend Engineer", "description", JOB_AD));
        assertThat(response.status()).as(response.body().toString()).isEqualTo(201);
        return response.text("id");
    }

    protected String uploadCv(ApiClient client) {
        ApiClient.Response response = client.upload("/api/cvs", "cv.txt",
                CV_TEXT.getBytes(StandardCharsets.UTF_8), Map.of("label", "Backend CV"));
        assertThat(response.status()).as(response.body().toString()).isEqualTo(201);
        return response.text("id");
    }
}
