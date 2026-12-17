package com.dsaviz.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dsaviz.trace.RunResult;
import com.dsaviz.trace.TraceReplayer;
import com.dsaviz.trace.TraceReplayer.Frame;
import com.dsaviz.trace.TraceReplayer.HeapObject;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * The design's "early check after step 4": rebuild the data-structure picture using only the
 * JSON trace. Anything that cannot be drawn here is missing from the trace.
 */
class TraceShapeTest {

    /** Replays up to (not including) the return of the given method's outermost frame. */
    private static TraceReplayer beforeReturnOf(RunResult r, String method) {
        assertEquals("completed", r.status(), r.stderr());
        String[] frame = new String[1];
        Predicate<JsonNode> stop = e -> {
            String type = e.get("type").stringValue();
            if (type.equals("call") && frame[0] == null && e.get("method").stringValue().equals(method)) {
                frame[0] = e.get("frame").stringValue();
            }
            return type.equals("return") && e.get("frame").stringValue().equals(frame[0]);
        };
        return TraceReplayer.replay(r.events(), true, stop);
    }

    private static List<Integer> chain(TraceReplayer t, JsonNode start, String valueField, String nextField) {
        List<Integer> out = new ArrayList<>();
        HeapObject n = t.deref(start);
        while (n != null && out.size() < 100) {
            out.add(n.fields.get(valueField).intValue());
            n = t.deref(n.fields.get(nextField));
        }
        return out;
    }

    private static void inorder(TraceReplayer t, HeapObject n, List<Integer> out) {
        if (n == null) return;
        inorder(t, t.deref(n.fields.get("left")), out);
        out.add(n.fields.get("key").intValue());
        inorder(t, t.deref(n.fields.get("right")), out);
    }

    @Test
    void linkedListReversalCanBeDrawn() throws Exception {
        RunResult r = TestSupport.run("LinkedListReverse");

        // Just before reverse() is called, the list reads 1..5 from head.
        TraceReplayer before = TraceReplayer.replay(r.events(), true,
                e -> e.get("type").stringValue().equals("call")
                        && e.get("method").stringValue().equals("LinkedListReverse.reverse"));
        Frame main = before.frameOf("LinkedListReverse.main");
        assertEquals(List.of(1, 2, 3, 4, 5), chain(before, main.locals.get("head"), "val", "next"));

        // At the end, head points at the reversed list.
        TraceReplayer after = beforeReturnOf(r, "LinkedListReverse.main");
        main = after.frameOf("LinkedListReverse.main");
        assertEquals(List.of(5, 4, 3, 2, 1), chain(after, main.locals.get("head"), "val", "next"));
        assertEquals(5, after.heap().values().stream().filter(o -> o.className.equals("LinkedListReverse$Node")).count());
    }

    @Test
    void bstCanBeDrawn() throws Exception {
        RunResult r = TestSupport.run("BstInsert");
        TraceReplayer t = beforeReturnOf(r, "BstInsert.main");
        HeapObject root = t.deref(t.frameOf("BstInsert.main").locals.get("root"));
        assertNotNull(root);
        assertEquals(50, root.fields.get("key").intValue());
        assertEquals(30, t.deref(root.fields.get("left")).fields.get("key").intValue());
        assertEquals(70, t.deref(root.fields.get("right")).fields.get("key").intValue());
        List<Integer> keys = new ArrayList<>();
        inorder(t, root, keys);
        assertEquals(List.of(20, 30, 40, 50, 60, 70, 80), keys);

        // Recursion is visible: insert() reached depth 4 (main, insert, insert, insert).
        int maxInsertDepth = r.events().stream()
                .filter(e -> e.get("type").stringValue().equals("call")
                        && e.get("method").stringValue().equals("BstInsert.insert"))
                .mapToInt(e -> e.get("depth").intValue()).max().orElse(0);
        assertEquals(4, maxInsertDepth);
    }

    @Test
    void graphBfsCanBeDrawn() throws Exception {
        RunResult r = TestSupport.run("GraphBfs");
        TraceReplayer t = beforeReturnOf(r, "GraphBfs.main");
        Frame main = t.frameOf("GraphBfs.main");

        HeapObject adj = t.deref(main.locals.get("adj"));
        assertEquals("list", adj.kind);
        assertEquals(6, adj.values.size());
        List<Integer> neighboursOf0 = new ArrayList<>();
        t.deref(adj.values.get(0)).values.forEach(v -> neighboursOf0.add(v.intValue()));
        assertEquals(List.of(1, 2), neighboursOf0);

        HeapObject visited = t.deref(main.locals.get("visited"));
        assertEquals("set", visited.kind);
        assertEquals(6, visited.values.size());

        HeapObject queue = t.deref(main.locals.get("queue"));
        assertEquals("deque", queue.kind);
        assertTrue(queue.values.isEmpty());
        // The queue was visible while it held vertices.
        String queueId = queue.id;
        int maxQueue = r.events().stream()
                .filter(e -> e.get("type").stringValue().equals("collectionChange")
                        && e.get("id").stringValue().equals(queueId))
                .mapToInt(e -> e.get("value").size()).max().orElse(0);
        assertTrue(maxQueue >= 2, "queue never held 2 vertices");
    }

    @Test
    void mapEntriesAndNestedListsCanBeDrawn() throws Exception {
        TraceReplayer words = beforeReturnOf(TestSupport.run("WordFrequency"), "WordFrequency.main");
        HeapObject counts = words.deref(words.frameOf("WordFrequency.main").locals.get("counts"));
        assertEquals("map", counts.kind);
        JsonNode first = counts.values.get(0);
        assertEquals("and", first.get(0).stringValue());
        assertEquals(2, first.get(1).intValue());

        TraceReplayer perms = beforeReturnOf(TestSupport.run("Permutations"), "Permutations.main");
        HeapObject out = perms.deref(perms.frameOf("Permutations.main").locals.get("out"));
        assertEquals(6, out.values.size());
        for (JsonNode p : out.values) assertEquals(3, perms.deref(p).values.size());
    }

    @Test
    void indirectArrayChangesAreRecorded() throws Exception {
        TraceReplayer t = beforeReturnOf(TestSupport.run("ArraysSortCopy"), "ArraysSortCopy.main");
        Frame main = t.frameOf("ArraysSortCopy.main");
        List<Integer> b = new ArrayList<>();
        t.deref(main.locals.get("b")).values.forEach(v -> b.add(v.intValue()));
        assertEquals(List.of(0, 1, 3, 7, 9, 42), b);
        List<Integer> a = new ArrayList<>();
        t.deref(main.locals.get("a")).values.forEach(v -> a.add(v.intValue()));
        assertEquals(List.of(1, 3, 7, 9), a);
    }

    @Test
    void staticsAndTaggedValuesAreRecorded() throws Exception {
        TraceReplayer memo = beforeReturnOf(TestSupport.run("FibMemo"), "FibMemo.main");
        HeapObject arr = memo.deref(memo.statics().get("FibMemo.memo"));
        assertEquals("12586269025", arr.values.get(50).get("long").stringValue());

        TraceReplayer edge = beforeReturnOf(TestSupport.run("NumericEdgeValues"), "NumericEdgeValues.main");
        Frame f = edge.frameOf("NumericEdgeValues.main");
        assertEquals("9223372036854775807", f.locals.get("big").get("long").stringValue());
        assertEquals("Infinity", f.locals.get("inf").get("double").stringValue());
        assertEquals("NaN", f.locals.get("nan").get("double").stringValue());
        assertEquals("Q", f.locals.get("c").get("char").stringValue());
        assertTrue(f.locals.get("flag").booleanValue());
        assertEquals(-56, f.locals.get("b").intValue());
    }

    private static List<JsonNode> ofType(RunResult r, String type) {
        return r.events().stream().filter(e -> e.get("type").stringValue().equals(type)).toList();
    }

    @Test
    void operationsSayWhichMethodWasCalledAndWhatItGave() throws Exception {
        List<String> calls = ofType(TestSupport.run("GraphBfs"), "op").stream()
                .map(e -> e.get("method").stringValue() + e.get("args") + " " + e.get("result")).toList();
        assertTrue(calls.contains("poll[] 0"), calls.toString());
        assertTrue(calls.contains("add[0] true"), calls.toString());
        assertTrue(calls.contains("add[0] false"), "adding a visited node again is recorded: " + calls);
    }

    @Test
    void readsNameTheCellsALineUsed() throws Exception {
        RunResult r = TestSupport.run("GridPathsDp");
        // t[1][1] = min(t[0][1], t[1][0]) + cost[1][1]: three cells read, then 7 written to column 1.
        List<JsonNode> events = r.events();
        int at = 0;
        while (!(events.get(at).get("type").stringValue().equals("line") && events.get(at).get("line").intValue() == 15)) at++;
        JsonNode reads = events.get(at + 1);
        assertEquals("reads", reads.get("type").stringValue());
        assertEquals(List.of(1, 0, 1), reads.get("cells").valueStream().map(c -> c.get(1).intValue()).toList());
        assertEquals(3, reads.get("cells").valueStream().map(c -> c.get(0).stringValue()).distinct().count());
        JsonNode write = events.get(at + 2);
        assertEquals("arrayWrite", write.get("type").stringValue());
        assertEquals(7, write.get("value").intValue());
        assertEquals(reads.get("cells").get(1).get(0), write.get("id"), "t[1][0] is in the row written to");
    }

    @Test
    void aClassExtendingACollectionShowsItsContentsAndItsFields() throws Exception {
        RunResult r = TestSupport.run("LruCache");
        TraceReplayer t = beforeReturnOf(r, "LruCache.main");
        HeapObject cache = t.heap().values().stream().filter(o -> o.className.equals("LruCache$Cache")).findFirst().orElseThrow();
        assertEquals("map", cache.kind);
        JsonNode made = ofType(r, "new").stream().filter(e -> e.get("class").stringValue().equals("LruCache$Cache")).findFirst().orElseThrow();
        assertTrue(made.get("fields").has("limit"));
        assertTrue(ofType(r, "collectionChange").size() >= 3, "entries were recorded");
    }
}
