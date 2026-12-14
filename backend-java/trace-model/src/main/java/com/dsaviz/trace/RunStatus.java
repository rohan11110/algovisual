package com.dsaviz.trace;

import java.util.Arrays;

/** Status values as they appear in JSON. */
public enum RunStatus {
    QUEUED("queued"),
    RUNNING("running"),
    COMPLETED("completed"),
    COMPILE_ERROR("compile_error"),
    RUNTIME_ERROR("runtime_error"),
    TIMEOUT("timeout"),
    LIMIT_EXCEEDED("limit_exceeded"),
    INTERNAL_ERROR("internal_error");

    private final String wire;

    RunStatus(String wire) {
        this.wire = wire;
    }

    public String wire() {
        return wire;
    }

    public boolean isFinal() {
        return this != QUEUED && this != RUNNING;
    }

    public static RunStatus fromWire(String s) {
        return Arrays.stream(values())
                .filter(v -> v.wire.equals(s))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("unknown status: " + s));
    }
}
