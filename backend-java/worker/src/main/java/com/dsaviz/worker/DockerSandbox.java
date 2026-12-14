package com.dsaviz.worker;

import com.dsaviz.trace.Json;
import com.dsaviz.trace.RunRequest;
import com.dsaviz.trace.process.BoundedProcess;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs each submission in a fresh, disposable container: no network, read-only root filesystem, a
 * small tmpfs for work files, memory/CPU/process limits, no capabilities, no privilege escalation,
 * an unprivileged user, and (in production) the gVisor runtime between user code and the host
 * kernel. Compilation happens inside the container too. The timeout is enforced from outside and
 * the container is removed after every run.
 */
public final class DockerSandbox implements Sandbox {

    private static final Logger log = LoggerFactory.getLogger(DockerSandbox.class);
    private static final List<String> DOCKER_LOCATIONS = List.of(
            "/usr/bin/docker", "/usr/local/bin/docker", "/opt/homebrew/bin/docker",
            "/Applications/Docker.app/Contents/Resources/bin/docker");

    private final SandboxSettings settings;
    private final String docker;

    public DockerSandbox(SandboxSettings settings) {
        this.settings = settings;
        this.docker = resolveDocker(settings.dockerBinary());
    }

    /** The docker command line for one run; public so it can be reviewed and tested. */
    public List<String> command(String containerName) {
        List<String> cmd = new ArrayList<>(List.of(
                docker, "run", "--rm", "-i",
                "--name", containerName,
                "--runtime=" + settings.dockerRuntime(),
                "--network=none",
                "--read-only",
                "--tmpfs", "/work:rw,nosuid,nodev,size=" + settings.workTmpfsMb() + "m,mode=1777",
                "--tmpfs", "/tmp:rw,nosuid,nodev,noexec,size=8m,mode=1777",
                "--memory=" + settings.memoryMb() + "m",
                "--memory-swap=" + settings.memoryMb() + "m",
                "--cpus=" + settings.cpus(),
                "--pids-limit=" + settings.pidsLimit(),
                "--ulimit", "nofile=256:256",
                "--cap-drop=ALL",
                "--security-opt", "no-new-privileges",
                "--user", "65534:65534",
                "--log-driver", "none",
                settings.dockerImage(),
                "--wall-clock-ms", Long.toString(settings.wallClock().toMillis())));
        return cmd;
    }

    @Override
    public Output execute(RunRequest request) throws IOException {
        String name = "dsaviz-" + UUID.randomUUID();
        try {
            BoundedProcess.Outcome o = BoundedProcess.run(command(name), null, dockerEnv(),
                    Json.MAPPER.writeValueAsBytes(request), settings.outerTimeout(), settings.maxResultBytes(), 16 * 1024);
            if (o.timedOut()) log.warn("sandbox {} timed out after {} ms; killed", name, o.millis());
            return new Output(o.stdout(), o.stderrText(), o.exitCode(), o.timedOut(), o.millis());
        } finally {
            // The docker CLI may be gone while the container lives on; remove it regardless.
            forceRemove(name);
        }
    }

    private void forceRemove(String name) {
        try {
            BoundedProcess.run(List.of(docker, "rm", "-f", name), null, dockerEnv(), null,
                    Duration.ofSeconds(15), 4096, 4096);
        } catch (IOException e) {
            log.warn("could not remove container {}: {}", name, e.toString());
        }
    }

    @Override
    public String describe() {
        return "docker image=" + settings.dockerImage() + " runtime=" + settings.dockerRuntime();
    }

    /** Checks the daemon is reachable and the image and runtime exist. Returns problems, if any. */
    public List<String> check() {
        List<String> problems = new ArrayList<>();
        try {
            var info = BoundedProcess.run(List.of(docker, "info", "--format", "{{json .Runtimes}}"), null,
                    dockerEnv(), null, Duration.ofSeconds(20), 64 * 1024, 16 * 1024);
            if (info.exitCode() != 0) {
                problems.add("docker daemon not reachable: " + info.stderrText().strip());
                return problems;
            }
            if (!info.stdoutText().contains("\"" + settings.dockerRuntime() + "\"")) {
                problems.add("docker runtime '" + settings.dockerRuntime() + "' is not installed");
            }
            var image = BoundedProcess.run(List.of(docker, "image", "inspect", settings.dockerImage()), null,
                    dockerEnv(), null, Duration.ofSeconds(20), 64 * 1024, 16 * 1024);
            if (image.exitCode() != 0) {
                problems.add("image " + settings.dockerImage() + " not found; run scripts/build-image.sh");
            }
        } catch (IOException e) {
            problems.add("cannot run docker: " + e.getMessage());
        }
        return problems;
    }

    private static Map<String, String> dockerEnv() {
        // The docker CLI needs HOME (for its config) and PATH (for credential helpers).
        String home = System.getProperty("user.home");
        String path = System.getenv().getOrDefault("PATH", "/usr/bin:/bin");
        return Map.of("HOME", home, "PATH", path + ":/Applications/Docker.app/Contents/Resources/bin");
    }

    static String resolveDocker(String configured) {
        if (configured != null && !configured.isBlank()) return configured;
        String path = System.getenv().getOrDefault("PATH", "");
        for (String dir : path.split(File.pathSeparator)) {
            Path p = Path.of(dir, "docker");
            if (Files.isExecutable(p)) return p.toString();
        }
        for (String candidate : DOCKER_LOCATIONS) {
            if (Files.isExecutable(Path.of(candidate))) return candidate;
        }
        return "docker";
    }
}
