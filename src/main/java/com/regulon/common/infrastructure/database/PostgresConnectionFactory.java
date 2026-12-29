package com.regulon.common.infrastructure.database;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Opens connections to one workspace: every connection's {@code search_path} is the workspace schema (then
 * {@code public}, where the shared {@code citext} extension lives). Each caller owns and must close its connection.
 *
 * <p>Closing hands the connection back to the workspace's pool, which rolls back unfinished work and restores
 * auto-commit and isolation. A pool needs no closing: unused, it drops its connections, and its threads are daemons.
 */
public final class PostgresConnectionFactory implements ConnectionFactory {
    /** SQLSTATE lock_not_available: waiting for another transaction took longer than {@code lock_timeout}. */
    static final String LOCK_TIMEOUT = "55P03";
    private static final int POOL_SIZE = 5;
    private static final Map<DatabaseConfig, HikariDataSource> POOLS = new ConcurrentHashMap<>();
    /**
     * The server ends a wait for another laptop's lock after 10 s, and after about a minute ends the transaction (and
     * so the lock) of a laptop that hung or lost the network. Only idle time counts, so long transactions are safe.
     * An {@code options} parameter in the JDBC URL replaces all of these.
     */
    private static final String SESSION_LIMITS = "-c lock_timeout=10s -c idle_in_transaction_session_timeout=60s"
            + " -c tcp_keepalives_idle=30 -c tcp_keepalives_interval=10 -c tcp_keepalives_count=3 -c tcp_user_timeout=60s";
    static {
        // By default Hikari skips the liveness check for half a second after use, so a stopped server would fail inside the
        // transaction with a raw I/O error. The check costs one round trip.
        System.setProperty("com.zaxxer.hikari.aliveBypassWindowMs", "-1");
    }

    private final DatabaseConfig config;

    public PostgresConnectionFactory(DatabaseConfig config) {
        this.config = Objects.requireNonNull(config);
    }

    public DatabaseConfig config() {
        return config;
    }

    @Override
    public Connection open() throws SQLException {
        var pool = POOLS.computeIfAbsent(config, PostgresConnectionFactory::pool);
        try {
            return pool.getConnection();
        } catch (SQLTransientConnectionException timeout) { // The pool kept trying; its cause is the last refusal.
            if (timeout.getCause() instanceof SQLException refusal) throw explained(config, refusal);
            if (pool.getHikariPoolMXBean().getActiveConnections() == POOL_SIZE) {
                throw new SQLException("All connections of this window are busy", LOCK_TIMEOUT, timeout);
            }
            throw explained(config, new SQLException("No answer from the server", "08001", timeout));
        }
    }

    /** A connection that sees only {@code public}; used to create and drop workspace schemas. */
    static Connection openServer(DatabaseConfig config) throws SQLException {
        try {
            return DriverManager.getConnection(config.url(), properties(config, "public"));
        } catch (SQLException failure) {
            throw explained(config, failure);
        }
    }

    /** Ends every connection to a workspace that is going away; a later {@link #open()} starts a new pool. */
    static void closePool(DatabaseConfig config) {
        var pool = POOLS.remove(config);
        if (pool != null) pool.close();
    }

    private static HikariDataSource pool(DatabaseConfig config) {
        var settings = new HikariConfig();
        settings.setJdbcUrl(config.url());
        settings.setDataSourceProperties(properties(config, config.schema() + ",public"));
        settings.setMaximumPoolSize(POOL_SIZE);
        settings.setMinimumIdle(0);
        settings.setIdleTimeout(30_000);
        settings.setConnectionTimeout(5_000);
        settings.setValidationTimeout(1_000); // Leaves time to reconnect when the pooled connection turns out dead.
        settings.setInitializationFailTimeout(-1); // No extra trial connection when the pool is created.
        return new HikariDataSource(settings);
    }

    private static Properties properties(DatabaseConfig config, String searchPath) {
        var properties = new Properties();
        properties.setProperty("user", config.user());
        properties.setProperty("password", config.password());
        properties.setProperty("currentSchema", searchPath);
        // Parameters are sent untyped so the server infers them from the column (CITEXT, BIGINT, TEXT dates).
        properties.setProperty("stringtype", "unspecified");
        properties.setProperty("ApplicationName", "Regulon");
        properties.setProperty("options", SESSION_LIMITS);
        properties.setProperty("connectTimeout", "5");
        properties.setProperty("loginTimeout", "5"); // Also covers a server that accepts the connection but never answers.
        properties.setProperty("socketTimeout", "60"); // A broken link; longer than the lock wait and any one statement.
        return properties;
    }

    /** Failures a person can act on get a message saying how; others stay as they are. */
    private static SQLException explained(DatabaseConfig config, SQLException failure) {
        String state = failure.getSQLState();
        if (state != null && (state.startsWith("08") || state.equals("28P01") || state.equals("3D000"))) {
            return new SQLException(unreachable(config, failure), state, failure);
        }
        return failure;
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
