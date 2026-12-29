package com.regulon.support;

import com.regulon.common.infrastructure.database.DatabaseConfig;
import com.regulon.common.infrastructure.database.PostgresConnectionFactory;
import com.regulon.common.infrastructure.database.Workspaces;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Test workspaces on a PostgreSQL server: each call gives a new, unused schema name, and every schema handed out is
 * dropped when the test run ends. The server is {@code REGULON_TEST_DB_URL} (with {@code REGULON_DB_USER} /
 * {@code REGULON_DB_PASSWORD}) or, by default, the local Docker server from {@code docker-compose.yml}.
 */
public final class TestDatabase {
    private static final Set<DatabaseConfig> CREATED = ConcurrentHashMap.newKeySet();

    static {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            for (var config : CREATED) {
                try { Workspaces.drop(config); } catch (RuntimeException ignored) { /* server may already be gone */ }
            }
        }));
    }

    private TestDatabase() { }

    /** A new workspace name on the test server; the schema is created by whoever opens it (Backend, demo, restore). */
    public static DatabaseConfig fresh() {
        var server = DatabaseConfig.defaultConfig();
        String url = System.getenv("REGULON_TEST_DB_URL");
        var config = new DatabaseConfig(url == null || url.isBlank() ? server.url() : url.strip(),
                server.user(), server.password(), Workspaces.newName("t"));
        CREATED.add(config);
        return config;
    }

    /** Another workspace on the same server as {@code config}, also dropped at the end of the run. */
    public static DatabaseConfig sibling(DatabaseConfig config) {
        var other = config.withSchema(Workspaces.newName("t"));
        CREATED.add(other);
        return other;
    }

    /** A plain auto-commit connection to the workspace, for tests that check database-level rules directly. */
    public static Connection connect(DatabaseConfig config) throws SQLException {
        return new PostgresConnectionFactory(config).open();
    }

    public static void drop(DatabaseConfig config) {
        Workspaces.drop(config);
        CREATED.remove(config);
    }
}
