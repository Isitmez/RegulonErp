package com.regulon.products.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.products.domain.*;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** Product technical cards and measurement charts. Uses the caller's transaction connection. */
public final class ProductSpecRepository {
    private static final String SELECT = """
            SELECT product_id, garment_type, target_group, fit, neckline, sleeve, main_fabric_id, size_set_id, season,
                   description, care FROM product_specs""";

    public Optional<ProductSpec> find(Connection c, long productId) throws SQLException {
        return Sql.one(c, SELECT + " WHERE product_id=?", ProductSpecRepository::map, productId);
    }

    public Map<Long, ProductSpec> all(Connection c) throws SQLException {
        var result = new LinkedHashMap<Long, ProductSpec>();
        for (var spec : Sql.list(c, SELECT + " ORDER BY product_id", ProductSpecRepository::map)) result.put(spec.productId(), spec);
        return Map.copyOf(result);
    }

    public void save(Connection c, ProductSpec s) throws SQLException {
        Sql.update(c, """
                INSERT INTO product_specs(product_id, garment_type, target_group, fit, neckline, sleeve, main_fabric_id,
                    size_set_id, season, description, care) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(product_id) DO UPDATE SET garment_type=excluded.garment_type, target_group=excluded.target_group,
                    fit=excluded.fit, neckline=excluded.neckline, sleeve=excluded.sleeve, main_fabric_id=excluded.main_fabric_id,
                    size_set_id=excluded.size_set_id, season=excluded.season, description=excluded.description, care=excluded.care""",
                s.productId(), s.garmentType(), s.targetGroup(), s.fit(), s.neckline(), s.sleeve(), s.mainFabricId(),
                s.sizeSetId(), s.season(), s.description(), s.care());
    }

    /** Rows ordered by point (first-appearance order), then insertion order. */
    public List<MeasurementRow> measurements(Connection c, long productId) throws SQLException {
        return Sql.list(c, "SELECT point, size_label, value_mm, tolerance_mm FROM product_measurements WHERE product_id=? ORDER BY point_order, entry_order",
                r -> new MeasurementRow(r.getString(1), r.getString(2), r.getInt(3), r.getInt(4)), productId);
    }

    /** Replaces the whole chart; rows must already be validated and unique per point and size. */
    public void replaceMeasurements(Connection c, long productId, List<MeasurementRow> rows) throws SQLException {
        Sql.update(c, "DELETE FROM product_measurements WHERE product_id=?", productId);
        var order = new LinkedHashMap<String, Integer>();
        for (var row : rows) {
            int pointOrder = order.computeIfAbsent(row.point().toLowerCase(Locale.ROOT), k -> order.size() + 1);
            Sql.update(c, "INSERT INTO product_measurements(product_id, point, point_order, size_label, value_mm, tolerance_mm) VALUES (?, ?, ?, ?, ?, ?)",
                    productId, row.point(), pointOrder, row.size(), row.valueMm(), row.toleranceMm());
        }
    }

    private static ProductSpec map(ResultSet r) throws SQLException {
        return new ProductSpec(r.getLong("product_id"), GarmentType.valueOf(r.getString("garment_type")),
                TargetGroup.valueOf(r.getString("target_group")), value(Fit.class, r.getString("fit")),
                value(Neckline.class, r.getString("neckline")), value(Sleeve.class, r.getString("sleeve")),
                Sql.nullableLong(r, "main_fabric_id"), Sql.nullableLong(r, "size_set_id"), r.getString("season"),
                r.getString("description"), r.getString("care"));
    }

    private static <E extends Enum<E>> E value(Class<E> type, String name) {
        return name == null ? null : Enum.valueOf(type, name);
    }
}
