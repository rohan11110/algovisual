package com.dsaviz.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dsaviz.trace.Limits;
import com.dsaviz.trace.RunResult;
import com.dsaviz.trace.TraceReplayer;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Step 5: every way a run can end early ends cleanly, with a usable partial trace. */
class LimitsTest {

    @Test
    void wallClockTimeoutKeepsPartialTrace() throws Exception {
        String code = """
                public class Sleeper {
                    public static void main(String[] args) throws Exception {
                        int[] a = {1, 2, 3};
                        a[0] = 9;
                        System.out.println("about to sleep");
                        Thread.sleep(60_000);
                        System.out.println("woke");
                    }
                }
                """;
        long start = System.nanoTime();
        RunResult r = TestSupport.runCode(code, "", Limits.defaults().withWallClock(Duration.ofSeconds(3)));
        long seconds = (System.nanoTime() - start) / 1_000_000_000L;

        assertEquals("timeout", r.status(), r.stderr());
        assertTrue(r.truncated());
        assertNull(r.exitCode());
        assertTrue(seconds < 10, "timeout took " + seconds + "s");
        assertEquals("about to sleep\n", r.stdout());
        // SIGTERM let the agent flush: the array write and the output before the sleep are present.
        assertTrue(r.events().stream().anyMatch(e -> e.get("type").stringValue().equals("arrayWrite")
                && e.get("value").intValue() == 9));
        TraceReplayer replay = TraceReplayer.replay(r.events(), true, null);
        assertEquals("about to sleep\n", replay.output());
    }

    @Test
    void stepLimitIsConfigurableAndTruncates() throws Exception {
        String code = """
                public class Counter {
                    public static void main(String[] args) {
                        int total = 0;
                        for (int i = 0; i < 1000; i++) {
                            total += i;
                        }
                        System.out.println(total);
                    }
                }
                """;
        RunResult full = TestSupport.runCode(code, "", Limits.defaults());
        assertEquals("completed", full.status());
        assertEquals("499500\n", full.stdout());
        assertFalse(full.truncated());

        RunResult cut = TestSupport.runCode(code, "", Limits.defaults().withMaxLineSteps(100));
        assertEquals("limit_exceeded", cut.status());
        assertEquals("steps", cut.limit());
        assertTrue(cut.truncated());
        assertEquals("", cut.stdout());
        long lines = cut.events().stream().filter(e -> e.get("type").stringValue().equals("line")).count();
        assertTrue(lines <= 100 && lines > 50, "line events: " + lines);
        TraceReplayer.replay(cut.events(), true, null);
    }

    @Test
    void stdoutIsCapped() throws Exception {
        String code = """
                public class Chatty {
                    public static void main(String[] args) {
                        String line = "x".repeat(1000);
                        for (int i = 0; i < 200; i++) System.out.println(line);
                    }
                }
                """;
        RunResult r = TestSupport.runCode(code, "", Limits.defaults());
        assertEquals("completed", r.status());
        assertEquals(64 * 1024, r.stdout().length());
        assertTrue(r.warnings().stream().anyMatch(w -> w.contains("stdout was cut")));
    }

    @Test
    void sourceWithoutMainIsACompileError() throws Exception {
        RunResult r = TestSupport.runCode("public class NoMain { void helper() {} }", "", Limits.defaults());
        assertEquals("compile_error", r.status());
        assertTrue(r.compileErrors().getFirst().message().contains("no main method"));
    }

    @Test
    void annotationProcessingIsOff() throws Exception {
        // -proc:none: even a processor on the classpath could not run. Here we just check the flag
        // does not break ordinary annotations.
        String code = """
                public class Annotated {
                    @Deprecated
                    static int old() { return 1; }
                    @SuppressWarnings("unused")
                    public static void main(String[] args) { System.out.println(old()); }
                }
                """;
        RunResult r = TestSupport.runCode(code, "", Limits.defaults());
        assertEquals("completed", r.status());
        assertEquals("1\n", r.stdout());
    }
}
