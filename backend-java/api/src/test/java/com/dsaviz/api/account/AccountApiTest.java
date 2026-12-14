package com.dsaviz.api.account;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dsaviz.api.stats.Fixtures;
import com.dsaviz.api.stats.Transport;
import com.dsaviz.trace.Json;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;
import tools.jackson.databind.JsonNode;

/** Accounts and profiles over HTTP, against the in-memory database and a fake LeetCode/Codeforces. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"dsaviz.sandbox.mode=local", "server.address=127.0.0.1", "algotrack.sync.min-refresh-interval=1h"})
class AccountApiTest {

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

    private final HttpClient http = HttpClient.newHttpClient();

    record Res(int status, JsonNode body, String setCookie) {}

    private Res send(String method, String path, Object body, String cookie, boolean csrfHeader) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + env.getProperty("local.server.port") + "/api/v1" + path));
        if (csrfHeader) b.header("X-AlgoTrack", "1");
        if (cookie != null) b.header("Cookie", cookie);
        if (body != null) b.header("Content-Type", "application/json");
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(Json.MAPPER.writeValueAsString(body)));
        HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        JsonNode json = r.body().isEmpty() ? null : Json.MAPPER.readTree(r.body());
        return new Res(r.statusCode(), json, r.headers().firstValue("Set-Cookie").orElse(null));
    }

    private Res send(String method, String path, Object body, String cookie) throws Exception {
        return send(method, path, body, cookie, true);
    }

    /** Registers a fresh user and returns its session cookie ("name=value"). */
    private String register(String username) throws Exception {
        Res r = send("POST", "/auth/register", Map.of("email", username + "@example.com", "username", username,
                "displayName", "User " + username, "password", "correct horse"), null);
        assertEquals(201, r.status(), String.valueOf(r.body()));
        return r.setCookie().split(";")[0];
    }

    private static String unique(String prefix) {
        return prefix + UUID.randomUUID().toString().substring(0, 8);
    }

    @Test
    void registerSignsInWithASecureCookie() throws Exception {
        String name = unique("ann");
        Res r = send("POST", "/auth/register", Map.of("email", name.toUpperCase() + "@Example.com", "username", name,
                "displayName", "Ann", "password", "correct horse"), null);
        assertEquals(201, r.status());
        assertEquals(name + "@example.com", r.body().get("email").stringValue(), "email is stored lower-cased");
        assertTrue(r.setCookie().startsWith("algotrack_session="));
        assertTrue(r.setCookie().contains("HttpOnly"));
        assertTrue(r.setCookie().contains("SameSite=Lax"));
        assertFalse(r.body().has("passwordHash"));

        Res me = send("GET", "/me", null, r.setCookie().split(";")[0]);
        assertEquals(200, me.status());
        assertEquals(name, me.body().get("username").stringValue());
        assertEquals(name, send("GET", "/auth/session", null, r.setCookie().split(";")[0]).body().get("user").get("username").stringValue());
        Res anonymous = send("GET", "/auth/session", null, null);
        assertEquals(200, anonymous.status());
        assertTrue(anonymous.body().get("user").isNull());
    }

    @Test
    void registrationIsValidated() throws Exception {
        String name = unique("bob");
        register(name);
        assertEquals("email_taken", send("POST", "/auth/register", Map.of("email", name + "@example.com", "username", unique("x"),
                "password", "correct horse"), null).body().get("error").stringValue());
        assertEquals("username_taken", send("POST", "/auth/register", Map.of("email", unique("y") + "@example.com", "username", name,
                "password", "correct horse"), null).body().get("error").stringValue());
        assertEquals("username_taken", send("POST", "/auth/register", Map.of("email", unique("z") + "@example.com", "username", "admin",
                "password", "correct horse"), null).body().get("error").stringValue());
        assertEquals(400, send("POST", "/auth/register", Map.of("email", "not-an-email", "username", unique("w"),
                "password", "correct horse"), null).status());
        assertEquals(400, send("POST", "/auth/register", Map.of("email", unique("v") + "@example.com", "username", "Has Space",
                "password", "correct horse"), null).status());
        assertEquals(400, send("POST", "/auth/register", Map.of("email", unique("u") + "@example.com", "username", unique("u"),
                "password", "short"), null).status());
    }

    @Test
    void changesNeedTheCsrfHeader() throws Exception {
        Res r = send("POST", "/auth/register", Map.of("email", unique("c") + "@example.com", "username", unique("c"),
                "password", "correct horse"), null, false);
        assertEquals(403, r.status());
        String cookie = register(unique("csrf"));
        assertEquals(403, send("PUT", "/me/platforms/leetcode", Map.of("handle", "coder_one"), cookie, false).status());
        assertEquals(200, send("GET", "/me", null, cookie, false).status(), "reading needs no header");
    }

    @Test
    void loginByEmailOrUsernameAndLogout() throws Exception {
        String name = unique("dee");
        register(name);
        assertEquals(401, send("POST", "/auth/login", Map.of("login", name, "password", "wrong password"), null).status());
        assertEquals(401, send("POST", "/auth/login", Map.of("login", unique("nobody"), "password", "x"), null).status());

        Res byName = send("POST", "/auth/login", Map.of("login", name.toUpperCase(), "password", "correct horse"), null);
        assertEquals(200, byName.status());
        Res byEmail = send("POST", "/auth/login", Map.of("login", name + "@example.com", "password", "correct horse"), null);
        assertEquals(200, byEmail.status());

        String cookie = byName.setCookie().split(";")[0];
        assertEquals(204, send("POST", "/auth/logout", null, cookie).status());
        assertEquals(401, send("GET", "/me", null, cookie).status(), "the session is gone after logout");
        assertEquals(200, send("GET", "/me", null, byEmail.setCookie().split(";")[0]).status(), "other sessions stay");
    }

    @Test
    void repeatedWrongPasswordsAreThrottled() throws Exception {
        String name = unique("eve");
        register(name);
        for (int i = 0; i < 10; i++) {
            assertEquals(401, send("POST", "/auth/login", Map.of("login", name, "password", "guess " + i), null).status());
        }
        assertEquals(429, send("POST", "/auth/login", Map.of("login", name, "password", "correct horse"), null).status());
    }

    @Test
    void signInIsRequiredForChanges() throws Exception {
        assertEquals(401, send("GET", "/me", null, null).status());
        assertEquals(401, send("PUT", "/me/platforms/leetcode", Map.of("handle", "coder_one"), null).status());
        assertEquals(401, send("GET", "/me", null, "algotrack_session=" + "A".repeat(43)).status());
    }

    @Test
    void linkPlatformsAndShowThemOnThePublicProfile() throws Exception {
        String name = unique("fay");
        String cookie = register(name);

        Res lc = send("PUT", "/me/platforms/leetcode", Map.of("handle", "@coder_one"), cookie);
        assertEquals(200, lc.status(), String.valueOf(lc.body()));
        assertEquals("Coder_One", lc.body().get("handle").stringValue());
        assertEquals(60, lc.body().get("stats").get("solved").asInt());

        Res cf = send("PUT", "/me/platforms/codeforces", Map.of("handle", "cf_user"), cookie);
        assertEquals(200, cf.status(), String.valueOf(cf.body()));

        Res profile = send("GET", "/profiles/" + name.toUpperCase(), null, null);
        assertEquals(200, profile.status());
        assertEquals("User " + name, profile.body().get("displayName").stringValue());
        assertFalse(profile.body().toString().contains("@example.com"), "the public profile never shows the email");
        assertEquals(2, profile.body().get("platforms").size());
        JsonNode first = profile.body().get("platforms").get(0);
        assertEquals("codeforces", first.get("platform").stringValue());
        assertEquals(1534, first.get("stats").get("contest").get("rating").asInt());
        assertNotNull(first.get("syncedAt"));

        assertEquals(429, send("POST", "/me/platforms/leetcode/refresh", null, cookie).status(), "just synced");

        assertEquals(204, send("DELETE", "/me/platforms/codeforces", null, cookie).status());
        assertEquals(1, send("GET", "/profiles/" + name, null, null).body().get("platforms").size());
        assertEquals(404, send("DELETE", "/me/platforms/codeforces", null, cookie).status());
    }

    @Test
    void linkingExplainsBadHandles() throws Exception {
        String cookie = register(unique("gus"));
        Res missing = send("PUT", "/me/platforms/leetcode", Map.of("handle", "nobody_here"), cookie);
        assertEquals(404, missing.status());
        assertEquals("handle_not_found", missing.body().get("error").stringValue());
        Res down = send("PUT", "/me/platforms/leetcode", Map.of("handle", "down_user"), cookie);
        assertEquals(502, down.status());
        assertEquals("platform_unavailable", down.body().get("error").stringValue());
        assertEquals(400, send("PUT", "/me/platforms/codeforces", Map.of("handle", "a b"), cookie).status());
        assertEquals(404, send("PUT", "/me/platforms/hackerrank", Map.of("handle", "x"), cookie).status());
        assertEquals(404, send("GET", "/profiles/" + unique("missing"), null, null).status());
    }

    @Test
    void displayNameCanBeChanged() throws Exception {
        String name = unique("hal");
        String cookie = register(name);
        assertEquals("Hal 9000", send("PATCH", "/me", Map.of("displayName", "  Hal 9000 "), cookie).body().get("displayName").stringValue());
        assertEquals("Hal 9000", send("GET", "/profiles/" + name, null, null).body().get("displayName").stringValue());
        assertEquals(400, send("PATCH", "/me", Map.of("displayName", " "), cookie).status());
    }
}
