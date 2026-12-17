package com.dsaviz.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dsaviz.trace.CodeAnalysis;
import com.dsaviz.trace.CodeAnalysis.Fact;
import com.dsaviz.trace.CodeAnalysis.Variable;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The facts read from the source. One Java type must give different facts for different uses of it. */
class SourceAnalyzerTest {

    private static CodeAnalysis analyze(String code) throws IOException {
        Path dir = Files.createTempDirectory("dsaviz-analysis");
        try {
            SourceCompiler.Result r = new SourceCompiler().compile(
                    code, Files.createDirectory(dir.resolve("src")), Files.createDirectory(dir.resolve("classes")));
            assertTrue(r.ok(), () -> r.errors().toString());
            assertNotNull(r.analysis());
            return r.analysis();
        } finally {
            TraceRunner.deleteTree(dir);
        }
    }

    private static CodeAnalysis method(String body) throws IOException {
        return analyze("import java.util.*;\nclass Main {\n" + body + "\npublic static void main(String[] a) {}\n}\n");
    }

    private static Variable variable(CodeAnalysis a, String scope, String name) {
        return a.variables().stream().filter(v -> v.scope().equals(scope) && v.name().equals(name)).findFirst()
                .orElseThrow(() -> new AssertionError("no variable " + scope + "#" + name + " in " + a.variables()));
    }

    private static List<String> kinds(Variable v) {
        return v.facts().stream().map(Fact::kind).distinct().sorted().toList();
    }

    @Test
    void tellsTheUsesOfATwoDimensionalArrayApart() throws Exception {
        CodeAnalysis table = method("""
                static int f(int n) {
                    int[][] x = new int[n][n];
                    for (int i = 1; i < n; i++) {
                        for (int j = 1; j < n; j++) {
                            x[i][j] = Math.max(x[i - 1][j], x[i][j - 1]) + 1;
                        }
                    }
                    return x[n - 1][n - 1];
                }""");
        assertEquals(List.of("recurrence"), kinds(variable(table, "Main.f", "x")));
        assertEquals("array2d", variable(table, "Main.f", "x").shape());

        CodeAnalysis grid = method("""
                static void f(int[][] x, int r, int c) {
                    if (r < 0 || c < 0 || r >= x.length || c >= x[0].length || x[r][c] == 0) return;
                    x[r][c] = 0;
                    f(x, r + 1, c);
                    f(x, r - 1, c);
                    f(x, r, c + 1);
                    f(x, r, c - 1);
                }""");
        assertEquals(List.of("neighbours"), kinds(variable(grid, "Main.f", "x")));
        assertEquals(List.of("r", "c"), variable(grid, "Main.f", "x").facts().get(0).vars());

        CodeAnalysis graph = method("""
                static void f(int[][] x, boolean[] seen, int u) {
                    seen[u] = true;
                    for (int v = 0; v < x.length; v++) {
                        if (x[u][v] == 1 && !seen[v]) f(x, seen, v);
                    }
                }""");
        Variable x = variable(graph, "Main.f", "x");
        assertEquals(List.of("adjacency"), kinds(x));
        assertEquals(List.of("u", "v", "matrix"), x.facts().get(0).vars().subList(0, 3));
        assertTrue(kinds(variable(graph, "Main.f", "seen")).contains("visited"));

        CodeAnalysis plain = method("""
                static int f(int[][] x) {
                    int s = 0;
                    for (int i = 0; i < x.length; i++) {
                        for (int j = 0; j < x[i].length; j++) {
                            s += x[i][j];
                        }
                    }
                    return s;
                }""");
        assertEquals(List.of(), variable(plain, "Main.f", "x").facts());
        assertEquals(List.of(List.of("i"), List.of("j")), variable(plain, "Main.f", "x").indexes());
    }

    @Test
    void findsTheQueueAGraphWalkWaitsIn() throws Exception {
        CodeAnalysis a = method("""
                static void f(List<List<Integer>> near, int from) {
                    Queue<Integer> line = new ArrayDeque<>();
                    Set<Integer> done = new HashSet<>();
                    line.add(from);
                    while (!line.isEmpty()) {
                        int u = line.poll();
                        for (int v : near.get(u)) {
                            if (done.add(v)) line.add(v);
                        }
                    }
                }""");
        Fact f = variable(a, "Main.f", "near").facts().get(0);
        assertEquals("adjacency", f.kind());
        assertEquals(List.of("u", "v", "", "line"), f.vars());
    }

    @Test
    void doesNotMistakeOtherRecurrencesForSubAnswers() throws Exception {
        // Path compression writes what a recursive call returns, but it is not a memo table.
        CodeAnalysis a = method("""
                static int find(int[] parent, int x) {
                    if (parent[x] != x) parent[x] = find(parent, parent[x]);
                    return parent[x];
                }""");
        assertFalse(kinds(variable(a, "Main.find", "parent")).contains("memo"));
        assertFalse(kinds(variable(a, "Main.find", "parent")).contains("recurrence"));

        CodeAnalysis memo = method("""
                static Integer[] m = new Integer[50];
                static int f(int n) {
                    if (n < 2) return n;
                    if (m[n] != null) return m[n];
                    return m[n] = f(n - 1) + f(n - 2);
                }""");
        assertTrue(kinds(variable(memo, "Main", "m")).contains("memo"));
    }

    @Test
    void recognizesIndexArithmeticAndMovesInPlace() throws Exception {
        CodeAnalysis search = method("""
                static int f(int[] a, int t) {
                    int lo = 0, hi = a.length - 1;
                    while (lo <= hi) {
                        int mid = (lo + hi) / 2;
                        if (a[mid] == t) return mid;
                        if (a[mid] < t) lo = mid + 1;
                        else hi = mid - 1;
                    }
                    return -1;
                }""");
        assertTrue(kinds(variable(search, "Main.f", "a")).contains("halving"));

        CodeAnalysis swap = method("""
                static void f(int[] a, int i, int j) {
                    int t = a[i];
                    a[i] = a[j];
                    a[j] = t;
                }""");
        assertTrue(kinds(variable(swap, "Main.f", "a")).contains("swap"));
    }

    @Test
    void describesNodeClassesMethodsLoopsAndBranches() throws Exception {
        CodeAnalysis a = analyze("""
                import java.util.*;
                class Main {
                    static class Tree { int v; Tree left, right; }
                    static class Wide { int v; List<Wide> kids; }
                    static int size(Tree t) {
                        if (t == null) {
                            return 0;
                        } else {
                            return 1 + size(t.left) + size(t.right);
                        }
                    }
                    public static void main(String[] args) {
                        for (int i = 0; i < 2; i++) {
                            size(null);
                        }
                    }
                }
                """);
        var links = a.types().stream().filter(t -> t.name().equals("Main$Tree")).findFirst().orElseThrow().fields();
        assertEquals(2, links.stream().filter(f -> "one".equals(f.link())).count());
        var wide = a.types().stream().filter(t -> t.name().equals("Main$Wide")).findFirst().orElseThrow().fields();
        assertEquals("many", wide.get(1).link());
        assertEquals(2, a.methods().stream().filter(m -> m.name().equals("Main.size")).findFirst().orElseThrow().selfCalls());
        CodeAnalysis.Branch b = a.branches().get(0);
        assertEquals(List.of(6, 7, 9), List.of(b.line(), b.thenStart(), b.elseStart()));
        CodeAnalysis.Loop l = a.loops().get(0);
        assertEquals(List.of(13, 15, 14), List.of(l.startLine(), l.endLine(), l.bodyLine()));
    }

    @Test
    void codeTooDeepForTheCompilerIsACompileError() throws Exception {
        String code = "class Main { public static void main(String[] a) { int x = " + "1 + a.length + ".repeat(20_000) + "1; } }";
        Path dir = Files.createTempDirectory("dsaviz-analysis");
        try {
            SourceCompiler.Result r = new SourceCompiler().compile(code, dir.resolve("src"), dir.resolve("classes"));
            assertFalse(r.ok());
            assertFalse(r.errors().isEmpty());
        } finally {
            TraceRunner.deleteTree(dir);
        }
    }
}
