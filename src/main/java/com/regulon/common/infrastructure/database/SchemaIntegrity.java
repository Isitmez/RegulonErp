package com.regulon.common.infrastructure.database;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.util.HashMap;
import java.util.Map;

/**
 * Compare the workspace's schema objects (columns, constraints, indexes, triggers and trigger functions) with a
 * canonical copy built from the trusted bundled SQL, so a hand-edited or partial schema is refused.
 */
final class SchemaIntegrity {
    private static Map<String,String> expected;
    private SchemaIntegrity() { }

    static void verify(Connection connection) throws SQLException {
        var actual=definitions(connection);
        for(var entry:expectedDefinitions(connection).entrySet()) {
            if(!entry.getValue().equals(actual.get(entry.getKey()))) {
                throw new SQLException("Required database schema object is missing or changed: "+entry.getKey());
            }
        }
    }

    /**
     * Built once per run from the bundled migrations only, in a throw-away schema inside a savepoint on the caller's
     * connection that is always rolled back: nothing is left on the server and the user's tables are never touched.
     */
    private static synchronized Map<String,String> expectedDefinitions(Connection connection) throws SQLException {
        if(expected!=null) return expected;
        boolean autoCommit=connection.getAutoCommit();
        if(autoCommit) connection.setAutoCommit(false);
        String searchPath;
        try(var statement=connection.createStatement();var rows=statement.executeQuery("SHOW search_path")) {
            rows.next(); searchPath=rows.getString(1);
        }
        Savepoint savepoint=connection.setSavepoint();
        try {
            String reference=Workspaces.newName("reference");
            try(var statement=connection.createStatement()) {
                statement.executeUpdate("CREATE SCHEMA "+reference);
                statement.executeUpdate("SET LOCAL search_path TO "+reference+", public");
                statement.executeUpdate(MigrationRunner.HISTORY_DDL);
            }
            for(var migration:MigrationRunner.bundledMigrations()) {
                for(String sql:migration.sql().split("(?m)^-- @statement\\h*\\r?$")) {
                    if(!sql.isBlank()) {
                        try(var statement=connection.createStatement()) { statement.executeUpdate(sql); }
                    }
                }
            }
            expected=Map.copyOf(definitions(connection));
            return expected;
        } finally {
            connection.rollback(savepoint);
            try(var statement=connection.prepareStatement("SELECT set_config('search_path', ?, true)")) {
                statement.setString(1,searchPath); statement.execute();
            }
            if(autoCommit) { connection.rollback(); connection.setAutoCommit(true); }
        }
    }

    /** Definitions keyed by kind and name, written without schema names so two workspaces compare equal. */
    private static Map<String,String> definitions(Connection connection) throws SQLException {
        var objects=new HashMap<String,String>();
        put(connection,objects,"""
                SELECT 'column:'||c.table_name||'.'||c.column_name,
                       c.data_type||'|'||coalesce(c.udt_name,'')||'|'||c.is_nullable||'|'||coalesce(c.column_default,'')||'|'||c.is_identity
                FROM information_schema.columns c WHERE c.table_schema=current_schema()""");
        put(connection,objects,"""
                SELECT 'constraint:'||t.relname||'.'||k.conname, pg_get_constraintdef(k.oid)
                FROM pg_constraint k JOIN pg_class t ON t.oid=k.conrelid
                WHERE t.relnamespace=current_schema()::regnamespace""");
        put(connection,objects,"""
                SELECT 'index:'||i.relname, pg_get_indexdef(i.oid)
                FROM pg_index x JOIN pg_class i ON i.oid=x.indexrelid
                WHERE i.relnamespace=current_schema()::regnamespace""");
        put(connection,objects,"""
                SELECT 'trigger:'||t.tgname, pg_get_triggerdef(t.oid)
                FROM pg_trigger t JOIN pg_class c ON c.oid=t.tgrelid
                WHERE c.relnamespace=current_schema()::regnamespace AND NOT t.tgisinternal""");
        put(connection,objects,"""
                SELECT 'function:'||p.proname, p.prosrc
                FROM pg_proc p WHERE p.pronamespace=current_schema()::regnamespace""");
        return objects;
    }

    private static void put(Connection connection,Map<String,String> objects,String sql) throws SQLException {
        String schema;
        try(var statement=connection.createStatement();var rows=statement.executeQuery("SELECT current_schema()")) {
            rows.next(); schema=rows.getString(1);
        }
        try(var statement=connection.createStatement();var rows=statement.executeQuery(sql)) {
            // Identity sequences and qualified names carry the schema; remove it so only the shape is compared.
            while(rows.next()) objects.put(rows.getString(1),rows.getString(2).replace(schema+".","").strip());
        }
    }
}
