package com.regulon.common.infrastructure.database;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * A workspace's rows as one stream, written and read by Regulon itself (no pg_dump needed). Encryption is applied
 * around this stream by {@code BackupEncryption}.
 *
 * <p>Format (big-endian, {@link DataOutputStream}): magic {@code REGULON-PGDATA}, format version, schema version;
 * then per table: table name, column names, rows (each value tagged null / integer / text), end marker. Tables are
 * written parents first so a restore can insert them in order with foreign keys enforced.
 */
public final class LogicalBackup {
    private static final byte[] MAGIC = "REGULON-PGDATA".getBytes(StandardCharsets.US_ASCII);
    private static final int FORMAT = 1;
    private static final byte TABLE = 1, END = 0, ROW = 1, ROWS_END = 0, NULL = 0, INTEGER = 1, TEXT = 2;
    private static final String HISTORY = "schema_history";

    private LogicalBackup() { }

    /**
     * Writes every table of the connection's workspace. The caller provides a connection in a read-only
     * REPEATABLE READ transaction, so all tables come from one consistent moment.
     */
    public static void write(Connection source, OutputStream target) throws SQLException, IOException {
        requireRegulonWorkspace(source);
        MigrationRunner.verifyCurrentSchema(source);
        var out = new DataOutputStream(target);
        out.write(MAGIC);
        out.writeInt(FORMAT);
        out.writeInt(MigrationRunner.bundledMigrations().size());
        for (String table : tablesParentsFirst(source)) {
            var columns = columns(source, table);
            out.writeByte(TABLE);
            writeText(out, table);
            out.writeInt(columns.size());
            for (String column : columns) writeText(out, column);
            String list = String.join(", ", columns.stream().map(LogicalBackup::quote).toList());
            try (var statement = source.createStatement();
                 var rows = statement.executeQuery("SELECT " + list + " FROM " + quote(table) + " ORDER BY 1")) {
                while (rows.next()) {
                    out.writeByte(ROW);
                    for (int i = 1; i <= columns.size(); i++) writeValue(out, rows.getObject(i), table);
                }
            }
            out.writeByte(ROWS_END);
        }
        out.writeByte(END);
        out.flush();
    }

    /**
     * Replaces the rows of a freshly migrated workspace with the backup's rows, in one transaction owned by the
     * caller. Business-rule triggers are paused while historical rows are loaded (they already passed those rules
     * when first written); foreign keys, checks and unique constraints stay enforced.
     */
    public static void read(InputStream source, Connection target) throws SQLException, IOException {
        var in = new DataInputStream(source);
        byte[] magic = in.readNBytes(MAGIC.length);
        if (!Arrays.equals(magic, MAGIC)) throw notABackup();
        if (in.readInt() != FORMAT) throw notABackup();
        int schemaVersion = in.readInt();
        int current = MigrationRunner.bundledMigrations().size();
        if (schemaVersion < current) {
            throw new RegulonException(ErrorCode.BUSINESS_RULE, "This backup was made by an older version of Regulon. "
                    + "Restore it with that version, or upgrade it there first and take a new backup");
        }
        if (schemaVersion > current) {
            throw new RegulonException(ErrorCode.BUSINESS_RULE,
                    "This backup was made by a newer version of Regulon and cannot be restored by this one");
        }
        var order = tablesParentsFirst(target);
        var known = new HashSet<>(order);
        for (String table : order) if (!table.equals(HISTORY)) execute(target, "ALTER TABLE " + quote(table) + " DISABLE TRIGGER USER");
        var reversed = new ArrayList<>(order);
        java.util.Collections.reverse(reversed);
        for (String table : reversed) if (!table.equals(HISTORY)) execute(target, "DELETE FROM " + quote(table));
        try {
            while (in.readByte() == TABLE) {
                String table = readText(in);
                int count = in.readInt();
                var columns = new ArrayList<String>(count);
                for (int i = 0; i < count; i++) columns.add(readText(in));
                if (!known.contains(table) || !columns.equals(columns(target, table))) throw notABackup();
                if (table.equals(HISTORY)) requireSameHistory(in, target, count);
                else load(in, target, table, columns);
            }
        } catch (EOFException truncated) {
            throw notABackup();
        }
        for (String table : order) if (!table.equals(HISTORY)) execute(target, "ALTER TABLE " + quote(table) + " ENABLE TRIGGER USER");
        advanceIdentities(target);
    }

    private static void load(DataInputStream in, Connection target, String table, List<String> columns)
            throws SQLException, IOException {
        String list = String.join(", ", columns.stream().map(LogicalBackup::quote).toList());
        String marks = String.join(", ", columns.stream().map(c -> "?").toList());
        try (var insert = target.prepareStatement("INSERT INTO " + quote(table) + " (" + list + ") VALUES (" + marks + ")")) {
            int pending = 0;
            while (in.readByte() == ROW) {
                for (int i = 1; i <= columns.size(); i++) {
                    Object value = readValue(in);
                    if (value == null) insert.setNull(i, java.sql.Types.NULL);
                    else if (value instanceof Long number) insert.setLong(i, number);
                    else insert.setString(i, (String) value);
                }
                insert.addBatch();
                if (++pending == 500) { insert.executeBatch(); pending = 0; }
            }
            if (pending > 0) insert.executeBatch();
        }
    }

    /** The restored workspace was migrated by this version; its history must equal the backup's, step for step. */
    private static void requireSameHistory(DataInputStream in, Connection target, int columnCount) throws SQLException, IOException {
        var backup = new TreeMap<Long, String>();
        while (in.readByte() == ROW) {
            var values = new ArrayList<Object>();
            for (int i = 0; i < columnCount; i++) values.add(readValue(in));
            backup.put((Long) values.get(0), values.get(1) + "|" + values.get(2));
        }
        var restored = new TreeMap<Long, String>();
        try (var statement = target.createStatement();
             var rows = statement.executeQuery("SELECT version, description, checksum FROM schema_history")) {
            while (rows.next()) restored.put(rows.getLong(1), rows.getString(2) + "|" + rows.getString(3));
        }
        if (!backup.equals(restored)) {
            throw new RegulonException(ErrorCode.BUSINESS_RULE,
                    "This backup was made by a different version of Regulon and cannot be restored by this one");
        }
    }

    /** After explicit ids were loaded, new rows must continue after the largest restored id. */
    private static void advanceIdentities(Connection target) throws SQLException {
        var identities = new ArrayList<String[]>();
        try (var statement = target.createStatement(); var rows = statement.executeQuery("""
                SELECT table_name, column_name FROM information_schema.columns
                WHERE table_schema = current_schema() AND is_identity = 'YES'""")) {
            while (rows.next()) identities.add(new String[]{rows.getString(1), rows.getString(2)});
        }
        for (String[] identity : identities) {
            String table = quote(identity[0]), column = quote(identity[1]);
            execute(target, "SELECT setval(pg_get_serial_sequence('" + table + "', '" + identity[1] + "'), "
                    + "COALESCE((SELECT max(" + column + ") FROM " + table + "), 1), "
                    + "(SELECT max(" + column + ") IS NOT NULL FROM " + table + "))");
        }
    }

    /** Tables of the current schema ordered so every table comes after the tables its foreign keys point to. */
    static List<String> tablesParentsFirst(Connection connection) throws SQLException {
        var parents = new TreeMap<String, Set<String>>();
        try (var statement = connection.createStatement(); var rows = statement.executeQuery("""
                SELECT c.relname FROM pg_class c
                WHERE c.relnamespace = current_schema()::regnamespace AND c.relkind = 'r'""")) {
            while (rows.next()) parents.put(rows.getString(1), new TreeSet<>());
        }
        try (var statement = connection.createStatement(); var rows = statement.executeQuery("""
                SELECT c.relname, p.relname FROM pg_constraint k
                JOIN pg_class c ON c.oid = k.conrelid JOIN pg_class p ON p.oid = k.confrelid
                WHERE k.contype = 'f' AND c.relnamespace = current_schema()::regnamespace""")) {
            while (rows.next()) {
                if (!rows.getString(1).equals(rows.getString(2))) parents.get(rows.getString(1)).add(rows.getString(2));
            }
        }
        var ordered = new ArrayList<String>();
        var remaining = new LinkedHashMap<String, Set<String>>();
        parents.forEach((table, set) -> remaining.put(table, new HashSet<>(set)));
        var ready = new ArrayDeque<String>();
        remaining.forEach((table, set) -> { if (set.isEmpty()) ready.add(table); });
        var children = new HashMap<String, List<String>>();
        parents.forEach((table, set) -> set.forEach(parent -> children.computeIfAbsent(parent, k -> new ArrayList<>()).add(table)));
        while (!ready.isEmpty()) {
            String table = ready.poll();
            ordered.add(table);
            for (String child : children.getOrDefault(table, List.of())) {
                var waiting = remaining.get(child);
                if (waiting.remove(table) && waiting.isEmpty()) ready.add(child);
            }
        }
        if (ordered.size() != parents.size()) throw new SQLException("Foreign keys form a cycle; cannot order tables for backup");
        return ordered;
    }

    private static List<String> columns(Connection connection, String table) throws SQLException {
        var columns = new ArrayList<String>();
        try (var statement = connection.prepareStatement("""
                SELECT column_name FROM information_schema.columns
                WHERE table_schema = current_schema() AND table_name = ? ORDER BY ordinal_position""")) {
            statement.setString(1, table);
            try (var rows = statement.executeQuery()) { while (rows.next()) columns.add(rows.getString(1)); }
        }
        return columns;
    }

    private static void requireRegulonWorkspace(Connection connection) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT value FROM application_metadata WHERE key='application'");
             var rows = statement.executeQuery()) {
            if (!rows.next() || !"REGULON".equals(rows.getString(1))) throw new SQLException("Not a REGULON database");
        }
    }

    private static void writeValue(DataOutputStream out, Object value, String table) throws IOException {
        switch (value) {
            case null -> out.writeByte(NULL);
            case Long number -> { out.writeByte(INTEGER); out.writeLong(number); }
            case Integer number -> { out.writeByte(INTEGER); out.writeLong(number); }
            case String text -> { out.writeByte(TEXT); writeText(out, text); }
            default -> {
                if (value.getClass().getName().equals("org.postgresql.util.PGobject")) { // citext
                    out.writeByte(TEXT); writeText(out, value.toString());
                } else {
                    throw new IOException("Unsupported column value type " + value.getClass().getName() + " in " + table);
                }
            }
        }
    }

    private static Object readValue(DataInputStream in) throws IOException {
        return switch (in.readByte()) {
            case NULL -> null;
            case INTEGER -> in.readLong();
            case TEXT -> readText(in);
            default -> throw notABackup();
        };
    }

    private static void writeText(DataOutputStream out, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private static String readText(DataInputStream in) throws IOException {
        int length = in.readInt();
        if (length < 0 || length > 64 * 1024 * 1024) throw notABackup();
        return new String(in.readNBytes(length), StandardCharsets.UTF_8);
    }

    private static void execute(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement()) { statement.execute(sql); }
    }

    private static String quote(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }

    private static RegulonException notABackup() {
        return new RegulonException(ErrorCode.INVALID_INPUT, "The file is not a Regulon backup or it is damaged");
    }
}
