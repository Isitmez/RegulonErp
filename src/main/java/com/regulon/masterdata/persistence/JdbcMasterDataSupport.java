package com.regulon.masterdata.persistence;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import java.sql.Connection;
import java.sql.SQLException;
import org.sqlite.SQLiteException;
import org.sqlite.SQLiteErrorCode;

public final class JdbcMasterDataSupport {
    private JdbcMasterDataSupport() {}

    public static long lastId(Connection connection) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT last_insert_rowid()"); var row = statement.executeQuery()) {
            if (!row.next()) throw new SQLException("No generated identifier returned");
            return row.getLong(1);
        }
    }

    public static SQLException translate(SQLException exception) {
        if (exception instanceof SQLiteException sqlite &&
                (sqlite.getResultCode() == SQLiteErrorCode.SQLITE_CONSTRAINT_UNIQUE ||
                 sqlite.getResultCode() == SQLiteErrorCode.SQLITE_CONSTRAINT_PRIMARYKEY)) {
            throw new RegulonException(ErrorCode.DUPLICATE_OPERATION, "A record with this identity already exists", exception);
        }
        return exception;
    }

    public static RegulonException missing(String type) {
        return new RegulonException(ErrorCode.NOT_FOUND, type + " was not found");
    }
}
