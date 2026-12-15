package com.regulon.maintenance;

import static org.junit.jupiter.api.Assertions.*;

import com.regulon.Backend;
import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.DatabaseConfig;
import com.regulon.common.infrastructure.database.SqliteSnapshots;
import com.regulon.maintenance.application.BackupService;
import com.regulon.maintenance.infrastructure.BackupEncryption;
import com.regulon.security.domain.Role;
import com.regulon.security.domain.Session;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;

class EncryptedBackupTest {
    private static final char[] ADMIN = "AdminSecretPass123!".toCharArray();
    private static final char[] BACKUP = "backup-passphrase-01".toCharArray();
    @TempDir Path folder;
    private Backend backend;
    private Session admin;

    @BeforeEach
    void setUp() {
        backend = Backend.initialize(new DatabaseConfig(folder.resolve("workspace.db"), 5000));
        backend.auth().bootstrapAdmin("admin-user", ADMIN.clone());
        admin = backend.auth().authenticate("admin-user", ADMIN.clone());
        backend.customers().create(admin, "CUST-01", "Atlas Tekstil Gizli", "info@atlas.example", "+902120000000");
    }

    @Test
    void backupFileHoldsNoReadableDataAndRestoresWithItsPassword() throws Exception {
        Path created = backend.backups().create(admin, folder.resolve("b").resolve("backup.db"), BACKUP.clone());
        byte[] bytes = Files.readAllBytes(created);
        String raw = new String(bytes, StandardCharsets.ISO_8859_1);
        assertFalse(raw.contains("SQLite format 3"), "not a plain SQLite file");
        assertFalse(raw.contains("Atlas Tekstil Gizli"), "customer data is not readable");
        assertFalse(raw.contains("pbkdf2-sha256"), "password hashes are not readable");
        assertTrue(BackupEncryption.isEncrypted(created));
        try (var leftovers = Files.list(created.getParent())) { assertEquals(1, leftovers.count(), "no temporary files remain"); }

        Path restored = BackupService.restore(created, BACKUP.clone(), new DatabaseConfig(folder.resolve("restored.db"), 5000));
        var copy = Backend.initialize(new DatabaseConfig(restored, 5000));
        var session = copy.auth().authenticate("admin-user", ADMIN.clone());
        assertEquals("Atlas Tekstil Gizli", copy.customers().list(session).get(0).name());
    }

    @Test
    void wrongPasswordOrAlteredFileIsRefusedWithoutCreatingADatabase() throws Exception {
        Path created = backend.backups().create(admin, folder.resolve("backup.db"), BACKUP.clone());
        Path target = folder.resolve("restored.db");
        refused(() -> BackupService.restore(created, "wrong-passphrase-01".toCharArray(), new DatabaseConfig(target, 5000)));
        refused(() -> BackupService.restore(created, new char[0], new DatabaseConfig(target, 5000)));

        byte[] bytes = Files.readAllBytes(created);
        bytes[bytes.length / 2] ^= 1; // one flipped bit in the ciphertext
        Path altered = folder.resolve("altered.db");
        Files.write(altered, bytes);
        refused(() -> BackupService.restore(altered, BACKUP.clone(), new DatabaseConfig(target, 5000)));

        byte[] header = Files.readAllBytes(created);
        header[15] ^= 1; // a flipped bit in the authenticated salt (magic 8 + version 1 + iterations 4 = offset 13)
        Path badHeader = folder.resolve("bad-header.db");
        Files.write(badHeader, header);
        refused(() -> BackupService.restore(badHeader, BACKUP.clone(), new DatabaseConfig(target, 5000)));
        assertFalse(Files.exists(target));
    }

    @Test
    void backupNeedsAStrongPasswordAndTheBackupPermission() {
        var tooShort = assertThrows(RegulonException.class,
                () -> backend.backups().create(admin, folder.resolve("x.db"), "short".toCharArray()));
        assertEquals(ErrorCode.INVALID_INPUT, tooShort.code());
        backend.auth().createUser(admin, "viewer-user", "ViewerSecretPass1".toCharArray(), Set.of(Role.VIEWER));
        var viewer = backend.auth().authenticate("viewer-user", "ViewerSecretPass1".toCharArray());
        var denied = assertThrows(RegulonException.class,
                () -> backend.backups().create(viewer, folder.resolve("y.db"), BACKUP.clone()));
        assertEquals(ErrorCode.AUTHORIZATION, denied.code());
        assertFalse(Files.exists(folder.resolve("x.db")));
        assertFalse(Files.exists(folder.resolve("y.db")));
    }

    @Test
    void plainBackupsFromEarlierVersionsStillRestore() throws Exception {
        Path plain;
        try (var source = java.sql.DriverManager.getConnection("jdbc:sqlite:" + folder.resolve("workspace.db"))) {
            plain = SqliteSnapshots.create(source, folder.resolve("legacy.db"));
        }
        assertFalse(BackupEncryption.isEncrypted(plain));
        Path restored = BackupService.restore(plain, null, new DatabaseConfig(folder.resolve("restored.db"), 5000));
        var copy = Backend.initialize(new DatabaseConfig(restored, 5000));
        var session = copy.auth().authenticate("admin-user", ADMIN.clone());
        assertEquals(1, copy.customers().list(session).size());
    }

    private static void refused(Executable restore) {
        var failure = assertThrows(RegulonException.class, restore);
        assertEquals(ErrorCode.INVALID_INPUT, failure.code());
    }
}
