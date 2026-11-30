package com.regulon.inventory.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.inventory.domain.FabricConstruction;
import com.regulon.inventory.domain.Fiber;
import com.regulon.inventory.domain.MaterialCategory;
import com.regulon.inventory.domain.MaterialSpec;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** Material textile cards and fibre compositions. Uses the caller's transaction connection. */
public final class MaterialSpecRepository {
    private static final String SELECT = """
            SELECT material_id, category, construction, structure, gsm, width_mm, shrink_length_pm, shrink_width_pm,
                   color_reference, notes FROM material_specs""";

    public Optional<MaterialSpec> find(Connection c, long materialId) throws SQLException {
        var compositions = compositions(c, materialId);
        return Sql.one(c, SELECT + " WHERE material_id=?", r -> map(r, compositions), materialId);
    }

    public Map<Long, MaterialSpec> all(Connection c) throws SQLException {
        var compositions = compositions(c, null);
        var result = new LinkedHashMap<Long, MaterialSpec>();
        for (var spec : Sql.list(c, SELECT + " ORDER BY material_id", r -> map(r, compositions))) result.put(spec.materialId(), spec);
        return Map.copyOf(result);
    }

    /** Inserts or replaces the card and its composition rows. */
    public void save(Connection c, MaterialSpec spec) throws SQLException {
        Sql.update(c, "DELETE FROM material_compositions WHERE material_id=?", spec.materialId());
        Sql.update(c, """
                INSERT INTO material_specs(material_id, category, construction, structure, gsm, width_mm, shrink_length_pm,
                    shrink_width_pm, color_reference, notes) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(material_id) DO UPDATE SET category=excluded.category, construction=excluded.construction,
                    structure=excluded.structure, gsm=excluded.gsm, width_mm=excluded.width_mm,
                    shrink_length_pm=excluded.shrink_length_pm, shrink_width_pm=excluded.shrink_width_pm,
                    color_reference=excluded.color_reference, notes=excluded.notes""",
                spec.materialId(), spec.category(), spec.construction(), spec.structure(), spec.gsm(), spec.widthMm(),
                spec.shrinkLengthPm(), spec.shrinkWidthPm(), spec.colorReference(), spec.notes());
        for (var entry : spec.composition().entrySet())
            Sql.update(c, "INSERT INTO material_compositions(material_id, fiber, percent) VALUES (?, ?, ?)",
                    spec.materialId(), entry.getKey(), entry.getValue());
    }

    // ------------------------------------------------------------------ palette colour links

    public Optional<Long> color(Connection c, long materialId) throws SQLException {
        return Sql.one(c, "SELECT color_id FROM material_colors WHERE material_id=?", r -> r.getLong(1), materialId);
    }

    /** Material id → palette colour id. */
    public Map<Long, Long> colors(Connection c) throws SQLException {
        var result = new LinkedHashMap<Long, Long>();
        for (var row : Sql.list(c, "SELECT material_id, color_id FROM material_colors ORDER BY material_id",
                r -> new long[]{r.getLong(1), r.getLong(2)})) result.put(row[0], row[1]);
        return Map.copyOf(result);
    }

    public void setColor(Connection c, long materialId, Long colorId) throws SQLException {
        Sql.update(c, "DELETE FROM material_colors WHERE material_id=?", materialId);
        if (colorId != null) Sql.update(c, "INSERT INTO material_colors(material_id, color_id) VALUES (?, ?)", materialId, colorId);
    }

    private record Part(long materialId, Fiber fiber, int percent) { }

    private static Map<Long, Map<Fiber, Integer>> compositions(Connection c, Long materialId) throws SQLException {
        String sql = "SELECT material_id, fiber, percent FROM material_compositions" + (materialId == null ? "" : " WHERE material_id=?");
        Sql.Mapper<Part> mapper = r -> new Part(r.getLong(1), Fiber.valueOf(r.getString(2)), r.getInt(3));
        var parts = materialId == null ? Sql.list(c, sql, mapper) : Sql.list(c, sql, mapper, materialId);
        var result = new HashMap<Long, Map<Fiber, Integer>>();
        for (var part : parts) result.computeIfAbsent(part.materialId(), k -> new EnumMap<>(Fiber.class)).put(part.fiber(), part.percent());
        return result;
    }

    private static MaterialSpec map(ResultSet r, Map<Long, Map<Fiber, Integer>> compositions) throws SQLException {
        long id = r.getLong("material_id");
        String construction = r.getString("construction");
        return new MaterialSpec(id, MaterialCategory.valueOf(r.getString("category")),
                construction == null ? null : FabricConstruction.valueOf(construction), r.getString("structure"),
                integer(r, "gsm"), integer(r, "width_mm"), integer(r, "shrink_length_pm"), integer(r, "shrink_width_pm"),
                r.getString("color_reference"), r.getString("notes"), compositions.getOrDefault(id, Map.of()));
    }

    private static Integer integer(ResultSet r, String column) throws SQLException {
        int value = r.getInt(column);
        return r.wasNull() ? null : value;
    }
}
