package com.regulon.common.infrastructure.database;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;

/** Compare required schema objects with a canonical database built from trusted bundled SQL. */
final class SchemaIntegrity {
    private record Definition(String type,String sql) { }
    private static Map<String,Definition> expected;
    private SchemaIntegrity() { }

    static void verify(Connection connection) throws SQLException {
        var actual=definitions(connection);
        for(var entry:expectedDefinitions().entrySet()) {
            if(!entry.getValue().equals(actual.get(entry.getKey()))) {
                throw new SQLException("Required database schema object is missing or changed: "+entry.getKey());
            }
        }
    }

    private static synchronized Map<String,Definition> expectedDefinitions() throws SQLException {
        if(expected==null) {
            // A private in-memory connection cannot read or modify a user's database.
            try(var reference=DriverManager.getConnection("jdbc:sqlite::memory:")) {
                try(var statement=reference.createStatement()) { statement.executeUpdate(MigrationRunner.HISTORY_DDL); }
                for(var migration:MigrationRunner.bundledMigrations()) {
                    for(String sql:migration.sql().split("(?m)^-- @statement\\h*\\r?$")) {
                        if(!sql.isBlank()) {
                            try(var statement=reference.createStatement()) { statement.executeUpdate(sql); }
                        }
                    }
                }
                expected=Map.copyOf(definitions(reference));
            }
        }
        return expected;
    }

    private static Map<String,Definition> definitions(Connection connection) throws SQLException {
        var objects=new HashMap<String,Definition>();
        try(var statement=connection.prepareStatement(
                "SELECT name,type,sql FROM sqlite_schema WHERE sql IS NOT NULL AND name NOT LIKE 'sqlite_%'");
            var rows=statement.executeQuery()) {
            // SQLite permits a trigger to share a table's name; object identity includes its type.
            while(rows.next()) objects.put(rows.getString(2)+":"+rows.getString(1),
                    new Definition(rows.getString(2),rows.getString(3).strip()));
        }
        return objects;
    }
}
