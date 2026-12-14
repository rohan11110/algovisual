package com.dsaviz.api;

import com.dsaviz.worker.DockerSandbox;
import com.dsaviz.worker.LocalProcessSandbox;
import com.dsaviz.worker.ResultValidator;
import com.dsaviz.worker.RunService;
import com.dsaviz.worker.Sandbox;
import com.dsaviz.worker.SandboxSettings;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Wires the worker into the API. For the first version the API and worker share a process on a
 * private machine; split them before public use so the API process has no access to Docker.
 */
@Configuration
public class WorkerConfiguration {

    private static final Logger log = LoggerFactory.getLogger(WorkerConfiguration.class);

    @Bean
    SandboxSettings sandboxSettings(DsavizProperties props) {
        DsavizProperties.Sandbox s = props.sandbox();
        return new SandboxSettings(s.mode(), s.agentJar(), s.runnerJar(), s.dockerBinary(), s.dockerImage(),
                s.dockerRuntime(), s.memoryMb(), s.cpus(), s.pidsLimit(), s.workTmpfsMb(), s.wallClock(),
                s.outerSlack(), s.maxResultBytes());
    }

    @Bean
    Sandbox sandbox(SandboxSettings settings, Environment env) {
        switch (settings.mode()) {
            case "docker" -> {
                DockerSandbox docker = new DockerSandbox(settings);
                List<String> problems = docker.check();
                problems.forEach(p -> log.error("sandbox problem: {}", p));
                if (!"runsc".equals(settings.dockerRuntime())) {
                    log.warn("Docker runtime is '{}', not gVisor (runsc): user code is separated from the host "
                            + "kernel only by ordinary container isolation. Use runsc on a Linux host for public use.",
                            settings.dockerRuntime());
                }
                return docker;
            }
            case "local" -> {
                String address = env.getProperty("server.address", "");
                if (!isLoopback(address)) {
                    throw new IllegalStateException("dsaviz.sandbox.mode=local runs submitted code unsandboxed and is "
                            + "only allowed with server.address=127.0.0.1 (got '" + address + "')");
                }
                log.warn("*** dsaviz.sandbox.mode=local: submitted code runs UNSANDBOXED on this machine. "
                        + "Development only; run nothing you did not write. ***");
                return new LocalProcessSandbox(settings);
            }
            default -> throw new IllegalStateException("dsaviz.sandbox.mode must be 'docker' or 'local'");
        }
    }

    @Bean(destroyMethod = "close")
    RunService runService(Sandbox sandbox, SandboxSettings settings, DsavizProperties props) {
        DsavizProperties.Queue q = props.queue();
        return new RunService(sandbox, new ResultValidator(settings.maxResultBytes()), q.workers(), q.capacity(),
                q.resultTtl(), q.maxStoredResults());
    }

    @Bean
    WebMvcConfigurer cors(DsavizProperties props) {
        List<String> origins = props.cors() == null || props.cors().allowedOrigins() == null
                ? List.of() : props.cors().allowedOrigins().stream().filter(o -> !o.isBlank()).toList();
        return new WebMvcConfigurer() {
            @Override
            public void addCorsMappings(CorsRegistry registry) {
                if (!origins.isEmpty()) {
                    registry.addMapping("/api/**").allowedOrigins(origins.toArray(String[]::new))
                            .allowedMethods("GET", "POST");
                }
            }
        };
    }

    static boolean isLoopback(String address) {
        if (address == null || address.isBlank()) return false;
        try {
            return InetAddress.getByName(address).isLoopbackAddress();
        } catch (UnknownHostException e) {
            return false;
        }
    }
}
