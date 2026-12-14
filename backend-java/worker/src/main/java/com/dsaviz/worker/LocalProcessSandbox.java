package com.dsaviz.worker;

import com.dsaviz.trace.Json;
import com.dsaviz.trace.RunRequest;
import com.dsaviz.trace.process.BoundedProcess;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * DEVELOPMENT ONLY. Runs the runner as a plain subprocess on this machine: the submitted program
 * gets a separate JVM and resource limits, but no isolation from the host's files or network.
 * Use it only with code you wrote yourself, never with submissions from other people.
 */
public final class LocalProcessSandbox implements Sandbox {

    private final SandboxSettings settings;
    private final String javaBin;

    public LocalProcessSandbox(SandboxSettings settings) {
        this.settings = settings;
        this.javaBin = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        requireFile(settings.agentJar());
        requireFile(settings.runnerJar());
    }

    @Override
    public Output execute(RunRequest request) throws IOException {
        Path work = Files.createTempDirectory("dsaviz-local");
        try {
            List<String> cmd = List.of(javaBin,
                    "-Xmx96m", "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1", "-XX:-UsePerfData",
                    "-Xlog:disable", "-Xlog:all=warning:stderr", // stdout carries the JSON result
                    "-jar", settings.runnerJar().toAbsolutePath().toString(),
                    "--agent", settings.agentJar().toAbsolutePath().toString(),
                    "--work", work.toString(),
                    "--wall-clock-ms", Long.toString(settings.wallClock().toMillis()));
            BoundedProcess.Outcome o = BoundedProcess.run(cmd, work, Map.of("LANG", "C.UTF-8"),
                    Json.MAPPER.writeValueAsBytes(request), settings.outerTimeout(), settings.maxResultBytes(), 16 * 1024);
            return new Output(o.stdout(), o.stderrText(), o.exitCode(), o.timedOut(), o.millis());
        } finally {
            deleteTree(work);
        }
    }

    @Override
    public String describe() {
        return "local process (UNSANDBOXED, development only)";
    }

    private static void requireFile(Path p) {
        if (!Files.isRegularFile(p)) {
            throw new IllegalStateException("missing " + p.toAbsolutePath() + "; build with `mvn package`");
        }
    }

    static void deleteTree(Path dir) {
        try (Stream<Path> paths = Files.walk(dir)) {
            paths.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // best effort
                }
            });
        } catch (IOException ignored) {
            // best effort
        }
    }
}
