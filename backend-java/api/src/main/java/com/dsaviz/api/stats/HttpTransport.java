package com.dsaviz.api.stats;

import com.dsaviz.api.AlgotrackProperties;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import org.springframework.stereotype.Component;

/** The real transport: java.net.http with a timeout and a cap on response size. */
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
        try {
            HttpResponse<InputStream> res = client.send(req.build(), HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream in = res.body()) {
                byte[] bytes = in.readNBytes(MAX_RESPONSE_BYTES + 1);
                if (bytes.length > MAX_RESPONSE_BYTES) throw new IOException("response larger than " + MAX_RESPONSE_BYTES + " bytes");
                return new Response(res.statusCode(), new String(bytes, StandardCharsets.UTF_8));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", e);
        }
    }
}
