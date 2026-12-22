package com.dsaviz.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dsaviz.trace.Limits;
import com.dsaviz.trace.RunRequest;
import com.dsaviz.trace.RunResult;
import com.dsaviz.trace.RunResult.LineCount;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Counting runs: steps per line of main, with nothing recorded and without the limits of a trace. */
class CountingTest {

    private static RunResult count(String code, Limits limits) throws IOException {
        Path work = Files.createTempDirectory("dsaviz-count");
        try {
            return new TraceRunner(TestSupport.agentJar(), limits).run(new RunRequest(code, "", RunRequest.COUNT), work);
        } finally {
            TraceRunner.deleteTree(work);
        }
    }

    private static RunResult count(String code) throws IOException {
        return count(code, Limits.defaults());
    }

    @Test
    void countsTheStepsDoneFromEachLineOfMain() throws Exception {
        RunResult r = count("""
                class Main {
                    static int pairs(int n) {
                        int total = 0;
                        for (int i = 0; i < n; i++) {
                            for (int j = 0; j < n; j++) {
                                total++;
                            }
                        }
                        return total;
                    }
                    static int oneLine(int n) { int t = 0; for (int i = 0; i < n; i++) t += i; return t; }
                    public static void main(String[] args) {
                        int a = 10;
                        pairs(a);
                        pairs(100);
                        oneLine(1000);
                        System.out.println("done");
                    }
                }
                """);
        assertEquals("completed", r.status(), r.stderr());
        assertEquals("done\n", r.stdout());
        assertEquals(List.of(), r.events());
        assertEquals(List.of(14, 15, 16), r.counts().stream().map(LineCount::line).toList());
        double growth = (double) r.counts().get(1).steps() / r.counts().get(0).steps();
        assertTrue(growth > 80 && growth < 101, "100 times the pairs: " + growth);
        // A loop written on one line is counted round by round, not as a single step.
        assertTrue(r.counts().get(2).steps() >= 1000, r.counts().toString());
    }

    @Test
    void keepsFinishedCountsWhenItIsStopped() throws Exception {
        String spin = """
                class Main {
                    static void spin(long n) { while (n != 0) n--; }
                    static void sleep() throws Exception { Thread.sleep(60_000); }
                    static void fail(int n) { int[] a = new int[n]; a[n] = 1; }
                    static int deep(int n) { return deep(n + 1) + 1; }
                    public static void main(String[] args) throws Exception {
                        spin(1000);
                        %s;
                    }
                }
                """;
        RunResult endless = count(spin.formatted("spin(-1)"));
        assertEquals("limit_exceeded", endless.status());
        assertEquals("steps", endless.limit());
        RunResult slow = count(spin.formatted("sleep()"), Limits.defaults().withWallClock(Duration.ofSeconds(3)));
        assertEquals("timeout", slow.status());
        RunResult failed = count(spin.formatted("fail(3)"));
        assertEquals("runtime_error", failed.status());
        assertEquals("java.lang.ArrayIndexOutOfBoundsException", failed.error().type());
        RunResult deep = count(spin.formatted("deep(0)"));
        assertEquals("runtime_error", deep.status());
        assertEquals("java.lang.StackOverflowError", deep.error().type());
        for (RunResult r : List.of(endless, slow, failed, deep)) {
            assertEquals(List.of(7), r.counts().stream().map(LineCount::line).toList(), r.status());
            assertTrue(r.counts().getFirst().steps() >= 1000);
        }
    }

    @Test
    void worksOnEveryKindOfMethod() throws Exception {
        RunResult r = count("""
                import java.util.*;
                import java.util.function.*;
                class Main {
                    record P(int x) { P { if (x < 0) throw new IllegalArgumentException(); } }
                    interface Shape { default int area() { return 2; } }
                    enum E implements Shape { A, B }
                    static int f(int n) {
                        IntUnaryOperator twice = v -> {
                            int w = v;
                            do { w++; } while (w < v * 2);
                            return w;
                        };
                        int t = 0;
                        for (E e : E.values()) t += e.area();
                        try {
                            new P(-1);
                        } catch (IllegalArgumentException x) {
                            t += twice.applyAsInt(n);
                        } finally {
                            t++;
                        }
                        return t + switch (n) { case 1 -> 1; default -> new P(n).x(); };
                    }
                    public static void main(String[] args) {
                        System.out.println(f(50));
                    }
                }
                """);
        assertEquals("completed", r.status(), r.stderr() + r.warnings());
        assertEquals(List.of(), r.warnings());
        assertTrue(r.counts().getFirst().steps() > 50, r.counts().toString());
    }

    @Test
    void anOrdinaryRunHasNoCounts() throws Exception {
        assertEquals(List.of(), TestSupport.run("BubbleSort").counts());
    }
}
