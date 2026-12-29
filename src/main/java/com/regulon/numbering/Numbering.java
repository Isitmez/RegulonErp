package com.regulon.numbering;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Locale;
import java.util.Objects;

/**
 * Suggests the next free document number: the prefix, a hyphen and one more than the highest numeric suffix already
 * used with that prefix (SO-0001, PR-0012). Numbers typed by hand in other formats are ignored, so they never clash.
 */
public final class Numbering implements NumberingApi {
    private final TransactionManager transactions;
    private final Authorization authorization;

    public Numbering(TransactionManager transactions, Authorization authorization) {
        this.transactions = Objects.requireNonNull(transactions);
        this.authorization = Objects.requireNonNull(authorization);
    }

    public String next(Session session, DocumentType type) {
        Objects.requireNonNull(type, "type");
        return transactions.inTransaction(c -> { authorization.require(c, session, Permission.READ_OPERATIONS); return next(c, type, 0); });
    }

    /** Next number inside the caller's transaction; {@code skip} reserves numbers already handed out in the same transaction. */
    public static String next(Connection c, DocumentType type, int skip) throws SQLException {
        long highest = 0;
        for (var number : Sql.list(c, "SELECT " + type.column + " FROM " + type.table + " WHERE " + type.column + " LIKE ?", r -> r.getString(1), type.prefix + "-%")) {
            var suffix = number.substring(type.prefix.length() + 1);
            if (suffix.matches("[0-9]{1,12}")) highest = Math.max(highest, Long.parseLong(suffix));
        }
        return String.format(Locale.ROOT, "%s-%04d", type.prefix, highest + 1 + skip);
    }
}
