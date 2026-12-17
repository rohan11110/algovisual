package com.dsaviz.api;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Settings under {@code algotrack.*}: accounts and coding-platform profiles. */
@ConfigurationProperties("algotrack")
public record AlgotrackProperties(Session session, Sync sync) {

    public record Session(String cookieName, Duration ttl, boolean secureCookie) {}

    /**
     * @param staleAfter         a profile viewed after this long since its last sync is refreshed in the background
     * @param minRefreshInterval manual refreshes of one linked account are at most this frequent
     * @param timeout            for a coding platform to start answering a request; the whole answer may take twice as long
     * @param codeforcesCallGap  Codeforces allows about one API call every two seconds
     */
    public record Sync(Duration staleAfter, Duration minRefreshInterval, Duration timeout, Duration codeforcesCallGap) {}
}
