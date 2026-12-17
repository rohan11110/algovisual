package com.dsaviz.trace;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * Checks events against the version 2 trace schema. Events are produced inside the user's JVM, so
 * they are never trusted: user code shares that JVM with the probes and could forge or corrupt them.
 */
public final class TraceValidator {

    public static final Set<String> EVENT_TYPES = Set.of(
            "call", "line", "local", "return", "exception", "new", "arrayWrite", "fieldWrite",
            "staticWrite", "collectionChange", "textChange", "output", "op", "reads");

    public static final Set<String> OBJECT_KINDS = Set.of(
            "array", "object", "list", "set", "deque", "queue", "collection", "map", "text",
            "lambda", "opaque");

    private static final Pattern FRAME_ID = Pattern.compile("f[1-9][0-9]{0,9}");
    private static final Pattern OBJECT_ID = Pattern.compile("o[1-9][0-9]{0,9}");
    private static final Pattern LONG_TEXT = Pattern.compile("-?[0-9]{1,19}");
    private static final Set<String> SPECIAL_FLOATS = Set.of("NaN", "Infinity", "-Infinity");
    private static final int MAX_STRING = 100_000;
    private static final int MAX_NAME = 1_000;

    private TraceValidator() {}

    /** Validates a full event list: each event, and strictly increasing seq numbers. */
    public static void validateEvents(List<JsonNode> events) throws TraceFormatException {
        long lastSeq = 0;
        for (JsonNode e : events) {
            lastSeq = validateEvent(e, lastSeq);
        }
    }

    /** Validates one event and returns its seq. */
    public static long validateEvent(JsonNode e, long lastSeq) throws TraceFormatException {
        if (e == null || !e.isObject()) throw new TraceFormatException("event is not an object");
        JsonNode seqNode = e.get("seq");
        if (seqNode == null || !seqNode.isIntegralNumber()) throw bad(lastSeq, "missing seq");
        long seq = seqNode.longValue();
        if (seq <= lastSeq) throw bad(lastSeq, "seq not increasing");
        String type = name(e, "type", seq);
        if (!EVENT_TYPES.contains(type)) throw bad(seq, "unknown event type");

        switch (type) {
            case "call" -> {
                frame(e, seq);
                name(e, "method", seq);
                if (intField(e, "depth", seq) < 1) throw bad(seq, "depth < 1");
                JsonNode args = e.get("args");
                if (args != null) {
                    if (!args.isObject()) throw bad(seq, "args not an object");
                    for (Map.Entry<String, JsonNode> p : args.properties()) {
                        if (p.getKey().length() > MAX_NAME) throw bad(seq, "argument name too long");
                        value(p.getValue(), seq);
                    }
                }
                if (e.has("this")) value(e.get("this"), seq);
            }
            case "line" -> {
                frame(e, seq);
                if (intField(e, "line", seq) < 0) throw bad(seq, "negative line");
            }
            case "local" -> {
                frame(e, seq);
                name(e, "name", seq);
                value(required(e, "value", seq), seq);
            }
            case "return" -> {
                frame(e, seq);
                if (e.has("value")) value(e.get("value"), seq);
                if (e.has("threw") && !e.get("threw").isBoolean()) throw bad(seq, "threw not boolean");
            }
            case "exception" -> {
                frame(e, seq);
                name(e, "class", seq);
                optionalString(e, "message", seq);
            }
            case "new" -> validateNew(e, seq);
            case "arrayWrite" -> {
                objectId(e, seq);
                if (intField(e, "index", seq) < 0) throw bad(seq, "negative index");
                value(required(e, "old", seq), seq);
                value(required(e, "value", seq), seq);
            }
            case "fieldWrite" -> {
                objectId(e, seq);
                name(e, "class", seq);
                name(e, "field", seq);
                value(required(e, "old", seq), seq);
                value(required(e, "value", seq), seq);
            }
            case "staticWrite" -> {
                name(e, "class", seq);
                name(e, "field", seq);
                value(required(e, "old", seq), seq);
                value(required(e, "value", seq), seq);
            }
            case "collectionChange" -> {
                objectId(e, seq);
                contents(required(e, "old", seq), seq);
                contents(required(e, "value", seq), seq);
            }
            case "textChange" -> {
                objectId(e, seq);
                string(required(e, "old", seq), seq);
                string(required(e, "value", seq), seq);
            }
            case "op" -> {
                objectId(e, seq);
                name(e, "method", seq);
                JsonNode args = required(e, "args", seq);
                if (!args.isArray() || args.size() > 16) throw bad(seq, "invalid args");
                for (JsonNode a : args) value(a, seq);
                value(required(e, "result", seq), seq);
            }
            case "reads" -> {
                JsonNode cells = required(e, "cells", seq);
                if (!cells.isArray()) throw bad(seq, "cells not an array");
                for (JsonNode c : cells) {
                    if (!c.isArray() || c.size() != 2 || !c.get(0).isString() || !OBJECT_ID.matcher(c.get(0).stringValue()).matches()
                            || !c.get(1).isIntegralNumber() || c.get(1).longValue() < 0) throw bad(seq, "invalid cell");
                }
            }
            case "output" -> string(required(e, "text", seq), seq);
            default -> throw bad(seq, "unknown event type");
        }
        return seq;
    }

    private static void validateNew(JsonNode e, long seq) throws TraceFormatException {
        objectId(e, seq);
        String kind = name(e, "kind", seq);
        if (!OBJECT_KINDS.contains(kind)) throw bad(seq, "unknown object kind");
        name(e, "class", seq);
        JsonNode own = e.get("fields"); // also present on a user class that extends a JDK collection
        if (own != null) {
            if (!own.isObject()) throw bad(seq, "fields not an object");
            for (Map.Entry<String, JsonNode> p : own.properties()) {
                if (p.getKey().length() > MAX_NAME) throw bad(seq, "field name too long");
                value(p.getValue(), seq);
            }
        }
        switch (kind) {
            case "array" -> {
                if (intField(e, "length", seq) < 0) throw bad(seq, "negative length");
                contents(required(e, "values", seq), seq);
            }
            case "object" -> required(e, "fields", seq);
            case "list", "set", "deque", "queue", "collection" -> {
                if (intField(e, "size", seq) < 0) throw bad(seq, "negative size");
                contents(required(e, "values", seq), seq);
            }
            case "map" -> {
                if (intField(e, "size", seq) < 0) throw bad(seq, "negative size");
                contents(required(e, "entries", seq), seq);
            }
            case "text" -> string(required(e, "value", seq), seq);
            default -> { /* lambda, opaque: class only */ }
        }
    }

    /** Collection or array contents: a list of values, or of [key, value] pairs for maps. */
    private static void contents(JsonNode n, long seq) throws TraceFormatException {
        if (!n.isArray()) throw bad(seq, "contents not an array");
        for (JsonNode item : n) {
            if (item.isArray()) {
                if (item.size() != 2) throw bad(seq, "map entry is not a pair");
                value(item.get(0), seq);
                value(item.get(1), seq);
            } else {
                value(item, seq);
            }
        }
    }

    /** A single encoded Java value. */
    static void value(JsonNode v, long seq) throws TraceFormatException {
        if (v == null) throw bad(seq, "missing value");
        if (v.isNull() || v.isBoolean() || v.isNumber()) return;
        if (v.isString()) {
            if (v.stringValue().length() > MAX_STRING) throw bad(seq, "string too long");
            return;
        }
        if (!v.isObject()) throw bad(seq, "invalid value");
        if (v.size() == 1) {
            if (v.has("ref")) {
                if (!v.get("ref").isString() || !OBJECT_ID.matcher(v.get("ref").stringValue()).matches()) {
                    throw bad(seq, "invalid ref");
                }
                return;
            }
            if (v.has("char")) {
                JsonNode c = v.get("char");
                if (!c.isString() || c.stringValue().length() != 1) throw bad(seq, "invalid char");
                return;
            }
            if (v.has("long")) {
                JsonNode l = v.get("long");
                if (!l.isString() || !LONG_TEXT.matcher(l.stringValue()).matches()) throw bad(seq, "invalid long");
                return;
            }
            for (String f : List.of("double", "float")) {
                if (v.has(f)) {
                    JsonNode d = v.get(f);
                    if (!d.isString() || !SPECIAL_FLOATS.contains(d.stringValue())) throw bad(seq, "invalid " + f);
                    return;
                }
            }
        }
        if (v.size() == 2 && v.has("enum") && v.has("name")
                && v.get("enum").isString() && v.get("name").isString()
                && v.get("enum").stringValue().length() <= MAX_NAME
                && v.get("name").stringValue().length() <= MAX_NAME) {
            return;
        }
        throw bad(seq, "invalid value object");
    }

    private static JsonNode required(JsonNode e, String field, long seq) throws TraceFormatException {
        JsonNode n = e.get(field);
        if (n == null) throw bad(seq, "missing " + field);
        return n;
    }

    private static String name(JsonNode e, String field, long seq) throws TraceFormatException {
        JsonNode n = required(e, field, seq);
        if (!n.isString() || n.stringValue().isEmpty() || n.stringValue().length() > MAX_NAME) {
            throw bad(seq, "invalid " + field);
        }
        return n.stringValue();
    }

    private static void optionalString(JsonNode e, String field, long seq) throws TraceFormatException {
        JsonNode n = e.get(field);
        if (n != null && !n.isNull()) string(n, seq);
    }

    private static void string(JsonNode n, long seq) throws TraceFormatException {
        if (!n.isString() || n.stringValue().length() > MAX_STRING) throw bad(seq, "invalid string");
    }

    private static long intField(JsonNode e, String field, long seq) throws TraceFormatException {
        JsonNode n = required(e, field, seq);
        if (!n.isIntegralNumber()) throw bad(seq, "invalid " + field);
        return n.longValue();
    }

    private static void frame(JsonNode e, long seq) throws TraceFormatException {
        JsonNode n = required(e, "frame", seq);
        if (!n.isString() || !FRAME_ID.matcher(n.stringValue()).matches()) throw bad(seq, "invalid frame");
    }

    private static void objectId(JsonNode e, long seq) throws TraceFormatException {
        JsonNode n = required(e, "id", seq);
        if (!n.isString() || !OBJECT_ID.matcher(n.stringValue()).matches()) throw bad(seq, "invalid id");
    }

    private static TraceFormatException bad(long seq, String what) {
        return new TraceFormatException("event near seq " + seq + ": " + what);
    }
}
