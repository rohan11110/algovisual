package com.dsaviz.api;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Settings under {@code dsaviz.*}; defaults live in application.properties. */
@ConfigurationProperties("dsaviz")
public record DsavizProperties(Sandbox sandbox, Queue queue, Cors cors) {

    /**
     * @param mode "docker" (isolated; required for anyone else's code) or "local" (unsandboxed
     *             subprocess for development; only allowed when the server listens on localhost)
     */
    public record Sandbox(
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
            int maxResultBytes) {}

    public record Queue(int workers, int capacity, Duration resultTtl, int maxStoredResults) {}

    public record Cors(List<String> allowedOrigins) {}
}
