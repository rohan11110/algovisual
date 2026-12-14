package com.dsaviz.trace;

import java.time.Duration;

/**
 * Resource limits for one run. Defaults are the starting values from the design document.
 */
public record Limits(
        int maxSourceBytes,
        int maxStdinBytes,
        Duration wallClock,
        int heapMb,
        int maxLineSteps,
        int maxCallDepth,
        long maxTraceBytes,
        int maxOutputBytes,
        int maxObjects) {

    public static Limits defaults() {
        return new Limits(
                50 * 1024,
                64 * 1024,
                Duration.ofSeconds(10),
                128,
                10_000,
                500,
                5L * 1024 * 1024,
                64 * 1024,
                100_000);
    }

    public Limits withWallClock(Duration d) {
        return new Limits(maxSourceBytes, maxStdinBytes, d, heapMb, maxLineSteps, maxCallDepth,
                maxTraceBytes, maxOutputBytes, maxObjects);
    }

    public Limits withMaxLineSteps(int steps) {
        return new Limits(maxSourceBytes, maxStdinBytes, wallClock, heapMb, steps, maxCallDepth,
                maxTraceBytes, maxOutputBytes, maxObjects);
    }

    public Limits withMaxTraceBytes(long bytes) {
        return new Limits(maxSourceBytes, maxStdinBytes, wallClock, heapMb, maxLineSteps, maxCallDepth,
                bytes, maxOutputBytes, maxObjects);
    }
}
