package com.regulon.common.infrastructure.database;

import java.io.IOException;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;
import org.sqlite.SQLiteConfig;

/** Each caller owns and must close its connection. No connection is shared between threads. */
public final class SqliteConnectionFactory implements ConnectionFactory {
    private final DatabaseConfig config;

    public SqliteConnectionFactory(DatabaseConfig config) {
        this.config = Objects.requireNonNull(config);
    }

    @Override
    public Connection open() throws SQLException {
        try {
            Files.createDirectories(config.file().getParent());
        } catch (IOException e) {
            throw new SQLException("Cannot create application data directory", e);
        }
        SQLiteConfig settings = new SQLiteConfig();
        settings.enforceForeignKeys(true);
        settings.setBusyTimeout(config.busyTimeoutMillis());
        settings.setTransactionMode(SQLiteConfig.TransactionMode.IMMEDIATE);
        return settings.createConnection("jdbc:sqlite:" + config.file());
    }
}
