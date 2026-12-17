package com.dsaviz.trace;

/**
 * A submission: one Java source file and optional standard input.
 *
 * @param mode {@link #TRACE} to record what the program does, {@link #COUNT} to only count its steps
 */
public record RunRequest(String code, String stdin, String mode) {

    public static final String TRACE = "trace";
    public static final String COUNT = "count";

    public RunRequest {
        if (stdin == null) stdin = "";
        if (mode == null) mode = TRACE;
        if (!mode.equals(TRACE) && !mode.equals(COUNT)) throw new IllegalArgumentException("unknown mode");
    }

    public RunRequest(String code, String stdin) {
        this(code, stdin, TRACE);
    }

    public boolean counts() {
        return mode.equals(COUNT);
    }
}
