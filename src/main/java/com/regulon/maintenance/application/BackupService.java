package com.regulon.maintenance.application;

import com.regulon.common.infrastructure.database.ConnectionFactory;
import com.regulon.common.infrastructure.database.DatabaseConfig;
import com.regulon.common.infrastructure.database.DatabaseException;
import com.regulon.common.infrastructure.database.SqliteSnapshots;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.maintenance.infrastructure.BackupEncryption;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import com.regulon.security.persistence.SecurityRepository;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Clock;
import java.util.Comparator;
import java.util.Objects;
import java.util.UUID;

/**
 * Administrator-only live backup, always encrypted with a backup password (AES-256-GCM, see {@link BackupEncryption}).
 * The plaintext snapshot exists only in a private temporary directory and is deleted before returning.
 * VACUUM INTO cannot execute inside a write transaction.
 */
public final class BackupService {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final ConnectionFactory connections;
    private final SecurityRepository audit;
    private final Clock clock;

    public BackupService(TransactionManager transactions,Authorization authorization,ConnectionFactory connections,
                         SecurityRepository audit,Clock clock) {
        this.transactions=Objects.requireNonNull(transactions);this.authorization=Objects.requireNonNull(authorization);
        this.connections=Objects.requireNonNull(connections);this.audit=Objects.requireNonNull(audit);this.clock=Objects.requireNonNull(clock);
    }

    /** Writes an encrypted backup to the NEW file {@code destination}. The caller owns and should clear {@code password}. */
    public Path create(Session session,Path destination,char[] password) {
        BackupEncryption.validatePassword(password);
        SqliteSnapshots.requireNewDestination(destination);
        transactions.inTransaction(connection->{
            long id=authorization.require(connection,session,Permission.MANAGE_BACKUPS);
            audit.audit(connection,id,"BACKUP_REQUESTED",id,clock.millis());
            return id;
        });
        Path work=null, sealed=null;
        try(var source=connections.open()) {
            Path target=SqliteSnapshots.requireNewDestination(source,destination);
            work=Files.createTempDirectory("regulon-backup-");
            Path plain=SqliteSnapshots.create(source,work.resolve("snapshot.db"));
            sealed=target.resolveSibling(".regulon-backup-"+UUID.randomUUID()+".tmp");
            BackupEncryption.encrypt(plain,sealed,password);
            SqliteSnapshots.requireNewDestination(source,target); // recheck immediately before publication
            Files.move(sealed,target); // no REPLACE_EXISTING: an existing target always wins
            return target;
        } catch(SQLException|IOException failure) {
            throw new DatabaseException("Cannot create encrypted backup",failure);
        } finally {
            deleteQuietly(sealed);
            deleteTree(work);
        }
    }

    /**
     * Offline restore to a NEW database file. Encrypted backups need their backup password; plain SQLite backups made
     * before encryption was introduced are still accepted (the password is then ignored).
     */
    public static Path restore(Path backup,char[] password,DatabaseConfig destination) {
        Objects.requireNonNull(destination);
        Path work=null;
        try {
            Path source=Objects.requireNonNull(backup).toAbsolutePath().normalize();
            if(!BackupEncryption.isEncrypted(source)) return SqliteSnapshots.restore(source,destination);
            work=Files.createTempDirectory("regulon-restore-");
            Path plain=work.resolve("backup.db");
            BackupEncryption.decrypt(source,plain,password);
            return SqliteSnapshots.restore(plain,destination);
        } catch(IOException failure) {
            throw new DatabaseException("Cannot restore backup to a new database",failure);
        } finally {
            deleteTree(work);
        }
    }

    private static void deleteTree(Path directory) {
        if(directory==null) return;
        try(var files=Files.walk(directory)) {
            for(Path file:files.sorted(Comparator.reverseOrder()).toList()) deleteQuietly(file);
        } catch(IOException | RuntimeException ignored) { } // best effort; the OS temp directory is per-user
    }

    private static void deleteQuietly(Path file) {
        if(file==null) return;
        try { Files.deleteIfExists(file); } catch(IOException ignored) { }
    }
}
