package com.dsaviz.api.stats;

import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;

/** Hand-written platform responses for made-up users, shaped like the real APIs' answers. */
public final class Fixtures {

    /** "Now" for the fetcher tests. */
    public static final Instant NOW = Instant.parse("2026-12-12T08:00:00Z");
    public static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private Fixtures() {}

    static long day(String date) {
        return LocalDate.parse(date).atStartOfDay(ZoneOffset.UTC).toEpochSecond();
    }

    static long at(String date, int hour) {
        return day(date) + hour * 3600L;
    }

    /** LeetCode GraphQL answer for "coder_one". */
    public static String leetcodeUser() {
        String thisYear = "{\\\"%d\\\": 3, \\\"%d\\\": 2}".formatted(day("2026-12-10"), day("2026-01-05"));
        String lastYear = "{\\\"%d\\\": 4, \\\"%d\\\": 9}".formatted(day("2025-12-20"), day("2025-11-01"));
        return """
                {"data": {
                  "allQuestionsCount": [{"difficulty": "All", "count": 3000}, {"difficulty": "Easy", "count": 800},
                                        {"difficulty": "Medium", "count": 1600}, {"difficulty": "Hard", "count": 600}],
                  "matchedUser": {
                    "username": "Coder_One",
                    "profile": {"ranking": 12345, "userAvatar": "https://assets.example/avatar.png"},
                    "submitStatsGlobal": {"acSubmissionNum": [{"difficulty": "All", "count": 60}, {"difficulty": "Easy", "count": 30},
                                                              {"difficulty": "Medium", "count": 25}, {"difficulty": "Hard", "count": 5}]},
                    "badges": [{"name": "50 Days Badge", "icon": "/static/images/badges/50.png"}],
                    "tagProblemCounts": {
                      "advanced": [{"tagName": "Dynamic Programming", "problemsSolved": 12}, {"tagName": "Trie", "problemsSolved": 0}],
                      "intermediate": [{"tagName": "Hash Table", "problemsSolved": 20}],
                      "fundamental": [{"tagName": "Array", "problemsSolved": 40}, {"tagName": "String", "problemsSolved": 12}]
                    },
                    "thisYear": {"submissionCalendar": "%s"},
                    "lastYear": {"submissionCalendar": "%s"}
                  },
                  "userContestRanking": {"rating": 1687.4, "attendedContestsCount": 3, "globalRanking": 50000,
                                         "topPercentage": 22.5, "badge": null},
                  "recentAcSubmissionList": [{"titleSlug": "two-sum", "timestamp": "%d"}, {"titleSlug": "not-in-any-sheet", "timestamp": "%d"},
                                             {"titleSlug": "two-sum", "timestamp": "%d"}],
                  "userContestRankingHistory": [
                    {"attended": true, "rating": 1500.0, "ranking": 9000, "contest": {"title": "Weekly Contest 400", "startTime": %d}},
                    {"attended": false, "rating": 1500.0, "ranking": 0, "contest": {"title": "Weekly Contest 401", "startTime": %d}},
                    {"attended": true, "rating": 1720.6, "ranking": 2000, "contest": {"title": "Weekly Contest 402", "startTime": %d}},
                    {"attended": true, "rating": 1687.4, "ranking": 4000, "contest": {"title": "Biweekly Contest 140", "startTime": %d}}
                  ]
                }}""".formatted(thisYear, lastYear, at("2026-12-10", 9), at("2026-12-09", 9), at("2026-12-01", 9), at("2026-06-01", 2), at("2026-06-08", 2), at("2026-06-15", 2), at("2026-06-20", 14));
    }

    public static String leetcodeNoSuchUser() {
        return """
                {"errors": [{"message": "That user does not exist."}],
                 "data": {"allQuestionsCount": [], "matchedUser": null, "userContestRanking": null, "userContestRankingHistory": null}}""";
    }

    public static String codeforcesInfo() {
        return """
                {"status": "OK", "result": [{"handle": "Cf_User", "rating": 1534, "maxRating": 1602, "rank": "specialist",
                  "maxRank": "expert", "avatar": "https://userpic.example/a.jpg", "titlePhoto": "https://userpic.example/t.jpg"}]}""";
    }

    public static String codeforcesRating() {
        return """
                {"status": "OK", "result": [
                  {"contestId": 1, "contestName": "Round 1", "rank": 900, "ratingUpdateTimeSeconds": %d, "oldRating": 0, "newRating": 1400},
                  {"contestId": 2, "contestName": "Round 2", "rank": 300, "ratingUpdateTimeSeconds": %d, "oldRating": 1400, "newRating": 1602},
                  {"contestId": 3, "contestName": "Round 3", "rank": 1500, "ratingUpdateTimeSeconds": %d, "oldRating": 1602, "newRating": 1534}
                ]}""".formatted(at("2026-03-01", 18), at("2026-05-01", 18), at("2026-09-01", 18));
    }

    /** Problem 1A solved twice, 1B wrong then right, 2C wrong only, a gym problem, one old submission. */
    public static String codeforcesStatus() {
        return """
                {"status": "OK", "result": [
                  {"creationTimeSeconds": %d, "verdict": "OK", "problem": {"contestId": 1, "index": "A", "rating": 800, "tags": ["math", "*special"]}},
                  {"creationTimeSeconds": %d, "verdict": "OK", "problem": {"contestId": 1, "index": "A", "rating": 800, "tags": ["math"]}},
                  {"creationTimeSeconds": %d, "verdict": "WRONG_ANSWER", "problem": {"contestId": 1, "index": "B", "rating": 1700, "tags": ["greedy"]}},
                  {"creationTimeSeconds": %d, "verdict": "OK", "problem": {"contestId": 1, "index": "B", "rating": 1700, "tags": ["greedy", "math"]}},
                  {"creationTimeSeconds": %d, "verdict": "WRONG_ANSWER", "problem": {"contestId": 2, "index": "C", "rating": 2500, "tags": ["dp"]}},
                  {"creationTimeSeconds": %d, "verdict": "OK", "problem": {"problemsetName": "acmsguru", "index": "100", "tags": []}},
                  {"creationTimeSeconds": %d, "verdict": "OK", "problem": {"contestId": 9, "index": "A", "rating": 2400, "tags": ["dp"]}}
                ]}""".formatted(at("2026-12-11", 10), at("2026-12-11", 11), at("2026-12-10", 9), at("2026-12-10", 10),
                at("2026-11-01", 10), at("2026-10-01", 10), at("2024-01-01", 10));
    }

    public static String codeforcesNotFound(String handle) {
        return "{\"status\": \"FAILED\", \"comment\": \"handles: User with handle " + handle + " not found\"}";
    }

    /**
     * A fake platform: LeetCode knows "coder_one" and is down for "down_user"; Codeforces knows "cf_user".
     */
    public static Transport transport() {
        return (method, uri, headers, body) -> {
            String u = uri.toString();
            if (u.equals(LeetCodeFetcher.ENDPOINT.toString())) {
                if (body.contains("\"coder_one\"")) return new Transport.Response(200, leetcodeUser());
                if (body.contains("\"down_user\"")) return new Transport.Response(503, "<html>busy</html>");
                return new Transport.Response(200, leetcodeNoSuchUser());
            }
            if (u.startsWith(CodeforcesFetcher.BASE)) {
                String m = u.substring(CodeforcesFetcher.BASE.length());
                if (m.equalsIgnoreCase("user.info?handles=cf_user")) return new Transport.Response(200, codeforcesInfo());
                if (m.equals("user.rating?handle=Cf_User")) return new Transport.Response(200, codeforcesRating());
                if (m.equals("user.status?handle=Cf_User")) return new Transport.Response(200, codeforcesStatus());
                return new Transport.Response(400, codeforcesNotFound(m.replaceAll(".*=", "")));
            }
            throw new IOException("unexpected request " + method + " " + URI.create(u));
        };
    }

    public static Map<String, Object> none() {
        return Map.of();
    }
}
