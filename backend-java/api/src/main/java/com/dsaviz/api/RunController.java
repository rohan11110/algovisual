package com.dsaviz.api;

import com.dsaviz.trace.Limits;
import com.dsaviz.trace.RunRequest;
import com.dsaviz.trace.RunResult;
import com.dsaviz.worker.RunService;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class RunController {

    private static final Pattern RUN_ID = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    public record SubmitRequest(String code, String stdin, String mode) {}

    public record SubmitResponse(String id, String status) {}

    public record RunView(String id, String status, Instant createdAt, Instant finishedAt, RunResult result) {}

    private final RunService runs;
    private final Limits limits = Limits.defaults();

    public RunController(RunService runs) {
        this.runs = runs;
    }

    @PostMapping("/runs")
    public ResponseEntity<SubmitResponse> submit(@RequestBody(required = false) SubmitRequest body)
            throws RunService.QueueFullException {
        if (body == null || body.code() == null || body.code().isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_request", "\"code\" is required");
        }
        if (body.code().getBytes(StandardCharsets.UTF_8).length > limits.maxSourceBytes()) {
            throw new ApiException(HttpStatus.CONTENT_TOO_LARGE, "code_too_large",
                    "code is limited to " + limits.maxSourceBytes() / 1024 + " KB");
        }
        String stdin = body.stdin() == null ? "" : body.stdin();
        if (stdin.getBytes(StandardCharsets.UTF_8).length > limits.maxStdinBytes()) {
            throw new ApiException(HttpStatus.CONTENT_TOO_LARGE, "stdin_too_large",
                    "stdin is limited to " + limits.maxStdinBytes() / 1024 + " KB");
        }
        String mode = body.mode() == null ? RunRequest.TRACE : body.mode();
        if (!mode.equals(RunRequest.TRACE) && !mode.equals(RunRequest.COUNT)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_request", "\"mode\" must be \"trace\" or \"count\"");
        }
        String id = runs.submit(new RunRequest(body.code(), stdin, mode));
        return ResponseEntity.accepted()
                .location(URI.create("/api/v1/runs/" + id))
                .body(new SubmitResponse(id, "queued"));
    }

    @GetMapping("/runs/{id}")
    public RunView get(@PathVariable String id) {
        if (!RUN_ID.matcher(id).matches()) throw notFound();
        RunService.RunRecord r = runs.get(id).orElseThrow(RunController::notFound);
        return new RunView(r.id(), r.status().wire(), r.createdAt(), r.finishedAt(), r.result());
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        return Map.of("status", "ok", "sandbox", runs.sandboxDescription(),
                "queued", runs.queued(), "active", runs.active());
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "not_found", "no such run (results expire after a while)");
    }
}
