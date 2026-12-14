package com.dsaviz.trace.process;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Runs a process with a wall-clock limit and capped output capture. On timeout it sends SIGTERM
 * first (so the agent's shutdown hook can flush the trace), then kills the whole process tree.
 */
public final class BoundedProcess {

    public record Outcome(int exitCode, boolean timedOut, byte[] stdout, byte[] stderr,
                          boolean stdoutTruncated, boolean stderrTruncated, long millis) {
        public String stdoutText() {
            return new String(stdout, StandardCharsets.UTF_8);
        }

        public String stderrText() {
            return new String(stderr, StandardCharsets.UTF_8);
        }
    }

    private BoundedProcess() {}

    public static Outcome run(List<String> command, Path workDir, Map<String, String> env, byte[] stdin,
                              Duration timeout, int maxStdout, int maxStderr) throws IOException {
        ProcessBuilder pb = new ProcessBuilder(command);
        if (workDir != null) pb.directory(workDir.toFile());
        pb.environment().clear();
        if (env != null) pb.environment().putAll(env);
        long start = System.nanoTime();
        Process p = pb.start();

        Capture out = new Capture(p.getInputStream(), maxStdout);
        Capture err = new Capture(p.getErrorStream(), maxStderr);
        Thread tOut = Thread.ofVirtual().start(out);
        Thread tErr = Thread.ofVirtual().start(err);
        Thread tIn = Thread.ofVirtual().start(() -> {
            try (OutputStream os = p.getOutputStream()) {
                if (stdin != null) os.write(stdin);
            } catch (IOException ignored) {
                // the program exited or closed stdin; that is its business
            }
        });

        boolean timedOut = false;
        try {
            if (!p.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                timedOut = true;
                p.destroy();
                if (!p.waitFor(1500, TimeUnit.MILLISECONDS)) {
                    p.descendants().forEach(ProcessHandle::destroyForcibly);
                    p.destroyForcibly();
                    p.waitFor(5, TimeUnit.SECONDS);
                }
            }
            p.descendants().forEach(ProcessHandle::destroyForcibly);
            tOut.join(2000);
            tErr.join(2000);
            tIn.join(500);
        } catch (InterruptedException e) {
            p.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new IOException("interrupted while waiting for process", e);
        }
        long millis = (System.nanoTime() - start) / 1_000_000;
        int exit = p.isAlive() ? -1 : p.exitValue();
        return new Outcome(exit, timedOut, out.bytes(), err.bytes(), out.truncated, err.truncated, millis);
    }

    /** Keeps the first {@code max} bytes and drains the rest so the process never blocks on a full pipe. */
    private static final class Capture implements Runnable {
        private final InputStream in;
        private final int max;
        private final ByteArrayOutputStream buf = new ByteArrayOutputStream();
        private volatile boolean truncated;

        Capture(InputStream in, int max) {
            this.in = in;
            this.max = max;
        }

        @Override
        public void run() {
            byte[] chunk = new byte[8192];
            try (in) {
                int n;
                while ((n = in.read(chunk)) > 0) {
                    synchronized (buf) {
                        int keep = Math.min(n, max - buf.size());
                        if (keep > 0) buf.write(chunk, 0, keep);
                        if (keep < n) truncated = true;
                    }
                }
            } catch (IOException ignored) {
                // stream closed when the process was killed
            }
        }

        byte[] bytes() {
            synchronized (buf) {
                return buf.toByteArray();
            }
        }
    }
}
