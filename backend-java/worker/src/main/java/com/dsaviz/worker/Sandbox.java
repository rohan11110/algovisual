package com.dsaviz.worker;

import com.dsaviz.trace.RunRequest;
import java.io.IOException;

/** Runs one submission in isolation and returns the runner's raw (untrusted) output. */
public interface Sandbox {

    /**
     * @param stdout    the runner's JSON result, unvalidated
     * @param timedOut  true if the sandbox had to be killed from outside
     */
    record Output(byte[] stdout, String stderrTail, int exitCode, boolean timedOut, long millis) {}

    Output execute(RunRequest request) throws IOException;

    /** Short description for logs and the health endpoint. */
    String describe();
}
