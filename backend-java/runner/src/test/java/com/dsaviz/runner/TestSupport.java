package com.dsaviz.runner;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dsaviz.trace.Limits;
import com.dsaviz.trace.RunRequest;
import com.dsaviz.trace.RunResult;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

final class TestSupport {

    private TestSupport() {}

    static Path agentJar() {
        Path p = Path.of(System.getProperty("dsaviz.agentJar", "../agent/target/dsaviz-agent.jar"));
        assertTrue(Files.isRegularFile(p),
                "agent jar not found at " + p.toAbsolutePath() + "; build with `mvn verify` (not `mvn test`)");
        return p;
    }

    static Path programs() {
        return Path.of(System.getProperty("dsaviz.samplesDir", "../samples")).resolve("programs");
    }

    static String source(String name) throws IOException {
        return Files.readString(programs().resolve(name + ".java"));
    }

    static String stdin(String name) throws IOException {
        Path p = programs().resolve(name + ".stdin");
        return Files.exists(p) ? Files.readString(p) : "";
    }

    static RunResult run(String name) throws IOException {
        return runCode(source(name), stdin(name), Limits.defaults());
    }

    static RunResult runCode(String code, String stdin, Limits limits) throws IOException {
        Path work = Files.createTempDirectory("dsaviz-test");
        try {
            return new TraceRunner(agentJar(), limits).run(new RunRequest(code, stdin), work);
        } finally {
            TraceRunner.deleteTree(work);
        }
    }
}
