package com.regulon.common.infrastructure.database;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Application services own this boundary and pass its connection to every participating repository. */
public final class TransactionManager {
    private static final Logger LOG = LoggerFactory.getLogger(TransactionManager.class);
    private final ConnectionFactory connections;
    private final ThreadLocal<Boolean> active = ThreadLocal.withInitial(() -> false);

    public TransactionManager(ConnectionFactory connections) {
        this.connections = Objects.requireNonNull(connections);
    }

    public <T> T inTransaction(SqlWork<T> work) {
        Objects.requireNonNull(work);
        if (active.get()) {
            throw new IllegalStateException("Nested transactions are unsupported; pass the current connection");
        }
        active.set(true);
        try (Connection connection = connections.open()) {
            connection.setAutoCommit(false); // SQLite BEGIN IMMEDIATE acquires the writer lock before reads.
            try {
                T result = work.execute(connection);
                connection.commit();
                return result;
            } catch (SQLException | RuntimeException | Error failure) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackFailure) {
                    failure.addSuppressed(rollbackFailure);
                }
                LOG.warn("Database transaction rolled back");
                throw failure;
            }
        } catch (SQLException e) {
            throw new DatabaseException("Database transaction failed", e);
        } finally {
            active.remove();
        }
    }
}
