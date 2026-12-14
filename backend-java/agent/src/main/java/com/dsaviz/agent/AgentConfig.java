package com.dsaviz.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Stream;

/** Agent arguments: {@code trace=<file>,classes=<dir>,maxSteps=..,maxDepth=..,maxBytes=..,maxOutput=..,maxObjects=..}. */
final class AgentConfig {
    Path traceFile;
    Path classesDir;
    int maxSteps = 10_000;
    int maxDepth = 500;
    long maxBytes = 5L * 1024 * 1024;
    int maxOutput = 64 * 1024;
    int maxObjects = 100_000;

    static AgentConfig parse(String args) {
        AgentConfig c = new AgentConfig();
        if (args == null || args.isBlank()) throw new IllegalArgumentException("agent arguments are required");
        for (String part : args.split(",")) {
            int eq = part.indexOf('=');
            if (eq < 0) throw new IllegalArgumentException("bad agent argument: " + part);
            String k = part.substring(0, eq).trim();
            String v = part.substring(eq + 1).trim();
            switch (k) {
                case "trace" -> c.traceFile = Path.of(v);
                case "classes" -> c.classesDir = Path.of(v);
                case "maxSteps" -> c.maxSteps = Integer.parseInt(v);
                case "maxDepth" -> c.maxDepth = Integer.parseInt(v);
                case "maxBytes" -> c.maxBytes = Long.parseLong(v);
                case "maxOutput" -> c.maxOutput = Integer.parseInt(v);
                case "maxObjects" -> c.maxObjects = Integer.parseInt(v);
                default -> throw new IllegalArgumentException("unknown agent argument: " + k);
            }
        }
        if (c.traceFile == null || c.classesDir == null) {
            throw new IllegalArgumentException("trace and classes are required");
        }
        return c;
    }

    /** Internal names (e.g. {@code Main$Node}) of every class compiled from the submission. */
    Set<String> scanUserClasses() throws IOException {
        Set<String> names = new HashSet<>();
        try (Stream<Path> files = Files.walk(classesDir)) {
            files.filter(p -> p.toString().endsWith(".class")).forEach(p -> {
                String rel = classesDir.relativize(p).toString();
                rel = rel.substring(0, rel.length() - ".class".length());
                names.add(rel.replace(p.getFileSystem().getSeparator(), "/"));
            });
        }
        return names;
    }
}
