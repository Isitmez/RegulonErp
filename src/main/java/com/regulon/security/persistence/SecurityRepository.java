package com.regulon.security.persistence;

import com.regulon.security.domain.Role;
import com.regulon.security.domain.UserView;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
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

    public Account findByUsername(Connection connection, String username) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT * FROM users WHERE username=?")) {
            statement.setString(1, username);
            try (var result = statement.executeQuery()) { return result.next() ? account(result) : null; }
        }
    }

    public Account findById(Connection connection, long id) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT * FROM users WHERE id=?")) {
            statement.setLong(1, id);
            try (var result = statement.executeQuery()) { return result.next() ? account(result) : null; }
        }
    }

    public long countUsers(Connection connection) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT count(*) FROM users"); var result = statement.executeQuery()) {
            result.next(); return result.getLong(1);
        }
    }

    public long insert(Connection connection, String username, String hash) throws SQLException {
        try (var statement = connection.prepareStatement("INSERT INTO users(username,password_hash) VALUES (?,?) RETURNING id")) {
            statement.setString(1, username); statement.setString(2, hash);
            try (var result = statement.executeQuery()) { result.next(); return result.getLong(1); }
        }
    }

    public Set<Role> roles(Connection connection, long userId) throws SQLException {
        Set<Role> roles = EnumSet.noneOf(Role.class);
        try (var statement = connection.prepareStatement("SELECT role_name FROM user_roles WHERE user_id=?")) {
            statement.setLong(1, userId);
            try (var result = statement.executeQuery()) { while (result.next()) roles.add(Role.valueOf(result.getString(1))); }
        }
        return Set.copyOf(roles);
    }

    public void replaceRoles(Connection connection, long id, Set<Role> roles) throws SQLException {
        try (var statement = connection.prepareStatement("DELETE FROM user_roles WHERE user_id=?")) {
            statement.setLong(1, id); statement.executeUpdate();
        }
        try (var statement = connection.prepareStatement("INSERT INTO user_roles(user_id,role_name) VALUES (?,?)")) {
            for (Role role : roles) {
                statement.setLong(1, id); statement.setString(2, role.name()); statement.addBatch();
            }
            statement.executeBatch();
        }
    }

    public void incrementSecurityVersion(Connection connection, long id) throws SQLException {
        try (var statement = connection.prepareStatement("UPDATE users SET security_version=security_version+1 WHERE id=?")) {
            statement.setLong(1, id); statement.executeUpdate();
        }
    }

    public void setActive(Connection connection, long id, boolean active) throws SQLException {
        try (var statement = connection.prepareStatement("UPDATE users SET active=?,security_version=security_version+1 WHERE id=?")) {
            statement.setInt(1, active ? 1 : 0); statement.setLong(2, id); statement.executeUpdate();
        }
    }

    public void updatePassword(Connection connection, long id, String passwordHash, boolean incrementSecurityVersion) throws SQLException {
        String sql = incrementSecurityVersion
                ? "UPDATE users SET password_hash=?,failed_attempts=0,locked_until=NULL,security_version=security_version+1 WHERE id=?"
                : "UPDATE users SET password_hash=?,failed_attempts=0,locked_until=NULL WHERE id=?";
        try (var statement = connection.prepareStatement(sql)) {
            statement.setString(1, passwordHash);
            statement.setLong(2, id);
            statement.executeUpdate();
        }
    }

    public long activeAdministratorCount(Connection connection) throws SQLException {
        try (var statement = connection.prepareStatement("""
                SELECT count(*) FROM users u JOIN user_roles r ON r.user_id=u.id
                WHERE u.active=1 AND r.role_name='ADMIN'
                """); var result = statement.executeQuery()) {
            result.next(); return result.getLong(1);
        }
    }

    public void recordLoginState(Connection connection, long id, int failures, Long lockedUntil) throws SQLException {
        try (var statement = connection.prepareStatement("UPDATE users SET failed_attempts=?,locked_until=? WHERE id=?")) {
            statement.setInt(1, failures);
            if (lockedUntil == null) statement.setNull(2, Types.BIGINT); else statement.setLong(2, lockedUntil);
            statement.setLong(3, id); statement.executeUpdate();
        }
    }

    public void audit(Connection connection, Long actor, String event, Long subject, long now) throws SQLException {
        try (var statement = connection.prepareStatement("""
                INSERT INTO security_audit(actor_user_id,event_type,subject_user_id,occurred_at) VALUES (?,?,?,?)
                """)) {
            if (actor == null) statement.setNull(1, Types.BIGINT); else statement.setLong(1, actor);
            statement.setString(2, event);
            if (subject == null) statement.setNull(3, Types.BIGINT); else statement.setLong(3, subject);
            statement.setLong(4, now); statement.executeUpdate();
        }
    }

    public UserView view(Connection connection, Account account) throws SQLException {
        return new UserView(account.id(), account.username(), account.active(), roles(connection, account.id()));
    }

    public List<UserView> list(Connection connection) throws SQLException {
        List<Account> accounts = new ArrayList<>();
        try (var statement = connection.prepareStatement("SELECT * FROM users ORDER BY username"); var result = statement.executeQuery()) {
            while (result.next()) accounts.add(account(result));
        }
        List<UserView> users = new ArrayList<>();
        for (Account account : accounts) users.add(view(connection, account));
        return List.copyOf(users);
    }

    private Account account(ResultSet result) throws SQLException {
        long locked = result.getLong("locked_until");
        Long lockedUntil = result.wasNull() ? null : locked;
        return new Account(result.getLong("id"), result.getString("username"), result.getString("password_hash"),
                result.getInt("active") == 1, result.getInt("failed_attempts"), lockedUntil, result.getLong("security_version"));
    }
}
