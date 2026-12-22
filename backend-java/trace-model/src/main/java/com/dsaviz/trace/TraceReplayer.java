package com.dsaviz.trace;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import tools.jackson.databind.JsonNode;

/**
 * Rebuilds program state from a trace, the way a client would. In strict mode every change's
 * {@code old} value must match the state rebuilt so far, which proves the trace can be stepped
 * backwards as well as forwards.
 */
public final class TraceReplayer {

    public static final class HeapObject {
        public final String id;
        public final String kind;
        public final String className;
        public final Map<String, JsonNode> fields = new LinkedHashMap<>();
        public List<JsonNode> values = new ArrayList<>();
        public String text;
        public int length;

        HeapObject(String id, String kind, String className) {
            this.id = id;
            this.kind = kind;
            this.className = className;
        }
    }

    public static final class Frame {
        public final String id;
        public final String method;
        public final int depth;
        public final Map<String, JsonNode> locals = new LinkedHashMap<>();
        public int line = -1;

        Frame(String id, String method, int depth) {
            this.id = id;
            this.method = method;
            this.depth = depth;
        }
    }

    private final boolean strict;
    private final Map<String, HeapObject> heap = new LinkedHashMap<>();
    private final Map<String, JsonNode> statics = new LinkedHashMap<>();
    private final List<Frame> stack = new ArrayList<>();
    private final StringBuilder output = new StringBuilder();
    private long applied;

    public TraceReplayer(boolean strict) {
        this.strict = strict;
    }

    /** Replays all events, stopping before the first event matching {@code stopBefore} (may be null). */
    public static TraceReplayer replay(List<JsonNode> events, boolean strict, Predicate<JsonNode> stopBefore) {
        TraceReplayer r = new TraceReplayer(strict);
        for (JsonNode e : events) {
            if (stopBefore != null && stopBefore.test(e)) break;
            r.apply(e);
        }
        return r;
    }

    public void apply(JsonNode e) {
        String type = e.get("type").stringValue();
        switch (type) {
            case "call" -> {
                Frame f = new Frame(text(e, "frame"), text(e, "method"), e.get("depth").intValue());
                JsonNode args = e.get("args");
                if (args != null) {
                    for (Map.Entry<String, JsonNode> p : args.properties()) f.locals.put(p.getKey(), p.getValue());
                }
                if (e.has("this")) f.locals.put("this", e.get("this"));
                if (strict && f.depth != stack.size() + 1) fail(e, "depth " + f.depth + " but stack has " + stack.size());
                stack.add(f);
            }
            case "line" -> frame(e).line = e.get("line").intValue();
            case "local" -> frame(e).locals.put(text(e, "name"), e.get("value"));
            case "return" -> {
                Frame f = frame(e);
                if (strict && stack.getLast() != f) fail(e, "return from a frame that is not on top");
                while (!stack.isEmpty() && stack.removeLast() != f) {
                    // pop frames above f as well
                }
            }
            case "new" -> {
                String id = text(e, "id");
                if (strict && heap.containsKey(id)) fail(e, "object " + id + " created twice");
                HeapObject o = new HeapObject(id, text(e, "kind"), text(e, "class"));
                if (e.has("fields")) {
                    for (Map.Entry<String, JsonNode> p : e.get("fields").properties()) o.fields.put(p.getKey(), p.getValue());
                }
                switch (o.kind) {
                    case "array" -> {
                        o.length = e.get("length").intValue();
                        e.get("values").forEach(o.values::add);
                    }
                    case "map" -> e.get("entries").forEach(o.values::add);
                    case "text" -> o.text = text(e, "value");
                    case "list", "set", "deque", "queue", "collection" -> e.get("values").forEach(o.values::add);
                    default -> { }
                }
                heap.put(id, o);
            }
            case "arrayWrite" -> {
                HeapObject o = object(e);
                int index = e.get("index").intValue();
                if (index < o.values.size()) {
                    check(e, o.values.get(index), e.get("old"));
                    o.values.set(index, e.get("value"));
                }
            }
            case "fieldWrite" -> {
                HeapObject o = object(e);
                String field = text(e, "field");
                if (o.fields.containsKey(field)) check(e, o.fields.get(field), e.get("old"));
                o.fields.put(field, e.get("value"));
            }
            case "staticWrite" -> {
                String key = text(e, "class") + "." + text(e, "field");
                if (statics.containsKey(key)) check(e, statics.get(key), e.get("old"));
                statics.put(key, e.get("value"));
            }
            case "collectionChange" -> {
                HeapObject o = object(e);
                List<JsonNode> old = new ArrayList<>();
                e.get("old").forEach(old::add);
                if (strict && !old.equals(o.values)) fail(e, "collection old contents do not match");
                List<JsonNode> now = new ArrayList<>();
                e.get("value").forEach(now::add);
                o.values = now;
            }
            case "textChange" -> {
                HeapObject o = object(e);
                if (strict && !text(e, "old").equals(o.text)) fail(e, "text old value does not match");
                o.text = text(e, "value");
            }
            case "output" -> output.append(text(e, "text"));
            case "exception", "op", "reads" -> { } // these describe what happened; they change nothing
            default -> fail(e, "unknown type");
        }
        applied++;
    }

    private void check(JsonNode e, JsonNode current, JsonNode old) {
        if (strict && !current.equals(old)) {
            fail(e, "old value " + old + " but replayed state has " + current);
        }
    }

    private Frame frame(JsonNode e) {
        String id = text(e, "frame");
        for (int i = stack.size() - 1; i >= 0; i--) {
            if (stack.get(i).id.equals(id)) return stack.get(i);
        }
        fail(e, "unknown frame " + id);
        return null;
    }

    private HeapObject object(JsonNode e) {
        HeapObject o = heap.get(text(e, "id"));
        if (o == null) fail(e, "unknown object " + text(e, "id"));
        return o;
    }

    private static String text(JsonNode e, String f) {
        return e.get(f).stringValue();
    }

    private void fail(JsonNode e, String msg) {
        throw new IllegalStateException("replay failed at event " + e.get("seq") + " (" + e + "): " + msg);
    }

    // ---- queries used by tests and tools ----

    public Map<String, HeapObject> heap() {
        return heap;
    }

    public Map<String, JsonNode> statics() {
        return statics;
    }

    public List<Frame> stack() {
        return stack;
    }

    public String output() {
        return output.toString();
    }

    public long applied() {
        return applied;
    }

    public HeapObject deref(JsonNode value) {
        if (value == null || !value.isObject() || !value.has("ref")) return null;
        return heap.get(value.get("ref").stringValue());
    }

    /** Finds the innermost frame of a method, e.g. "Main.main". */
    public Frame frameOf(String method) {
        for (int i = stack.size() - 1; i >= 0; i--) {
            if (stack.get(i).method.equals(method)) return stack.get(i);
        }
        return null;
    }
}
