package com.regulon.cutting.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.cutting.domain.CuttingLay;
import com.regulon.cutting.domain.CuttingStatus;
import com.regulon.cutting.domain.LayFabric;
import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.production.domain.ProductionStatus;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/** Lays, the cutting worklist and cutting-room figures. SQL only; the caller owns the transaction. */
public final class LayRepository {
    private static final String SIZE_ORDER = """
            coalesce((SELECT ss.position FROM product_specs ps JOIN size_set_sizes ss ON ss.size_set_id=ps.size_set_id
                      WHERE ps.product_id=v.product_id AND ss.label=v.size), 99)""";

    /** A work order that is open for cutting, with its order, product, size and colour. */
    public record OpenProduction(long id, String number, ProductionStatus status, long quantity, long plannedCut, long cut, long orderId,
                                 String orderNumber, long customerId, String customer, long productId, String productCode, String productName,
                                 String size, String colour, LocalDate due) { }

    public List<OpenProduction> openProductions(Connection c) throws SQLException {
        return Sql.list(c, "SELECT p.id, p.production_number, p.status, p.quantity,"
                + " coalesce((SELECT sum(cr.planned_qty) FROM cutting_records cr WHERE cr.production_order_id=p.id AND cr.status<>'CANCELLED'), 0) AS planned_cut,"
                + " coalesce((SELECT sum(cr.completed_qty) FROM cutting_records cr WHERE cr.production_order_id=p.id AND cr.status='COMPLETED'), 0) AS cut,"
                + " o.id AS order_id, o.order_number, o.customer_id, cu.name AS customer, v.product_id, pr.code, pr.name, v.size, v.color, s.due_date"
                + " FROM production_orders p JOIN order_lines l ON l.id=p.order_line_id JOIN customer_orders o ON o.id=l.order_id"
                + " JOIN customers cu ON cu.id=o.customer_id JOIN product_variants v ON v.id=l.variant_id JOIN products pr ON pr.id=v.product_id"
                + " LEFT JOIN order_schedule s ON s.order_id=o.id"
                + " WHERE p.status IN ('PLANNED','MATERIAL_PREPARATION','CUTTING')"
                + " ORDER BY coalesce(s.due_date, '9999-12-31'), o.id, v.product_id, v.color, " + SIZE_ORDER + ", p.id", LayRepository::openProduction);
    }

    public Optional<OpenProduction> openProduction(Connection c, long productionId) throws SQLException {
        return Sql.one(c, "SELECT p.id, p.production_number, p.status, p.quantity,"
                + " coalesce((SELECT sum(cr.planned_qty) FROM cutting_records cr WHERE cr.production_order_id=p.id AND cr.status<>'CANCELLED'), 0) AS planned_cut,"
                + " coalesce((SELECT sum(cr.completed_qty) FROM cutting_records cr WHERE cr.production_order_id=p.id AND cr.status='COMPLETED'), 0) AS cut,"
                + " o.id AS order_id, o.order_number, o.customer_id, cu.name AS customer, v.product_id, pr.code, pr.name, v.size, v.color, s.due_date"
                + " FROM production_orders p JOIN order_lines l ON l.id=p.order_line_id JOIN customer_orders o ON o.id=l.order_id"
                + " JOIN customers cu ON cu.id=o.customer_id JOIN product_variants v ON v.id=l.variant_id JOIN products pr ON pr.id=v.product_id"
                + " LEFT JOIN order_schedule s ON s.order_id=o.id WHERE p.id=?", LayRepository::openProduction, productionId);
    }

    private static OpenProduction openProduction(ResultSet r) throws SQLException {
        return new OpenProduction(r.getLong(1), r.getString(2), ProductionStatus.valueOf(r.getString(3)), r.getLong(4), r.getLong("planned_cut"), r.getLong("cut"),
                r.getLong("order_id"), r.getString("order_number"), r.getLong("customer_id"), r.getString("customer"), r.getLong("product_id"),
                r.getString("code"), r.getString("name"), r.getString("size"), r.getString("color"),
                r.getString("due_date") == null ? null : LocalDate.parse(r.getString("due_date")));
    }

    /** Main fabric of a work order's recipe snapshot and its quantity per garment. */
    public record MainFabric(LayFabric fabric, long perPiece) { }

    /**
     * The product's main fabric when the recipe uses it, otherwise the fabric-category (then any) metre/kilogram
     * material with the largest quantity per garment.
     */
    public Optional<MainFabric> mainFabric(Connection c, long productionId, long productId) throws SQLException {
        return Sql.one(c, """
                SELECT pm.material_id, pm.quantity_per_unit, m.code, m.name, m.unit, sp.gsm, sp.width_mm
                FROM production_materials pm JOIN materials m ON m.id=pm.material_id
                LEFT JOIN material_specs sp ON sp.material_id=pm.material_id
                LEFT JOIN product_specs ps ON ps.product_id=?
                WHERE pm.production_order_id=? AND m.unit IN ('METER','KILOGRAM')
                ORDER BY (ps.main_fabric_id=pm.material_id) IS TRUE DESC, (sp.category='FABRIC') IS TRUE DESC, pm.quantity_per_unit DESC, pm.material_id
                LIMIT 1""", r -> new MainFabric(fabric(r, 1, 3, 4, 5, 6, 7), r.getLong(2)), productId, productionId);
    }

    /** Recipe quantity per garment of one material in a work order, 0 when its recipe does not use it. */
    public long perPiece(Connection c, long productionId, long materialId) throws SQLException {
        return Sql.number(c, "SELECT quantity_per_unit FROM production_materials WHERE production_order_id=? AND material_id=?", productionId, materialId);
    }

    /** Available quantity a work order of {@code customerId} may use: company stock and the customer's own warehouses. */
    public long available(Connection c, long materialId, long customerId) throws SQLException {
        return Sql.number(c, """
                SELECT coalesce(sum(l.physical_qty-l.reserved_qty), 0) FROM stock_lots l LEFT JOIN warehouse_owners o ON o.warehouse_id=l.warehouse_id
                WHERE l.material_id=? AND (o.customer_id IS NULL OR o.customer_id=?)""", materialId, customerId);
    }

    public long insert(Connection c, String number, long order, long product, String colour, Long fabric, int markerMm, int plies, int endMm,
                       int allowanceBp, long actor) throws SQLException {
        return Sql.insert(c, """
                INSERT INTO cutting_lays(lay_number, order_id, product_id, colour, fabric_material_id, marker_length_mm, plies, end_allowance_mm, allowance_bp, created_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""", number, order, product, colour, fabric, markerMm, plies, endMm, allowanceBp, actor);
    }

    public void insertSize(Connection c, long lay, long cutting, int ratio) throws SQLException {
        Sql.update(c, "INSERT INTO cutting_lay_sizes(lay_id, cutting_record_id, ratio) VALUES (?, ?, ?)", lay, cutting, ratio);
    }

    /** Lay row without batches and rolls. */
    public record Head(long id, String number, long orderId, String orderNumber, String customer, long productId, String productCode, String productName,
                       String colour, LayFabric fabric, int markerMm, int plies, int endMm, int allowanceBp, String createdAt) { }

    public Optional<Head> head(Connection c, long id) throws SQLException {
        return Sql.one(c, """
                SELECT ly.id, ly.lay_number, ly.order_id, o.order_number, cu.name, ly.product_id, pr.code, pr.name, ly.colour,
                       ly.fabric_material_id, m.code, m.name, m.unit, sp.gsm, sp.width_mm, ly.marker_length_mm, ly.plies, ly.end_allowance_mm, ly.allowance_bp, ly.created_at
                FROM cutting_lays ly JOIN customer_orders o ON o.id=ly.order_id JOIN customers cu ON cu.id=o.customer_id
                JOIN products pr ON pr.id=ly.product_id LEFT JOIN materials m ON m.id=ly.fabric_material_id
                LEFT JOIN material_specs sp ON sp.material_id=ly.fabric_material_id WHERE ly.id=?""",
                r -> new Head(r.getLong(1), r.getString(2), r.getLong(3), r.getString(4), r.getString(5), r.getLong(6), r.getString(7), r.getString(8),
                        r.getString(9), r.getObject(10) == null ? null : fabric(r, 10, 11, 12, 13, 14, 15), r.getInt(16), r.getInt(17), r.getInt(18), r.getInt(19), r.getString(20)), id);
    }

    public List<Long> recent(Connection c, int limit) throws SQLException {
        return Sql.list(c, "SELECT id FROM cutting_lays ORDER BY id DESC LIMIT ?", r -> r.getLong(1), limit);
    }

    /** Lays whose batches include a planned one. */
    public long openCount(Connection c) throws SQLException {
        return Sql.number(c, """
                SELECT COUNT(DISTINCT ls.lay_id) FROM cutting_lay_sizes ls JOIN cutting_records cr ON cr.id=ls.cutting_record_id WHERE cr.status='PLANNED'""");
    }

    /** A lay's batches with main-fabric figures (recipe, reserved, consumed, waste) for {@code fabric} (null = none). */
    public List<CuttingLay.Batch> batches(Connection c, long lay, Long fabric) throws SQLException {
        long material = fabric == null ? -1 : fabric;
        return Sql.list(c, "SELECT cr.id, cr.cutting_number, cr.production_order_id, p.production_number, v.size, ls.ratio, cr.planned_qty, cr.status,"
                + " coalesce((SELECT pm.quantity_per_unit FROM production_materials pm WHERE pm.production_order_id=p.id AND pm.material_id=?), 0) * cr.planned_qty AS recipe,"
                + " coalesce((SELECT sum(a.quantity) FROM cutting_allocations a JOIN stock_lots sl ON sl.id=a.lot_id WHERE a.cutting_record_id=cr.id AND sl.material_id=?), 0) AS allocated,"
                + " coalesce((SELECT sum(x.gross_qty) FROM cutting_consumptions x JOIN cutting_allocations a ON a.id=x.allocation_id JOIN stock_lots sl ON sl.id=a.lot_id"
                + "           WHERE x.cutting_record_id=cr.id AND sl.material_id=?), 0) AS gross,"
                + " coalesce((SELECT sum(x.waste_qty) FROM cutting_consumptions x JOIN cutting_allocations a ON a.id=x.allocation_id JOIN stock_lots sl ON sl.id=a.lot_id"
                + "           WHERE x.cutting_record_id=cr.id AND sl.material_id=?), 0) AS waste"
                + " FROM cutting_lay_sizes ls JOIN cutting_records cr ON cr.id=ls.cutting_record_id JOIN production_orders p ON p.id=cr.production_order_id"
                + " JOIN order_lines l ON l.id=p.order_line_id JOIN product_variants v ON v.id=l.variant_id"
                + " WHERE ls.lay_id=? ORDER BY " + SIZE_ORDER + ", cr.id",
                r -> new CuttingLay.Batch(r.getLong(1), r.getString(2), r.getLong(3), r.getString(4), r.getString(5), r.getInt(6), r.getLong(7),
                        CuttingStatus.valueOf(r.getString(8)), r.getLong("recipe"), r.getLong("allocated"), r.getLong("gross"), r.getLong("waste")),
                material, material, material, material, lay);
    }

    /** Lots and rolls reserved for a lay's open or completed batches, main fabric first. */
    public List<CuttingLay.Roll> rolls(Connection c, long lay, Long fabric) throws SQLException {
        return Sql.list(c, """
                SELECT sl.id, sl.lot_code, sl.roll_code, w.code, sl.material_id, m.code, m.name, m.unit, sum(a.quantity), coalesce(sh.shade, '')
                FROM cutting_lay_sizes ls JOIN cutting_records cr ON cr.id=ls.cutting_record_id JOIN cutting_allocations a ON a.cutting_record_id=cr.id
                JOIN stock_lots sl ON sl.id=a.lot_id JOIN warehouses w ON w.id=sl.warehouse_id JOIN materials m ON m.id=sl.material_id
                LEFT JOIN stock_lot_shades sh ON sh.lot_id=sl.id
                WHERE ls.lay_id=? AND cr.status<>'CANCELLED'
                GROUP BY sl.id, w.code, m.code, m.name, m.unit, sh.shade ORDER BY sl.material_id=? DESC, m.code, sl.lot_code, sl.roll_code""",
                r -> new CuttingLay.Roll(r.getLong(1), r.getString(2), r.getString(3), r.getString(10), r.getString(4), r.getLong(5), r.getString(6), r.getString(7),
                        MaterialUnit.valueOf(r.getString(8)), r.getLong(9)), lay, fabric == null ? -1 : fabric);
    }

    public Optional<String> completedAt(Connection c, long lay) throws SQLException {
        return Sql.one(c, """
                SELECT max(cc.completed_at) FROM cutting_lay_sizes ls JOIN cutting_completions cc ON cc.cutting_record_id=ls.cutting_record_id
                WHERE ls.lay_id=?""", r -> r.getString(1), lay);
    }

    /** Garments of open work orders that are not cut yet. */
    public long piecesWaiting(Connection c) throws SQLException {
        return Sql.number(c, """
                SELECT coalesce(sum(p.quantity - coalesce((SELECT sum(cr.completed_qty) FROM cutting_records cr
                       WHERE cr.production_order_id=p.id AND cr.status='COMPLETED'), 0)), 0)
                FROM production_orders p WHERE p.status IN ('PLANNED','MATERIAL_PREPARATION','CUTTING')""");
    }

    public long cutSince(Connection c, int days) throws SQLException {
        return Sql.number(c, """
                SELECT coalesce(sum(cr.completed_qty), 0) FROM cutting_completions cc JOIN cutting_records cr ON cr.id=cc.cutting_record_id
                WHERE cc.completed_at >= to_char((clock_timestamp() AT TIME ZONE 'UTC') + CAST(? AS interval), 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"')""", "-" + days + " days");
    }

    /** Waste and gross consumption of metre and kilogram materials in batches completed in the last {@code days} days. */
    public long[] wasteSince(Connection c, int days) throws SQLException {
        return Sql.one(c, """
                SELECT coalesce(sum(x.waste_qty), 0), coalesce(sum(x.gross_qty), 0) FROM cutting_consumptions x
                JOIN cutting_completions cc ON cc.cutting_record_id=x.cutting_record_id JOIN cutting_allocations a ON a.id=x.allocation_id
                JOIN stock_lots sl ON sl.id=a.lot_id JOIN materials m ON m.id=sl.material_id
                WHERE m.unit<>'PIECE' AND cc.completed_at >= to_char((clock_timestamp() AT TIME ZONE 'UTC') + CAST(? AS interval), 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"')""",
                r -> new long[]{r.getLong(1), r.getLong(2)}, "-" + days + " days").orElse(new long[]{0, 0});
    }

    public Optional<String> materialCode(Connection c, long material) throws SQLException {
        return Sql.one(c, "SELECT code FROM materials WHERE id=?", r -> r.getString(1), material);
    }

    private static LayFabric fabric(ResultSet r, int id, int code, int name, int unit, int gsm, int width) throws SQLException {
        Integer g = r.getObject(gsm) == null ? null : r.getInt(gsm), w = r.getObject(width) == null ? null : r.getInt(width);
        return new LayFabric(r.getLong(id), r.getString(code), r.getString(name), MaterialUnit.valueOf(r.getString(unit)), g, w);
    }
}
