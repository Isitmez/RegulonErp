package com.regulon.common.infrastructure.database;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Minimal JDBC helper used by every repository: one call per statement instead of hand-written
 * prepare/bind/execute/close blocks. Always runs on the caller's transaction connection.
 *
 * <p>Parameters bind positionally: {@code Long}/{@code Integer} as integers, {@code String} as text,
 * {@code LocalDate} as ISO text, enums by {@code name()}, {@code Boolean} as 1/0 and {@code null} as SQL NULL.
 * Unique/primary-key violations from writes surface as {@link ErrorCode#DUPLICATE_OPERATION}.
 */
public final class Sql {
    private Sql() { }

    /** Maps the current row of a result set. */
    @FunctionalInterface
    public interface Mapper<T> { T map(ResultSet row) throws SQLException; }

    /** All rows, as an immutable list. */
    public static <T> List<T> list(Connection c, String sql, Mapper<T> mapper, Object... params) throws SQLException {
        try (var statement = prepare(c, sql, params); var rows = statement.executeQuery()) {
            var values = new ArrayList<T>();
            var row = integerBooleans(rows);
            while (rows.next()) values.add(mapper.map(row));
            return List.copyOf(values);
        }
    }

    /** The first row, if any. */
    public static <T> Optional<T> one(Connection c, String sql, Mapper<T> mapper, Object... params) throws SQLException {
        try (var statement = prepare(c, sql, params); var rows = statement.executeQuery()) {
            return rows.next() ? Optional.of(mapper.map(integerBooleans(rows))) : Optional.empty();
        }
    }

    /** First column of the first row as a long (SQL NULL reads as 0); for counts and sums. */
    public static long number(Connection c, String sql, Object... params) throws SQLException {
        return one(c, sql, row -> row.getLong(1), params).orElse(0L);
    }

    /** Whether the query returns at least one row. */
    public static boolean exists(Connection c, String sql, Object... params) throws SQLException {
        return one(c, sql, row -> Boolean.TRUE, params).isPresent();
    }

    /** INSERT/UPDATE/DELETE; returns the affected row count. */
    public static int update(Connection c, String sql, Object... params) throws SQLException {
        try (var statement = prepare(c, sql, params)) {
            return statement.executeUpdate();
        } catch (SQLException failure) { throw translate(failure); }
    }

    /** INSERT into a table whose key column is {@code id}; returns the generated id. */
    public static long insert(Connection c, String sql, Object... params) throws SQLException {
        try (var statement = prepare(c, sql.strip().replaceFirst(";$", "") + " RETURNING id", params);
             var rows = statement.executeQuery()) {
            rows.next();
            return rows.getLong(1);
        } catch (SQLException failure) { throw translate(failure); }
    }

    /** Nullable integer column. */
    public static Long nullableLong(ResultSet row, String column) throws SQLException {
        long value = row.getLong(column);
        return row.wasNull() ? null : value;
    }

    /** Converts uniqueness violations (SQLSTATE 23505) into a caller-facing duplicate error; other failures pass through. */
    public static SQLException translate(SQLException failure) {
        if ("23505".equals(failure.getSQLState())) {
            throw new RegulonException(ErrorCode.DUPLICATE_OPERATION, "A record with this identity already exists", failure);
        }
        return failure;
    }

    /**
     * Mappers were written for SQLite, where a comparison or EXISTS in the select list is the integer 1 or 0. PostgreSQL
     * returns a boolean; this view reads such a column as 1/0 through {@code getInt}/{@code getLong}, as before.
     */
    private static ResultSet integerBooleans(ResultSet rows) {
        return (ResultSet) java.lang.reflect.Proxy.newProxyInstance(ResultSet.class.getClassLoader(), new Class<?>[]{ResultSet.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ((name.equals("getInt") || name.equals("getLong")) && args != null && args.length == 1) {
                        int index = args[0] instanceof Integer i ? i : rows.findColumn((String) args[0]);
                        int type = rows.getMetaData().getColumnType(index);
                        if (type == Types.BIT || type == Types.BOOLEAN) {
                            long value = rows.getBoolean(index) ? 1 : 0;
                            return name.equals("getInt") ? (Object) (int) value : (Object) value;
                        }
                    }
                    try {
                        return method.invoke(rows, args);
                    } catch (java.lang.reflect.InvocationTargetException failure) {
                        throw failure.getCause();
                    }
                });
    }

    /** {@code ? IS NULL} gives the server no type for an untyped parameter; text accepts every bound value. */
    private static final java.util.regex.Pattern NULL_TEST = java.util.regex.Pattern.compile("\\?(\\s+IS\\s+(?:NOT\\s+)?NULL)");

    private static PreparedStatement prepare(Connection c, String sql, Object... params) throws SQLException {
        var statement = c.prepareStatement(NULL_TEST.matcher(sql).replaceAll("CAST(? AS text)$1"));
        try {
            for (int i = 0; i < params.length; i++) bind(statement, i + 1, params[i]);
            return statement;
        } catch (SQLException | RuntimeException failure) {
            statement.close();
            throw failure;
        }
    }

    private static void bind(PreparedStatement statement, int index, Object value) throws SQLException {
        switch (value) {
            case null -> statement.setNull(index, Types.NULL);
            case Long v -> statement.setLong(index, v);
            case Integer v -> statement.setInt(index, v);
            case String v -> statement.setString(index, v);
            case LocalDate v -> statement.setString(index, v.toString());
            case Enum<?> v -> statement.setString(index, v.name());
            case Boolean v -> statement.setInt(index, v ? 1 : 0);
            default -> throw new IllegalArgumentException("Unsupported SQL parameter type: " + value.getClass().getName());
        }
    }
}
