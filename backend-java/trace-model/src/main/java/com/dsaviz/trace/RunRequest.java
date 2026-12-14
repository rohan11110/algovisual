package com.dsaviz.trace;

/** A submission: one Java source file and optional standard input. */
public record RunRequest(String code, String stdin) {
    public RunRequest {
        if (stdin == null) stdin = "";
    }
}
