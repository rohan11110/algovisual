package com.dsaviz.agent;

import java.lang.instrument.Instrumentation;

/** Entry point named by {@code Premain-Class}. Runs on the main thread before the program's main method. */
public final class AgentMain {

    private AgentMain() {}

    public static void premain(String agentArgs, Instrumentation inst) throws Exception {
        AgentConfig cfg = AgentConfig.parse(agentArgs);
        UserClasses userClasses = UserClasses.scan(cfg.classesDir);
        if (cfg.count) Counter.init(cfg);
        else Probe.init(cfg);
        inst.addTransformer(new TraceTransformer(userClasses, cfg.count), false);
    }
}
