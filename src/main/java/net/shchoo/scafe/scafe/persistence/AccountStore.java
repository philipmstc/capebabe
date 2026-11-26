package net.shchoo.scafe.scafe.persistence;

import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

/**
 * The global account database, shared by every world (each world keeps its own characters and points at an
 * account id). Thread-safe, since several worlds' servers may share one AccountStore.
 */
public class AccountStore extends SqliteStore {
    private static final List<String> MIGRATIONS = List.of(
            // v1
            """
            create table account (id integer primary key autoincrement, name text not null unique,
                                  created_at text not null default current_timestamp);
            """,
            // v2: logins (null until the account's first login after this)
            """
            alter table account add column password_hash text;
            """,
            // v3: "remember me" (LoginTokens): only each token's hash, and when it runs out (millis)
            """
            create table login_token (hash text primary key, account_id integer not null references account(id),
                                      expires_at integer not null, created_at text not null default current_timestamp);
            """,
            // v4: each account's total level per world, so every world can give the xp bonus for all of them
            """
            create table world_total (account_id integer not null references account(id), world text not null,
                                      total_level integer not null, primary key (account_id, world));
            """
    );

    public AccountStore(Path file) throws Exception {
        super(file, MIGRATIONS);
    }

    /** The account's id, creating the account if it doesn't exist yet. */
    public synchronized int idFor(String name) throws SQLException {
        Integer existing = find(name);
        if (existing != null) {
            return existing;
        }
        try (PreparedStatement ps = connection.prepareStatement("insert or ignore into account (name) values (?)")) {
            ps.setString(1, name);
            ps.executeUpdate();
        }
        // "or ignore" + re-read covers another process creating it at the same moment
        return find(name);
    }

    public synchronized Integer find(String name) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("select id from account where name = ?")) {
            ps.setString(1, name);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : null;
            }
        }
    }

    /** The account's password hash, or null if there's no such account or it has no password yet. */
    public synchronized String passwordHash(String name) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("select password_hash from account where name = ?")) {
            ps.setString(1, name);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    public synchronized void setPasswordHash(String name, String hash) throws SQLException {
        idFor(name);
        try (PreparedStatement ps = connection.prepareStatement("update account set password_hash = ? where name = ?")) {
            ps.setString(1, hash);
            ps.setString(2, name);
            ps.executeUpdate();
        }
    }

    /** The account's total level in {@code world} now. */
    public synchronized void saveWorldTotal(String name, String world, int totalLevel) throws SQLException {
        int id = idFor(name);
        try (PreparedStatement ps = connection.prepareStatement(
                "insert or replace into world_total (account_id, world, total_level) values (?, ?, ?)")) {
            ps.setInt(1, id);
            ps.setString(2, world);
            ps.setInt(3, totalLevel);
            ps.executeUpdate();
        }
    }

    /** The account's total levels in every world but {@code world}, added up. */
    public synchronized long otherWorldsTotal(String name, String world) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "select coalesce(sum(total_level), 0) from world_total join account on account.id = world_total.account_id"
                        + " where account.name = ? and world_total.world <> ?")) {
            ps.setString(1, name);
            ps.setString(2, world);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0;
            }
        }
    }

    /** Remembers a login token's hash for the account; tokens that have run out go at the same time. */
    public synchronized void saveLoginToken(String name, String hash, long expiresAt) throws SQLException {
        int id = idFor(name);
        try (PreparedStatement clear = connection.prepareStatement("delete from login_token where expires_at <= ?")) {
            clear.setLong(1, System.currentTimeMillis());
            clear.executeUpdate();
        }
        try (PreparedStatement ps = connection.prepareStatement(
                "insert or replace into login_token (hash, account_id, expires_at) values (?, ?, ?)")) {
            ps.setString(1, hash);
            ps.setInt(2, id);
            ps.setLong(3, expiresAt);
            ps.executeUpdate();
        }
    }

    /** The account name a token's hash belongs to, if it hasn't run out by {@code now}; it then lasts until {@code newExpiresAt}. */
    public synchronized String loginTokenAccount(String hash, long now, long newExpiresAt) throws SQLException {
        String name;
        try (PreparedStatement ps = connection.prepareStatement(
                "select account.name from login_token join account on account.id = login_token.account_id"
                        + " where login_token.hash = ? and login_token.expires_at > ?")) {
            ps.setString(1, hash);
            ps.setLong(2, now);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                name = rs.getString(1);
            }
        }
        try (PreparedStatement ps = connection.prepareStatement("update login_token set expires_at = ? where hash = ?")) {
            ps.setLong(1, newExpiresAt);
            ps.setString(2, hash);
            ps.executeUpdate();
        }
        return name;
    }

    /** The token stops working, if it's this account's. */
    public synchronized void forgetLoginToken(String name, String hash) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "delete from login_token where hash = ? and account_id = (select id from account where name = ?)")) {
            ps.setString(1, hash);
            ps.setString(2, name);
            ps.executeUpdate();
        }
    }

    @Override
    public synchronized void close() throws SQLException {
        super.close();
    }
}
