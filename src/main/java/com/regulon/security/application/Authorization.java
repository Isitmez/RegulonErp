package com.regulon.security.application;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Role;
import com.regulon.security.domain.Session;
import com.regulon.security.persistence.SecurityRepository;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** In-process sessions; every service call rechecks current database account state and roles. */
public final class Authorization {
    private record Issued(long userId, long securityVersion, long expiresAt) { }
    private final SecurityRepository repository;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final ConcurrentHashMap<String, Issued> sessions = new ConcurrentHashMap<>();

    public Authorization(SecurityRepository repository, Clock clock) {
        this.repository = Objects.requireNonNull(repository);
        this.clock = Objects.requireNonNull(clock);
    }

    public long require(Connection connection, Session session, Permission permission) throws SQLException {
        Objects.requireNonNull(permission);
        Issued issued = session == null ? null : sessions.get(session.token());
        if (issued == null || issued.expiresAt() <= clock.millis()) {
            if (session != null) sessions.remove(session.token());
            throw authenticationFailure();
        }
        SecurityRepository.Account account = repository.findById(connection, issued.userId());
        if (account == null || !account.active() || account.securityVersion() != issued.securityVersion()) {
            sessions.remove(session.token());
            throw authenticationFailure();
        }
        Set<Role> roles = repository.roles(connection, issued.userId());
        if (!allows(roles, permission)) {
            throw new RegulonException(ErrorCode.AUTHORIZATION, "Permission denied");
        }
        return issued.userId();
    }

    Set<Permission> permissions(Connection connection, Session session) throws SQLException {
        long actor = require(connection, session, Permission.READ_OPERATIONS);
        var roles = repository.roles(connection, actor);
        var result = java.util.EnumSet.noneOf(Permission.class);
        for (var permission : Permission.values()) if (allows(roles, permission)) result.add(permission);
        return Set.copyOf(result);
    }

    synchronized Session issue(SecurityRepository.Account account) {
        long now = clock.millis();
        sessions.entrySet().removeIf(entry -> entry.getValue().expiresAt() <= now
                || entry.getValue().userId() == account.id());
        byte[] token = new byte[32];
        random.nextBytes(token);
        String encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(token);
        sessions.put(encoded, new Issued(account.id(), account.securityVersion(), now + Duration.ofHours(8).toMillis()));
        return new Session(encoded);
    }

    void revoke(Session session) {
        if (session != null) sessions.remove(session.token());
    }

    /** What a single role allows (presentation of the role matrix; authorization always rechecks persisted roles). */
    public static Set<Permission> permissionsOf(Role role) {
        var result = java.util.EnumSet.noneOf(Permission.class);
        for (var permission : Permission.values()) if (allows(Set.of(role), permission)) result.add(permission);
        return Set.copyOf(result);
    }

    private static boolean allows(Set<Role> roles, Permission permission) {
        if (roles.contains(Role.ADMIN)) return true;
        return switch (permission) {
            case READ_MASTER_DATA, READ_OPERATIONS -> !roles.isEmpty();
            case MANAGE_CUSTOMERS, MANAGE_PRODUCTS -> roles.contains(Role.PRODUCTION_MANAGER);
            case MANAGE_SUPPLIERS -> roles.contains(Role.PURCHASING_STAFF);
            case MANAGE_MATERIALS, MANAGE_WAREHOUSES -> roles.contains(Role.INVENTORY_MANAGER);
            case MANAGE_ORDERS, MANAGE_BOM, MANAGE_PRODUCTION, MANAGE_COSTING -> roles.contains(Role.PRODUCTION_MANAGER);
            case MANAGE_ACCOUNTS -> roles.contains(Role.ACCOUNTING_STAFF);
            case MANAGE_QUALITY -> roles.contains(Role.QUALITY_INSPECTOR);
            case MANAGE_SHIPMENTS -> roles.contains(Role.PRODUCTION_MANAGER) || roles.contains(Role.INVENTORY_MANAGER);
            case MANAGE_INVENTORY -> roles.contains(Role.INVENTORY_MANAGER);
            case RESERVE_MATERIALS -> roles.contains(Role.PRODUCTION_MANAGER) || roles.contains(Role.INVENTORY_MANAGER);
            case MANAGE_PURCHASING -> roles.contains(Role.PURCHASING_STAFF);
            case MANAGE_USERS, MANAGE_BACKUPS -> false;
        };
    }

    static RegulonException authenticationFailure() {
        return new RegulonException(ErrorCode.AUTHENTICATION, "Authentication failed");
    }
}
