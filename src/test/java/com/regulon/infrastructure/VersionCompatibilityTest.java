package com.regulon.infrastructure;

import com.regulon.Backend;
import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.DatabaseConfig;
import com.regulon.common.infrastructure.database.SqliteSnapshots;
import com.regulon.maintenance.application.BackupService;
import com.regulon.support.BackendTest;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A database or backup from another application version (e.g. the 1.1 branch, whose migrations 9+ differ) is refused
 * with a clear business-rule message instead of a generic database error, and nothing is created or changed.
 */
class VersionCompatibilityTest extends BackendTest {

    private void sql(Path file, String statement) throws Exception {
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + file); var s = c.createStatement()) { s.executeUpdate(statement); }
    }

    private Path copy(String name) throws Exception {
        Path target = folder.resolve(name);
        try (var source = DriverManager.getConnection("jdbc:sqlite:" + config.file())) { SqliteSnapshots.create(source, target); }
        return target;
    }

    @Test
    void aDatabaseFromADifferentBranchIsRefusedClearly() throws Exception {
        Path other = copy("other-branch.db");
        sql(other, "UPDATE schema_history SET checksum='" + "0".repeat(64) + "' WHERE version=9"); // what the 1.1 branch's V009 looks like to us
        var refused = assertThrows(RegulonException.class, () -> Backend.initialize(new DatabaseConfig(other, 5000)));
        assertEquals(ErrorCode.BUSINESS_RULE, refused.code());
        assertTrue(refused.getMessage().contains("different version of Regulon") && refused.getMessage().contains("step 9"), refused.getMessage());
    }

    @Test
    void aDatabaseFromANewerVersionIsRefusedClearly() throws Exception {
        Path newer = copy("newer.db");
        sql(newer, "INSERT INTO schema_history(version, description, checksum) VALUES (999, 'future', '" + "1".repeat(64) + "')");
        var refused = assertThrows(RegulonException.class, () -> Backend.initialize(new DatabaseConfig(newer, 5000)));
        assertEquals(ErrorCode.BUSINESS_RULE, refused.code());
        assertTrue(refused.getMessage().contains("newer or a different version"), refused.getMessage());
    }

    @Test
    void aBackupFromAnOlderVersionIsRefusedWithoutCreatingAWorkspace() throws Exception {
        Path older = copy("older-backup.db");
        sql(older, "DELETE FROM schema_history WHERE version=(SELECT max(version) FROM schema_history)"); // as if made before the last migration
        Path target = folder.resolve("restored.db");
        var refused = assertThrows(RegulonException.class, () -> BackupService.restore(older, null, new DatabaseConfig(target, 5000)));
        assertEquals(ErrorCode.BUSINESS_RULE, refused.code());
        assertTrue(refused.getMessage().contains("older version of Regulon"), refused.getMessage());
        assertFalse(Files.exists(target), "nothing is restored");
    }

    @Test
    void theCurrentVersionStillOpens() throws Exception {
        Path same = copy("same.db");
        var reopened = Backend.initialize(new DatabaseConfig(same, 5000));
        assertNotNull(reopened.auth().authenticate("admin", PASSWORD.clone()));
    }
}
