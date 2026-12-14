package com.dsaviz.api.account;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Login sessions: a random token in the cookie, its SHA-256 hash in the database. */
@Repository
public class SessionStore {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient db;

    public SessionStore(JdbcClient db) {
        this.db = db;
    }

    /** Starts a session and returns its token. Also drops the user's expired sessions. */
    String create(UUID userId, Duration ttl, Instant now) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        db.sql("delete from sessions where user_id = ? and expires_at <= ?").params(userId, Db.ts(now)).update();
        db.sql("insert into sessions (token_hash, user_id, created_at, expires_at) values (?, ?, ?, ?)")
                .params(hash(token), userId, Db.ts(now), Db.ts(now.plus(ttl)))
                .update();
        return token;
    }

    Optional<AuthUser> user(String token, Instant now) {
        if (token == null || token.length() != 43) return Optional.empty();
        return db.sql("select u.* from sessions s join users u on u.id = s.user_id where s.token_hash = ? and s.expires_at > ?")
                .params(hash(token), Db.ts(now))
                .query((rs, i) -> UserStore.user(rs))
                .optional();
    }

    void delete(String token) {
        if (token != null) db.sql("delete from sessions where token_hash = ?").param(hash(token)).update();
    }

    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
