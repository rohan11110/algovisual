package com.dsaviz.api.account;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * In-memory sliding-window limits (sign-ups per address, failed logins per account, ...). Enough
 * for one server; a deployment with several would keep these in a shared store.
 */
@Component
public class Throttle {

    private final Map<String, Deque<Long>> hits = new ConcurrentHashMap<>();
    private final Clock clock;

    public Throttle() {
        this(Clock.systemUTC());
    }

    Throttle(Clock clock) {
        this.clock = clock;
    }

    /** Records a hit for {@code key} unless it already has {@code max} hits within {@code window}. */
    public boolean tryAcquire(String key, int max, Duration window) {
        long now = clock.millis();
        if (hits.size() > 100_000) hits.clear(); // a crude cap on memory if keys are being sprayed
        boolean[] acquired = new boolean[1];
        hits.compute(key, (k, known) -> {
            Deque<Long> times = known == null ? new ArrayDeque<>() : known;
            while (!times.isEmpty() && times.peekFirst() <= now - window.toMillis()) times.pollFirst();
            acquired[0] = times.size() < max;
            if (acquired[0]) times.addLast(now);
            return times.isEmpty() ? null : times;
        });
        return acquired[0];
    }

    /** Takes back the latest hit for {@code key}: what it was recorded for did not count after all. */
    public void release(String key) {
        hits.computeIfPresent(key, (k, times) -> {
            times.pollLast();
            return times.isEmpty() ? null : times;
        });
    }

    public void reset(String key) {
        hits.remove(key);
    }
}
