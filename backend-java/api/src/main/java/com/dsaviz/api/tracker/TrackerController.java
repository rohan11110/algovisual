package com.dsaviz.api.tracker;

import com.dsaviz.api.ApiException;
import com.dsaviz.api.account.AuthUser;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class TrackerController {

    static final int MAX_NOTE = 2000;
    static final int MAX_CODE_BYTES = 50 * 1024;

    public record SheetSummary(String id, String title, String description, int problems) {}

    /** A problem in a sheet listing: no template or example (see {@link ProblemDetail}). */
    public record ProblemRow(String slug, int number, String title, String difficulty, List<String> topics, String url) {
        static ProblemRow of(Sheets.Problem p) {
            return new ProblemRow(p.slug(), p.number(), p.title(), p.difficulty(), p.topics(), p.url());
        }
    }

    public record SectionView(String title, List<ProblemRow> problems) {}

    public record SheetView(String id, String title, String description, List<SectionView> sections) {}

    public record ProblemDetail(String slug, int number, String title, String difficulty, List<String> topics, String url,
            String template, String exampleInput, String sheet, String section) {}

    /** @param hasCode whether a solution is saved (the code itself comes with one problem) */
    public record ProgressView(boolean solved, Instant solvedAt, String source, boolean revisit, String note,
            boolean hasCode, String code, Instant updatedAt) {
        static ProgressView of(ProgressStore.Entry e, boolean withCode) {
            return new ProgressView(e.solvedAt() != null, e.solvedAt(), e.solvedSource(), e.revisit(), e.note(),
                    e.code() != null, withCode ? e.code() : null, e.updatedAt());
        }
    }

    /** Only the fields sent are changed. */
    public record ProgressUpdate(Boolean solved, Boolean revisit, String note, String code) {}

    private final Sheets sheets;
    private final ProgressStore store;
    private final Clock clock = Clock.systemUTC();

    public TrackerController(Sheets sheets, ProgressStore store) {
        this.sheets = sheets;
        this.store = store;
    }

    @GetMapping("/sheets")
    public List<SheetSummary> sheets() {
        return sheets.all().stream().map(s -> new SheetSummary(s.id(), s.title(), s.description(), s.size())).toList();
    }

    @GetMapping("/sheets/{id}")
    public SheetView sheet(@PathVariable String id) {
        Sheets.Sheet s = sheets.sheet(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "no such sheet"));
        return new SheetView(s.id(), s.title(), s.description(), s.sections().stream()
                .map(sec -> new SectionView(sec.title(), sec.problems().stream().map(ProblemRow::of).toList()))
                .toList());
    }

    @GetMapping("/problems/{slug}")
    public ProblemDetail problem(@PathVariable String slug) {
        Sheets.Placement at = placement(slug);
        Sheets.Problem p = at.problem();
        return new ProblemDetail(p.slug(), p.number(), p.title(), p.difficulty(), p.topics(), p.url(), p.template(),
                p.exampleInput(), at.sheet().id(), at.section().title());
    }

    @GetMapping("/me/progress")
    public Map<String, ProgressView> progress(AuthUser user) {
        Map<String, ProgressView> out = new LinkedHashMap<>();
        store.forUser(user.id()).forEach((slug, e) -> out.put(slug, ProgressView.of(e, false)));
        return out;
    }

    @GetMapping("/me/progress/{slug}")
    public ProgressView one(AuthUser user, @PathVariable String slug) {
        placement(slug);
        return store.get(user.id(), slug).map(e -> ProgressView.of(e, true))
                .orElse(new ProgressView(false, null, null, false, null, false, null, null));
    }

    @PutMapping("/me/progress/{slug}")
    public ProgressView update(AuthUser user, @PathVariable String slug, @RequestBody(required = false) ProgressUpdate body) {
        placement(slug);
        if (body == null) throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_request", "send solved, revisit, note or code");
        if (body.note() != null && body.note().length() > MAX_NOTE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_request", "notes are limited to " + MAX_NOTE + " characters");
        }
        if (body.code() != null && body.code().getBytes(StandardCharsets.UTF_8).length > MAX_CODE_BYTES) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_request", "code is limited to 50 KB");
        }
        Instant now = clock.instant();
        ProgressStore.Entry cur = store.get(user.id(), slug)
                .orElse(new ProgressStore.Entry(slug, null, null, false, null, null, now));
        Instant solvedAt = cur.solvedAt();
        String source = cur.solvedSource();
        if (body.solved() != null) {
            if (body.solved() && solvedAt == null) {
                solvedAt = now;
                source = "manual";
            } else if (!body.solved()) {
                solvedAt = null;
                source = null;
            }
        }
        ProgressStore.Entry next = new ProgressStore.Entry(slug, solvedAt, source,
                body.revisit() != null ? body.revisit() : cur.revisit(),
                body.note() != null ? blankToNull(body.note()) : cur.note(),
                body.code() != null ? blankToNull(body.code()) : cur.code(),
                now);
        store.put(user.id(), next);
        return ProgressView.of(next, true);
    }

    private Sheets.Placement placement(String slug) {
        return sheets.problem(slug).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "no such problem in any sheet"));
    }

    private static String blankToNull(String s) {
        return s.isBlank() ? null : s;
    }
}
