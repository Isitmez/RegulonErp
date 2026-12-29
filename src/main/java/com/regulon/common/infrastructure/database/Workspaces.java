package com.regulon.common.infrastructure.database;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;

import java.security.SecureRandom;
import java.sql.SQLException;
import java.util.HexFormat;

/** Creates, checks and removes workspace schemas on the PostgreSQL server. */
public final class Workspaces {
    private static final SecureRandom RANDOM = new SecureRandom();

    private Workspaces() { }

    /** A fresh, unused-looking name such as {@code demo_3f9a0c1b2d4e}. */
    public static String newName(String prefix) {
        byte[] bytes = new byte[6];
        RANDOM.nextBytes(bytes);
        return prefix + "_" + HexFormat.of().formatHex(bytes);
    }

    public static boolean exists(DatabaseConfig config) {
        try (var connection = PostgresConnectionFactory.openServer(config)) {
            return Sql.exists(connection, "SELECT 1 FROM pg_namespace WHERE nspname = ?", config.schema());
        } catch (SQLException failure) {
            throw failure(failure);
        }
    }

    /** Creates the workspace schema when it is missing; the main workspace starts this way on first launch. */
    public static void ensure(DatabaseConfig config) {
        run(config, "CREATE SCHEMA IF NOT EXISTS " + config.schema());
    }

    /** Creates a schema that must not exist yet (demos, restores): never reuses someone else's data. */
    public static void createNew(DatabaseConfig config) {
        try (var connection = PostgresConnectionFactory.openServer(config); var statement = connection.createStatement()) {
            prepareServer(connection);
            statement.executeUpdate("CREATE SCHEMA " + config.schema());
        } catch (SQLException failure) {
            if ("42P06".equals(failure.getSQLState())) {
                throw new RegulonException(ErrorCode.INVALID_INPUT, "A workspace named " + config.schema() + " already exists");
            }
            throw failure(failure);
        }
    }

    /** Removes the workspace and everything in it. */
    public static void drop(DatabaseConfig config) {
        PostgresConnectionFactory.closePool(config);
        try (var connection = PostgresConnectionFactory.openServer(config); var statement = connection.createStatement()) {
            statement.executeUpdate("DROP SCHEMA IF EXISTS " + config.schema() + " CASCADE");
        } catch (SQLException failure) {
            throw failure(failure);
        }
    }

    private static void run(DatabaseConfig config, String ddl) {
        try (var connection = PostgresConnectionFactory.openServer(config); var statement = connection.createStatement()) {
            prepareServer(connection);
            statement.executeUpdate(ddl);
        } catch (SQLException failure) {
            throw failure(failure);
        }
    }

    /** Case-insensitive codes (formerly SQLite NOCASE) use the citext type, installed once per database. */
    private static void prepareServer(java.sql.Connection connection) throws SQLException {
        if (!Sql.exists(connection, "SELECT 1 FROM pg_extension WHERE extname = 'citext'")) {
            try (var statement = connection.createStatement()) {
                statement.executeUpdate("CREATE EXTENSION IF NOT EXISTS citext WITH SCHEMA public");
            } catch (SQLException raced) {
                // Two server processes can both pass PostgreSQL's IF NOT EXISTS check.
                if (!"23505".equals(raced.getSQLState())
                        || !Sql.exists(connection, "SELECT 1 FROM pg_extension WHERE extname = 'citext'")) {
                    throw raced;
                }
            }
        }
    }

    private static DatabaseException failure(SQLException failure) {
        return new DatabaseException(failure.getMessage(), failure);
    }
}
