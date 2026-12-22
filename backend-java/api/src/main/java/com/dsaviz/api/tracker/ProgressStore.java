package com.dsaviz.api.tracker;

import com.dsaviz.api.account.Db;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Repository
public class ProgressStore {

    /** One user's progress on one problem. An entry with nothing set is deleted. */
    public record Entry(String problem, Instant solvedAt, String solvedSource, boolean revisit, String note, String code,
            Instant updatedAt) {
        boolean isEmpty() {
            return solvedAt == null && !revisit && (note == null || note.isBlank()) && (code == null || code.isBlank());
        }
    }

    private static final int MAX_ATTEMPTS = 10;

    private final JdbcClient db;
    private final TransactionTemplate tx;

    public ProgressStore(JdbcClient db, PlatformTransactionManager transactions) {
        this.db = db;
        this.tx = new TransactionTemplate(transactions);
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

    /**
     * Changes one entry. The row is locked from reading it to writing it, so changes sent at the same
     * moment (a tick and a star, or a LeetCode sync) follow one another instead of overwriting each
     * other. An entry left with nothing set is removed.
     *
     * @param change gets the current entry, empty if there is none, and returns the new one
     */
    public Entry update(UUID userId, String problem, UnaryOperator<Entry> change) {
        for (int attempt = 1; ; attempt++) {
            try {
                Optional<Entry> saved = tx.execute(status -> tryUpdate(userId, problem, change));
                if (saved.isPresent()) return saved.get();
            } catch (ConcurrencyFailureException | DuplicateKeyException e) {
                if (attempt >= MAX_ATTEMPTS) throw e;
            }
            if (attempt >= MAX_ATTEMPTS) throw new ConcurrencyFailureException("progress on " + problem + " keeps changing");
        }
    }

    /** Empty if another request removed the row after we made sure it was there: try again. */
    private Optional<Entry> tryUpdate(UUID userId, String problem, UnaryOperator<Entry> change) {
        // There has to be a row to lock, also for a first change. Nobody else sees it before we commit.
        db.sql("insert into problem_progress (user_id, problem, revisit, updated_at) values (?, ?, false, ?) on conflict do nothing")
                .params(userId, problem, Db.ts(Instant.now()))
                .update();
        Optional<Entry> current = db.sql("select * from problem_progress where user_id = ? and problem = ? for update")
                .params(userId, problem)
                .query(ProgressStore::entry)
                .optional();
        if (current.isEmpty()) return Optional.empty();
        Entry e = change.apply(current.get());
        if (e.isEmpty()) {
            db.sql("delete from problem_progress where user_id = ? and problem = ?").params(userId, problem).update();
        } else if (!e.equals(current.get())) {
            db.sql("update problem_progress set solved_at = ?, solved_source = ?, revisit = ?, note = ?, code = ?, updated_at = ? "
                            + "where user_id = ? and problem = ?")
                    .params(Db.ts(e.solvedAt()), e.solvedSource(), e.revisit(), e.note(), e.code(), Db.ts(e.updatedAt()), userId, problem)
                    .update();
        }
        return Optional.of(e);
    }

    private static Entry entry(ResultSet rs, int i) throws SQLException {
        return new Entry(rs.getString("problem"), Db.instant(rs, "solved_at"), rs.getString("solved_source"),
                rs.getBoolean("revisit"), rs.getString("note"), rs.getString("code"), Db.instant(rs, "updated_at"));
    }
}
