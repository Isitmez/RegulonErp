package com.regulon.security;

import com.regulon.common.domain.ErrorCode;
import com.regulon.security.application.AuthService;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Role;
import com.regulon.security.domain.UserAccount;
import com.regulon.support.BackendTest;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class AdministrationTest extends BackendTest {
    private static final char[] NEW_PASSWORD = "another long passphrase".toCharArray();

    private UserAccount account(String name) {
        return backend.auth().accounts(admin).stream().filter(a -> a.username().equals(name)).findFirst().orElseThrow();
    }

    @Test
    void accountsShowLastSignInLocksAndCanBeUnlocked() {
        user("planner", Role.PRODUCTION_MANAGER);
        var planner = account("planner");
        assertTrue(planner.active()); assertEquals(Set.of(Role.PRODUCTION_MANAGER), planner.roles());
        assertNotNull(planner.lastSignInMillis()); assertNotNull(planner.addedMillis()); assertFalse(planner.locked());
        for (int i = 0; i < 5; i++) fails(ErrorCode.AUTHENTICATION, () -> backend.auth().authenticate("planner", "wrong password!!".toCharArray()));
        assertTrue(account("planner").locked());
        fails(ErrorCode.AUTHENTICATION, () -> backend.auth().authenticate("planner", PASSWORD.clone()));
        backend.auth().unlock(admin, planner.id());
        assertFalse(account("planner").locked()); assertEquals(0, account("planner").failedAttempts());
        assertNotNull(backend.auth().authenticate("planner", PASSWORD.clone()));
    }

    @Test
    void passwordResetEndsSessionsAndReplacesThePassword() {
        var session = user("planner", Role.PRODUCTION_MANAGER);
        long id = account("planner").id();
        fails(ErrorCode.INVALID_INPUT, () -> backend.auth().resetPassword(admin, id, "short".toCharArray()));
        backend.auth().resetPassword(admin, id, NEW_PASSWORD.clone());
        fails(ErrorCode.AUTHENTICATION, () -> backend.customers().list(session));
        fails(ErrorCode.AUTHENTICATION, () -> backend.auth().authenticate("planner", PASSWORD.clone()));
        assertNotNull(backend.auth().authenticate("planner", NEW_PASSWORD.clone()));
        var latest = backend.auth().securityLog(admin, 10, 0);
        assertEquals("LOGIN_SUCCEEDED", latest.getFirst().event(), "newest first");
        var reset = latest.stream().filter(e -> e.event().equals("PASSWORD_RESET")).findFirst().orElseThrow();
        assertEquals("admin", reset.actor()); assertEquals("planner", reset.subject());
        fails(ErrorCode.NOT_FOUND, () -> backend.auth().resetPassword(admin, 999, NEW_PASSWORD.clone()));
    }

    @Test
    void summaryCountsAccountsSignInsAndTheLastBackup() {
        user("viewer", Role.VIEWER);
        fails(ErrorCode.AUTHENTICATION, () -> backend.auth().authenticate("viewer", "wrong password!!".toCharArray()));
        var summary = backend.auth().securitySummary(admin);
        assertEquals(2, summary.users()); assertEquals(2, summary.activeUsers()); assertEquals(1, summary.administrators());
        assertEquals(2, summary.signIns30Days()); assertEquals(1, summary.failedSignIns30Days()); assertEquals(0, summary.lockedAccounts());
        assertNull(summary.lastBackupMillis());
        backend.backups().create(admin, folder.resolve("backup.db"), "backup-passphrase-01".toCharArray());
        var after = backend.auth().securitySummary(admin);
        assertNotNull(after.lastBackupMillis()); assertEquals("admin", after.lastBackupBy());
    }

    @Test
    void roleMatrixMatchesAuthorization() {
        assertEquals(Set.of(Permission.READ_MASTER_DATA, Permission.READ_OPERATIONS), AuthService.permissionsOf(Role.VIEWER));
        assertEquals(EnumSet.allOf(Permission.class), EnumSet.copyOf(AuthService.permissionsOf(Role.ADMIN)));
        assertTrue(AuthService.permissionsOf(Role.PURCHASING_STAFF).containsAll(Set.of(Permission.MANAGE_PURCHASING, Permission.MANAGE_SUPPLIERS)));
        assertFalse(AuthService.permissionsOf(Role.PRODUCTION_MANAGER).contains(Permission.MANAGE_USERS));
    }

    @Test
    void onlyAdministratorsAdministrate() {
        var viewer = user("viewer", Role.VIEWER);
        long id = account("viewer").id();
        fails(ErrorCode.AUTHORIZATION, () -> backend.auth().accounts(viewer));
        fails(ErrorCode.AUTHORIZATION, () -> backend.auth().securityLog(viewer, 10, 0));
        fails(ErrorCode.AUTHORIZATION, () -> backend.auth().unlock(viewer, id));
        fails(ErrorCode.AUTHORIZATION, () -> backend.auth().resetPassword(viewer, id, NEW_PASSWORD.clone()));
    }
}
