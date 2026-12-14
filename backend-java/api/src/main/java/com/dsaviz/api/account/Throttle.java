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
        Deque<Long> times = hits.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (times) {
            while (!times.isEmpty() && times.peekFirst() <= now - window.toMillis()) times.pollFirst();
            if (times.size() >= max) return false;
            times.addLast(now);
            return true;
        }
    }

    /** Like {@link #tryAcquire} without recording a hit. */
    public boolean isLimited(String key, int max, Duration window) {
        long now = clock.millis();
        Deque<Long> times = hits.get(key);
        if (times == null) return false;
        synchronized (times) {
            while (!times.isEmpty() && times.peekFirst() <= now - window.toMillis()) times.pollFirst();
            return times.size() >= max;
        }
    }

    public void reset(String key) {
        hits.remove(key);
    }
}
