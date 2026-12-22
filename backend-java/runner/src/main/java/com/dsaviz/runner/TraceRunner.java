package com.dsaviz.runner;

import com.dsaviz.trace.CodeAnalysis;
import com.dsaviz.trace.Limits;
import com.dsaviz.trace.RunRequest;
import com.dsaviz.trace.RunResult;
import com.dsaviz.trace.RunResult.CompileError;
import com.dsaviz.trace.RunResult.ErrorInfo;
import com.dsaviz.trace.RunResult.Timing;
import com.dsaviz.trace.RunStatus;
import com.dsaviz.trace.TraceFormatException;
import com.dsaviz.trace.TraceReader;
import com.dsaviz.trace.TraceReader.ParsedTrace;
import com.dsaviz.trace.process.BoundedProcess;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * One run: compile, launch a fresh JVM with the agent, enforce limits, then read and validate the
 * trace. This class runs inside the sandbox; the worker outside it validates the result again.
 */
public final class TraceRunner {

    private static final Pattern UNCAUGHT =
            Pattern.compile("Exception in thread \"main\" ([\\w.$]+)(?::\\s?(.*))?");

    /** For a counting run, which writes no events: enough to tell growth rates apart, done well within the time limit. */
    static final int MAX_COUNTED_STEPS = 20_000_000;

    private final Path agentJar;
    private final Limits limits;
    private final String javaBin;

    public TraceRunner(Path agentJar, Limits limits) {
        this(agentJar, limits, Path.of(System.getProperty("java.home"), "bin", "java").toString());
    }

    public TraceRunner(Path agentJar, Limits limits, String javaBin) {
        this.agentJar = agentJar.toAbsolutePath();
        this.limits = limits;
        this.javaBin = javaBin;
    }

    public RunResult run(RunRequest req, Path workDir) throws IOException {
        long start = System.nanoTime();
        String code = req.code() == null ? "" : req.code();
        if (code.getBytes(StandardCharsets.UTF_8).length > limits.maxSourceBytes()) {
            return RunResult.failure(RunStatus.INTERNAL_ERROR, "source exceeds " + limits.maxSourceBytes() + " bytes");
        }
        byte[] stdin = req.stdin().getBytes(StandardCharsets.UTF_8);
        if (stdin.length > limits.maxStdinBytes()) {
            return RunResult.failure(RunStatus.INTERNAL_ERROR, "stdin exceeds " + limits.maxStdinBytes() + " bytes");
        }

        Path src = workDir.resolve("src");
        Path classes = workDir.resolve("classes");
        Path trace = workDir.resolve("trace.jsonl");

        SourceCompiler.Result compiled = new SourceCompiler().compile(code, src, classes);
        long compileMs = (System.nanoTime() - start) / 1_000_000;
        if (!compiled.ok()) {
            return result(RunStatus.COMPILE_ERROR, false, null, null, "", "", compiled.errors(), null,
                    List.of(), List.of(), compileMs, 0, null, List.of());
        }
        String typeName = compiled.fileName().substring(0, compiled.fileName().length() - ".java".length());
        Optional<String> mainClass = MainClassFinder.find(classes, typeName);
        if (mainClass.isEmpty()) {
            return result(RunStatus.COMPILE_ERROR, false, null, null, "", "",
                    List.of(new CompileError(0, 0, "no main method found; declare static void main(String[] args)")),
                    null, List.of(), List.of(), compileMs, 0, null, List.of());
        }

        Duration remaining = limits.wallClock().minusNanos(System.nanoTime() - start);
        if (remaining.isNegative() || remaining.isZero()) {
            return result(RunStatus.TIMEOUT, true, null, null, "", "", List.of(), null,
                    List.of(), List.of(), compileMs, 0, null, List.of());
        }

        String agentArgs = "trace=" + trace.toAbsolutePath()
                + ",classes=" + classes.toAbsolutePath()
                + ",maxSteps=" + (req.counts() ? MAX_COUNTED_STEPS : limits.maxLineSteps())
                + ",maxDepth=" + limits.maxCallDepth()
                + ",maxBytes=" + limits.maxTraceBytes()
                + ",maxOutput=" + limits.maxOutputBytes()
                + ",maxObjects=" + limits.maxObjects()
                + ",count=" + req.counts();
        List<String> cmd = List.of(
                javaBin,
                "-Xmx" + limits.heapMb() + "m",
                "-Xss1m",
                "-XX:+UseSerialGC",
                "-XX:TieredStopAtLevel=1",
                "-XX:-UsePerfData",
                "-XX:MaxMetaspaceSize=64m",
                "-Xshare:auto",
                "-Xlog:disable", "-Xlog:all=warning:stderr", // JVM warnings must not mix with program output
                "-Djava.io.tmpdir=" + workDir.toAbsolutePath(),
                "-Dfile.encoding=UTF-8",
                "-Dstdout.encoding=UTF-8",
                "-Dstderr.encoding=UTF-8",
                "-javaagent:" + agentJar + "=" + agentArgs,
                "-cp", classes.toAbsolutePath().toString(),
                mainClass.get());

        BoundedProcess.Outcome run = BoundedProcess.run(cmd, workDir, Map.of("LANG", "C.UTF-8"), stdin,
                remaining, limits.maxOutputBytes(), limits.maxOutputBytes());

        ParsedTrace parsed;
        try {
            parsed = TraceReader.read(trace, limits.maxTraceBytes());
        } catch (TraceFormatException e) {
            return result(RunStatus.INTERNAL_ERROR, true, null, run.exitCode(), run.stdoutText(), run.stderrText(),
                    List.of(), new ErrorInfo("internal", "trace failed validation: " + e.getMessage()),
                    List.of(), List.of(), compileMs, run.millis(), compiled.analysis(), List.of());
        }

        List<String> warnings = new ArrayList<>();
        for (String err : parsed.agentErrors()) warnings.add("tracer: " + err);
        if (parsed.partialTail()) warnings.add("the last trace line was incomplete and was dropped");
        if (run.stdoutTruncated()) warnings.add("stdout was cut at " + limits.maxOutputBytes() + " bytes");

        boolean truncated = parsed.partialTail() || !parsed.agentErrors().isEmpty();
        RunStatus status;
        ErrorInfo error = null;
        String limit = null;
        Integer exitCode = run.timedOut() ? null : run.exitCode();
        if (run.timedOut()) {
            status = RunStatus.TIMEOUT;
            truncated = true;
        } else if (parsed.limit() != null) {
            status = RunStatus.LIMIT_EXCEEDED;
            limit = parsed.limit();
            truncated = true;
            exitCode = null;
        } else if (run.exitCode() == 0) {
            status = RunStatus.COMPLETED;
        } else if ((error = uncaught(run.stderrText(), parsed.events())) != null) {
            status = RunStatus.RUNTIME_ERROR;
        } else if (parsed.events().isEmpty() && looksLikeJvmFailure(run.stderrText())) {
            status = RunStatus.INTERNAL_ERROR;
            error = new ErrorInfo("internal", "the program's JVM did not start");
        } else {
            status = RunStatus.COMPLETED; // System.exit with a non-zero code
        }

        return result(status, truncated, limit, exitCode, run.stdoutText(), run.stderrText(), List.of(), error,
                parsed.events(), warnings, compileMs, run.millis(), compiled.analysis(), parsed.counts());
    }

    /** The uncaught exception that ended main, from the JVM's own report on stderr. */
    private static ErrorInfo uncaught(String stderr, List<JsonNode> events) {
        for (String line : stderr.split("\n")) {
            Matcher m = UNCAUGHT.matcher(line.strip());
            if (m.matches()) {
                String type = m.group(1);
                String message = m.group(2);
                // Prefer the message recorded by the agent, which is not affected by user toString.
                for (int i = events.size() - 1; i >= 0; i--) {
                    JsonNode e = events.get(i);
                    if ("exception".equals(e.get("type").stringValue()) && type.equals(e.get("class").stringValue())) {
                        JsonNode msg = e.get("message");
                        message = msg == null || msg.isNull() ? message : msg.stringValue();
                        break;
                    }
                }
                return new ErrorInfo(type, message);
            }
        }
        return null;
    }

    private static boolean looksLikeJvmFailure(String stderr) {
        return stderr.contains("Error occurred during initialization of VM")
                || stderr.contains("-javaagent")
                || stderr.contains("Could not find or load main class");
    }

    private static RunResult result(RunStatus status, boolean truncated, String limit, Integer exitCode,
                                    String stdout, String stderr, List<CompileError> compileErrors, ErrorInfo error,
                                    List<JsonNode> events, List<String> warnings, long compileMs, long runMs,
                                    CodeAnalysis analysis, List<RunResult.LineCount> counts) {
        return new RunResult(RunResult.FORMAT_VERSION, status.wire(), truncated, limit, exitCode, stdout, stderr,
                compileErrors, error, events, warnings, new Timing(compileMs, runMs), analysis, counts);
    }

    /** Deletes a work directory tree; used by the command-line entry point and tests. */
    public static void deleteTree(Path dir) {
        if (dir == null || !Files.exists(dir)) return;
        try (var paths = Files.walk(dir)) {
            paths.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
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
