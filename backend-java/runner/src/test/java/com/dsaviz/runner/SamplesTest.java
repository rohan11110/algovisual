package com.dsaviz.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dsaviz.trace.Json;
import com.dsaviz.trace.RunResult;
import com.dsaviz.trace.TraceReplayer;
import com.dsaviz.trace.TraceValidator;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/**
 * Runs every program in samples/programs through the full runner (compile, instrumented JVM, trace
 * validation) and compares with its expected result. For most samples the expected result was
 * recorded on a plain JVM, so this also checks that instrumentation does not change behaviour.
 */
@Execution(ExecutionMode.CONCURRENT)
class SamplesTest {

    static Stream<String> samples() throws IOException {
        try (Stream<Path> files = Files.list(TestSupport.programs())) {
            return files.map(p -> p.getFileName().toString())
                    .filter(n -> n.endsWith(".java"))
                    .map(n -> n.substring(0, n.length() - 5))
                    .sorted()
                    .toList()
                    .stream();
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("samples")
    void sampleMatchesExpected(String name) throws Exception {
        Path expectedFile = TestSupport.programs().resolve(name + ".expected.json");
        assertTrue(Files.exists(expectedFile), "missing " + expectedFile + "; run scripts/gen-expected.py");
        JsonNode expected = Json.MAPPER.readTree(Files.readString(expectedFile));

        RunResult r = TestSupport.run(name);
        String context = name + " -> " + r.status() + " " + r.error() + " limit=" + r.limit()
                + " warnings=" + r.warnings() + "\nstderr: " + r.stderr();

        assertEquals(expected.get("status").stringValue(), r.status(), context);
        if (expected.has("stdout")) assertEquals(expected.get("stdout").stringValue(), r.stdout(), context);
        if (expected.has("limit")) assertEquals(expected.get("limit").stringValue(), r.limit(), context);
        if (expected.has("exitCode")) assertEquals(expected.get("exitCode").intValue(), r.exitCode(), context);
        if (expected.has("errorType")) assertEquals(expected.get("errorType").stringValue(), r.error().type(), context);
        if (expected.has("compileErrorLines")) {
            List<Long> lines = new ArrayList<>();
            expected.get("compileErrorLines").forEach(n -> lines.add(n.longValue()));
            assertEquals(lines, r.compileErrors().stream().map(RunResult.CompileError::line).toList(), context);
            return;
        }
        assertTrue(r.warnings().isEmpty() || r.truncated(), "unexpected warnings: " + r.warnings());

        // The trace is well-formed and replays consistently: every change's old value matches.
        TraceValidator.validateEvents(r.events());
        TraceReplayer replay = TraceReplayer.replay(r.events(), true, null);
        assertFalse(r.events().isEmpty(), context);

        if ("completed".equals(r.status()) && !r.truncated()) {
            // Output events rebuild stdout exactly, in order.
            assertEquals(r.stdout(), replay.output(), context);
            if (r.exitCode() != null && r.exitCode() == 0) {
                assertTrue(replay.stack().isEmpty(), name + ": frames left open: " + replay.stack().size());
            }
        }
    }
}
