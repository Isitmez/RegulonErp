package com.regulon.common.infrastructure.database;

import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Where a Regulon workspace lives: a PostgreSQL server (JDBC URL and credentials) and the schema that holds the
 * workspace's tables. Several workspaces (the main one, demos, restored backups, tests) share one server, each in its
 * own schema.
 *
 * <p>Connection settings come from {@code REGULON_DB_URL}, {@code REGULON_DB_USER} and {@code REGULON_DB_PASSWORD};
 * without them the local Docker server from {@code docker-compose.yml} is used.
 */
public record DatabaseConfig(String url, String user, String password, String schema) {
    public static final String DEFAULT_URL = "jdbc:postgresql://localhost:5433/regulon";
    public static final String DEFAULT_USER = "regulon";
    public static final String DEFAULT_PASSWORD = "regulon";
    public static final String DEFAULT_SCHEMA = "regulon";
    private static final Pattern SCHEMA = Pattern.compile("[a-z][a-z0-9_]{0,62}");

    public DatabaseConfig {
        Objects.requireNonNull(url, "Database URL is required");
        Objects.requireNonNull(user, "Database user is required");
        Objects.requireNonNull(password, "Database password is required");
        Objects.requireNonNull(schema, "Workspace schema is required");
        if (!url.startsWith("jdbc:postgresql:")) {
            throw new IllegalArgumentException("Database URL must be a PostgreSQL JDBC URL (jdbc:postgresql://host:port/database)");
        }
        if (!SCHEMA.matcher(schema).matches() || schema.equals("public") || schema.startsWith("pg_")
                || schema.equals("information_schema")) {
            throw new IllegalArgumentException(
                    "Workspace name must start with a lowercase letter and use only lowercase letters, digits and _ (max 63)");
        }
    }

    public static DatabaseConfig defaultConfig() {
        return fromEnvironment(System.getenv(), DEFAULT_SCHEMA);
    }

    /** The configured server with the given workspace schema. */
    public static DatabaseConfig forSchema(String schema) {
        return fromEnvironment(System.getenv(), schema);
    }

    static DatabaseConfig fromEnvironment(Map<String, String> environment, String schema) {
        return new DatabaseConfig(
                value(environment, "REGULON_DB_URL", DEFAULT_URL),
                value(environment, "REGULON_DB_USER", DEFAULT_USER),
                value(environment, "REGULON_DB_PASSWORD", DEFAULT_PASSWORD),
                schema);
    }

    /** Another workspace on the same server. */
    public DatabaseConfig withSchema(String otherSchema) {
        return new DatabaseConfig(url, user, password, otherSchema);
    }

    /** Human-readable location without credentials, e.g. {@code regulon @ localhost:5432/regulon}. */
    public String describe() {
        return schema + " @ " + url.replaceFirst("^jdbc:postgresql://", "").replaceFirst("\\?.*$", "");
    }

    @Override
    public String toString() {
        return "DatabaseConfig[" + describe() + ", user=" + user + "]";
    }

    private static String value(Map<String, String> environment, String key, String fallback) {
        String value = environment.get(key);
        return value == null || value.isBlank() ? fallback : value.strip();
    }
}
