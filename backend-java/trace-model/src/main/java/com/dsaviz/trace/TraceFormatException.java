package com.dsaviz.trace;

/** A trace or result that does not match the expected format. Its message never echoes untrusted content. */
public class TraceFormatException extends Exception {
    public TraceFormatException(String message) {
        super(message);
    }
}
