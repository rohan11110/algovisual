package com.dsaviz.api.stats;

import com.dsaviz.api.AlgotrackProperties;
import com.dsaviz.trace.Json;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

/**
 * Codeforces' official API (https://codeforces.com/apiHelp): user.info, user.rating and
 * user.status. Calls are spaced out because the API allows about one call every two seconds.
 */
@Component
public class CodeforcesFetcher implements StatsFetcher {

    static final String BASE = "https://codeforces.com/api/";

    /** Problem-rating bands shown as levels, lowest first. */
    static final int[] BANDS = {800, 1200, 1600, 2000, 2400};

    private static final Pattern HANDLE = Pattern.compile("[A-Za-z0-9_.-]{3,24}");

    /** Codeforces tags under the names LeetCode uses, so topics add up across platforms. */
    static final Map<String, String> TOPIC_NAMES = Map.ofEntries(
            Map.entry("dp", "Dynamic Programming"), Map.entry("dsu", "Union Find"), Map.entry("graphs", "Graph"),
            Map.entry("trees", "Tree"), Map.entry("strings", "String"), Map.entry("sortings", "Sorting"),
            Map.entry("bitmasks", "Bit Manipulation"), Map.entry("dfs and similar", "Depth-First Search"),
            Map.entry("shortest paths", "Shortest Path"), Map.entry("games", "Game Theory"), Map.entry("hashing", "Hash Function"),
            Map.entry("probabilities", "Probability"), Map.entry("matrices", "Matrix"), Map.entry("fft", "FFT"),
            Map.entry("2-sat", "2-SAT"), Map.entry("string suffix structures", "Suffix Array"),
            Map.entry("graph matchings", "Graph Matching"), Map.entry("meet-in-the-middle", "Meet in the Middle"),
            Map.entry("schedules", "Scheduling"));

    static String topicName(String tag) {
        String known = TOPIC_NAMES.get(tag);
        if (known != null) return known;
        StringBuilder out = new StringBuilder();
        for (String w : tag.split(" ")) {
            if (w.isEmpty()) continue;
            if (!out.isEmpty()) out.append(' ');
            out.append(w.equals("and") ? w : Character.toUpperCase(w.charAt(0)) + w.substring(1));
        }
        return out.toString();
    }

    private final Transport transport;
    private final Clock clock;
    private final long gapNanos;
    private long lastCall;

    @Autowired
    public CodeforcesFetcher(Transport transport, AlgotrackProperties props) {
        this(transport, Clock.systemUTC(), props.sync().codeforcesCallGap());
    }

    CodeforcesFetcher(Transport transport, Clock clock, Duration gap) {
        this.transport = transport;
        this.clock = clock;
        this.gapNanos = gap.toNanos();
    }

    @Override
    public String platform() {
        return "codeforces";
    }

    @Override
    public Pattern handlePattern() {
        return HANDLE;
    }

    @Override
    public PlatformStats fetch(String handle) throws FetchException {
        String h = URLEncoder.encode(handle, StandardCharsets.UTF_8);
        JsonNode info = call("user.info?handles=" + h, handle).path(0);
        String name = info.path("handle").asString(handle);
        String n = URLEncoder.encode(name, StandardCharsets.UTF_8);
        JsonNode rating = call("user.rating?handle=" + n, handle);
        JsonNode status = call("user.status?handle=" + n, handle);
        return parse(info, rating, status);
    }

    /** One API call, at least the configured gap after the previous one (from any thread). */
    private JsonNode call(String method, String handle) throws FetchException {
        Transport.Response res;
        synchronized (this) {
            long wait = lastCall + gapNanos - System.nanoTime();
            if (lastCall != 0 && wait > 0) {
                try {
                    Thread.sleep(Duration.ofNanos(wait));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw FetchException.unavailable("Codeforces", "interrupted");
                }
            }
            try {
                res = transport.send("GET", URI.create(BASE + method), Map.of(), null);
            } catch (IOException e) {
                throw new FetchException(FetchException.Reason.UNAVAILABLE, "Codeforces is not responding right now; try again later", e);
            } finally {
                lastCall = System.nanoTime();
            }
        }
        JsonNode body;
        try {
            body = Json.MAPPER.readTree(res.body());
        } catch (JacksonException e) {
            throw FetchException.unavailable("Codeforces", "HTTP " + res.status());
        }
        if ("OK".equals(body.path("status").asString(""))) return body.path("result");
        String comment = body.path("comment").asString("");
        if (comment.contains("not found")) throw FetchException.notFound("Codeforces", handle);
        throw FetchException.unavailable("Codeforces", comment.isEmpty() ? "HTTP " + res.status() : comment);
    }

    PlatformStats parse(JsonNode info, JsonNode ratingChanges, JsonNode submissions) {
        String name = info.path("handle").asString("");

        List<PlatformStats.RatingPoint> history = new ArrayList<>();
        for (JsonNode r : ratingChanges.values()) {
            history.add(new PlatformStats.RatingPoint(r.path("ratingUpdateTimeSeconds").asLong(0), r.path("newRating").asInt(0),
                    r.path("contestName").asString(""), r.path("rank").isNumber() ? r.path("rank").asInt() : null));
        }
        PlatformStats.Contest contest = history.isEmpty() && !info.path("rating").isNumber() ? null
                : new PlatformStats.Contest(
                        info.path("rating").isNumber() ? info.path("rating").asInt() : null,
                        info.path("maxRating").isNumber() ? info.path("maxRating").asInt() : null,
                        info.path("rank").asString(null), history.size(), null, null, history);

        // Solved = distinct problems with at least one accepted submission.
        Set<String> seen = new HashSet<>();
        Map<String, Integer> byBand = new LinkedHashMap<>();
        for (String band : bandNames()) byBand.put(band, 0);
        Map<String, Integer> topicCounts = new HashMap<>();
        Map<String, Integer> calendar = new HashMap<>();
        for (JsonNode s : submissions.values()) {
            Calendars.add(calendar, s.path("creationTimeSeconds").asLong(0), 1, clock);
            if (!"OK".equals(s.path("verdict").asString(""))) continue;
            JsonNode p = s.path("problem");
            String key = p.path("contestId").asString(p.path("problemsetName").asString("")) + "/" + p.path("index").asString("");
            if (!seen.add(key)) continue;
            byBand.merge(band(p.path("rating").isNumber() ? p.path("rating").asInt() : null), 1, Integer::sum);
            for (JsonNode t : p.path("tags").values()) {
                String tag = t.asString("");
                if (!tag.isEmpty() && !tag.startsWith("*")) topicCounts.merge(topicName(tag), 1, Integer::sum);
            }
        }
        List<PlatformStats.Level> levels = new ArrayList<>();
        byBand.forEach((band, count) -> {
            if (count > 0 || !band.equals("Unrated")) levels.add(new PlatformStats.Level(band, count, null));
        });

        String avatar = info.path("titlePhoto").asString(info.path("avatar").asString(null));
        return new PlatformStats("codeforces", name, "https://codeforces.com/profile/" + name, avatar, seen.size(), levels,
                contest, Calendars.sorted(calendar), LeetCodeFetcher.topTopics(topicCounts), List.of(), null, List.of(), clock.instant());
    }

    static List<String> bandNames() {
        List<String> names = new ArrayList<>();
        for (int i = 0; i < BANDS.length; i++) {
            names.add(i + 1 < BANDS.length ? BANDS[i] + "–" + (BANDS[i + 1] - 100) : BANDS[i] + "+");
        }
        names.add("Unrated");
        return names;
    }

    static String band(Integer rating) {
        if (rating == null) return "Unrated";
        List<String> names = bandNames();
        for (int i = BANDS.length - 1; i >= 0; i--) if (rating >= BANDS[i]) return names.get(i);
        return names.get(0);
    }
}
