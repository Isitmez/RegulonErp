package com.regulon.infrastructure;

import com.regulon.Backend;
import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.LogicalBackup;
import com.regulon.common.infrastructure.database.Workspaces;
import com.regulon.maintenance.application.BackupService;
import com.regulon.maintenance.infrastructure.BackupEncryption;
import com.regulon.support.BackendTest;
import com.regulon.support.TestDatabase;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A workspace or backup from another application version (e.g. the 1.1 branch, whose migrations 9+ differ) is refused
 * with a clear business-rule message instead of a generic database error, and nothing is created or changed.
 */
class VersionCompatibilityTest extends BackendTest {
    private static final int SCHEMA_VERSION_OFFSET = "REGULON-PGDATA".length() + 4; // magic, then format version

    private void sql(String statement) throws Exception {
        try (var c = TestDatabase.connect(config); var s = c.createStatement()) { s.executeUpdate(statement); }
    }

    @Test
    void aDatabaseFromADifferentBranchIsRefusedClearly() throws Exception {
        sql("UPDATE schema_history SET checksum='" + "0".repeat(64) + "' WHERE version=9"); // what the 1.1 branch's V009 looks like to us
        var refused = assertThrows(RegulonException.class, () -> Backend.initialize(config));
        assertEquals(ErrorCode.BUSINESS_RULE, refused.code());
        assertTrue(refused.getMessage().contains("different version of Regulon") && refused.getMessage().contains("step 9"), refused.getMessage());
    }

    @Test
    void aDatabaseFromANewerVersionIsRefusedClearly() throws Exception {
        sql("INSERT INTO schema_history(version, description, checksum) VALUES (999, 'future', '" + "1".repeat(64) + "')");
        var refused = assertThrows(RegulonException.class, () -> Backend.initialize(config));
        assertEquals(ErrorCode.BUSINESS_RULE, refused.code());
        assertTrue(refused.getMessage().contains("newer or a different version"), refused.getMessage());
    }

    @Test
    void aBackupFromAnOlderVersionIsRefusedWithoutCreatingAWorkspace() throws Exception {
        var plain = new ByteArrayOutputStream();
        try (Connection c = TestDatabase.connect(config)) {
            c.setAutoCommit(false);
            LogicalBackup.write(c, plain);
            c.rollback();
        }
        byte[] bytes = plain.toByteArray();
        int version = ByteBuffer.wrap(bytes).getInt(SCHEMA_VERSION_OFFSET);
        ByteBuffer.wrap(bytes).putInt(SCHEMA_VERSION_OFFSET, version - 1); // as if made before the last migration
        Path plainFile = folder.resolve("older.data");
        Files.write(plainFile, bytes);
        Path older = folder.resolve("older.regulon-backup");
        BackupEncryption.encrypt(plainFile, older, "backup-passphrase-01".toCharArray());

        var target = TestDatabase.sibling(config);
        var refused = assertThrows(RegulonException.class,
                () -> BackupService.restore(older, "backup-passphrase-01".toCharArray(), target));
        assertEquals(ErrorCode.BUSINESS_RULE, refused.code());
        assertTrue(refused.getMessage().contains("older version of Regulon"), refused.getMessage());
        assertFalse(Workspaces.exists(target), "nothing is restored");
    }

    @Test
    void theCurrentVersionStillOpens() {
        var reopened = Backend.initialize(config);
        assertNotNull(reopened.auth().authenticate("admin", PASSWORD.clone()));
    }

    @Test
    void aHandEditedSchemaIsRefused() throws Exception {
        sql("DROP TRIGGER trg_stock_movements_no_update ON stock_movements"); // a business rule removed by hand
        var refused = assertThrows(RuntimeException.class, () -> Backend.initialize(config));
        assertTrue(String.valueOf(refused.getCause()).contains("trg_stock_movements_no_update"), String.valueOf(refused.getCause()));
    }
}
