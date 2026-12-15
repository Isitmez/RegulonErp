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
            connection.setAutoCommit(false);
            // One workspace transaction at a time, like SQLite's BEGIN IMMEDIATE: a check-then-write (stock left in a
            // lot, an order already invoiced) can never interleave with another window's write.
            try (var lock = connection.createStatement()) {
                lock.execute("SELECT pg_advisory_xact_lock(hashtext(current_schema()))");
            }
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
            String state = e.getSQLState();
            if (state != null && (state.startsWith("08") || state.equals("28P01") || state.equals("3D000"))) {
                throw new DatabaseException(e.getMessage(), e); // Already explains how to reach the server.
            }
            throw new DatabaseException("Database transaction failed", e);
        } finally {
            active.remove();
        }
    }
}
