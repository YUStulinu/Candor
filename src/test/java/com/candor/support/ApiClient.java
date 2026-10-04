package com.candor.support;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A browser in miniature: real HTTP against the running server, a cookie jar
 * for the session, and the X-XSRF-TOKEN header on every write — so the tests
 * go through exactly the same security filters as the real front end.
 */
public final class ApiClient {

    private final String base;
    private final JsonMapper json;
    private final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
    private final HttpClient http;

    public ApiClient(int port, JsonMapper json) {
        this.base = "http://localhost:" + port;
        this.json = json;
        this.http = HttpClient.newBuilder().cookieHandler(cookies).connectTimeout(Duration.ofSeconds(5)).build();
        get("/api/auth/csrf");
    }

    public record Response(int status, JsonNode body, HttpResponse<byte[]> raw) {

        public String text(String field) {
            return body.path(field).asString("");
        }

        public String header(String name) {
            return raw.headers().firstValue(name).orElse(null);
        }

        public String code() {
            return text("code");
        }
    }

    public Response get(String path) {
        return send(request(path).GET());
    }

    public Response post(String path, Object body) {
        return send(withJson(request(path), "POST", body));
    }

    public Response put(String path, Object body) {
        return send(withJson(request(path), "PUT", body));
    }

    public Response patch(String path, Object body) {
        return send(withJson(request(path), "PATCH", body));
    }

    public Response delete(String path) {
        return send(request(path).DELETE());
    }

    /** POST without the CSRF header, to prove it is required. */
    public Response postWithoutCsrf(String path, Object body) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/json")
                .POST(BodyPublishers.ofString(json.writeValueAsString(body)));
        return send(builder);
    }

    public Response upload(String path, String filename, byte[] content, Map<String, String> fields) {
        String boundary = "----candor" + UUID.randomUUID();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            for (var field : fields.entrySet()) {
                out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + field.getKey()
                        + "\"\r\n\r\n" + field.getValue() + "\r\n").getBytes(StandardCharsets.UTF_8));
            }
            out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + filename
                    + "\"\r\nContent-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            out.write(content);
            out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return send(request(path)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(BodyPublishers.ofByteArray(out.toByteArray())));
    }

    /** Polls a task until {@code done} holds for it (default: a terminal status). */
    public JsonNode awaitTask(String taskId, Predicate<JsonNode> done) {
        long deadline = System.currentTimeMillis() + 20_000;
        while (System.currentTimeMillis() < deadline) {
            JsonNode task = get("/api/tasks/" + taskId).body();
            if (done.test(task)) {
                return task;
            }
            sleep(100);
        }
        throw new AssertionError("Task " + taskId + " did not finish in time: " + get("/api/tasks/" + taskId).body());
    }

    public JsonNode awaitTask(String taskId) {
        return awaitTask(taskId, t -> Map.of("succeeded", 1, "failed", 1, "cancelled", 1)
                .containsKey(t.path("status").asString("")));
    }

    public boolean hasSessionCookie() {
        return cookies.getCookieStore().getCookies().stream().anyMatch(c -> c.getName().equals("CANDOR_SESSION"));
    }

    private HttpRequest.Builder request(String path) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(30))
                .header("Accept", "application/json");
        String token = cookies.getCookieStore().getCookies().stream()
                .filter(c -> c.getName().equals("XSRF-TOKEN")).map(HttpCookie::getValue).findFirst().orElse(null);
        if (token != null) {
            builder.header("X-XSRF-TOKEN", token);
        }
        return builder;
    }

    private HttpRequest.Builder withJson(HttpRequest.Builder builder, String method, Object body) {
        String payload = body == null ? "" : json.writeValueAsString(body);
        return builder.header("Content-Type", "application/json").method(method, BodyPublishers.ofString(payload));
    }

    private Response send(HttpRequest.Builder builder) {
        try {
            HttpResponse<byte[]> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
            byte[] bytes = response.body();
            JsonNode body = bytes.length == 0 ? json.createObjectNode() : parse(bytes);
            return new Response(response.statusCode(), body, response);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private JsonNode parse(byte[] bytes) {
        try {
            return json.readTree(bytes);
        } catch (RuntimeException notJson) {
            return json.createObjectNode().put("raw", new String(bytes, StandardCharsets.UTF_8));
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
