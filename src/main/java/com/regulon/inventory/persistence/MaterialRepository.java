package com.regulon.inventory.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.inventory.domain.Material;
import com.regulon.inventory.domain.MaterialUnit;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/** Uses the caller's transaction connection and never commits or closes it. */
public final class MaterialRepository {
    private static final String SELECT = "SELECT id, code, name, unit FROM materials";

    public boolean hasUsage(Connection c, long materialId) throws SQLException {
        return Sql.number(c, """
                SELECT EXISTS(SELECT 1 FROM stock_lots WHERE material_id=?)
                    OR EXISTS(SELECT 1 FROM bom_components WHERE material_id=?)
                    OR EXISTS(SELECT 1 FROM purchase_order_lines WHERE material_id=?)
                """, materialId, materialId, materialId) != 0;
    }

    public Material insert(Connection c, Material value) throws SQLException {
        long id = Sql.insert(c, "INSERT INTO materials(code, name, unit) VALUES (?, ?, ?)", value.code(), value.name(), value.unit());
        return find(c, id).orElseThrow(() -> new SQLException("Inserted record missing"));
    }

    public Material update(Connection c, Material value) throws SQLException {
        if (Sql.update(c, "UPDATE materials SET code=?, name=?, unit=? WHERE id=?", value.code(), value.name(), value.unit(), value.id()) != 1)
            throw missing("Material");
        return value;
    }

    public Optional<Material> find(Connection c, long id) throws SQLException {
        return Sql.one(c, SELECT + " WHERE id=?", MaterialRepository::map, id);
    }

    public List<Material> list(Connection c, int limit, int offset) throws SQLException {
        return Sql.list(c, SELECT + " ORDER BY id LIMIT ? OFFSET ?", MaterialRepository::map, limit, offset);
    }

    private static Material map(ResultSet row) throws SQLException {
        return new Material(row.getLong("id"), row.getString("code"), row.getString("name"), MaterialUnit.valueOf(row.getString("unit")));
    }
}
