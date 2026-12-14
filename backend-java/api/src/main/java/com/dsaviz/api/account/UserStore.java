package com.dsaviz.api.account;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class UserStore {

    /** A user row including the password hash, which never leaves this package. */
    record Row(AuthUser user, String passwordHash) {}

    private final JdbcClient db;

    public UserStore(JdbcClient db) {
        this.db = db;
    }

    /** @throws org.springframework.dao.DuplicateKeyException if the email or username is taken */
    AuthUser create(String email, String username, String displayName, String passwordHash, Instant now) {
        UUID id = UUID.randomUUID();
        db.sql("insert into users (id, email, username, display_name, password_hash, created_at) values (?, ?, ?, ?, ?, ?)")
                .params(id, email, username, displayName, passwordHash, Db.ts(now))
                .update();
        return new AuthUser(id, email, username, displayName, now);
    }

    Optional<Row> byEmail(String email) {
        return db.sql("select * from users where email = ?").param(email).query(UserStore::row).optional();
    }

    Optional<Row> byUsernameWithHash(String username) {
        return db.sql("select * from users where username = ?").param(username).query(UserStore::row).optional();
    }

    public Optional<AuthUser> byUsername(String username) {
        return byUsernameWithHash(username).map(Row::user);
    }

    boolean emailTaken(String email) {
        return db.sql("select count(*) from users where email = ?").param(email).query(Integer.class).single() > 0;
    }

    boolean usernameTaken(String username) {
        return db.sql("select count(*) from users where username = ?").param(username).query(Integer.class).single() > 0;
    }

    void updateDisplayName(UUID id, String displayName) {
        db.sql("update users set display_name = ? where id = ?").params(displayName, id).update();
    }

    static AuthUser user(ResultSet rs) throws SQLException {
        return new AuthUser(rs.getObject("id", UUID.class), rs.getString("email"), rs.getString("username"),
                rs.getString("display_name"), Db.instant(rs, "created_at"));
    }

    private static Row row(ResultSet rs, int i) throws SQLException {
        return new Row(user(rs), rs.getString("password_hash"));
    }
}
