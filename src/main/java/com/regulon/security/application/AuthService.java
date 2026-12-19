package com.regulon.security.application;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Role;
import com.regulon.security.domain.Session;
import com.regulon.security.domain.UserView;
import com.regulon.security.infrastructure.PasswordHasher;
import com.regulon.security.persistence.SecurityRepository;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/** Local authentication and user administration. Callers own and should clear their password arrays. */
public final class AuthService implements AuthServiceApi {
    private static final int FAILURE_LIMIT = 5;
    private static final long LOCK_MILLIS = Duration.ofMinutes(15).toMillis();
    private final TransactionManager transactions;
    private final SecurityRepository repository;
    private final PasswordHasher passwords;
    private final Authorization authorization;
    private final Clock clock;
    private final String dummyHash;

    public AuthService(TransactionManager transactions, SecurityRepository repository, PasswordHasher passwords,
                       Authorization authorization, Clock clock) {
        this.transactions = Objects.requireNonNull(transactions);
        this.repository = Objects.requireNonNull(repository);
        this.passwords = Objects.requireNonNull(passwords);
        this.authorization = Objects.requireNonNull(authorization);
        this.clock = Objects.requireNonNull(clock);
        char[] dummy = new char[32];
        // This value is only a timing-equivalent verifier, never an account credential.
        java.util.Arrays.fill(dummy, 'x');
        dummyHash = passwords.hash(dummy);
        java.util.Arrays.fill(dummy, '\0');
    }

    /** Available only while the users table is empty; concurrent attempts serialize in SQLite. */
    public UserView bootstrapAdmin(String username, char[] password) {
        String normalized = normalizeUsername(username);
        String hash = passwords.hash(password);
        return transactions.inTransaction(connection -> {
            if (repository.countUsers(connection) != 0) {
                throw new RegulonException(ErrorCode.BUSINESS_RULE, "Initial administrator setup is already complete");
            }
            long id = repository.insert(connection, normalized, hash);
            repository.replaceRoles(connection, id, Set.of(Role.ADMIN));
            repository.audit(connection, id, "INITIAL_ADMIN_CREATED", id, clock.millis());
            return repository.view(connection, repository.findById(connection, id));
        });
    }

    public Session authenticate(String username, char[] password) {
        String normalized = authenticationUsername(username);
        SecurityRepository.Account snapshot = transactions.inTransaction(connection -> repository.findByUsername(connection, normalized));
        // Intentionally outside a write transaction: PBKDF2 does not hold SQLite's writer lock.
        boolean matches = passwords.verify(password, snapshot == null ? dummyHash : snapshot.passwordHash());
        SecurityRepository.Account success = transactions.inTransaction(connection -> {
            SecurityRepository.Account current = repository.findByUsername(connection, normalized);
            long now = clock.millis();
            if (current == null) {
                repository.audit(connection, null, "LOGIN_FAILED", null, now);
                return null;
            }
            if (!current.active() || (current.lockedUntil() != null && current.lockedUntil() > now)) {
                repository.audit(connection, null, "LOGIN_FAILED", current.id(), now);
                return null;
            }
            boolean verified = matches && snapshot != null && snapshot.id() == current.id()
                    && snapshot.passwordHash().equals(current.passwordHash());
            if (!verified) {
                int previous = current.lockedUntil() != null && current.lockedUntil() <= now ? 0 : current.failedAttempts();
                int failures = Math.min(previous + 1, FAILURE_LIMIT);
                Long lock = failures >= FAILURE_LIMIT ? now + LOCK_MILLIS : null;
                repository.recordLoginState(connection, current.id(), failures, lock);
                repository.audit(connection, null, lock == null ? "LOGIN_FAILED" : "ACCOUNT_LOCKED", current.id(), now);
                return null;
            }
            repository.recordLoginState(connection, current.id(), 0, null);
            repository.audit(connection, current.id(), "LOGIN_SUCCEEDED", current.id(), now);
            return current;
        });
        // Authentication failures are thrown after committing their counters and audit records.
        if (success == null) throw Authorization.authenticationFailure();
        return authorization.issue(success);
    }

    public void logout(Session session) {
        try {
            transactions.inTransaction(connection -> {
                try {
                    long actor = authorization.require(connection, session, Permission.READ_MASTER_DATA);
                    repository.audit(connection, actor, "LOGOUT", actor, clock.millis());
                } catch (RegulonException failure) {
                    if (failure.code() != ErrorCode.AUTHENTICATION) throw failure;
                }
                return null;
            });
        } finally {
            // Revoke even when an audit cannot be written or the account was already disabled.
            authorization.revoke(session);
        }
    }

    public UserView createUser(Session session, String username, char[] password, Set<Role> roles) {
        String normalized = normalizeUsername(username);
        Set<Role> checkedRoles = checkedRoles(roles);
        // Authorize before spending hashing work, and again in the committing transaction.
        transactions.inTransaction(connection -> authorization.require(connection, session, Permission.MANAGE_USERS));
        String hash = passwords.hash(password);
        return transactions.inTransaction(connection -> {
            long actor = authorization.require(connection, session, Permission.MANAGE_USERS);
            if (repository.findByUsername(connection, normalized) != null) {
                throw new RegulonException(ErrorCode.DUPLICATE_OPERATION, "Username already exists");
            }
            long id = repository.insert(connection, normalized, hash);
            repository.replaceRoles(connection, id, checkedRoles);
            repository.audit(connection, actor, "USER_CREATED", id, clock.millis());
            return repository.view(connection, repository.findById(connection, id));
        });
    }

    public void setRoles(Session session, long userId, Set<Role> roles) {
        Set<Role> checkedRoles = checkedRoles(roles);
        transactions.inTransaction(connection -> {
            long actor = authorization.require(connection, session, Permission.MANAGE_USERS);
            SecurityRepository.Account target = requireUser(connection, userId);
            preserveAdministrator(connection, target, target.active() && checkedRoles.contains(Role.ADMIN));
            repository.replaceRoles(connection, userId, checkedRoles);
            repository.incrementSecurityVersion(connection, userId);
            repository.audit(connection, actor, "ROLES_CHANGED", userId, clock.millis());
            return null;
        });
    }

    public void setActive(Session session, long userId, boolean active) {
        transactions.inTransaction(connection -> {
            long actor = authorization.require(connection, session, Permission.MANAGE_USERS);
            SecurityRepository.Account target = requireUser(connection, userId);
            preserveAdministrator(connection, target, active && repository.roles(connection, userId).contains(Role.ADMIN));
            repository.setActive(connection, userId, active);
            repository.audit(connection, actor, active ? "USER_ACTIVATED" : "USER_DEACTIVATED", userId, clock.millis());
            return null;
        });
    }

    public List<UserView> listUsers(Session session) {
        return transactions.inTransaction(connection -> {
            authorization.require(connection, session, Permission.MANAGE_USERS);
            return repository.list(connection);
        });
    }

    // ------------------------------------------------------------------ administration

    /** Users with lock state, failed attempts and last sign-in. */
    public List<com.regulon.security.domain.UserAccount> accounts(Session session) {
        return transactions.inTransaction(connection -> {
            authorization.require(connection, session, Permission.MANAGE_USERS);
            return repository.accounts(connection, clock.millis());
        });
    }

    /** Accounts, sign-ins of the last 30 days, locked accounts and the last backup. */
    public com.regulon.security.domain.SecuritySummary securitySummary(Session session) {
        return transactions.inTransaction(connection -> {
            authorization.require(connection, session, Permission.MANAGE_USERS);
            long now = clock.millis(), since = now - Duration.ofDays(30).toMillis();
            var users = repository.list(connection);
            int active = (int) users.stream().filter(UserView::active).count();
            var backup = repository.latest(connection, "BACKUP_REQUESTED");
            return new com.regulon.security.domain.SecuritySummary(users.size(), active, (int) repository.activeAdministratorCount(connection),
                    (int) repository.lockedCount(connection, now), repository.countEvents(connection, "LOGIN_SUCCEEDED", since),
                    repository.countEvents(connection, "LOGIN_FAILED", since) + repository.countEvents(connection, "ACCOUNT_LOCKED", since),
                    backup.map(b -> (Long) b[0]).orElse(null), backup.map(b -> (String) b[1]).orElse(null));
        });
    }

    /** Security events newest first with actor and subject names. */
    public List<com.regulon.security.domain.SecurityLogEntry> securityLog(Session session, int limit, int offset) {
        if (limit < 1 || limit > 500 || offset < 0) throw new RegulonException(ErrorCode.INVALID_INPUT, "Page limit must be 1 to 500 and offset cannot be negative");
        return transactions.inTransaction(connection -> {
            authorization.require(connection, session, Permission.MANAGE_USERS);
            return repository.log(connection, limit, offset);
        });
    }

    /** Clears a sign-in lock and the failed attempts. */
    public void unlock(Session session, long userId) {
        transactions.inTransaction(connection -> {
            long actor = authorization.require(connection, session, Permission.MANAGE_USERS);
            requireUser(connection, userId);
            repository.recordLoginState(connection, userId, 0, null);
            repository.audit(connection, actor, "ACCOUNT_UNLOCKED", userId, clock.millis());
            return null;
        });
    }

    /** Sets a new password for a user (12–128 characters), clears any lock and ends that user's sessions. */
    public void resetPassword(Session session, long userId, char[] password) {
        transactions.inTransaction(connection -> { authorization.require(connection, session, Permission.MANAGE_USERS); requireUser(connection, userId); return null; });
        String hash = passwords.hash(password);
        transactions.inTransaction(connection -> {
            long actor = authorization.require(connection, session, Permission.MANAGE_USERS);
            requireUser(connection, userId);
            repository.setPassword(connection, userId, hash);
            repository.audit(connection, actor, "PASSWORD_RESET", userId, clock.millis());
            return null;
        });
    }

    /** What a role allows, for the role matrix. */
    public static Set<Permission> permissionsOf(Role role) { return Authorization.permissionsOf(role); }

    private SecurityRepository.Account requireUser(Connection connection, long id) throws SQLException {
        if (id <= 0) throw new RegulonException(ErrorCode.INVALID_INPUT, "User id must be positive");
        SecurityRepository.Account account = repository.findById(connection, id);
        if (account == null) throw new RegulonException(ErrorCode.NOT_FOUND, "User does not exist");
        return account;
    }

    private void preserveAdministrator(Connection connection, SecurityRepository.Account target, boolean willRemainAdmin) throws SQLException {
        if (target.active() && repository.roles(connection, target.id()).contains(Role.ADMIN)
                && !willRemainAdmin && repository.activeAdministratorCount(connection) <= 1) {
            throw new RegulonException(ErrorCode.BUSINESS_RULE, "At least one active administrator is required");
        }
    }

    private static Set<Role> checkedRoles(Set<Role> roles) {
        if (roles == null || roles.isEmpty() || roles.stream().anyMatch(Objects::isNull)) {
            throw new RegulonException(ErrorCode.INVALID_INPUT, "At least one valid role is required");
        }
        return Set.copyOf(roles);
    }

    /** Presentation hint only; every operation still authorizes against current persisted roles. */
    public Set<Permission> permissions(Session session) {
        return transactions.inTransaction(connection -> authorization.permissions(connection, session));
    }

    private static String normalizeUsername(String username) {
        if (username == null) throw new RegulonException(ErrorCode.INVALID_INPUT, "Username is required");
        String normalized = username.strip().toLowerCase(Locale.ROOT);
        if (!normalized.matches("[a-z0-9._-]{3,64}")) {
            throw new RegulonException(ErrorCode.INVALID_INPUT, "Username must contain 3 to 64 ASCII letters, digits, dots, underscores or hyphens");
        }
        return normalized;
    }

    private static String authenticationUsername(String username) {
        try { return normalizeUsername(username); }
        catch (RegulonException invalid) { return ""; }
    }
}
