package com.dsaviz.runner;

import com.dsaviz.trace.Json;
import com.dsaviz.trace.Limits;
import com.dsaviz.trace.RunRequest;
import com.dsaviz.trace.RunResult;
import com.dsaviz.trace.RunStatus;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

/**
 * Command-line entry point, run inside the sandbox container (or as a local subprocess in
 * development). Reads one {@link RunRequest} as JSON on stdin and writes one {@link RunResult} as
 * JSON on stdout.
 *
 * <pre>java -jar dsaviz-runner.jar --agent /opt/dsaviz/dsaviz-agent.jar [--work /work] [--wall-clock-ms 10000]</pre>
 */
public final class RunnerMain {

    private RunnerMain() {}

    public static void main(String[] args) throws Exception {
        PrintStream stdout = System.out;
        Path agent = null;
        Path work = null;
        Limits limits = Limits.defaults();
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--agent" -> agent = Path.of(args[++i]);
                case "--work" -> work = Path.of(args[++i]);
                case "--wall-clock-ms" -> limits = limits.withWallClock(Duration.ofMillis(Long.parseLong(args[++i])));
                default -> throw new IllegalArgumentException("unknown argument: " + args[i]);
            }
        }
        if (agent == null) throw new IllegalArgumentException("--agent is required");

        RunResult result;
        boolean ownWork = work == null;
        try {
            byte[] input = readLimited(System.in, limits.maxSourceBytes() * 6L + limits.maxStdinBytes() * 6L + 4096);
            RunRequest req = Json.MAPPER.readValue(input, RunRequest.class);
            if (ownWork) work = Files.createTempDirectory("dsaviz-run");
            Files.createDirectories(work);
            result = new TraceRunner(agent, limits).run(req, work);
        } catch (Exception e) {
            result = RunResult.failure(RunStatus.INTERNAL_ERROR, "runner: " + e.getClass().getSimpleName());
        } finally {
            if (ownWork) TraceRunner.deleteTree(work);
        }
        stdout.write(Json.MAPPER.writeValueAsBytes(result));
        stdout.flush();
    }

    private static byte[] readLimited(InputStream in, long max) throws java.io.IOException {
        byte[] data = in.readNBytes((int) Math.min(max + 1, Integer.MAX_VALUE - 8));
        if (data.length > max) throw new IllegalArgumentException("request too large");
        return data;
    }
}
