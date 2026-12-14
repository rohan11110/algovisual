package com.dsaviz.worker;

import com.dsaviz.trace.RunRequest;
import com.dsaviz.trace.RunResult;
import com.dsaviz.trace.RunStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Bounded in-memory job queue and temporary result store. One sandbox per job; results expire
 * after a while. Replace with Redis and a database when there is more than one server.
 */
public final class RunService implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(RunService.class);

    /** A run as the API reports it. {@code result} is null until the run finishes. */
    public record RunRecord(String id, RunStatus status, Instant createdAt, Instant finishedAt, RunResult result) {
        RunRecord with(RunStatus s, Instant finished, RunResult r) {
            return new RunRecord(id, s, createdAt, finished, r);
        }
    }

    public static final class QueueFullException extends Exception {
        public QueueFullException() {
            super("too many runs are waiting; try again shortly");
        }
    }

    private final Sandbox sandbox;
    private final ResultValidator validator;
    private final ThreadPoolExecutor pool;
    private final ScheduledExecutorService janitor;
    private final Map<String, RunRecord> runs = new ConcurrentHashMap<>();
    private final Duration ttl;
    private final int maxStored;
    private final Clock clock;

    public RunService(Sandbox sandbox, ResultValidator validator, int workers, int queueCapacity,
                      Duration ttl, int maxStored) {
        this(sandbox, validator, workers, queueCapacity, ttl, maxStored, Clock.systemUTC());
    }

    RunService(Sandbox sandbox, ResultValidator validator, int workers, int queueCapacity,
               Duration ttl, int maxStored, Clock clock) {
        this.sandbox = sandbox;
        this.validator = validator;
        this.ttl = ttl;
        this.maxStored = maxStored;
        this.clock = clock;
        this.pool = new ThreadPoolExecutor(workers, workers, 0, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(queueCapacity), Thread.ofPlatform().name("dsaviz-worker-", 0).factory(),
                new ThreadPoolExecutor.AbortPolicy());
        this.janitor = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("dsaviz-janitor").factory());
        janitor.scheduleWithFixedDelay(this::expire, 1, 1, TimeUnit.MINUTES);
    }

    public String submit(RunRequest request) throws QueueFullException {
        if (runs.size() >= maxStored) {
            expire();
            if (runs.size() >= maxStored) throw new QueueFullException();
        }
        String id = UUID.randomUUID().toString();
        runs.put(id, new RunRecord(id, RunStatus.QUEUED, clock.instant(), null, null));
        try {
            pool.execute(() -> process(id, request));
        } catch (RejectedExecutionException e) {
            runs.remove(id);
            throw new QueueFullException();
        }
        return id;
    }

    public Optional<RunRecord> get(String id) {
        return Optional.ofNullable(runs.get(id));
    }

    public int queued() {
        return pool.getQueue().size();
    }

    public int active() {
        return pool.getActiveCount();
    }

    public String sandboxDescription() {
        return sandbox.describe();
    }

    private void process(String id, RunRequest request) {
        runs.computeIfPresent(id, (k, r) -> r.with(RunStatus.RUNNING, null, null));
        RunResult result;
        try {
            Sandbox.Output out = sandbox.execute(request);
            result = validator.validate(out);
            log.info("run {} finished: {} in {} ms ({} events)", id, result.status(), out.millis(), result.events().size());
        } catch (Exception e) {
            log.error("run {} failed in the sandbox layer", id, e);
            result = RunResult.failure(RunStatus.INTERNAL_ERROR, "the sandbox could not be started");
        }
        RunResult finalResult = result;
        runs.computeIfPresent(id, (k, r) -> r.with(finalResult.runStatus(), clock.instant(), finalResult));
    }

    /** Drops finished runs older than the TTL, then the oldest finished runs if over capacity. */
    void expire() {
        Instant cutoff = clock.instant().minus(ttl);
        runs.values().removeIf(r -> r.finishedAt() != null && r.finishedAt().isBefore(cutoff));
        if (runs.size() > maxStored) {
            runs.values().stream()
                    .filter(r -> r.finishedAt() != null)
                    .sorted(Comparator.comparing(RunRecord::finishedAt))
                    .limit(runs.size() - maxStored)
                    .forEach(r -> runs.remove(r.id()));
        }
    }

    @Override
    public void close() {
        pool.shutdownNow();
        janitor.shutdownNow();
    }
}
