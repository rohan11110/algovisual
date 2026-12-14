package com.dsaviz.api.tracker;

import com.dsaviz.trace.Json;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

/**
 * Problem sheets, loaded once from classpath:sheets/*.json (built by sheets/build-sheet.py).
 * Problems are identified by their LeetCode slug across all sheets.
 */
@Component
public class Sheets {

    public record Problem(String slug, int number, String title, String difficulty, List<String> topics,
            String template, String exampleInput) {
        public String url() {
            return "https://leetcode.com/problems/" + slug + "/";
        }
    }

    public record Section(String title, List<Problem> problems) {}

    public record Sheet(String id, String title, String description, List<Section> sections) {
        public int size() {
            return sections.stream().mapToInt(s -> s.problems().size()).sum();
        }
    }

    /** Where a problem appears. */
    public record Placement(Sheet sheet, Section section, Problem problem) {}

    private final Map<String, Sheet> sheets = new LinkedHashMap<>();
    private final Map<String, Placement> bySlug = new LinkedHashMap<>();

    public Sheets() {
        this("classpath:sheets/*.json");
    }

    Sheets(String pattern) {
        List<Sheet> loaded = new ArrayList<>();
        try {
            for (Resource r : new PathMatchingResourcePatternResolver().getResources(pattern)) {
                try (InputStream in = r.getInputStream()) {
                    loaded.add(Json.MAPPER.readValue(in, Sheet.class));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read problem sheets", e);
        }
        loaded.sort(Comparator.comparing(Sheet::id));
        for (Sheet s : loaded) {
            if (sheets.put(s.id(), s) != null) throw new IllegalStateException("duplicate sheet id " + s.id());
            for (Section sec : s.sections()) {
                for (Problem p : sec.problems()) bySlug.putIfAbsent(p.slug(), new Placement(s, sec, p));
            }
        }
    }

    public List<Sheet> all() {
        return List.copyOf(sheets.values());
    }

    public Optional<Sheet> sheet(String id) {
        return Optional.ofNullable(sheets.get(id));
    }

    public Optional<Placement> problem(String slug) {
        return Optional.ofNullable(bySlug.get(slug));
    }

    public boolean known(String slug) {
        return bySlug.containsKey(slug);
    }
}
