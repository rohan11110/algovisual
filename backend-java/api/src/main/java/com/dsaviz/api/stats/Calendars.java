package com.dsaviz.api.stats;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.TreeMap;

/** Builds the per-day submission calendar both platforms report in their own way. */
final class Calendars {

    static final int DAYS = 365;

    private Calendars() {}

    /** Adds {@code count} submissions at {@code epochSeconds} if that day is in the last 365 days. */
    static void add(Map<String, Integer> calendar, long epochSeconds, int count, Clock clock) {
        LocalDate day = LocalDate.ofInstant(Instant.ofEpochSecond(epochSeconds), ZoneOffset.UTC);
        LocalDate today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
        if (day.isAfter(today) || !day.isAfter(today.minusDays(DAYS)) || count <= 0) return;
        calendar.merge(day.toString(), count, Integer::sum);
    }

    static Map<String, Integer> sorted(Map<String, Integer> calendar) {
        return new TreeMap<>(calendar);
    }
}
