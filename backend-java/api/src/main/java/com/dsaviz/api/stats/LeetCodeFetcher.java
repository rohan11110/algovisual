package com.dsaviz.api.stats;

import com.dsaviz.trace.Json;
import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

/**
 * LeetCode has no official API; this uses the public GraphQL endpoint its own profile pages use.
 * One request per sync.
 */
@Component
public class LeetCodeFetcher implements StatsFetcher {

    static final URI ENDPOINT = URI.create("https://leetcode.com/graphql");
    static final int MAX_TOPICS = 20;

    private static final Pattern HANDLE = Pattern.compile("[A-Za-z0-9_-]{1,40}");

    static final String QUERY = """
            query algotrack($u: String!, $year: Int!, $lastYear: Int!) {
              allQuestionsCount { difficulty count }
              matchedUser(username: $u) {
                username
                profile { ranking userAvatar }
                submitStatsGlobal { acSubmissionNum { difficulty count } }
                badges { name icon }
                tagProblemCounts {
                  advanced { tagName problemsSolved }
                  intermediate { tagName problemsSolved }
                  fundamental { tagName problemsSolved }
                }
                thisYear: userCalendar(year: $year) { submissionCalendar }
                lastYear: userCalendar(year: $lastYear) { submissionCalendar }
              }
              userContestRanking(username: $u) {
                rating attendedContestsCount globalRanking topPercentage badge { name }
              }
              userContestRankingHistory(username: $u) {
                attended rating ranking contest { title startTime }
              }
              recentAcSubmissionList(username: $u, limit: 20) { titleSlug timestamp }
            }""";

    private final Transport transport;
    private final Clock clock;

    @Autowired
    public LeetCodeFetcher(Transport transport) {
        this(transport, Clock.systemUTC());
    }

    LeetCodeFetcher(Transport transport, Clock clock) {
        this.transport = transport;
        this.clock = clock;
    }

    @Override
    public String platform() {
        return "leetcode";
    }

    @Override
    public Pattern handlePattern() {
        return HANDLE;
    }

    @Override
    public PlatformStats fetch(String handle) throws FetchException {
        int year = LocalDate.now(clock.withZone(ZoneOffset.UTC)).getYear();
        Map<String, Object> request = Map.of("query", QUERY,
                "variables", Map.of("u", handle, "year", year, "lastYear", year - 1));
        Transport.Response res;
        try {
            res = transport.send("POST", ENDPOINT,
                    Map.of("Content-Type", "application/json", "Referer", "https://leetcode.com/"),
                    Json.MAPPER.writeValueAsString(request));
        } catch (IOException e) {
            throw new FetchException(FetchException.Reason.UNAVAILABLE, "LeetCode is not responding right now; try again later", e);
        }
        if (res.status() != 200) throw FetchException.unavailable("LeetCode", "HTTP " + res.status());
        JsonNode data;
        try {
            data = Json.MAPPER.readTree(res.body()).path("data");
        } catch (JacksonException e) {
            throw FetchException.unavailable("LeetCode", "unexpected response");
        }
        JsonNode user = data.path("matchedUser");
        if (user.isMissingNode() || user.isNull()) throw FetchException.notFound("LeetCode", handle);
        return parse(data, user);
    }

    PlatformStats parse(JsonNode data, JsonNode user) {
        String name = user.path("username").asString(null);

        Map<String, Integer> totals = new HashMap<>();
        for (JsonNode n : data.path("allQuestionsCount").values()) {
            totals.put(n.path("difficulty").asString(""), n.path("count").asInt(0));
        }
        int solved = 0;
        List<PlatformStats.Level> levels = new ArrayList<>();
        Map<String, Integer> solvedBy = new HashMap<>();
        for (JsonNode n : user.path("submitStatsGlobal").path("acSubmissionNum").values()) {
            solvedBy.put(n.path("difficulty").asString(""), n.path("count").asInt(0));
        }
        solved = solvedBy.getOrDefault("All", 0);
        for (String d : List.of("Easy", "Medium", "Hard")) {
            levels.add(new PlatformStats.Level(d, solvedBy.getOrDefault(d, 0), totals.get(d)));
        }

        Map<String, Integer> calendar = new HashMap<>();
        for (String key : List.of("lastYear", "thisYear")) {
            String raw = user.path(key).path("submissionCalendar").asString("{}");
            JsonNode days;
            try {
                days = Json.MAPPER.readTree(raw);
            } catch (JacksonException e) {
                continue;
            }
            for (Map.Entry<String, JsonNode> e : days.properties()) {
                try {
                    Calendars.add(calendar, Long.parseLong(e.getKey()), e.getValue().asInt(0), clock);
                } catch (NumberFormatException ignored) {
                    // not a timestamp: skip
                }
            }
        }

        Map<String, Integer> topicCounts = new HashMap<>();
        JsonNode tags = user.path("tagProblemCounts");
        for (String level : List.of("fundamental", "intermediate", "advanced")) {
            for (JsonNode t : tags.path(level).values()) {
                int n = t.path("problemsSolved").asInt(0);
                if (n > 0) topicCounts.merge(t.path("tagName").asString("?"), n, Integer::max);
            }
        }

        List<PlatformStats.Badge> badges = new ArrayList<>();
        for (JsonNode b : user.path("badges").values()) {
            String icon = b.path("icon").asString("");
            if (icon.startsWith("/")) icon = "https://leetcode.com" + icon;
            badges.add(new PlatformStats.Badge(b.path("name").asString("Badge"), icon.isEmpty() ? null : icon));
        }

        JsonNode profile = user.path("profile");
        Integer ranking = profile.path("ranking").isNumber() ? profile.path("ranking").asInt() : null;
        String avatar = profile.path("userAvatar").asString(null);

        List<PlatformStats.Accepted> accepted = new ArrayList<>();
        java.util.Set<String> seenSlugs = new java.util.HashSet<>();
        for (JsonNode a : data.path("recentAcSubmissionList").values()) {
            String slug = a.path("titleSlug").asString("");
            if (!slug.isEmpty() && seenSlugs.add(slug)) accepted.add(new PlatformStats.Accepted(slug, a.path("timestamp").asLong(0)));
        }

        return new PlatformStats("leetcode", name, "https://leetcode.com/u/" + name + "/", avatar, solved, levels,
                contest(data), Calendars.sorted(calendar), topTopics(topicCounts), badges, ranking, accepted, clock.instant());
    }

    private static PlatformStats.Contest contest(JsonNode data) {
        JsonNode r = data.path("userContestRanking");
        if (r.isMissingNode() || r.isNull()) return null;
        List<PlatformStats.RatingPoint> history = new ArrayList<>();
        for (JsonNode h : data.path("userContestRankingHistory").values()) {
            if (!h.path("attended").asBoolean(false)) continue;
            JsonNode c = h.path("contest");
            history.add(new PlatformStats.RatingPoint(c.path("startTime").asLong(0), (int) Math.round(h.path("rating").asDouble(0)),
                    c.path("title").asString(""), h.path("ranking").isNumber() ? h.path("ranking").asInt() : null));
        }
        history.sort(Comparator.comparingLong(PlatformStats.RatingPoint::time));
        Integer rating = r.path("rating").isNumber() ? (int) Math.round(r.path("rating").asDouble()) : null;
        Integer max = history.stream().map(PlatformStats.RatingPoint::rating).max(Integer::compare).orElse(rating);
        String title = r.path("badge").path("name").asString(null);
        return new PlatformStats.Contest(rating, max, title, r.path("attendedContestsCount").asInt(history.size()),
                r.path("globalRanking").isNumber() ? r.path("globalRanking").asInt() : null,
                r.path("topPercentage").isNumber() ? r.path("topPercentage").asDouble() : null, history);
    }

    static Map<String, Integer> topTopics(Map<String, Integer> counts) {
        Map<String, Integer> top = new LinkedHashMap<>();
        counts.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .limit(MAX_TOPICS)
                .forEach(e -> top.put(e.getKey(), e.getValue()));
        return top;
    }
}
