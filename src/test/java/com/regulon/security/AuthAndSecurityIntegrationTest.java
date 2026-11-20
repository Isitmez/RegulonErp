package com.regulon.security;

import com.regulon.Backend;
import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.DatabaseConfig;
import com.regulon.security.domain.Role;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class AuthAndSecurityIntegrationTest {

    @TempDir
    Path tempDir;

    @Test
    void authenticationRoleGuardsLockoutAndPasswordChangeAndResetWorkAtomically() {
        var config = new DatabaseConfig(tempDir.resolve("security-test.db"), 5_000);
        var backend = Backend.initialize(config);

        char[] adminPass = "AdminPass123456!".toCharArray();
        var adminUser = backend.auth().bootstrapAdmin("root-admin", adminPass);
        assertEquals("root-admin", adminUser.username());

        // Second bootstrap attempt must fail
        var dupBootstrap = assertThrows(RegulonException.class,
                () -> backend.auth().bootstrapAdmin("second-admin", adminPass));
        assertEquals(ErrorCode.BUSINESS_RULE, dupBootstrap.code());

        var adminSession = backend.auth().authenticate("root-admin", adminPass);

        // Last active administrator cannot be deactivated or stripped of ADMIN role
        assertThrows(RegulonException.class, () -> backend.auth().setActive(adminSession, adminUser.id(), false));
        assertThrows(RegulonException.class, () -> backend.auth().setRoles(adminSession, adminUser.id(), Set.of(Role.VIEWER)));

        // Create operator account
        char[] opPass = "OperatorPass123!".toCharArray();
        var opUser = backend.auth().createUser(adminSession, "sew-operator", opPass, Set.of(Role.VIEWER));
        var opSession = backend.auth().authenticate("sew-operator", opPass);

        // Viewer cannot create customers
        var denied = assertThrows(RegulonException.class,
                () -> backend.customers().create(opSession, "C-1", "Denied Customer", null, null));
        assertEquals(ErrorCode.AUTHORIZATION, denied.code());

        // Self-service password change (Item 3.3)
        char[] newOpPass = "UpdatedOperatorPass456!".toCharArray();
        assertThrows(RegulonException.class,
                () -> backend.auth().changePassword(opSession, "WrongCurrentPass123!".toCharArray(), newOpPass));
        backend.auth().changePassword(opSession, opPass, newOpPass);

        // Old password no longer works, new password works
        assertThrows(RegulonException.class, () -> backend.auth().authenticate("sew-operator", opPass));
        var refreshedOpSession = backend.auth().authenticate("sew-operator", newOpPass);
        assertNotNull(refreshedOpSession);

        // 5 failed login attempts lock the account
        for (int i = 0; i < 5; i++) {
            assertThrows(RegulonException.class,
                    () -> backend.auth().authenticate("sew-operator", "BadAttemptPass999!".toCharArray()));
        }
        // Even with the right password, locked account cannot sign in
        assertThrows(RegulonException.class, () -> backend.auth().authenticate("sew-operator", newOpPass));

        // Administrator resets password and unlocks the account (Item 3.3)
        char[] resetPass = "AdminResetOperatorPass789!".toCharArray();
        backend.auth().resetPassword(adminSession, opUser.id(), resetPass);

        // Previous session of that user is invalidated by security_version increment
        assertThrows(RegulonException.class,
                () -> backend.customers().list(refreshedOpSession, 10, 0));

        // Operator can now sign in with the reset password
        var unlockedSession = backend.auth().authenticate("sew-operator", resetPass);
        assertNotNull(unlockedSession);

        // Verify security audit records include actor and subject user IDs (Item 3.4)
        var audits = backend.reports().securityAudit(adminSession, 50, 0);
        assertTrue(audits.stream().anyMatch(e -> "PASSWORD_CHANGED".equals(e.eventType())
                && Long.valueOf(opUser.id()).equals(e.actorUserId())
                && Long.valueOf(opUser.id()).equals(e.subjectUserId())));
        assertTrue(audits.stream().anyMatch(e -> "PASSWORD_RESET".equals(e.eventType())
                && Long.valueOf(adminUser.id()).equals(e.actorUserId())
                && Long.valueOf(opUser.id()).equals(e.subjectUserId())));
    }
}
