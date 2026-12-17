package com.dsaviz.api.stats;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.dsaviz.api.AlgotrackProperties;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.Test;

/** The real HTTP client against a local server that misbehaves. */
class HttpTransportTest {

    private final HttpTransport transport = new HttpTransport(new AlgotrackProperties(null,
            new AlgotrackProperties.Sync(Duration.ofHours(1), Duration.ofMinutes(1), Duration.ofMillis(300), Duration.ZERO)));

    /** Answers one request with {@code response}; keeps the connection open until {@code done}. */
    private static ServerSocket serve(String response, CountDownLatch done) throws IOException {
        ServerSocket server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
        Thread.ofPlatform().daemon().start(() -> {
            try (Socket s = server.accept()) {
                s.getInputStream().read(new byte[8192]);
                OutputStream out = s.getOutputStream();
                out.write(response.getBytes(StandardCharsets.UTF_8));
                out.flush();
                done.await();
            } catch (IOException | InterruptedException e) {
                // the test is over
            }
        });
        return server;
    }

    private Transport.Response get(ServerSocket server) throws IOException {
        return transport.send("GET", URI.create("http://127.0.0.1:" + server.getLocalPort() + "/"), Map.of(), null);
    }

    @Test
    void readsAResponse() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        try (ServerSocket server = serve("HTTP/1.1 404 Not Found\r\nContent-Length: 5\r\n\r\nhéy!", done)) {
            assertEquals(new Transport.Response(404, "héy!"), get(server));
        } finally {
            done.countDown();
        }
    }

    @Test
    void givesUpWhenTheBodyStalls() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        try (ServerSocket server = serve("HTTP/1.1 200 OK\r\nContent-Length: 1000\r\n\r\n{\"half\":", done)) {
            assertTimeoutPreemptively(Duration.ofSeconds(5), () -> assertThrows(IOException.class, () -> get(server)));
        } finally {
            done.countDown();
        }
    }

    @Test
    void givesUpWhenNothingIsAnswered() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        try (ServerSocket server = serve("", done)) {
            assertTimeoutPreemptively(Duration.ofSeconds(5), () -> assertThrows(IOException.class, () -> get(server)));
        } finally {
            done.countDown();
        }
    }
}
