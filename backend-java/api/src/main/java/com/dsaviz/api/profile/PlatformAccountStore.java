package com.dsaviz.api.profile;

import com.dsaviz.api.account.Db;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class PlatformAccountStore {

    /** @param stats JSON, null until the first successful sync */
    public record Account(UUID userId, String platform, String handle, String stats, Instant syncedAt, String syncError) {}

    private final JdbcClient db;

    public PlatformAccountStore(JdbcClient db) {
        this.db = db;
    }

    List<Account> forUser(UUID userId) {
        return db.sql("select * from platform_accounts where user_id = ? order by platform")
                .param(userId)
                .query((rs, i) -> new Account(rs.getObject("user_id", UUID.class), rs.getString("platform"),
                        rs.getString("handle"), rs.getString("stats"), Db.instant(rs, "synced_at"), rs.getString("sync_error")))
                .list();
    }

    Optional<Account> get(UUID userId, String platform) {
        return forUser(userId).stream().filter(a -> a.platform().equals(platform)).findFirst();
    }

    /** Links (or re-links) a handle with freshly fetched stats. */
    void save(UUID userId, String platform, String handle, String stats, Instant syncedAt) {
        int updated = db.sql("update platform_accounts set handle = ?, stats = ?, synced_at = ?, sync_error = null where user_id = ? and platform = ?")
                .params(handle, stats, Db.ts(syncedAt), userId, platform)
                .update();
        if (updated == 0) {
            db.sql("insert into platform_accounts (user_id, platform, handle, stats, synced_at) values (?, ?, ?, ?, ?)")
                    .params(userId, platform, handle, stats, Db.ts(syncedAt))
                    .update();
        }
    }

    /** Keeps the last good stats and records why this sync failed. */
    void saveError(UUID userId, String platform, String error, Instant at) {
        String e = error.length() > 300 ? error.substring(0, 300) : error;
        db.sql("update platform_accounts set sync_error = ?, synced_at = ? where user_id = ? and platform = ?")
                .params(e, Db.ts(at), userId, platform)
                .update();
    }

    boolean delete(UUID userId, String platform) {
        return db.sql("delete from platform_accounts where user_id = ? and platform = ?").params(userId, platform).update() > 0;
    }
}
