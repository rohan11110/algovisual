package com.dsaviz.api.stats;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * One coding platform's public numbers for one handle, in a shape shared by every platform. Stored
 * as JSON (platform_accounts.stats) and sent to the browser as it is.
 *
 * @param levels   problems solved by difficulty (LeetCode) or by problem rating (Codeforces)
 * @param contest  null if the handle has never taken part in a rated contest
 * @param calendar submissions per UTC day (yyyy-MM-dd) over the last 365 days
 * @param topics   problems solved per topic, most first
 * @param ranking  the platform's global ranking of the handle, where it has one
 * @param recentAccepted recently accepted problems, newest first, where the platform reports them
 */
public record PlatformStats(
        String platform,
        String handle,
        String profileUrl,
        String avatarUrl,
        int solved,
        List<Level> levels,
        Contest contest,
        Map<String, Integer> calendar,
        Map<String, Integer> topics,
        List<Badge> badges,
        Integer ranking,
        List<Accepted> recentAccepted,
        Instant fetchedAt) {

    /** A recently accepted problem (LeetCode reports the last 20); used to tick off tracker problems. */
    public record Accepted(String slug, long time) {}

    /** @param total how many problems of this level the platform has, where known */
    public record Level(String name, int solved, Integer total) {}

    /**
     * @param title         the platform's name for the rating band (Codeforces "expert", LeetCode "Knight")
     * @param topPercentage LeetCode's "top x%" among contest participants
     */
    public record Contest(Integer rating, Integer maxRating, String title, int attended, Integer globalRanking,
            Double topPercentage, List<RatingPoint> history) {}

    /** @param time epoch seconds of the contest */
    public record RatingPoint(long time, int rating, String contest, Integer rank) {}

    public record Badge(String name, String icon) {}
}
