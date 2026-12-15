package com.regulon.materials.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.materials.domain.BomComponentInput;
import com.regulon.materials.domain.BomVersion;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Bill-of-materials versions and their components. */
public final class BomRepository {

    public BomVersion insert(Connection c, long variantId, String version, long actor, List<BomComponentInput> components) throws SQLException {
        long id = Sql.insert(c, "INSERT INTO bom_versions(variant_id, version, created_by) VALUES (?, ?, ?)", variantId, version, actor);
        for (BomComponentInput component : components)
            Sql.update(c, "INSERT INTO bom_components(bom_version_id, material_id, quantity_per_unit) VALUES (?, ?, ?)",
                    id, component.materialId(), component.quantityPerUnit());
        return find(c, id).orElseThrow(() -> new SQLException("Inserted BOM missing"));
    }

    private record Head(long variantId, String version, long createdBy, String createdAt) { }

    public Optional<BomVersion> find(Connection c, long id) throws SQLException {
        var head = Sql.one(c, "SELECT variant_id, version, created_by, created_at FROM bom_versions WHERE id=?",
                r -> new Head(r.getLong(1), r.getString(2), r.getLong(3), r.getString(4)), id);
        if (head.isEmpty()) return Optional.empty();
        var h = head.get();
        return Optional.of(new BomVersion(id, h.variantId(), h.version(), h.createdBy(), h.createdAt(), components(c, id)));
    }

    public List<BomVersion> list(Connection c, long variantId, int limit, int offset) throws SQLException {
        var values = new ArrayList<BomVersion>();
        for (long id : Sql.list(c, "SELECT id FROM bom_versions WHERE variant_id=? ORDER BY id LIMIT ? OFFSET ?", r -> r.getLong(1), variantId, limit, offset))
            values.add(find(c, id).orElseThrow(() -> new SQLException("BOM missing")));
        return List.copyOf(values);
    }

    private List<BomComponentInput> components(Connection c, long versionId) throws SQLException {
        return Sql.list(c, "SELECT material_id, quantity_per_unit FROM bom_components WHERE bom_version_id=? ORDER BY material_id",
                r -> new BomComponentInput(r.getLong(1), r.getLong(2)), versionId);
    }

    public boolean versionExists(Connection c, long variantId, String version) throws SQLException {
        return Sql.exists(c, "SELECT 1 FROM bom_versions WHERE variant_id=? AND version=?", variantId, version);
    }
}
