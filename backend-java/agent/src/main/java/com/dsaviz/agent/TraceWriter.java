package com.dsaviz.agent;

import java.io.BufferedOutputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

/** Appends one JSON object per line, flushing often so a killed or exiting JVM leaves a usable partial trace. */
final class TraceWriter {
    private static final int FLUSH_EVERY = 64;

    private final OutputStream out;
    private long bytes;
    private int sinceFlush;
    private boolean closed;

    TraceWriter(Path file) throws IOException {
        this.out = new BufferedOutputStream(new FileOutputStream(file.toFile()), 1 << 16);
    }

    long bytes() {
        return bytes;
    }

    void writeLine(CharSequence line) {
        if (closed) return;
        byte[] b = line.toString().getBytes(StandardCharsets.UTF_8);
        try {
            out.write(b);
            out.write('\n');
            bytes += b.length + 1;
            if (++sinceFlush >= FLUSH_EVERY) {
                out.flush();
                sinceFlush = 0;
            }
        } catch (IOException e) {
            closed = true;
        }
    }

    void flush() {
        if (closed) return;
        try {
            out.flush();
            sinceFlush = 0;
        } catch (IOException e) {
            closed = true;
        }
    }

    void close() {
        if (closed) return;
        closed = true;
        try {
            out.flush();
            out.close();
        } catch (IOException ignored) {
            // nothing more can be recorded
        }
    }
}
