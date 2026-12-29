package com.regulon.maintenance.application;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.ConnectionFactory;
import com.regulon.common.infrastructure.database.DatabaseConfig;
import com.regulon.common.infrastructure.database.DatabaseException;
import com.regulon.common.infrastructure.database.LogicalBackup;
import com.regulon.common.infrastructure.database.MigrationRunner;
import com.regulon.common.infrastructure.database.PostgresConnectionFactory;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.common.infrastructure.database.Workspaces;
import com.regulon.maintenance.infrastructure.BackupEncryption;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import com.regulon.security.persistence.SecurityRepository;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Objects;
import java.util.UUID;

/**
 * Administrator-only live backup, always encrypted with a backup password (AES-256-GCM, see {@link BackupEncryption}).
 * Regulon reads the workspace's rows itself ({@link LogicalBackup}); the plaintext exists only in a private temporary
 * directory and is deleted before returning. A restore always goes to a NEW workspace.
 */
public final class BackupService implements BackupServiceApi {
    /** File name extension for backups. */
    public static final String EXTENSION = ".regulon-backup";
    private static final byte[] SQLITE_HEADER = "SQLite format 3\0".getBytes(StandardCharsets.US_ASCII);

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

    public String createManaged(Session session, char[] password) {
        Path root = Path.of(System.getenv().getOrDefault("REGULON_BACKUP_DIR", "backups")).toAbsolutePath();
        String filename = "regulon-" + UUID.randomUUID() + EXTENSION;
        return create(session, root.resolve(filename), password).getFileName().toString();
    }

    /** Writes an encrypted backup to the NEW file {@code destination}. The caller owns and should clear {@code password}. */
    public Path create(Session session,Path destination,char[] password) {
        BackupEncryption.validatePassword(password);
        Path target=newFile(destination);
        transactions.inTransaction(connection->{
            long id=authorization.require(connection,session,Permission.MANAGE_BACKUPS);
            audit.audit(connection,id,"BACKUP_REQUESTED",id,clock.millis());
            return id;
        });
        Path work=null, sealed=null;
        try(var source=connections.open()) {
            Files.createDirectories(target.getParent());
            work=Files.createTempDirectory("regulon-backup-");
            Path plain=work.resolve("snapshot.data");
            snapshot(source,plain);
            sealed=target.resolveSibling(".regulon-backup-"+UUID.randomUUID()+".tmp");
            BackupEncryption.encrypt(plain,sealed,password);
            newFile(target); // recheck immediately before publication
            Files.move(sealed,target); // no REPLACE_EXISTING: an existing target always wins
            return target;
        } catch(SQLException|IOException failure) {
            throw new DatabaseException("Cannot create encrypted backup",failure);
        } finally {
            deleteQuietly(sealed);
            deleteTree(work);
        }
    }

    /** All tables from one consistent moment: one REPEATABLE READ transaction that is rolled back. */
    private static void snapshot(Connection source,Path plain) throws SQLException,IOException {
        source.setAutoCommit(false);
        source.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
        try(var out=Files.newOutputStream(plain)) {
            LogicalBackup.write(source,out);
        } finally {
            source.rollback();
        }
    }

    /**
     * Restores an encrypted backup into the NEW workspace {@code destination} and returns it; open a new Backend
     * against it. Nothing is left behind when the password is wrong, the file is damaged or from another version.
     */
    public static DatabaseConfig restore(Path backup,char[] password,DatabaseConfig destination) {
        Objects.requireNonNull(destination);
        Path work=null;
        try {
            Path source=Objects.requireNonNull(backup).toAbsolutePath().normalize();
            if(!BackupEncryption.isEncrypted(source)) {
                if(startsWith(source,SQLITE_HEADER)) {
                    throw new RegulonException(ErrorCode.INVALID_INPUT,"This is a backup from an older SQLite version of Regulon. "
                            +"It cannot be restored into the PostgreSQL version");
                }
                throw new RegulonException(ErrorCode.INVALID_INPUT,"The file is not a Regulon backup or it is damaged");
            }
            work=Files.createTempDirectory("regulon-restore-");
            Path plain=work.resolve("backup.data");
            BackupEncryption.decrypt(source,plain,password); // wrong password: refused before any workspace exists
            Workspaces.createNew(destination);
            try {
                var restored=new TransactionManager(new PostgresConnectionFactory(destination));
                MigrationRunner.standard(restored).migrate();
                Path data=plain;
                restored.inTransaction(connection->{
                    try(InputStream in=Files.newInputStream(data)) { LogicalBackup.read(in,connection); }
                    catch(IOException failure) { throw new SQLException("Cannot read backup data",failure); }
                    return null;
                });
            } catch(RuntimeException|Error failure) {
                try { Workspaces.drop(destination); } catch(RuntimeException cleanup) { failure.addSuppressed(cleanup); }
                throw unwrap(failure);
            }
            return destination;
        } catch(IOException failure) {
            throw new DatabaseException("Cannot restore backup to a new workspace",failure);
        } finally {
            deleteTree(work);
        }
    }

    /** Refusals raised while reading the backup reach the caller as themselves, not as a generic database failure. */
    private static RuntimeException unwrap(Throwable failure) {
        for(Throwable cause=failure;cause!=null;cause=cause.getCause()) {
            if(cause instanceof RegulonException refusal) return refusal;
        }
        if(failure instanceof RuntimeException runtime) return runtime;
        throw (Error)failure;
    }

    private static boolean startsWith(Path file,byte[] prefix) throws IOException {
        if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)) return false;
        try(var in=Files.newInputStream(file)) { return Arrays.equals(in.readNBytes(prefix.length),prefix); }
    }

    private static Path newFile(Path destination) {
        if(destination==null) throw new RegulonException(ErrorCode.INVALID_INPUT,"Backup destination is required");
        Path target=destination.toAbsolutePath().normalize();
        if(target.getParent()==null || target.getFileName()==null) {
            throw new RegulonException(ErrorCode.INVALID_INPUT,"Backup destination must name a file");
        }
        if(Files.exists(target,LinkOption.NOFOLLOW_LINKS)) {
            throw new RegulonException(ErrorCode.BUSINESS_RULE,"Backup destination already exists");
        }
        return target;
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
