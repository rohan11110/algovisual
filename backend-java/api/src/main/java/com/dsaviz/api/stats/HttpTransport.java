package com.dsaviz.api.stats;

import com.dsaviz.api.AlgotrackProperties;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.stereotype.Component;

/**
 * The real transport: java.net.http with a cap on response size and two time limits. The request's own
 * timeout ends when the headers arrive, so a server that then stalls is stopped by a limit on the
 * whole exchange, twice as long.
 */
@Component
public class HttpTransport implements Transport {

    /** Codeforces' full submission list for a very active user is a few MB. */
    static final int MAX_RESPONSE_BYTES = 48 * 1024 * 1024;

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    private final Duration timeout;

    public HttpTransport(AlgotrackProperties props) {
        this.timeout = props.sync().timeout();
    }

    @Override
    public Response send(String method, URI uri, Map<String, String> headers, String body) throws IOException {
        HttpRequest.Builder req = HttpRequest.newBuilder(uri).timeout(timeout)
                .header("User-Agent", "AlgoTrack/0.1 (coding profile tracker)")
                .header("Accept", "application/json");
        headers.forEach(req::header);
        req.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        CompletableFuture<HttpResponse<byte[]>> exchange = client.sendAsync(req.build(),
                HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofByteArray(), MAX_RESPONSE_BYTES));
        try {
            HttpResponse<byte[]> res = exchange.get(timeout.multipliedBy(2).toMillis(), TimeUnit.MILLISECONDS);
            return new Response(res.statusCode(), new String(res.body(), StandardCharsets.UTF_8));
        } catch (TimeoutException e) {
            exchange.cancel(true); // also closes the connection
            throw new IOException("the response did not arrive in time", e);
        } catch (ExecutionException e) {
            throw e.getCause() instanceof IOException io ? io : new IOException(e.getCause());
        } catch (InterruptedException e) {
            exchange.cancel(true);
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", e);
        }
    }
}
