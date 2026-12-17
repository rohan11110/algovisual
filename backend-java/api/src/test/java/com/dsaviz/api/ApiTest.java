package com.dsaviz.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dsaviz.trace.Json;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import tools.jackson.databind.JsonNode;

/**
 * Build-plan step 7: an HTTP request returns a full trace. Uses the local sandbox so the test does
 * not depend on the Docker image; DockerSandboxTest covers the container.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"dsaviz.sandbox.mode=local", "server.address=127.0.0.1"})
class ApiTest {

    @Autowired
    Environment env;

    private final HttpClient http = HttpClient.newHttpClient();

    private String base() {
        return "http://127.0.0.1:" + env.getProperty("local.server.port") + "/api/v1";
    }

    private HttpResponse<String> post(String path, String body) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(base() + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(base() + path)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static String json(String code, String stdin) {
        return Json.MAPPER.writeValueAsString(java.util.Map.of("code", code, "stdin", stdin));
    }

    @Test
    void submitAndFetchAFullTrace() throws Exception {
        String code = """
                public class Main {
                    public static void main(String[] args) {
                        int[] a = {3, 1, 2};
                        int t = a[0]; a[0] = a[1]; a[1] = t;
                        System.out.println(a[0] + " " + a[1]);
                    }
                }
                """;
        HttpResponse<String> submitted = post("/runs", json(code, ""));
        assertEquals(202, submitted.statusCode(), submitted.body());
        JsonNode body = Json.MAPPER.readTree(submitted.body());
        String id = body.get("id").stringValue();
        assertEquals("queued", body.get("status").stringValue());
        assertEquals("/api/v1/runs/" + id, submitted.headers().firstValue("Location").orElseThrow());

        JsonNode run = null;
        for (int i = 0; i < 100; i++) {
            HttpResponse<String> r = get("/runs/" + id);
            assertEquals(200, r.statusCode());
            run = Json.MAPPER.readTree(r.body());
            String status = run.get("status").stringValue();
            if (!status.equals("queued") && !status.equals("running")) break;
            Thread.sleep(100);
        }
        assertEquals("completed", run.get("status").stringValue(), run.toString());
        JsonNode result = run.get("result");
        assertEquals(3, result.get("version").intValue());
        assertEquals("1 3\n", result.get("stdout").stringValue());
        JsonNode events = result.get("events");
        assertTrue(events.size() > 10);
        assertEquals("call", events.get(1).get("type").stringValue());
        boolean swapRecorded = false;
        for (JsonNode e : events) {
            if (e.get("type").stringValue().equals("arrayWrite") && e.get("index").intValue() == 1
                    && e.get("old").intValue() == 1 && e.get("value").intValue() == 3) {
                swapRecorded = true;
            }
        }
        assertTrue(swapRecorded, "array swap missing from trace");
    }

    @Test
    void compileErrorsAreReported() throws Exception {
        String id = Json.MAPPER.readTree(post("/runs", json("public class Main { void main() { int x = ; } }", ""))
                .body()).get("id").stringValue();
        JsonNode run = null;
        for (int i = 0; i < 100; i++) {
            run = Json.MAPPER.readTree(get("/runs/" + id).body());
            if (run.get("status").stringValue().equals("compile_error")) break;
            Thread.sleep(100);
        }
        assertEquals("compile_error", run.get("status").stringValue());
        assertEquals(1, run.get("result").get("compileErrors").get(0).get("line").intValue());
    }

    @Test
    void countsStepsInsteadOfRecordingThemWhenAsked() throws Exception {
        String code = """
                public class Main {
                    static void f(int n) { while (n > 0) n--; }
                    public static void main(String[] args) {
                        f(20000);
                    }
                }
                """;
        String body = Json.MAPPER.writeValueAsString(java.util.Map.of("code", code, "stdin", "", "mode", "count"));
        String id = Json.MAPPER.readTree(post("/runs", body).body()).get("id").stringValue();
        JsonNode run = null;
        for (int i = 0; i < 100; i++) {
            run = Json.MAPPER.readTree(get("/runs/" + id).body());
            if (run.get("status").stringValue().equals("completed")) break;
            Thread.sleep(100);
        }
        assertEquals("completed", run.get("status").stringValue(), run.toString());
        assertEquals(0, run.get("result").get("events").size());
        JsonNode count = run.get("result").get("counts").get(0);
        assertEquals(4, count.get("line").intValue());
        assertTrue(count.get("steps").longValue() >= 20_000, count.toString());
    }

    @Test
    void badRequestsAreRejected() throws Exception {
        assertEquals(400, post("/runs", "{\"code\":\"class A {}\",\"mode\":\"fast\"}").statusCode());
        assertEquals(400, post("/runs", "not json").statusCode());
        assertEquals(400, post("/runs", "{}").statusCode());
        assertEquals(400, post("/runs", json("   ", "")).statusCode());
        HttpResponse<String> tooBig = post("/runs", json("x".repeat(60 * 1024), ""));
        assertEquals(413, tooBig.statusCode());
        assertEquals("code_too_large", Json.MAPPER.readTree(tooBig.body()).get("error").stringValue());
        assertEquals(413, post("/runs", json("class A {}", "y".repeat(70 * 1024))).statusCode());
        assertEquals(413, post("/runs", json("x".repeat(600 * 1024), "")).statusCode());
    }

    @Test
    void unknownRunsAre404() throws Exception {
        assertEquals(404, get("/runs/00000000-0000-0000-0000-000000000000").statusCode());
        assertEquals(404, get("/runs/../../etc/passwd").statusCode());
        assertEquals(404, get("/runs/not-a-uuid").statusCode());
    }

    @Test
    void healthReportsTheSandbox() throws Exception {
        HttpResponse<String> r = get("/health");
        assertEquals(200, r.statusCode());
        JsonNode h = Json.MAPPER.readTree(r.body());
        assertEquals("ok", h.get("status").stringValue());
        assertTrue(h.get("sandbox").stringValue().contains("UNSANDBOXED"));
    }

    @Test
    void errorsDoNotLeakInternals() throws Exception {
        HttpResponse<String> r = post("/runs", "{\"code\": [1,2,3]}");
        assertEquals(400, r.statusCode());
        assertFalse(r.body().contains("Exception"), r.body());
    }

    @Test
    void localModeRefusesNonLoopbackAddresses() {
        assertTrue(WorkerConfiguration.isLoopback("127.0.0.1"));
        assertTrue(WorkerConfiguration.isLoopback("::1"));
        assertFalse(WorkerConfiguration.isLoopback("0.0.0.0"));
        assertFalse(WorkerConfiguration.isLoopback(""));
        assertThrows(IllegalStateException.class, () -> new WorkerConfiguration().sandbox(
                new com.dsaviz.worker.SandboxSettings("local", null, null, null, null, null, 0, 0, 0, 0,
                        java.time.Duration.ofSeconds(1), java.time.Duration.ofSeconds(1), 1),
                new org.springframework.mock.env.MockEnvironment().withProperty("server.address", "0.0.0.0")));
    }
}
