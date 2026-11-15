package com.regulon.maintenance.application;

import com.regulon.common.infrastructure.database.ConnectionFactory;
import com.regulon.common.infrastructure.database.DatabaseException;
import com.regulon.common.infrastructure.database.SqliteSnapshots;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import com.regulon.security.persistence.SecurityRepository;
import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Clock;
import java.util.Objects;

/** Administrator-only live backup; VACUUM INTO cannot execute inside a write transaction. */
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

    public Path create(Session session,Path destination) {
        long actor=transactions.inTransaction(connection->{
            long id=authorization.require(connection,session,Permission.MANAGE_BACKUPS);
            audit.audit(connection,id,"BACKUP_REQUESTED",id,clock.millis());
            return id;
        });
        try(var source=connections.open()) {
            return SqliteSnapshots.create(source,destination);
        } catch(SQLException|IOException failure) {
            throw new DatabaseException("Cannot create SQLite backup",failure);
        }
    }
}
