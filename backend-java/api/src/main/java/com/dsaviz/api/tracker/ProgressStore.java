package com.dsaviz.api.tracker;

import com.dsaviz.api.account.Db;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ProgressStore {

    /** One user's progress on one problem. An entry with nothing set is deleted. */
    public record Entry(String problem, Instant solvedAt, String solvedSource, boolean revisit, String note, String code,
            Instant updatedAt) {
        boolean isEmpty() {
            return solvedAt == null && !revisit && (note == null || note.isBlank()) && (code == null || code.isBlank());
        }
    }

    private final JdbcClient db;

    public ProgressStore(JdbcClient db) {
        this.db = db;
    }

    /** Every entry of the user, without code (which can be large); see {@link #get}. */
    public Map<String, Entry> forUser(UUID userId) {
        Map<String, Entry> out = new LinkedHashMap<>();
        db.sql("select problem, solved_at, solved_source, revisit, note, code is not null and code <> '' as has_code, updated_at "
                        + "from problem_progress where user_id = ? order by problem")
                .param(userId)
                .query((rs, i) -> new Entry(rs.getString("problem"), Db.instant(rs, "solved_at"), rs.getString("solved_source"),
                        rs.getBoolean("revisit"), rs.getString("note"), rs.getBoolean("has_code") ? "" : null,
                        Db.instant(rs, "updated_at")))
                .list()
                .forEach(e -> out.put(e.problem(), e));
        return out;
    }

    public Optional<Entry> get(UUID userId, String problem) {
        return db.sql("select * from problem_progress where user_id = ? and problem = ?")
                .params(userId, problem)
                .query(ProgressStore::entry)
                .optional();
    }

    /** Writes the entry, or removes it if nothing is set. */
    public void put(UUID userId, Entry e) {
        if (e.isEmpty()) {
            db.sql("delete from problem_progress where user_id = ? and problem = ?").params(userId, e.problem()).update();
            return;
        }
        int n = db.sql("update problem_progress set solved_at = ?, solved_source = ?, revisit = ?, note = ?, code = ?, updated_at = ? "
                        + "where user_id = ? and problem = ?")
                .params(Db.ts(e.solvedAt()), e.solvedSource(), e.revisit(), e.note(), e.code(), Db.ts(e.updatedAt()), userId, e.problem())
                .update();
        if (n > 0) return;
        try {
            db.sql("insert into problem_progress (user_id, problem, solved_at, solved_source, revisit, note, code, updated_at) "
                            + "values (?, ?, ?, ?, ?, ?, ?, ?)")
                    .params(userId, e.problem(), Db.ts(e.solvedAt()), e.solvedSource(), e.revisit(), e.note(), e.code(), Db.ts(e.updatedAt()))
                    .update();
        } catch (DuplicateKeyException race) {
            put(userId, e); // inserted concurrently: update instead
        }
    }

    private static Entry entry(ResultSet rs, int i) throws SQLException {
        return new Entry(rs.getString("problem"), Db.instant(rs, "solved_at"), rs.getString("solved_source"),
                rs.getBoolean("revisit"), rs.getString("note"), rs.getString("code"), Db.instant(rs, "updated_at"));
    }
}
