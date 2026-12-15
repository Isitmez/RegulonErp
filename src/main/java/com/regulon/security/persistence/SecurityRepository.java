package com.regulon.security.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.security.domain.Role;
import com.regulon.security.domain.UserView;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/** JDBC mapping only; callers own the connection and transaction. */
public final class SecurityRepository {
    public record Account(long id, String username, String passwordHash, boolean active,
                          int failedAttempts, Long lockedUntil, long securityVersion) {
        @Override public String toString() { return "Account[id=" + id + "]"; }
    }

    public Account findByUsername(Connection c, String username) throws SQLException {
        return Sql.one(c, "SELECT * FROM users WHERE username=?", SecurityRepository::account, username).orElse(null);
    }

    public Account findById(Connection c, long id) throws SQLException {
        return Sql.one(c, "SELECT * FROM users WHERE id=?", SecurityRepository::account, id).orElse(null);
    }

    public long countUsers(Connection c) throws SQLException {
        return Sql.number(c, "SELECT count(*) FROM users");
    }

    public long insert(Connection c, String username, String hash) throws SQLException {
        return Sql.insert(c, "INSERT INTO users(username, password_hash) VALUES (?, ?)", username, hash);
    }

    public Set<Role> roles(Connection c, long userId) throws SQLException {
        Set<Role> roles = EnumSet.noneOf(Role.class);
        roles.addAll(Sql.list(c, "SELECT role_name FROM user_roles WHERE user_id=?", r -> Role.valueOf(r.getString(1)), userId));
        return Set.copyOf(roles);
    }

    public void replaceRoles(Connection c, long id, Set<Role> roles) throws SQLException {
        Sql.update(c, "DELETE FROM user_roles WHERE user_id=?", id);
        for (Role role : roles) Sql.update(c, "INSERT INTO user_roles(user_id, role_name) VALUES (?, ?)", id, role);
    }

    public void incrementSecurityVersion(Connection c, long id) throws SQLException {
        Sql.update(c, "UPDATE users SET security_version=security_version+1 WHERE id=?", id);
    }

    public void setActive(Connection c, long id, boolean active) throws SQLException {
        Sql.update(c, "UPDATE users SET active=?, security_version=security_version+1 WHERE id=?", active, id);
    }

    public long activeAdministratorCount(Connection c) throws SQLException {
        return Sql.number(c, "SELECT count(*) FROM users u JOIN user_roles r ON r.user_id=u.id WHERE u.active=1 AND r.role_name='ADMIN'");
    }

    public void recordLoginState(Connection c, long id, int failures, Long lockedUntil) throws SQLException {
        Sql.update(c, "UPDATE users SET failed_attempts=?, locked_until=? WHERE id=?", failures, lockedUntil, id);
    }

    public void audit(Connection c, Long actor, String event, Long subject, long now) throws SQLException {
        Sql.update(c, "INSERT INTO security_audit(actor_user_id, event_type, subject_user_id, occurred_at) VALUES (?, ?, ?, ?)", actor, event, subject, now);
    }

    public UserView view(Connection c, Account account) throws SQLException {
        return new UserView(account.id(), account.username(), account.active(), roles(c, account.id()));
    }

    public List<UserView> list(Connection c) throws SQLException {
        var users = new ArrayList<UserView>();
        for (Account account : Sql.list(c, "SELECT * FROM users ORDER BY username", SecurityRepository::account)) users.add(view(c, account));
        return List.copyOf(users);
    }

    // ------------------------------------------------------------------ administration views

    /** Users with lock state, failed attempts, last successful sign-in and when they were added. */
    public List<com.regulon.security.domain.UserAccount> accounts(Connection c, long now) throws SQLException {
        var result = new ArrayList<com.regulon.security.domain.UserAccount>();
        for (var row : Sql.list(c, """
                SELECT u.id, u.username, u.active, u.failed_attempts, u.locked_until,
                       (SELECT max(a.occurred_at) FROM security_audit a WHERE a.subject_user_id=u.id AND a.event_type='LOGIN_SUCCEEDED') AS last_login,
                       (SELECT min(a.occurred_at) FROM security_audit a WHERE a.subject_user_id=u.id AND a.event_type IN ('USER_CREATED','INITIAL_ADMIN_CREATED')) AS added
                FROM users u ORDER BY u.username""", r -> new Object[]{r.getLong(1), r.getString(2), r.getInt(3) == 1, r.getInt(4), Sql.nullableLong(r, "locked_until"),
                        Sql.nullableLong(r, "last_login"), Sql.nullableLong(r, "added")})) {
            long id = (Long) row[0]; Long lockedUntil = (Long) row[4];
            result.add(new com.regulon.security.domain.UserAccount(id, (String) row[1], (Boolean) row[2], roles(c, id), lockedUntil != null && lockedUntil > now,
                    (Integer) row[3], (Long) row[5], (Long) row[6]));
        }
        return List.copyOf(result);
    }

    /** Security events newest first, with actor and subject names. */
    public List<com.regulon.security.domain.SecurityLogEntry> log(Connection c, int limit, int offset) throws SQLException {
        return Sql.list(c, """
                SELECT a.id, a.occurred_at, a.event_type, ua.username, us.username FROM security_audit a
                LEFT JOIN users ua ON ua.id=a.actor_user_id LEFT JOIN users us ON us.id=a.subject_user_id
                ORDER BY a.id DESC LIMIT ? OFFSET ?""",
                r -> new com.regulon.security.domain.SecurityLogEntry(r.getLong(1), r.getLong(2), r.getString(3), r.getString(4), r.getString(5)), limit, offset);
    }

    public long countEvents(Connection c, String event, long sinceMillis) throws SQLException {
        return Sql.number(c, "SELECT count(*) FROM security_audit WHERE event_type=? AND occurred_at>=?", event, sinceMillis);
    }

    /** {time, actor name} of the latest event of a type. */
    public java.util.Optional<Object[]> latest(Connection c, String event) throws SQLException {
        return Sql.one(c, """
                SELECT a.occurred_at, u.username FROM security_audit a LEFT JOIN users u ON u.id=a.actor_user_id
                WHERE a.event_type=? ORDER BY a.id DESC LIMIT 1""", r -> new Object[]{r.getLong(1), r.getString(2)}, event);
    }

    public long lockedCount(Connection c, long now) throws SQLException {
        return Sql.number(c, "SELECT count(*) FROM users WHERE locked_until IS NOT NULL AND locked_until>?", now);
    }

    /** Sets a new password hash, clears the sign-in lock and ends the user's sessions. */
    public void setPassword(Connection c, long id, String hash) throws SQLException {
        Sql.update(c, "UPDATE users SET password_hash=?, failed_attempts=0, locked_until=NULL, security_version=security_version+1 WHERE id=?", hash, id);
    }

    private static Account account(ResultSet r) throws SQLException {
        return new Account(r.getLong("id"), r.getString("username"), r.getString("password_hash"), r.getInt("active") == 1,
                r.getInt("failed_attempts"), Sql.nullableLong(r, "locked_until"), r.getLong("security_version"));
    }
}
