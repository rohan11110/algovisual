package com.dsaviz.api.account;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.dsaviz.trace.Json;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;

/** Limits that must hold for requests sent at once, oversized or with unusual characters. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"dsaviz.sandbox.mode=local", "server.address=127.0.0.1"})
class AccountSafetyTest {

    @Autowired
    Environment env;

    private final HttpClient http = HttpClient.newHttpClient();

    private HttpRequest request(String method, String path, BodyPublisher body) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + env.getProperty("local.server.port") + "/api/v1" + path))
                .header("X-AlgoTrack", "1").header("Content-Type", "application/json").method(method, body).build();
    }

    private static BodyPublisher json(Object body) {
        return BodyPublishers.ofString(Json.MAPPER.writeValueAsString(body));
    }

    private int status(String method, String path, BodyPublisher body) throws Exception {
        return http.send(request(method, path, body), HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    private static String unique(String prefix) {
        return prefix + UUID.randomUUID().toString().substring(0, 8);
    }

    private int register(String name, String password) throws Exception {
        return status("POST", "/auth/register", json(Map.of("email", name + "@example.com", "username", name, "password", password)));
    }

    @Test
    void wrongPasswordsSentAtOnceAreCountedToo() throws Exception {
        String name = unique("con");
        assertEquals(201, register(name, "correct horse"));
        List<CompletableFuture<Integer>> tries = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            tries.add(http.sendAsync(request("POST", "/auth/login", json(Map.of("login", name, "password", "guess " + i))),
                    HttpResponse.BodyHandlers.discarding()).thenApply(HttpResponse::statusCode));
        }
        List<Integer> got = tries.stream().map(CompletableFuture::join).toList();
        assertEquals(10, got.stream().filter(s -> s == 401).count(), got.toString());
        assertEquals(30, got.stream().filter(s -> s == 429).count(), got.toString());
    }

    @Test
    void signingInDoesNotUseUpTheLimit() throws Exception {
        String name = unique("often");
        assertEquals(201, register(name, "correct horse"));
        for (int i = 0; i < 60; i++) {
            assertEquals(200, status("POST", "/auth/login", json(Map.of("login", name, "password", "correct horse"))), "sign-in " + i);
        }
    }

    @Test
    void passwordsAreMeasuredInBytes() throws Exception {
        assertEquals(400, register(unique("long"), "é".repeat(37)), "74 bytes");
        assertEquals(400, register(unique("long"), "a".repeat(73)));
        String name = unique("fits");
        String password = "é".repeat(36);
        assertEquals(201, register(name, password), "72 bytes");
        assertEquals(200, status("POST", "/auth/login", json(Map.of("login", name, "password", password))));
        assertEquals(401, status("POST", "/auth/login", json(Map.of("login", name, "password", "é".repeat(60)))), "too long is just wrong");
    }

    @Test
    void everyKindOfRequestHasASizeLimit() throws Exception {
        String large = "{\"code\":\"" + "x".repeat(600 * 1024) + "\"}";
        for (String method : List.of("POST", "PUT", "PATCH", "DELETE")) {
            assertEquals(413, status(method, "/me/progress/two-sum", BodyPublishers.ofString(large)), method);
            // Without a declared length the body would have to be read to find out how long it is.
            assertEquals(411, status(method, "/me/progress/two-sum",
                    BodyPublishers.fromPublisher(BodyPublishers.ofString("{}"))), method + " chunked");
        }
        assertEquals(401, status("DELETE", "/me/platforms/leetcode", BodyPublishers.noBody()), "no body needs no length");
    }
}
