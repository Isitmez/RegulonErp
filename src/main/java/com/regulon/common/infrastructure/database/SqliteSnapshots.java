package com.regulon.common.infrastructure.database;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;
import org.sqlite.SQLiteConfig;

/** Consistent SQLite snapshots. Publication never overwrites an existing file. */
public final class SqliteSnapshots {
    private SqliteSnapshots() { }

    /** Shared guard for creating a new database without unrelated SQLite recovery state. */
    public static Path requireNewDestination(Path destination) { return target(destination); }

    /** A new destination that is also not the source database's main file or one of its recovery file names. */
    public static Path requireNewDestination(Connection source,Path destination) throws SQLException,IOException {
        Path target=target(destination);
        Files.createDirectories(target.getParent());
        rejectSourceRecoveryDestination(Objects.requireNonNull(source),target);
        return target;
    }

    public static void requireNoRecoveryFiles(Path destination) {
        Path target=Objects.requireNonNull(destination).toAbsolutePath().normalize();
        for(String suffix:new String[]{"-journal","-wal","-shm"}) {
            if(Files.exists(Path.of(target+suffix),LinkOption.NOFOLLOW_LINKS)) {
                throw new RegulonException(ErrorCode.BUSINESS_RULE,"Database destination has SQLite recovery files");
            }
        }
    }

    public static Path create(Connection source,Path destination) throws SQLException,IOException {
        Objects.requireNonNull(source);
        Path target=target(destination);
        if(!source.getAutoCommit()) throw new IllegalStateException("Snapshot needs a connection outside a transaction");
        validate(source);
        Files.createDirectories(target.getParent());
        rejectSourceRecoveryDestination(source,target);
        Path temporary=Files.createTempFile(target.getParent(),".regulon-snapshot-",".db");
        try {
            // SQLite allows an existing empty destination. The parameter is data, never SQL syntax.
            try(var statement=source.prepareStatement("VACUUM main INTO ?")) {
                statement.setString(1,temporary.toString());
                statement.executeUpdate();
            }
            try(var check=openReadOnly(temporary)) { validate(check); }
            target(target); // Recheck main file and SQLite recovery sidecars immediately before publication.
            rejectSourceRecoveryDestination(source,target);
            // No REPLACE_EXISTING: a competing publication or any existing target must win safely.
            Files.move(temporary,target);
            return target;
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    /** Offline restore to a NEW database file. Open a new Backend against the returned path. */
    public static Path restore(Path backup,DatabaseConfig destination) {
        Objects.requireNonNull(destination);
        try(var source=openReadOnly(Objects.requireNonNull(backup).toAbsolutePath().normalize())) {
            return create(source,destination.file());
        } catch(SQLException|IOException failure) {
            throw new DatabaseException("Cannot restore SQLite backup to a new database",failure);
        }
    }

    public static void validate(Connection connection) throws SQLException {
        try(var statement=connection.createStatement();var rows=statement.executeQuery("PRAGMA integrity_check")) {
            if(!rows.next() || !"ok".equals(rows.getString(1)) || rows.next()) throw new SQLException("SQLite integrity check failed");
        }
        try(var statement=connection.createStatement();var rows=statement.executeQuery("PRAGMA foreign_key_check")) {
            if(rows.next()) throw new SQLException("SQLite foreign key check failed");
        }
        try(var statement=connection.prepareStatement("SELECT value FROM application_metadata WHERE key='application'");
            var rows=statement.executeQuery()) {
            if(!rows.next() || !"REGULON".equals(rows.getString(1))) throw new SQLException("Not a REGULON database");
        }
        MigrationRunner.verifyCurrentSchema(connection);
    }

    private static Connection openReadOnly(Path file) throws SQLException,IOException {
        if(!Files.isRegularFile(file)) throw new IOException("Backup database must be an existing regular file");
        var configuration=new SQLiteConfig();
        configuration.setReadOnly(true);
        configuration.enforceForeignKeys(true);
        configuration.setBusyTimeout(5_000);
        return configuration.createConnection("jdbc:sqlite:"+file);
    }

    private static void rejectSourceRecoveryDestination(Connection source,Path target) throws SQLException,IOException {
        Path canonicalTarget=target.getParent().toRealPath().resolve(target.getFileName());
        try(var statement=source.createStatement();var rows=statement.executeQuery("PRAGMA database_list")) {
            while(rows.next()) {
                String file=rows.getString("file");
                if(file==null || file.isBlank()) continue;
                Path database=Path.of(file).toRealPath();
                for(String suffix:new String[]{"","-journal","-wal","-shm"}) {
                    if(canonicalTarget.equals(Path.of(database+suffix))) {
                        throw new RegulonException(ErrorCode.BUSINESS_RULE,
                                "Snapshot destination is reserved by the source SQLite database");
                    }
                }
            }
        }
    }

    private static Path target(Path destination) {
        if(destination==null) throw new RegulonException(ErrorCode.INVALID_INPUT,"Snapshot destination is required");
        Path target=destination.toAbsolutePath().normalize();
        if(target.getParent()==null || target.getFileName()==null) {
            throw new RegulonException(ErrorCode.INVALID_INPUT,"Snapshot destination must name a file");
        }
        if(Files.exists(target,LinkOption.NOFOLLOW_LINKS)) {
            throw new RegulonException(ErrorCode.BUSINESS_RULE,"Snapshot destination already exists");
        }
        requireNoRecoveryFiles(target);
        return target;
    }
}
