package com.dsaviz.trace;

import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * The result of one run, in trace format version 3.
 *
 * @param status     one of the {@link RunStatus} wire values
 * @param truncated  true when the trace stops before the program did
 * @param limit      which limit stopped the run (steps, depth, traceSize, objects), or null
 * @param exitCode   the program's exit code, or null if it never ran or was killed
 * @param error      the uncaught exception for runtime_error, or a message for internal_error
 * @param events     ordered trace events; see docs/trace-format.md
 * @param analysis   what static analysis found in the source, or null if it was not available
 * @param counts     for a counting run, the steps done from each line of main that finished; otherwise empty
 */
public record RunResult(
        int version,
        String status,
        boolean truncated,
        String limit,
        Integer exitCode,
        String stdout,
        String stderr,
        List<CompileError> compileErrors,
        ErrorInfo error,
        List<JsonNode> events,
        List<String> warnings,
        Timing timing,
        CodeAnalysis analysis,
        List<LineCount> counts) {

    public static final int FORMAT_VERSION = 3;

    public record CompileError(long line, long column, String message) {}

    public record ErrorInfo(String type, String message) {}

    public record Timing(long compileMs, long runMs) {}

    /** A step is a line that runs, or a loop going round, in the code called from this line of main. */
    public record LineCount(int line, long steps) {}

    public RunResult {
        counts = counts == null ? List.of() : List.copyOf(counts);
        compileErrors = compileErrors == null ? List.of() : List.copyOf(compileErrors);
        events = events == null ? List.of() : List.copyOf(events);
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
        stdout = stdout == null ? "" : stdout;
        stderr = stderr == null ? "" : stderr;
    }

    public static RunResult failure(RunStatus status, String message) {
        return new RunResult(FORMAT_VERSION, status.wire(), false, null, null, "", "", List.of(),
                new ErrorInfo("internal", message), List.of(), List.of(), new Timing(0, 0), null, List.of());
    }

    public RunStatus runStatus() {
        return RunStatus.fromWire(status);
    }
}
