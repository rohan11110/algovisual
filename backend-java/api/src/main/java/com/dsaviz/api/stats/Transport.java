package com.dsaviz.api.stats;

import java.io.IOException;
import java.net.URI;
import java.util.Map;

/** Sends one HTTP request to a coding platform. Tests replace it with recorded responses. */
@FunctionalInterface
public interface Transport {

    record Response(int status, String body) {}

    /** @param body null for GET */
    Response send(String method, URI uri, Map<String, String> headers, String body) throws IOException;
}
