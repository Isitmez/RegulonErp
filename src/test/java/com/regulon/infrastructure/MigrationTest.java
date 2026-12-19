package com.regulon.infrastructure;

import com.regulon.common.domain.ErrorCode;
import com.regulon.support.BackendTest;
import com.regulon.support.TestDatabase;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

/** The PostgreSQL schema keeps every rule the SQLite schema had. */
class MigrationTest extends BackendTest {

    @Test
    void freshSchemaMigratesToLatest() throws Exception {
        try (var c = TestDatabase.connect(config); var s = c.createStatement();
             var r = s.executeQuery("SELECT count(*), max(version) FROM schema_history")) {
            r.next();
            assertEquals(24, r.getInt(1));
            assertEquals(24, r.getInt(2));
        }
    }

    @Test
    void caseInsensitiveCodesStayUnique() {
        backend.customers().create(admin, "ATLAS", "Atlas Tekstil", null, null);
        fails(ErrorCode.DUPLICATE_OPERATION, () -> backend.customers().create(admin, "atlas", "Another Atlas", null, null));
    }

    @Test
    void everySqliteTriggerHasAPostgresTwin() throws Exception {
        var expected = new ArrayList<String>();
        try (InputStream in = getClass().getResourceAsStream("/expected-trigger-messages.txt")) {
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\R")) if (!line.isBlank()) expected.add(line);
        }
        assertEquals(65, expected.size());
        var missing = new ArrayList<String>();
        try (var c = TestDatabase.connect(config);
             var st = c.prepareStatement("SELECT count(*) FROM pg_proc WHERE pronamespace = current_schema()::regnamespace AND prosrc LIKE ?")) {
            for (String message : expected) {
                st.setString(1, "%MESSAGE = '" + message.replace("%", "\\%").replace("_", "\\_") + "'%");
                try (var r = st.executeQuery()) { r.next(); if (r.getInt(1) == 0) missing.add(message); }
            }
        }
        assertEquals(java.util.List.of(), missing, "every business rule kept its exact message");
    }
}
