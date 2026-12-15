package com.regulon.maintenance;

import static org.junit.jupiter.api.Assertions.*;

import com.regulon.Backend;
import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.DatabaseConfig;
import com.regulon.common.infrastructure.database.Workspaces;
import com.regulon.maintenance.application.BackupService;
import com.regulon.maintenance.infrastructure.BackupEncryption;
import com.regulon.security.domain.Role;
import com.regulon.security.domain.Session;
import com.regulon.support.TestDatabase;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;

class EncryptedBackupTest {
    private static final char[] ADMIN = "AdminSecretPass123!".toCharArray();
    private static final char[] BACKUP = "backup-passphrase-01".toCharArray();
    @TempDir Path folder;
    private DatabaseConfig workspace;
    private Backend backend;
    private Session admin;

    @BeforeEach
    void setUp() {
        workspace = TestDatabase.fresh();
        backend = Backend.initialize(workspace);
        backend.auth().bootstrapAdmin("admin-user", ADMIN.clone());
        admin = backend.auth().authenticate("admin-user", ADMIN.clone());
        backend.customers().create(admin, "CUST-01", "Atlas Tekstil Gizli", "info@atlas.example", "+902120000000");
    }

    @AfterEach
    void tearDown() {
        TestDatabase.drop(workspace);
    }

    @Test
    void backupFileHoldsNoReadableDataAndRestoresWithItsPassword() throws Exception {
        backend.products().create(admin, "SILE-01", "Şile Bezi Örme Gömlek");
        Path created = backend.backups().create(admin, folder.resolve("b").resolve("backup.regulon-backup"), BACKUP.clone());
        byte[] bytes = Files.readAllBytes(created);
        String raw = new String(bytes, StandardCharsets.ISO_8859_1);
        assertFalse(raw.contains("REGULON-PGDATA"), "not a plain data file");
        assertFalse(raw.contains("Atlas Tekstil Gizli"), "customer data is not readable");
        assertFalse(raw.contains("pbkdf2-sha256"), "password hashes are not readable");
        assertTrue(BackupEncryption.isEncrypted(created));
        try (var leftovers = Files.list(created.getParent())) { assertEquals(1, leftovers.count(), "no temporary files remain"); }

        DatabaseConfig restored = BackupService.restore(created, BACKUP.clone(), TestDatabase.sibling(workspace));
        var copy = Backend.initialize(restored);
        var session = copy.auth().authenticate("admin-user", ADMIN.clone());
        assertEquals("Atlas Tekstil Gizli", copy.customers().list(session).get(0).name());
        assertEquals("Şile Bezi Örme Gömlek", copy.products().list(session).stream()
                .filter(p -> p.code().equals("SILE-01")).findFirst().orElseThrow().name(), "Turkish text survives");
    }

    @Test
    void restoredWorkspaceKeepsNumbering() throws Exception {
        long before = backend.customers().create(admin, "CUST-02", "Second", null, null).id();
        Path created = backend.backups().create(admin, folder.resolve("backup.regulon-backup"), BACKUP.clone());
        var copy = Backend.initialize(BackupService.restore(created, BACKUP.clone(), TestDatabase.sibling(workspace)));
        var session = copy.auth().authenticate("admin-user", ADMIN.clone());
        assertTrue(copy.customers().create(session, "CUST-03", "Third", null, null).id() > before,
                "new rows continue after the restored ids");
    }

    @Test
    void wrongPasswordOrAlteredFileIsRefusedWithoutCreatingADatabase() throws Exception {
        Path created = backend.backups().create(admin, folder.resolve("backup.regulon-backup"), BACKUP.clone());
        var target = TestDatabase.sibling(workspace);
        refused(() -> BackupService.restore(created, "wrong-passphrase-01".toCharArray(), target));
        refused(() -> BackupService.restore(created, new char[0], target));

        byte[] bytes = Files.readAllBytes(created);
        bytes[bytes.length / 2] ^= 1; // one flipped bit in the ciphertext
        Path altered = folder.resolve("altered.regulon-backup");
        Files.write(altered, bytes);
        refused(() -> BackupService.restore(altered, BACKUP.clone(), target));

        byte[] header = Files.readAllBytes(created);
        header[15] ^= 1; // a flipped bit in the authenticated salt (magic 8 + version 1 + iterations 4 = offset 13)
        Path badHeader = folder.resolve("bad-header.regulon-backup");
        Files.write(badHeader, header);
        refused(() -> BackupService.restore(badHeader, BACKUP.clone(), target));
        assertFalse(Workspaces.exists(target));
    }

    @Test
    void backupNeedsAStrongPasswordAndTheBackupPermission() {
        var tooShort = assertThrows(RegulonException.class,
                () -> backend.backups().create(admin, folder.resolve("x.regulon-backup"), "short".toCharArray()));
        assertEquals(ErrorCode.INVALID_INPUT, tooShort.code());
        backend.auth().createUser(admin, "viewer-user", "ViewerSecretPass1".toCharArray(), Set.of(Role.VIEWER));
        var viewer = backend.auth().authenticate("viewer-user", "ViewerSecretPass1".toCharArray());
        var denied = assertThrows(RegulonException.class,
                () -> backend.backups().create(viewer, folder.resolve("y.regulon-backup"), BACKUP.clone()));
        assertEquals(ErrorCode.AUTHORIZATION, denied.code());
        assertFalse(Files.exists(folder.resolve("x.regulon-backup")));
        assertFalse(Files.exists(folder.resolve("y.regulon-backup")));
    }

    /** Backups from the SQLite versions of Regulon are refused clearly, and no half-made workspace is left. */
    @Test
    void sqliteBackupsAreRefusedClearly() throws Exception {
        Path legacy = folder.resolve("legacy.db");
        byte[] sqlite = new byte[4096];
        System.arraycopy("SQLite format 3\0".getBytes(StandardCharsets.US_ASCII), 0, sqlite, 0, 16);
        Files.write(legacy, sqlite);
        var target = TestDatabase.sibling(workspace);
        var failure = assertThrows(RegulonException.class, () -> BackupService.restore(legacy, null, target));
        assertEquals(ErrorCode.INVALID_INPUT, failure.code());
        assertTrue(failure.getMessage().contains("older SQLite"), failure.getMessage());
        assertFalse(Workspaces.exists(target));
    }

    private static void refused(Executable restore) {
        var failure = assertThrows(RegulonException.class, restore);
        assertEquals(ErrorCode.INVALID_INPUT, failure.code());
    }
}
