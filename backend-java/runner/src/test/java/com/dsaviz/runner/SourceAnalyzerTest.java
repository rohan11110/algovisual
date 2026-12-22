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
    void findsThePositionsAndWindowsOfATextOrArray() throws Exception {
        CodeAnalysis window = method("""
                static int f(String s) {
                    Map<Character, Integer> last = new HashMap<>();
                    int best = 0, left = 0;
                    for (int r = 0; r < s.length(); r++) {
                        char c = s.charAt(r);
                        if (last.containsKey(c)) left = Math.max(left, last.get(c) + 1);
                        last.put(c, r);
                        best = Math.max(best, r - left + 1);
                    }
                    return best;
                }""");
        Variable s = variable(window, "Main.f", "s");
        assertEquals("text", s.shape());
        assertEquals(List.of(List.of("r", "left")), s.indexes());
        assertEquals(List.of("window"), kinds(s));
        assertEquals(List.of("left", "r"), s.facts().getFirst().vars());

        CodeAnalysis sum = method("""
                static int f(int[] nums, int k) {
                    int sum = 0, best = 0, start = 0;
                    for (int i = 0; i < nums.length; i++) {
                        sum += nums[i];
                        while (sum > k) sum -= nums[start++];
                        best = Math.max(best, i - start + 1);
                        if (i - k + 1 > 0) best++;
                    }
                    return best;
                }""");
        assertEquals(List.of("start", "i"), variable(sum, "Main.f", "nums").facts().stream()
                .filter(f -> f.kind().equals("window")).findFirst().orElseThrow().vars());
        assertEquals(List.of(List.of("i", "start")), variable(sum, "Main.f", "nums").indexes(), "k never moves: not a position");

        CodeAnalysis ends = method("""
                static boolean f(String s, StringBuilder sb, int count, int mirrored) {
                    int l = 0, r = s.length() - 1;
                    while (l < r) if (s.charAt(l++) != s.charAt(r--)) return false;
                    String part = s.substring(l, r + 1) + s.substring(l, l + count) + s.charAt(s.length() - 1 - mirrored);
                    sb.insert(r, l);
                    for (char c : part.toCharArray()) l += c;
                    return true;
                }""");
        assertEquals(List.of(List.of("l", "r")), variable(ends, "Main.f", "s").indexes());
        assertEquals(List.of(), variable(ends, "Main.f", "s").facts());
        assertEquals(List.of(List.of("r")), variable(ends, "Main.f", "sb").indexes());
        Fact characters = variable(ends, "Main.f", "part").facts().getFirst();
        assertEquals("characters", characters.kind());
        assertEquals(List.of("c"), characters.vars());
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

    private static final String CASES = "../../frontend/src/engine/cases/";

    /** The facts of one kind about a variable of a test program, as "name: vars". */
    private static List<String> found(String program, String kind) throws IOException {
        String code = Files.readString(Path.of(CASES + program + ".java"));
        return analyze("import java.util.*;\n" + code).variables().stream()
                .flatMap(v -> v.facts().stream().filter(f -> f.kind().equals(kind)).map(f -> v.name() + ": " + String.join(" ", f.vars())))
                .distinct().toList();
    }

    @Test
    void findsForestsStoredAsParentLinks() throws Exception {
        assertEquals(List.of("p: x self"), found("RedundantConnection", "parentLink"));
        assertEquals(List.of("up: v negative"), found("ProvincesUnionFind", "parentLink"));
        assertEquals(List.of("boss: w self"), found("SynonymGroups", "parentLink"));
        // slow = nums[slow] jumps along the array, but nothing asks for a root.
        assertEquals(List.of(), found("FindDuplicate", "parentLink"));
        CodeAnalysis local = method("""
                static int[] up;
                static int find(int x) {
                    int p = up[x];
                    if (p == x) return x;
                    return up[x] = find(p);
                }
                static int cycle(int[] a) {
                    int i = 0;
                    while (a[i] != i) { int t = a[i]; a[i] = a[t]; a[t] = t; }
                    return i;
                }""");
        assertEquals(List.of("x", "self"), variable(local, "Main", "up").facts().stream().filter(f -> f.kind().equals("parentLink")).findFirst().orElseThrow().vars());
        assertFalse(kinds(variable(local, "Main.cycle", "a")).contains("parentLink"));
        CodeAnalysis minusOne = method("static int depth(int[] up, int x) { int d = 0; while (up[x] != -1) { x = up[x]; d++; } return d; }");
        assertEquals(List.of("x", "negative"), variable(minusOne, "Main.depth", "up").facts().stream().filter(f -> f.kind().equals("parentLink")).findFirst().orElseThrow().vars());
    }

    @Test
    void findsTreesStoredByPositionAndTheRangesOfTheirNodes() throws Exception {
        assertEquals(List.of("tree: node 1"), found("RangeSumSegmentTree", "childPair"));
        assertEquals(List.of("tree: Solution.build node lo hi closed", "tree: Solution.update node lo hi closed", "tree: Solution.query node lo hi closed"),
                found("RangeSumSegmentTree", "nodeRange"));
        assertEquals(List.of("st: i 0"), found("RangeMinZeroBased", "childPair"));
        assertEquals(List.of("st: Solution.make i s e closed", "st: Solution.ask i s e closed"), found("RangeMinZeroBased", "nodeRange"));
        assertEquals(List.of("t: i 1", "t: p 1"), found("SegmentTreeBottomUp", "childPair"));
        assertEquals(List.of(), found("SegmentTreeBottomUp", "nodeRange"));
        assertEquals(List.of(), found("HeapSortSift", "childPair"));
        CodeAnalysis half = method("""
                static int[] t = new int[64];
                static int build(int v, int from, int to) {
                    if (to - from == 1) return t[v] = from;
                    int m = (from + to) >> 1;
                    return t[v] = build(v << 1, from, m) + build(v << 1 | 1, m, to);
                }""");
        List<Fact> facts = variable(half, "Main", "t").facts();
        assertEquals(List.of("v", "1"), facts.stream().filter(f -> f.kind().equals("childPair")).findFirst().orElseThrow().vars());
        assertEquals(List.of("Main.build", "v", "from", "to", "open"), facts.stream().filter(f -> f.kind().equals("nodeRange")).findFirst().orElseThrow().vars());
    }

    @Test
    void findsStepsByTheLowestSetBit() throws Exception {
        assertEquals(List.of("bit: k down 1", "bit: k up 1"), found("CountSmallerFenwick", "lowbit"));
        assertEquals(List.of("f: at up 1", "f: at down 1"), found("PrefixSumsFenwick", "lowbit").stream().sorted((a, b) -> b.compareTo(a)).toList());
        assertEquals(List.of(), found("CountSmallerFenwick", "bits"), "a position, not a row of bits");
        CodeAnalysis zero = method("""
                static void add(int[] t, int i, int by) { for (; i < t.length; i |= i + 1) t[i] += by; }
                static int sum(int[] t, int i) { int s = 0; for (; i >= 0; i = (i & (i + 1)) - 1) s += t[i]; return s; }""");
        assertEquals(List.of("i", "up", "0"), variable(zero, "Main.add", "t").facts().stream().filter(f -> f.kind().equals("lowbit")).findFirst().orElseThrow().vars());
        assertEquals(List.of("i", "down", "0"), variable(zero, "Main.sum", "t").facts().stream().filter(f -> f.kind().equals("lowbit")).findFirst().orElseThrow().vars());
    }

    @Test
    void findsNumbersUsedAsRowsOfBits() throws Exception {
        assertEquals(List.of("n: update "), found("NumberOfOneBits", "bits"));
        assertEquals(List.of("left: update ", "x: operand "), found("SingleNumber", "bits"));
        assertEquals(List.of("mask: test i"), found("SubsetsByMask", "bits"));
        assertEquals(List.of("n: lastBit ", "n: shift ", "out: update "), found("ReverseBits", "bits"));
        assertEquals(List.of("exp: lastBit ", "exp: shift "), found("FastPower", "bits"));
        for (String other : List.of("RangeSumSegmentTree", "RangeMinZeroBased", "SegmentTreeBottomUp", "HeapSortSift")) assertEquals(List.of(), found(other, "bits"), other);
        CodeAnalysis not = method("""
                static int f(int[] a, int n, boolean p, boolean q) {
                    boolean r = p ^ q;
                    r |= p & q;
                    int lo = 0, hi = a.length - 1, ones = 0;
                    while (lo < hi) { int mid = (lo + hi) >>> 1; if (a[mid] < n) lo = mid + 1; else hi = mid; }
                    int i = hi;
                    while (i > 0) { if ((i & 1) == 1) ones += a[i]; i >>= 1; }
                    int total = 1 << ones;
                    ones += (n >> 2) & 1;
                    return total;
                }""");
        assertEquals(List.of("n"), not.variables().stream().filter(v -> kinds(v).contains("bits")).map(Variable::name).toList());
    }
}
