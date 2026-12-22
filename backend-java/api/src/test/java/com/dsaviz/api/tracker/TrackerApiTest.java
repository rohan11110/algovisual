package com.dsaviz.api.tracker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dsaviz.api.stats.Fixtures;
import com.dsaviz.api.stats.Transport;
import com.dsaviz.trace.Json;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;
import tools.jackson.databind.JsonNode;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"dsaviz.sandbox.mode=local", "server.address=127.0.0.1"})
class TrackerApiTest {

    @TestConfiguration
    static class FakePlatforms {
        @Bean
        @Primary
        Transport fakeTransport() {
            return Fixtures.transport();
        }
    }

    @Autowired
    Environment env;

    @Autowired
    Sheets sheets;

    private final HttpClient http = HttpClient.newHttpClient();

    record Res(int status, JsonNode body, String setCookie) {}

    private Res send(String method, String path, Object body, String cookie) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + env.getProperty("local.server.port") + "/api/v1" + path))
                .header("X-AlgoTrack", "1");
        if (cookie != null) b.header("Cookie", cookie);
        if (body != null) b.header("Content-Type", "application/json");
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(Json.MAPPER.writeValueAsString(body)));
        HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        return new Res(r.statusCode(), r.body().isEmpty() ? null : Json.MAPPER.readTree(r.body()),
                r.headers().firstValue("Set-Cookie").orElse(null));
    }

    private String signUp() throws Exception {
        String name = "t" + UUID.randomUUID().toString().substring(0, 8);
        Res r = send("POST", "/auth/register", Map.of("email", name + "@example.com", "username", name, "password", "correct horse"), null);
        assertEquals(201, r.status());
        return r.setCookie().split(";")[0];
    }

    @Test
    void theCoreSheetIsCompleteAndConsistent() {
        Sheets.Sheet core = sheets.sheet("core").orElseThrow();
        assertEquals("Core Patterns", core.title());
        assertTrue(core.size() >= 100);
        Set<String> slugs = new HashSet<>();
        for (Sheets.Section s : core.sections()) {
            for (Sheets.Problem p : s.problems()) {
                assertTrue(slugs.add(p.slug()), "listed twice: " + p.slug());
                assertTrue(Set.of("Easy", "Medium", "Hard").contains(p.difficulty()), p.slug());
                assertTrue(p.number() > 0 && !p.title().isBlank() && !p.exampleInput().isBlank(), p.slug());
                assertTrue(p.template().contains("class "), p.slug());
            }
        }
    }

    @Test
    void sheetsAndProblemsArePublic() throws Exception {
        Res list = send("GET", "/sheets", null, null);
        assertEquals(200, list.status());
        assertEquals("core", list.body().get(0).get("id").stringValue());

        Res sheet = send("GET", "/sheets/core", null, null);
        JsonNode first = sheet.body().get("sections").get(0).get("problems").get(0);
        assertEquals("two-sum", first.get("slug").stringValue());
        assertEquals("https://leetcode.com/problems/two-sum/", first.get("url").stringValue());
        assertFalse(first.has("template"), "listings stay small; the template comes with the problem");

        Res problem = send("GET", "/problems/two-sum", null, null);
        assertEquals(1, problem.body().get("number").asInt());
        assertTrue(problem.body().get("template").stringValue().contains("twoSum"));
        assertEquals("[2,7,11,15]\n9", problem.body().get("exampleInput").stringValue());
        assertEquals("Arrays & Hashing", problem.body().get("section").stringValue());

        assertEquals(404, send("GET", "/problems/not-a-problem", null, null).status());
        assertEquals(404, send("GET", "/sheets/nope", null, null).status());
    }

    @Test
    void progressNeedsSignIn() throws Exception {
        assertEquals(401, send("GET", "/me/progress", null, null).status());
        assertEquals(401, send("PUT", "/me/progress/two-sum", Map.of("solved", true), null).status());
    }

    @Test
    void tickStarNoteAndSaveCode() throws Exception {
        String me = signUp();
        Res solved = send("PUT", "/me/progress/two-sum", Map.of("solved", true), me);
        assertEquals(200, solved.status());
        assertTrue(solved.body().get("solved").asBoolean());
        assertEquals("manual", solved.body().get("source").stringValue());

        send("PUT", "/me/progress/two-sum", Map.of("revisit", true, "note", "hash map of complements"), me);
        send("PUT", "/me/progress/two-sum", Map.of("code", "class Solution {}"), me);
        Res one = send("GET", "/me/progress/two-sum", null, me);
        assertTrue(one.body().get("solved").asBoolean(), "earlier fields are kept");
        assertTrue(one.body().get("revisit").asBoolean());
        assertEquals("hash map of complements", one.body().get("note").stringValue());
        assertEquals("class Solution {}", one.body().get("code").stringValue());

        JsonNode all = send("GET", "/me/progress", null, me).body();
        assertTrue(all.get("two-sum").get("hasCode").asBoolean());
        assertTrue(all.get("two-sum").get("code").isNull(), "the list does not carry code");

        send("PUT", "/me/progress/two-sum", Map.of("solved", false, "revisit", false, "note", "", "code", ""), me);
        assertFalse(send("GET", "/me/progress", null, me).body().has("two-sum"), "an entry with nothing set is removed");
    }

    @Test
    void updatesAreValidated() throws Exception {
        String me = signUp();
        assertEquals(404, send("PUT", "/me/progress/not-a-problem", Map.of("solved", true), me).status());
        assertEquals(400, send("PUT", "/me/progress/two-sum", Map.of("note", "x".repeat(2001)), me).status());
        assertEquals(400, send("PUT", "/me/progress/two-sum", Map.of("code", "x".repeat(51 * 1024)), me).status());
    }

    @Test
    void linkingLeetCodeTicksOffRecentlyAcceptedSheetProblems() throws Exception {
        String me = signUp();
        assertEquals(200, send("PUT", "/me/platforms/leetcode", Map.of("handle", "coder_one"), me).status());
        JsonNode all = send("GET", "/me/progress", null, me).body();
        Set<String> tracked = new HashSet<>();
        all.properties().forEach(e -> tracked.add(e.getKey()));
        assertEquals(Set.of("two-sum"), tracked, "only sheet problems are tracked");
        assertEquals("leetcode", all.get("two-sum").get("source").stringValue());
        assertEquals("2026-12-10T09:00:00Z", all.get("two-sum").get("solvedAt").stringValue(), "when LeetCode accepted it");
    }

    @Test
    void autoTickKeepsWhatTheUserWrote() throws Exception {
        String me = signUp();
        send("PUT", "/me/progress/two-sum", Map.of("note", "mine", "revisit", true), me);
        send("PUT", "/me/platforms/leetcode", Map.of("handle", "coder_one"), me);
        JsonNode e = send("GET", "/me/progress/two-sum", null, me).body();
        assertTrue(e.get("solved").asBoolean());
        assertEquals("mine", e.get("note").stringValue());
        assertTrue(e.get("revisit").asBoolean());
        assertTrue(e.get("code").isNull());
    }

    /** Sends all the changes to one problem at the same moment. */
    private void atOnce(ExecutorService pool, String slug, String me, List<Map<String, Object>> changes) throws Exception {
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> sent = changes.stream().map(c -> pool.submit(() -> {
            go.await();
            return send("PUT", "/me/progress/" + slug, c, me).status();
        })).toList();
        go.countDown();
        for (Future<Integer> f : sent) assertEquals(200, f.get());
    }

    @Test
    void changesSentAtOnceAreAllKept() throws Exception {
        String me = signUp();
        List<String> slugs = sheets.sheet("core").orElseThrow().sections().stream()
                .flatMap(s -> s.problems().stream()).map(Sheets.Problem::slug).limit(40).toList();
        try (ExecutorService pool = Executors.newFixedThreadPool(4)) {
            for (String slug : slugs) {
                atOnce(pool, slug, me, List.of(Map.of("solved", true), Map.of("revisit", true), Map.of("note", "mine"), Map.of("code", "class A {}")));
                JsonNode e = send("GET", "/me/progress/" + slug, null, me).body();
                assertTrue(e.get("solved").asBoolean(), slug);
                assertTrue(e.get("revisit").asBoolean(), slug);
                assertEquals("mine", e.get("note").asString(), slug);
                assertEquals("class A {}", e.get("code").asString(), slug);
                // Clearing everything at once removes the entry, whatever the order; one that stays is kept.
                atOnce(pool, slug, me, List.of(Map.of("solved", false), Map.of("revisit", false), Map.of("note", "kept"), Map.of("code", "")));
                e = send("GET", "/me/progress/" + slug, null, me).body();
                assertFalse(e.get("solved").asBoolean(), slug);
                assertFalse(e.get("revisit").asBoolean(), slug);
                assertEquals("kept", e.get("note").asString(), slug);
                // Deleting the entry while something new is written to it.
                atOnce(pool, slug, me, List.of(Map.of("note", ""), Map.of("solved", true)));
                e = send("GET", "/me/progress/" + slug, null, me).body();
                assertTrue(e.get("solved").asBoolean(), slug);
                assertTrue(e.get("note").isNull(), slug);
            }
        }
    }
}
