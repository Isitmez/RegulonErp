package com.regulon.security;

import com.regulon.common.domain.ErrorCode;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Role;
import com.regulon.support.BackendTest;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Sign-in, sessions, role permissions and administrator protection. */
class SecurityTest extends BackendTest {

    @Test
    void initialSetupRunsOnlyOnce() {
        fails(ErrorCode.BUSINESS_RULE, () -> backend.auth().bootstrapAdmin("second", PASSWORD.clone()));
    }

    @Test
    void wrongPasswordAndUnknownUserAreIndistinguishable() {
        fails(ErrorCode.AUTHENTICATION, () -> backend.auth().authenticate("admin", "wrong password 123".toCharArray()));
        fails(ErrorCode.AUTHENTICATION, () -> backend.auth().authenticate("nobody", PASSWORD.clone()));
    }

    @Test
    void usernamesAreNormalizedForSignIn() {
        assertNotNull(backend.auth().authenticate("  ADMIN ", PASSWORD.clone()));
    }

    @Test
    void accountLocksAfterFiveFailures() {
        for (int i = 0; i < 5; i++) fails(ErrorCode.AUTHENTICATION, () -> backend.auth().authenticate("admin", "wrong password 123".toCharArray()));
        // Even the right password is refused while the lock lasts.
        fails(ErrorCode.AUTHENTICATION, () -> backend.auth().authenticate("admin", PASSWORD.clone()));
    }

    @Test
    void newPasswordsAndUsernamesAreValidated() {
        fails(ErrorCode.INVALID_INPUT, () -> backend.auth().createUser(admin, "short-pass", "too short".toCharArray(), Set.of(Role.VIEWER)));
        fails(ErrorCode.INVALID_INPUT, () -> backend.auth().createUser(admin, "x", PASSWORD.clone(), Set.of(Role.VIEWER)));
        fails(ErrorCode.INVALID_INPUT, () -> backend.auth().createUser(admin, "no-roles", PASSWORD.clone(), Set.of()));
    }

    @Test
    void duplicateUsernameIsRejected() {
        backend.auth().createUser(admin, "worker", PASSWORD.clone(), Set.of(Role.VIEWER));
        fails(ErrorCode.DUPLICATE_OPERATION, () -> backend.auth().createUser(admin, "WORKER", PASSWORD.clone(), Set.of(Role.VIEWER)));
    }

    @Test
    void loggedOutSessionIsRejected() {
        var session = backend.auth().authenticate("admin", PASSWORD.clone());
        backend.auth().logout(session);
        fails(ErrorCode.AUTHENTICATION, () -> backend.customers().list(session));
    }

    @Test
    void viewerCanReadButNotWrite() {
        var viewer = user("viewer", Role.VIEWER);
        assertNotNull(backend.customers().list(viewer));
        fails(ErrorCode.AUTHORIZATION, () -> backend.customers().create(viewer, "C-9", "Nope", null, null));
        fails(ErrorCode.AUTHORIZATION, () -> backend.auth().listUsers(viewer));
    }

    @Test
    void rolesGrantTheirModulesOnly() {
        var inventory = user("stock", Role.INVENTORY_MANAGER);
        var permissions = backend.auth().permissions(inventory);
        assertTrue(permissions.containsAll(Set.of(Permission.MANAGE_MATERIALS, Permission.MANAGE_WAREHOUSES, Permission.MANAGE_INVENTORY, Permission.MANAGE_SHIPMENTS)));
        assertFalse(permissions.contains(Permission.MANAGE_ORDERS));
        assertFalse(permissions.contains(Permission.MANAGE_USERS));
        assertEquals(Set.of(Permission.values()), backend.auth().permissions(admin));
    }

    @Test
    void roleChangeInvalidatesExistingSessions() {
        var manager = user("manager", Role.PRODUCTION_MANAGER);
        long id = backend.auth().listUsers(admin).stream().filter(u -> u.username().equals("manager")).findFirst().orElseThrow().id();
        backend.auth().setRoles(admin, id, Set.of(Role.VIEWER));
        fails(ErrorCode.AUTHENTICATION, () -> backend.customers().list(manager));
        var again = backend.auth().authenticate("manager", PASSWORD.clone());
        fails(ErrorCode.AUTHORIZATION, () -> backend.customers().create(again, "C-9", "Nope", null, null));
    }

    @Test
    void deactivatedUserIsSignedOutAndCannotSignIn() {
        var viewer = user("viewer", Role.VIEWER);
        long id = backend.auth().listUsers(admin).stream().filter(u -> u.username().equals("viewer")).findFirst().orElseThrow().id();
        backend.auth().setActive(admin, id, false);
        fails(ErrorCode.AUTHENTICATION, () -> backend.customers().list(viewer));
        fails(ErrorCode.AUTHENTICATION, () -> backend.auth().authenticate("viewer", PASSWORD.clone()));
    }

    @Test
    void lastActiveAdministratorIsProtected() {
        long id = backend.auth().listUsers(admin).getFirst().id();
        fails(ErrorCode.BUSINESS_RULE, () -> backend.auth().setActive(admin, id, false));
        fails(ErrorCode.BUSINESS_RULE, () -> backend.auth().setRoles(admin, id, Set.of(Role.VIEWER)));
    }
}
