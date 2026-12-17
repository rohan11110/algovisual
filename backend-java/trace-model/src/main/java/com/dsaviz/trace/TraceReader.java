package com.dsaviz.trace;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

/**
 * Reads the JSON-lines trace file the agent writes. Each line is either an event (has "seq") or a
 * marker (has "marker"): {"marker":"limit","limit":"steps"} or {"marker":"agentError","message":...}
 * or, from a counting run, {"marker":"count","line":12,"steps":340}.
 */
public final class TraceReader {

    /** Room for markers and the last event written just past the limit. */
    private static final long SLACK_BYTES = 256 * 1024;

    public record ParsedTrace(List<JsonNode> events, String limit, List<String> agentErrors, boolean partialTail,
                              List<RunResult.LineCount> counts) {}

    private TraceReader() {}

    public static ParsedTrace read(Path file, long maxTraceBytes) throws IOException, TraceFormatException {
        if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
            return new ParsedTrace(List.of(), null, List.of(), false, List.of());
        }
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new TraceFormatException("trace is not a regular file");
        }
        long size = Files.size(file);
        if (size > maxTraceBytes + SLACK_BYTES) throw new TraceFormatException("trace file too large");
        boolean endsWithNewline = endsWithNewline(file, size);
        try (InputStream in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            return read(in, endsWithNewline);
        }
    }

    static ParsedTrace read(InputStream in, boolean endsWithNewline) throws IOException, TraceFormatException {
        List<String> lines = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                lines.add(line);
            }
        }
        List<JsonNode> events = new ArrayList<>();
        List<String> agentErrors = new ArrayList<>();
        List<RunResult.LineCount> counts = new ArrayList<>();
        String limit = null;
        boolean partialTail = false;
        long lastSeq = 0;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.isBlank()) continue;
            boolean last = i == lines.size() - 1;
            JsonNode node;
            try {
                node = Json.MAPPER.readTree(line);
            } catch (JacksonException e) {
                if (last && !endsWithNewline) {
                    partialTail = true; // process was killed mid-write
                    break;
                }
                throw new TraceFormatException("line " + (i + 1) + " is not valid JSON");
            }
            if (node != null && node.isObject() && node.has("marker")) {
                String marker = node.get("marker").asString();
                if ("limit".equals(marker)) {
                    JsonNode l = node.get("limit");
                    if (l == null || !l.isString() || l.stringValue().length() > 32) {
                        throw new TraceFormatException("invalid limit marker");
                    }
                    limit = l.stringValue();
                } else if ("agentError".equals(marker)) {
                    JsonNode m = node.get("message");
                    String msg = m != null && m.isString() ? m.stringValue() : "unknown";
                    agentErrors.add(msg.length() > 500 ? msg.substring(0, 500) : msg);
                } else if ("count".equals(marker)) {
                    JsonNode l = node.get("line");
                    JsonNode s = node.get("steps");
                    if (l == null || !l.isInt() || s == null || !s.isIntegralNumber() || !s.canConvertToLong()) {
                        throw new TraceFormatException("invalid count marker");
                    }
                    counts.add(new RunResult.LineCount(l.intValue(), s.longValue()));
                } else {
                    throw new TraceFormatException("unknown marker");
                }
                continue;
            }
            lastSeq = TraceValidator.validateEvent(node, lastSeq);
            events.add(node);
        }
        return new ParsedTrace(events, limit, agentErrors, partialTail, counts);
    }

    private static boolean endsWithNewline(Path file, long size) throws IOException {
        if (size == 0) return true;
        try (var ch = Files.newByteChannel(file, LinkOption.NOFOLLOW_LINKS)) {
            ch.position(size - 1);
            var buf = java.nio.ByteBuffer.allocate(1);
            ch.read(buf);
            return buf.get(0) == '\n';
        }
    }
}
