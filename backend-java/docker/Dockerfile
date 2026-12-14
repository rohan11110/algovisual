# Sandbox image: compiles and runs one submission, writes one JSON result to stdout.
# Build from the project root:  scripts/build-image.sh
# Run only through DockerSandbox, which adds the isolation flags (no network, read-only root,
# tmpfs /work, memory/cpu/pids limits, no capabilities, nobody user, gVisor runtime).
FROM eclipse-temurin:25-jdk

COPY agent/target/dsaviz-agent.jar runner/target/dsaviz-runner.jar /opt/dsaviz/

# Unprivileged; DockerSandbox also passes --user 65534:65534.
USER 65534:65534
WORKDIR /work
ENV LANG=C.UTF-8

# stdout carries the JSON result, so JVM warnings are sent to stderr.
# The runner JVM only compiles and supervises; the submitted program runs in a second JVM it
# starts with -Xmx128m and the agent. Both must fit in the container's memory limit.
ENTRYPOINT ["java", "-Xmx80m", "-Xss512k", "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1", \
            "-XX:-UsePerfData", "-XX:CICompilerCount=1", "-XX:MaxMetaspaceSize=96m", \
            "-Xlog:disable", "-Xlog:all=warning:stderr", \
            "-jar", "/opt/dsaviz/dsaviz-runner.jar", \
            "--agent", "/opt/dsaviz/dsaviz-agent.jar", "--work", "/work"]
