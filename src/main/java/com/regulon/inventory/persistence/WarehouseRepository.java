package com.regulon.inventory.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.inventory.domain.Warehouse;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/** Uses the caller's transaction connection and never commits or closes it. */
public final class WarehouseRepository {
    private static final String SELECT = "SELECT id, code, name FROM warehouses";

    public Warehouse insert(Connection c, Warehouse value) throws SQLException {
        long id = Sql.insert(c, "INSERT INTO warehouses(code, name) VALUES (?, ?)", value.code(), value.name());
        return find(c, id).orElseThrow(() -> new SQLException("Inserted record missing"));
    }

    public Warehouse update(Connection c, Warehouse value) throws SQLException {
        if (Sql.update(c, "UPDATE warehouses SET code=?, name=? WHERE id=?", value.code(), value.name(), value.id()) != 1) throw missing("Warehouse");
        return value;
    }

    public Optional<Warehouse> find(Connection c, long id) throws SQLException {
        return Sql.one(c, SELECT + " WHERE id=?", WarehouseRepository::map, id);
    }

    public List<Warehouse> list(Connection c, int limit, int offset) throws SQLException {
        return Sql.list(c, SELECT + " ORDER BY id LIMIT ? OFFSET ?", WarehouseRepository::map, limit, offset);
    }

    private static Warehouse map(ResultSet row) throws SQLException {
        return new Warehouse(row.getLong("id"), row.getString("code"), row.getString("name"));
    }
}
