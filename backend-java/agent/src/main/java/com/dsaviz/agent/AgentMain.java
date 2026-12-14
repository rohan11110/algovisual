package com.dsaviz.agent;

import java.lang.instrument.Instrumentation;
import java.util.Set;

/** Entry point named by {@code Premain-Class}. Runs on the main thread before the program's main method. */
public final class AgentMain {

    private AgentMain() {}

    public static void premain(String agentArgs, Instrumentation inst) throws Exception {
        AgentConfig cfg = AgentConfig.parse(agentArgs);
        Set<String> userClasses = cfg.scanUserClasses();
        Probe.init(cfg);
        inst.addTransformer(new TraceTransformer(userClasses), false);
    }
}
