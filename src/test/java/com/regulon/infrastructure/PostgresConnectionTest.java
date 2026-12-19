package com.regulon.infrastructure;

import com.regulon.Backend;
import com.regulon.common.infrastructure.database.DatabaseConfig;
import com.regulon.common.infrastructure.database.DatabaseException;
import com.regulon.common.infrastructure.database.Workspaces;
import com.regulon.support.TestDatabase;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Each workspace is a schema on the server; a stopped server gives an answer a person can act on. */
class PostgresConnectionTest {

    @Test
    void opensInItsOwnSchema() throws Exception {
        var config = TestDatabase.fresh();
        Workspaces.ensure(config);
        try (var c = TestDatabase.connect(config); var s = c.createStatement(); var r = s.executeQuery("SELECT current_schema()")) {
            r.next();
            assertEquals(config.schema(), r.getString(1));
        } finally {
            TestDatabase.drop(config);
        }
    }

    @Test
    void unreachableServerGivesClearMessage() {
        var stopped = new DatabaseConfig("jdbc:postgresql://127.0.0.1:1/regulon", "regulon", "regulon", "regulon");
        var failure = assertThrows(DatabaseException.class, () -> Backend.initialize(stopped));
        assertTrue(failure.getMessage().contains("Docker"), failure.getMessage());
    }

    @Test
    void schemaNamesAreValidated() {
        assertThrows(IllegalArgumentException.class, () -> DatabaseConfig.defaultConfig().withSchema("Bad-Name;"));
        assertThrows(IllegalArgumentException.class, () -> DatabaseConfig.defaultConfig().withSchema("public"));
        assertThrows(IllegalArgumentException.class, () -> new DatabaseConfig("jdbc:sqlite:x.db", "u", "p", "regulon"));
    }

    @Test
    void workspacesAreSeparate() {
        var first = TestDatabase.fresh();
        var second = TestDatabase.sibling(first);
        try {
            var a = Backend.initialize(first);
            a.auth().bootstrapAdmin("admin", "first workspace pass".toCharArray());
            var b = Backend.initialize(second);
            b.auth().bootstrapAdmin("admin", "second workspace pass".toCharArray());
            var session = a.auth().authenticate("admin", "first workspace pass".toCharArray());
            a.customers().create(session, "ONLY-A", "Only in A", null, null);
            var other = b.auth().authenticate("admin", "second workspace pass".toCharArray());
            assertTrue(b.customers().list(other).isEmpty(), "data never leaks between workspaces");
        } finally {
            TestDatabase.drop(first);
            TestDatabase.drop(second);
        }
    }
}
