package com.regulon.infrastructure;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.DatabaseConfig;
import com.regulon.common.infrastructure.database.DatabaseException;
import com.regulon.common.infrastructure.database.PostgresConnectionFactory;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.common.infrastructure.database.Workspaces;
import com.regulon.support.TestDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Connections are reused without carrying anything over, and neither a dead laptop nor a dead server blocks anyone. */
class ConnectionPoolTest {
    private static final String LOCK = "SELECT pg_advisory_xact_lock(hashtext(current_schema()))";
    private static final String BACKEND = "SELECT pg_backend_pid()";
    private DatabaseConfig config;

    @BeforeEach
    void create() {
        config = TestDatabase.fresh();
        Workspaces.ensure(config);
    }

    @AfterEach
    void drop() { TestDatabase.drop(config); }

    private static String value(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement(); var rows = statement.executeQuery(sql)) {
            rows.next();
            return rows.getString(1);
        }
    }

    private String value(String sql) throws SQLException {
        try (var connection = TestDatabase.connect(config)) { return value(connection, sql); }
    }

    /** The same workspace as another laptop sees it: its own pool, here with its own session limits. */
    private DatabaseConfig laptop(String limits) {
        return new DatabaseConfig(config.url() + (config.url().contains("?") ? "&" : "?") + "options=" + limits.replace(" ", "%20"),
                config.user(), config.password(), config.schema());
    }

    private static TransactionManager transactions(DatabaseConfig config) {
        return new TransactionManager(new PostgresConnectionFactory(config));
    }

    @Test
    void aReusedConnectionCarriesNothingOver() throws Exception {
        String backend;
        try (var first = TestDatabase.connect(config); var statement = first.createStatement()) {
            backend = value(first, BACKEND);
            first.setAutoCommit(false);
            first.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            statement.executeUpdate("CREATE TABLE unfinished (id BIGINT)");
            statement.execute("SET LOCAL search_path TO public");
        }
        try (var second = TestDatabase.connect(config)) {
            assertEquals(backend, value(second, BACKEND), "the connection is reused");
            assertTrue(second.getAutoCommit());
            assertEquals("read committed", value(second, "SHOW transaction_isolation"));
            assertEquals(config.schema(), value(second, "SELECT current_schema()"));
            assertNull(value(second, "SELECT to_regclass('unfinished')"), "uncommitted work is rolled back");
        }
    }

    @Test
    void aDroppedWorkspaceCanBeOpenedAgain() throws Exception {
        String backend = value(BACKEND);
        Workspaces.drop(config);
        Workspaces.ensure(config);
        assertEquals(config.schema(), value("SELECT current_schema()"));
        assertNotEquals(backend, value(BACKEND), "the old connections are gone");
    }

    @Test
    void recoversWhenTheServerEndedThePooledConnection() throws Exception {
        String backend = value(BACKEND);
        try (var other = DriverManager.getConnection(config.url(), config.user(), config.password())) {
            value(other, "SELECT pg_terminate_backend(" + backend + ", 5000)"); // returns when it is gone
        }
        assertNotEquals(backend, value(BACKEND));
    }

    @Test
    void aHeldLockGivesAClearErrorInsteadOfWaitingForever() throws Exception {
        assertEquals("10s", value("SHOW lock_timeout"));
        var impatient = laptop("-c lock_timeout=200ms");
        try (var holder = TestDatabase.connect(config)) {
            holder.setAutoCommit(false);
            value(holder, LOCK);
            var refused = assertThrows(RegulonException.class, () -> transactions(impatient).inTransaction(c -> null));
            assertEquals(ErrorCode.BUSINESS_RULE, refused.code(), "a code whose message the desktop shows");
            assertTrue(refused.getMessage().startsWith("Another Regulon window or computer is saving"), refused.getMessage());
            holder.rollback();
            assertEquals("ok", transactions(impatient).inTransaction(c -> "ok"));
        } finally {
            Workspaces.drop(impatient);
        }
    }

    @Test
    void theServerReleasesTheLockOfALaptopThatStopsAnswering() throws Exception {
        assertEquals("1min", value("SHOW idle_in_transaction_session_timeout"));
        var hung = laptop("-c idle_in_transaction_session_timeout=300ms");
        try {
            assertThrows(DatabaseException.class, () -> transactions(hung).inTransaction(stalled -> {
                assertEquals("ok", transactions(config).inTransaction(c -> "ok"), "waits only until the server gives up on the other");
                return value(stalled, BACKEND);
            }));
            assertEquals("ok", transactions(hung).inTransaction(c -> "ok"), "the laptop works again once it is back");
        } finally {
            Workspaces.drop(hung);
        }
    }

    @Test
    void aBusyPoolIsNotMistakenForAStoppedServer() throws Exception {
        var held = new ArrayList<Connection>();
        try {
            for (int i = 0; i < 5; i++) held.add(TestDatabase.connect(config));
            var busy = assertThrows(RegulonException.class, () -> transactions(config).inTransaction(c -> null));
            assertEquals(ErrorCode.BUSINESS_RULE, busy.code(), busy.getMessage());
        } finally {
            for (var connection : held) connection.close();
        }
    }

    /** As in {@link PostgresConnectionTest}, but for a server that fails after the workspace was opened. */
    @Test
    void connectionFailuresKeepTheirMessages() throws Exception {
        try (var silent = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) { // accepts, never answers
            String password = config.password(), missing = config.url().replaceFirst("/[^/]*$", "/no_such_database");
            var expected = Map.of(
                    new DatabaseConfig("jdbc:postgresql://127.0.0.1:1/regulon", "regulon", "regulon", "regulon"), "Docker",
                    new DatabaseConfig("jdbc:postgresql://127.0.0.1:" + silent.getLocalPort() + "/regulon", "regulon", "regulon", "regulon"), "Docker",
                    new DatabaseConfig(config.url(), config.user(), password + "x", config.schema()), "refused the user name or password",
                    new DatabaseConfig(missing, config.user(), password, config.schema()), "no such database");
            assertTimeout(Duration.ofSeconds(9), () -> expected.entrySet().parallelStream().forEach(entry -> {
                var failure = assertThrows(DatabaseException.class, () -> transactions(entry.getKey()).inTransaction(c -> null));
                assertTrue(failure.getMessage().contains(entry.getValue()), failure.getMessage());
            }));
        }
    }
}
