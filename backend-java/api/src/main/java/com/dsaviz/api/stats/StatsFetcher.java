package com.dsaviz.api.stats;

import java.util.regex.Pattern;

/** Fetches one platform's public stats for a handle. */
public interface StatsFetcher {

    /** Lower-case id used in URLs and the database, e.g. "leetcode". */
    String platform();

    /** Handles the platform allows; anything else is rejected before a request is made. */
    Pattern handlePattern();

    PlatformStats fetch(String handle) throws FetchException;
}
