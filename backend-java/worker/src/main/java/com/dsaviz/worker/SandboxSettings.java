package com.dsaviz.worker;

import java.nio.file.Path;
import java.time.Duration;

/**
 * Sandbox configuration.
 *
 * @param wallClock     compile-and-run budget enforced by the runner inside the sandbox
 * @param outerSlack    extra time the worker allows (container and runner start-up) before it kills
 *                      the sandbox from outside
 * @param dockerRuntime "runsc" (gVisor) in production on Linux; "runc" where gVisor is unavailable
 */
public record SandboxSettings(
        String mode,
        Path agentJar,
        Path runnerJar,
        String dockerBinary,
        String dockerImage,
        String dockerRuntime,
        int memoryMb,
        double cpus,
        int pidsLimit,
        int workTmpfsMb,
        Duration wallClock,
        Duration outerSlack,
        int maxResultBytes) {

    public static SandboxSettings defaults() {
        return new SandboxSettings("docker",
                Path.of("agent/target/dsaviz-agent.jar"),
                Path.of("runner/target/dsaviz-runner.jar"),
                null, "dsa-runner:latest", "runsc",
                256, 1.0, 64, 32,
                Duration.ofSeconds(10), Duration.ofSeconds(8),
                8 * 1024 * 1024);
    }

    public Duration outerTimeout() {
        return wallClock.plus(outerSlack);
    }
}
