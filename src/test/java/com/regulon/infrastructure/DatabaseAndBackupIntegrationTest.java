package com.regulon.infrastructure;

import com.regulon.Backend;
import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.DatabaseConfig;
import com.regulon.common.infrastructure.database.DatabaseException;
import com.regulon.common.infrastructure.database.SqliteSnapshots;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;

import static org.junit.jupiter.api.Assertions.*;

class DatabaseAndBackupIntegrationTest {

    @TempDir
    Path tempDir;

    @Test
    void migrationsBackupAndOfflineRestorePreserveDataAndEnforceSchemaIntegrity() throws Exception {
        Path dbFile = tempDir.resolve("workspace.db");
        var config = new DatabaseConfig(dbFile, 5_000);
        var backend = Backend.initialize(config);

        char[] adminPass = "AdminSecretPass123!".toCharArray();
        backend.auth().bootstrapAdmin("admin-user", adminPass);
        var session = backend.auth().authenticate("admin-user", adminPass);

        var customer = backend.customers().create(session, "CUST-01", "Atlas Tekstil", "info@atlas.example", "+902120000000");
        assertEquals("CUST-01", customer.code());

        // Live backup creation
        Path backupFile = tempDir.resolve("backups").resolve("snapshot-01.db");
        Path createdBackup = backend.backups().create(session, backupFile);
        assertTrue(Files.isRegularFile(createdBackup));

        // Overwriting an existing backup file must be rejected
        assertThrows(RegulonException.class, () -> backend.backups().create(session, backupFile));

        // Offline restore to a new database file (Item 4.1)
        Path restoredFile = tempDir.resolve("restored-workspace.db");
        Path restoredPath = SqliteSnapshots.restore(createdBackup, new DatabaseConfig(restoredFile, 5_000));
        assertTrue(Files.isRegularFile(restoredPath));

        var restoredBackend = Backend.initialize(new DatabaseConfig(restoredPath, 5_000));
        var restoredSession = restoredBackend.auth().authenticate("admin-user", adminPass);
        var restoredCustomer = restoredBackend.customers().get(restoredSession, customer.id());
        assertEquals("Atlas Tekstil", restoredCustomer.name());

        // Tampering with schema must cause SchemaIntegrity / MigrationRunner to reject initialization
        Path tamperedFile = tempDir.resolve("tampered.db");
        SqliteSnapshots.restore(createdBackup, new DatabaseConfig(tamperedFile, 5_000));
        try (var conn = DriverManager.getConnection("jdbc:sqlite:" + tamperedFile);
             var stmt = conn.createStatement()) {
            stmt.execute("DROP TRIGGER trg_stock_movements_no_delete");
        }
        assertThrows(DatabaseException.class, () -> Backend.initialize(new DatabaseConfig(tamperedFile, 5_000)));
    }
}
