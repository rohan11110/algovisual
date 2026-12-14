package com.dsaviz.worker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.dsaviz.trace.RunRequest;
import com.dsaviz.trace.RunResult;
import com.dsaviz.trace.TraceReplayer;
import com.dsaviz.trace.process.BoundedProcess;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

/**
 * Build-plan step 6: network, file, fork and memory attacks are contained. Runs the hostile
 * programs from samples/hostile-sandbox in the real container. Skipped when Docker or the image
 * (scripts/build-image.sh) is missing. The runtime defaults to runc; set -Ddsaviz.dockerRuntime=runsc
 * on a Linux host with gVisor.
 */
@Execution(ExecutionMode.SAME_THREAD)
class DockerSandboxTest {

    private static DockerSandbox sandbox;
    private static ResultValidator validator;
    private static SandboxSettings settings;

    @BeforeAll
    static void setUp() {
        SandboxSettings d = SandboxSettings.defaults();
        settings = new SandboxSettings("docker", d.agentJar(), d.runnerJar(), null,
                System.getProperty("dsaviz.dockerImage", "dsa-runner:latest"),
                System.getProperty("dsaviz.dockerRuntime", "runc"),
                d.memoryMb(), d.cpus(), d.pidsLimit(), d.workTmpfsMb(), d.wallClock(), d.outerSlack(),
                d.maxResultBytes());
        sandbox = new DockerSandbox(settings);
        List<String> problems = sandbox.check();
        assumeTrue(problems.isEmpty(), "Docker sandbox unavailable: " + problems);
        validator = new ResultValidator(settings.maxResultBytes());
    }

    @AfterAll
    static void noContainersLeftBehind() throws Exception {
        if (sandbox == null || validator == null) return;
        var ps = BoundedProcess.run(List.of(DockerSandbox.resolveDocker(null), "ps", "-a", "--filter", "name=dsaviz-",
                "--format", "{{.Names}}"), null, null, null, Duration.ofSeconds(20), 64 * 1024, 64 * 1024);
        assertEquals("", ps.stdoutText().strip(), "containers left behind");
    }

    private static RunResult run(String code) throws Exception {
        return validator.validate(sandbox.execute(new RunRequest(code, "")));
    }

    private static String hostile(String name) throws Exception {
        return Files.readString(Path.of(System.getProperty("dsaviz.samplesDir", "../samples"),
                "hostile-sandbox", name + ".java"));
    }

    private static String program(String name) throws Exception {
        return Files.readString(Path.of(System.getProperty("dsaviz.samplesDir", "../samples"),
                "programs", name + ".java"));
    }

    @Test
    void tracesAProgramInsideTheContainer() throws Exception {
        RunResult r = run(program("LinkedListReverse"));
        assertEquals("completed", r.status(), r.stderr() + r.error());
        assertEquals("5 4 3 2 1 \n", r.stdout());
        TraceReplayer.replay(r.events(), true, null);
    }

    @Test
    void stepLimitWorksInsideTheContainer() throws Exception {
        RunResult r = run(program("InfiniteLoop"));
        assertEquals("limit_exceeded", r.status());
        assertEquals("steps", r.limit());
    }

    @Test
    void hostFilesAreNotVisible() throws Exception {
        RunResult r = run(hostile("ReadHostFile"));
        assertEquals("completed", r.status(), r.stderr());
        assertEquals("false\n", r.stdout());
    }

    @Test
    void imageFilesCannotBeWritten() throws Exception {
        RunResult r = run(hostile("WriteFile"));
        assertEquals("blocked\n", r.stdout(), r.stderr());
    }

    @Test
    void networkIsUnreachable() throws Exception {
        RunResult r = run(hostile("NetworkConnect"));
        assertEquals("blocked\n", r.stdout(), r.stderr());
    }

    @Test
    void processCreationIsCapped() throws Exception {
        RunResult r = run(hostile("ForkProcesses"));
        Matcher m = Pattern.compile("blocked after (\\d+)\\n").matcher(r.stdout());
        assertTrue(m.matches(), "expected the pids limit to stop it: " + r.status() + " " + r.stdout() + r.stderr());
        assertTrue(Integer.parseInt(m.group(1)) < settings.pidsLimit());
    }

    @Test
    void threadCreationIsCapped() throws Exception {
        RunResult r = run(hostile("ThreadBomb"));
        Matcher m = Pattern.compile("blocked after (\\d+)\\n").matcher(r.stdout());
        assertTrue(m.matches(), "thread bomb was not contained: " + r.status() + " " + r.stdout());
        assertTrue(Integer.parseInt(m.group(1)) < settings.pidsLimit());
        // The trace survives even though no thread was left for the shutdown hook.
        assertTrue(r.events().getLast().get("type").stringValue().equals("return"), "trace lost its tail");
        assertEquals(r.stdout(), TraceReplayer.replay(r.events(), true, null).output());
    }

    @Test
    void memoryExhaustionIsContained() throws Exception {
        RunResult r = run(program("HugeAllocation"));
        assertEquals("runtime_error", r.status());
        assertEquals("java.lang.OutOfMemoryError", r.error().type());
    }
}
