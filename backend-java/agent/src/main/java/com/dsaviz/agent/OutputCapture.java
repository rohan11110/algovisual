package com.dsaviz.agent;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

/** Passes stdout through unchanged and keeps a copy so it can be recorded as output events in order. */
final class OutputCapture extends OutputStream {
    private final PrintStream real;
    private final ByteArrayOutputStream pending = new ByteArrayOutputStream();
    private final long max;
    private long captured;

    OutputCapture(PrintStream real, long max) {
        this.real = real;
        this.max = max;
    }

    @Override
    public synchronized void write(int b) {
        real.write(b);
        if (captured < max) {
            pending.write(b);
            captured++;
        }
    }

    @Override
    public synchronized void write(byte[] b, int off, int len) {
        real.write(b, off, len);
        int keep = (int) Math.min(len, max - captured);
        if (keep > 0) {
            pending.write(b, off, keep);
            captured += keep;
        }
    }

    @Override
    public void flush() {
        real.flush();
    }

    /** Returns and clears text written since the last call, or null if none. */
    synchronized String drain() {
        if (pending.size() == 0) return null;
        String s = pending.toString(StandardCharsets.UTF_8);
        pending.reset();
        return s;
    }

    PrintStream real() {
        return real;
    }
}
