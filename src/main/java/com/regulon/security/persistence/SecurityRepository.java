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

    private static Account account(ResultSet r) throws SQLException {
        return new Account(r.getLong("id"), r.getString("username"), r.getString("password_hash"), r.getInt("active") == 1,
                r.getInt("failed_attempts"), Sql.nullableLong(r, "locked_until"), r.getLong("security_version"));
    }
}
