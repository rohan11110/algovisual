package com.dsaviz.worker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dsaviz.trace.Json;
import com.dsaviz.trace.RunRequest;
import com.dsaviz.trace.RunResult;
import com.dsaviz.trace.RunStatus;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class RunServiceTest {

    /** A sandbox that blocks until released and returns a fixed, valid result. */
    static final class FakeSandbox implements Sandbox {
        final CountDownLatch release = new CountDownLatch(1);

        @Override
        public Output execute(RunRequest request) throws java.io.IOException {
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            RunResult r = new RunResult(RunResult.FORMAT_VERSION, "completed", false, null, 0, "hi\n", "", List.of(), null, List.of(),
                    List.of(), new RunResult.Timing(1, 1), null, List.of());
            return new Output(Json.MAPPER.writeValueAsBytes(r), "", 0, false, 5);
        }

        @Override
        public String describe() {
            return "fake";
        }
    }

    private static RunService.RunRecord await(RunService s, String id) throws InterruptedException {
        for (int i = 0; i < 200; i++) {
            var r = s.get(id).orElseThrow();
            if (r.status().isFinal()) return r;
            Thread.sleep(25);
        }
        throw new AssertionError("run did not finish");
    }

    @Test
    void runGoesFromQueuedToCompleted() throws Exception {
        FakeSandbox sandbox = new FakeSandbox();
        try (RunService s = new RunService(sandbox, new ResultValidator(1 << 20), 1, 4, Duration.ofMinutes(5), 100)) {
            String id = s.submit(new RunRequest("class A {}", ""));
            assertTrue(s.get(id).orElseThrow().status() == RunStatus.QUEUED
                    || s.get(id).orElseThrow().status() == RunStatus.RUNNING);
            sandbox.release.countDown();
            var done = await(s, id);
            assertEquals(RunStatus.COMPLETED, done.status());
            assertEquals("hi\n", done.result().stdout());
            assertTrue(s.get("no-such-id").isEmpty());
        }
    }

    @Test
    void fullQueueIsRejected() throws Exception {
        FakeSandbox sandbox = new FakeSandbox();
        try (RunService s = new RunService(sandbox, new ResultValidator(1 << 20), 1, 2, Duration.ofMinutes(5), 100)) {
            s.submit(new RunRequest("a", "")); // running
            Thread.sleep(100);
            s.submit(new RunRequest("b", "")); // queued
            s.submit(new RunRequest("c", "")); // queued
            assertThrows(RunService.QueueFullException.class, () -> s.submit(new RunRequest("d", "")));
            sandbox.release.countDown();
        }
    }

    @Test
    void sandboxFailureBecomesInternalError() throws Exception {
        Sandbox broken = new Sandbox() {
            @Override
            public Output execute(RunRequest request) throws java.io.IOException {
                throw new java.io.IOException("docker: not found");
            }

            @Override
            public String describe() {
                return "broken";
            }
        };
        try (RunService s = new RunService(broken, new ResultValidator(1 << 20), 1, 2, Duration.ofMinutes(5), 100)) {
            var done = await(s, s.submit(new RunRequest("x", "")));
            assertEquals(RunStatus.INTERNAL_ERROR, done.status());
            assertTrue(!done.result().error().message().contains("docker: not found"), "internal detail leaked");
        }
    }

    @Test
    void localSandboxRunsTheRealRunner() throws Exception {
        SandboxSettings d = SandboxSettings.defaults();
        SandboxSettings local = new SandboxSettings("local",
                Path.of(System.getProperty("dsaviz.agentJar")), Path.of(System.getProperty("dsaviz.runnerJar")),
                null, null, null, 0, 0, 0, 0, d.wallClock(), d.outerSlack(), d.maxResultBytes());
        try (RunService s = new RunService(new LocalProcessSandbox(local), new ResultValidator(d.maxResultBytes()),
                1, 2, Duration.ofMinutes(5), 100)) {
            String code = "public class Hi { public static void main(String[] a) { int x = 41; x++; System.out.println(x); } }";
            var done = await(s, s.submit(new RunRequest(code, "")));
            assertEquals(RunStatus.COMPLETED, done.status(), String.valueOf(done.result().error()));
            assertEquals("42\n", done.result().stdout());
            assertTrue(done.result().events().stream().anyMatch(e -> e.get("type").stringValue().equals("local")
                    && e.get("name").stringValue().equals("x") && e.get("value").intValue() == 42));
        }
    }
}
