package com.dsaviz.worker;

import com.dsaviz.trace.Json;
import com.dsaviz.trace.RunResult;
import com.dsaviz.trace.RunStatus;
import com.dsaviz.trace.TraceFormatException;
import com.dsaviz.trace.TraceValidator;
import java.util.Set;
import tools.jackson.core.JacksonException;

/**
 * Checks what comes back from a sandbox before the API serves it. User code shared the container
 * with the runner, so the result is treated as untrusted input: it must parse, match the schema,
 * and stay within size limits. Anything else becomes an internal_error without echoing the content.
 */
public final class ResultValidator {

    private static final Set<String> LIMITS = Set.of("steps", "depth", "traceSize", "objects");
    private static final int MAX_TEXT = 128 * 1024;
    private static final int MAX_LIST = 200;
    private static final int MAX_COUNTS = 1_000;

    private final int maxResultBytes;

    public ResultValidator(int maxResultBytes) {
        this.maxResultBytes = maxResultBytes;
    }

    public RunResult validate(Sandbox.Output out) {
        if (out.timedOut()) {
            return RunResult.failure(RunStatus.TIMEOUT, "the sandbox did not finish in time and was stopped");
        }
        if (out.stdout().length == 0) {
            return RunResult.failure(RunStatus.INTERNAL_ERROR, "the sandbox returned no result (exit " + out.exitCode() + ")");
        }
        if (out.stdout().length >= maxResultBytes) {
            return RunResult.failure(RunStatus.INTERNAL_ERROR, "the sandbox result was too large");
        }
        RunResult r;
        try {
            r = Json.MAPPER.readValue(out.stdout(), RunResult.class);
        } catch (JacksonException e) {
            return RunResult.failure(RunStatus.INTERNAL_ERROR, "the sandbox result was not valid JSON");
        }
        try {
            check(r);
        } catch (TraceFormatException | IllegalArgumentException e) {
            return RunResult.failure(RunStatus.INTERNAL_ERROR, "the sandbox result failed validation: " + e.getMessage());
        }
        return r;
    }

    private static void check(RunResult r) throws TraceFormatException {
        if (r.version() != RunResult.FORMAT_VERSION) {
            throw new TraceFormatException("trace format " + r.version() + " instead of " + RunResult.FORMAT_VERSION
                    + "; rebuild the sandbox image with scripts/build-image.sh");
        }
        RunStatus status = RunStatus.fromWire(r.status());
        if (!status.isFinal()) throw new TraceFormatException("status is not final");
        if (r.limit() != null && !LIMITS.contains(r.limit())) throw new TraceFormatException("unknown limit");
        if (r.stdout().length() > MAX_TEXT || r.stderr().length() > MAX_TEXT) throw new TraceFormatException("output too long");
        if (r.compileErrors().size() > MAX_LIST || r.warnings().size() > MAX_LIST) throw new TraceFormatException("too many entries");
        for (RunResult.CompileError e : r.compileErrors()) {
            if (e.message() == null || e.message().length() > 4000) throw new TraceFormatException("bad compile error");
        }
        for (String w : r.warnings()) {
            if (w == null || w.length() > 1000) throw new TraceFormatException("bad warning");
        }
        if (r.error() != null && (len(r.error().type()) > 500 || len(r.error().message()) > 10_000)) {
            throw new TraceFormatException("bad error");
        }
        if (r.counts().size() > MAX_COUNTS) throw new TraceFormatException("too many counts");
        for (RunResult.LineCount c : r.counts()) {
            if (c == null || c.line() < 0 || c.steps() < 0) throw new TraceFormatException("bad count");
        }
        if (r.analysis() != null) r.analysis().validate();
        TraceValidator.validateEvents(r.events());
    }

    private static int len(String s) {
        return s == null ? 0 : s.length();
    }
}
