package com.dsaviz.api.stats;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class FetchersTest {

    private final LeetCodeFetcher leetcode = new LeetCodeFetcher(Fixtures.transport(), Fixtures.CLOCK);
    private final CodeforcesFetcher codeforces = new CodeforcesFetcher(Fixtures.transport(), Fixtures.CLOCK, Duration.ZERO);

    @Test
    void leetcodeStats() throws Exception {
        PlatformStats s = leetcode.fetch("coder_one");
        assertEquals("Coder_One", s.handle(), "the platform's own spelling of the handle");
        assertEquals("https://leetcode.com/u/Coder_One/", s.profileUrl());
        assertEquals(60, s.solved());
        assertEquals(List.of(new PlatformStats.Level("Easy", 30, 800), new PlatformStats.Level("Medium", 25, 1600),
                new PlatformStats.Level("Hard", 5, 600)), s.levels());
        assertEquals(12345, s.ranking());
        assertEquals(Fixtures.NOW, s.fetchedAt());
    }

    @Test
    void leetcodeCalendarKeepsTheLast365DaysFromBothYears() throws Exception {
        assertEquals(Map.of("2025-12-20", 4, "2026-01-05", 2, "2026-12-10", 3), leetcode.fetch("coder_one").calendar());
    }

    @Test
    void leetcodeContestHistorySkipsContestsNotAttended() throws Exception {
        PlatformStats.Contest c = leetcode.fetch("coder_one").contest();
        assertEquals(1687, c.rating());
        assertEquals(1721, c.maxRating());
        assertEquals(3, c.attended());
        assertEquals(22.5, c.topPercentage());
        assertEquals(List.of("Weekly Contest 400", "Weekly Contest 402", "Biweekly Contest 140"),
                c.history().stream().map(PlatformStats.RatingPoint::contest).toList());
        assertNull(c.title());
    }

    @Test
    void leetcodeTopicsAndBadges() throws Exception {
        PlatformStats s = leetcode.fetch("coder_one");
        assertEquals(List.of("Array", "Hash Table", "Dynamic Programming", "String"), List.copyOf(s.topics().keySet()));
        assertEquals("https://leetcode.com/static/images/badges/50.png", s.badges().get(0).icon());
    }

    @Test
    void leetcodeRecentAcceptedOncePerProblemNewestFirst() throws Exception {
        assertEquals(List.of(new PlatformStats.Accepted("two-sum", Fixtures.at("2026-12-10", 9)),
                new PlatformStats.Accepted("not-in-any-sheet", Fixtures.at("2026-12-09", 9))), leetcode.fetch("coder_one").recentAccepted());
    }

    @Test
    void leetcodeUnknownUserAndOutage() {
        assertEquals(FetchException.Reason.NOT_FOUND, assertThrows(FetchException.class, () -> leetcode.fetch("nobody")).reason());
        assertEquals(FetchException.Reason.UNAVAILABLE, assertThrows(FetchException.class, () -> leetcode.fetch("down_user")).reason());
        LeetCodeFetcher offline = new LeetCodeFetcher((m, u, h, b) -> {
            throw new IOException("connect timed out");
        }, Fixtures.CLOCK);
        assertEquals(FetchException.Reason.UNAVAILABLE, assertThrows(FetchException.class, () -> offline.fetch("x")).reason());
    }

    @Test
    void codeforcesStats() throws Exception {
        PlatformStats s = codeforces.fetch("cf_user");
        assertEquals("Cf_User", s.handle());
        assertEquals("https://codeforces.com/profile/Cf_User", s.profileUrl());
        assertEquals(4, s.solved(), "1A, 1B, the acmsguru problem and 9A; 2C was never accepted");
        assertEquals(Map.of("800–1100", 1, "1200–1500", 0, "1600–1900", 1, "2000–2300", 0, "2400+", 1, "Unrated", 1),
                Map.copyOf(s.levels().stream().collect(java.util.stream.Collectors.toMap(PlatformStats.Level::name, PlatformStats.Level::solved))));
        assertEquals(Map.of("Math", 2, "Greedy", 1, "Dynamic Programming", 1), s.topics(), "tags of solved problems, named as on LeetCode; *special is not a topic");
        assertEquals(Map.of("2026-12-11", 2, "2026-12-10", 2, "2026-11-01", 1, "2026-10-01", 1), s.calendar(),
                "every submission counts, accepted or not, within 365 days");
    }

    @Test
    void codeforcesRating() throws Exception {
        PlatformStats.Contest c = codeforces.fetch("cf_user").contest();
        assertEquals(1534, c.rating());
        assertEquals(1602, c.maxRating());
        assertEquals("specialist", c.title());
        assertEquals(List.of(1400, 1602, 1534), c.history().stream().map(PlatformStats.RatingPoint::rating).toList());
    }

    @Test
    void codeforcesTagsReadLikeLeetCodeTopics() {
        assertEquals("Dynamic Programming", CodeforcesFetcher.topicName("dp"));
        assertEquals("Constructive Algorithms", CodeforcesFetcher.topicName("constructive algorithms"));
        assertEquals("Depth-First Search", CodeforcesFetcher.topicName("dfs and similar"));
        assertEquals("Divide and Conquer", CodeforcesFetcher.topicName("divide and conquer"));
    }

    @Test
    void codeforcesUnknownUser() {
        assertEquals(FetchException.Reason.NOT_FOUND, assertThrows(FetchException.class, () -> codeforces.fetch("ghost")).reason());
    }

    @Test
    void codeforcesSpacesOutCalls() throws Exception {
        CodeforcesFetcher slow = new CodeforcesFetcher(Fixtures.transport(), Fixtures.CLOCK, Duration.ofMillis(300));
        long start = System.nanoTime();
        slow.fetch("cf_user");
        assertTrue(Duration.ofNanos(System.nanoTime() - start).toMillis() >= 600, "three calls need two gaps");
    }

    @Test
    void handlePatternsRejectJunkBeforeAnyRequest() {
        assertTrue(leetcode.handlePattern().matcher("lee_215-x").matches());
        assertFalse(leetcode.handlePattern().matcher("a b").matches());
        assertFalse(codeforces.handlePattern().matcher("ab").matches());
        assertFalse(codeforces.handlePattern().matcher("x/../y").matches());
    }
}
