package com.dsaviz.api.tracker;

import com.dsaviz.api.stats.PlatformStats;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class ProgressService {

    private final Sheets sheets;
    private final ProgressStore store;
    private final Clock clock = Clock.systemUTC();

    public ProgressService(Sheets sheets, ProgressStore store) {
        this.sheets = sheets;
        this.store = store;
    }

    /**
     * Ticks off sheet problems the user has had accepted on LeetCode. Problems already marked
     * solved keep their date; nothing is ever unticked here.
     *
     * @return how many problems were newly marked solved
     */
    public int recordAccepted(UUID userId, List<PlatformStats.Accepted> accepted) {
        if (accepted == null || accepted.isEmpty()) return 0;
        Map<String, ProgressStore.Entry> mine = store.forUser(userId);
        int added = 0;
        for (PlatformStats.Accepted a : accepted) {
            if (!sheets.known(a.slug())) continue;
            ProgressStore.Entry cur = mine.get(a.slug());
            if (cur != null && cur.solvedAt() != null) continue;
            Instant when = a.time() > 0 ? Instant.ofEpochSecond(a.time()) : clock.instant();
            // Checked again on the locked row: the user may be changing it right now.
            ProgressStore.Entry saved = store.update(userId, a.slug(), e -> e.solvedAt() != null ? e
                    : new ProgressStore.Entry(e.problem(), when, "leetcode", e.revisit(), e.note(), e.code(), clock.instant()));
            if (!when.equals(saved.solvedAt())) continue;
            added++;
        }
        return added;
    }
}
