package com.dsaviz.agent;

import java.nio.file.Path;

/** Agent arguments: {@code trace=<file>,classes=<dir>,maxSteps=..,maxDepth=..,maxBytes=..,maxOutput=..,maxObjects=..,count=..}. */
final class AgentConfig {
    Path traceFile;
    Path classesDir;
    int maxSteps = 10_000;
    int maxDepth = 500;
    long maxBytes = 5L * 1024 * 1024;
    int maxOutput = 64 * 1024;
    int maxObjects = 100_000;
    /** Count steps instead of recording events. */
    boolean count;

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
                case "count" -> c.count = Boolean.parseBoolean(v);
                default -> throw new IllegalArgumentException("unknown agent argument: " + k);
            }
        }
        if (c.traceFile == null || c.classesDir == null) {
            throw new IllegalArgumentException("trace and classes are required");
        }
        return c;
    }
}
