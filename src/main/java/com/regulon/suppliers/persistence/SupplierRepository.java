package com.regulon.suppliers.persistence;

import com.regulon.suppliers.domain.Supplier;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import com.regulon.common.infrastructure.database.Sql;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/** Uses the caller's transaction connection and never commits or closes it. */
public final class SupplierRepository {
    private static final String SELECT = "SELECT id, code, name, email, phone FROM suppliers";

    public Supplier insert(Connection c, Supplier value) throws SQLException {
        long id = Sql.insert(c, "INSERT INTO suppliers(code, name, email, phone) VALUES (?, ?, ?, ?)", value.code(), value.name(), value.email(), value.phone());
        return find(c, id).orElseThrow(() -> new SQLException("Inserted record missing"));
    }

    public Supplier update(Connection c, Supplier value) throws SQLException {
        if (Sql.update(c, "UPDATE suppliers SET code=?, name=?, email=?, phone=? WHERE id=?", value.code(), value.name(), value.email(), value.phone(), value.id()) != 1)
            throw missing("Supplier");
        return value;
    }

    public Optional<Supplier> find(Connection c, long id) throws SQLException {
        return Sql.one(c, SELECT + " WHERE id=?", SupplierRepository::map, id);
    }

    public List<Supplier> list(Connection c, int limit, int offset) throws SQLException {
        return Sql.list(c, SELECT + " ORDER BY id LIMIT ? OFFSET ?", SupplierRepository::map, limit, offset);
    }

    private static Supplier map(ResultSet row) throws SQLException {
        return new Supplier(row.getLong("id"), row.getString("code"), row.getString("name"), row.getString("email"), row.getString("phone"));
    }
}
