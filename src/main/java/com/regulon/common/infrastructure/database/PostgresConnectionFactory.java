package com.regulon.common.infrastructure.database;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Properties;

/**
 * Opens connections to one workspace: every connection's {@code search_path} is the workspace schema (then
 * {@code public}, where the shared {@code citext} extension lives). Each caller owns and must close its connection.
 */
public final class PostgresConnectionFactory implements ConnectionFactory {
    private final DatabaseConfig config;

    public PostgresConnectionFactory(DatabaseConfig config) {
        this.config = Objects.requireNonNull(config);
    }

    public DatabaseConfig config() {
        return config;
    }

    @Override
    public Connection open() throws SQLException {
        return connect(config, config.schema() + ",public");
    }

    /** A connection that sees only {@code public}; used to create and drop workspace schemas. */
    static Connection openServer(DatabaseConfig config) throws SQLException {
        return connect(config, "public");
    }

    private static Connection connect(DatabaseConfig config, String searchPath) throws SQLException {
        var properties = new Properties();
        properties.setProperty("user", config.user());
        properties.setProperty("password", config.password());
        properties.setProperty("currentSchema", searchPath);
        // Parameters are sent untyped so the server infers them from the column (CITEXT, BIGINT, TEXT dates).
        properties.setProperty("stringtype", "unspecified");
        properties.setProperty("ApplicationName", "Regulon");
        properties.setProperty("connectTimeout", "5");
        try {
            return DriverManager.getConnection(config.url(), properties);
        } catch (SQLException failure) {
            String state = failure.getSQLState();
            if (state != null && (state.startsWith("08") || state.equals("28P01") || state.equals("3D000"))) {
                throw new SQLException(unreachable(config, failure), state, failure);
            }
            throw failure;
        }
    }

    private static String unreachable(DatabaseConfig config, SQLException failure) {
        String where = config.url().replaceFirst("^jdbc:postgresql://", "");
        return switch (failure.getSQLState()) {
            case "28P01" -> "PostgreSQL at " + where + " refused the user name or password (REGULON_DB_USER / REGULON_DB_PASSWORD)";
            case "3D000" -> "PostgreSQL at " + where + " has no such database; check REGULON_DB_URL";
            default -> "Cannot connect to PostgreSQL at " + where
                    + ". Is Docker running? Start the database with: docker compose up -d";
        };
    }
}
