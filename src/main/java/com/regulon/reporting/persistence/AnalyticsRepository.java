package com.regulon.reporting.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.reporting.domain.LotUsage;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;

/** Period figures for the reports (dates are the UTC day of the record). SQL only; the caller owns the transaction. */
public final class AnalyticsRepository {
    private static final String GARMENT = " JOIN order_lines l ON l.id=p.order_line_id JOIN product_variants v ON v.id=l.variant_id JOIN products pr ON pr.id=v.product_id ";

    /** A dated quantity of a product: {@code a} and {@code b} depend on the query (e.g. finished / rejected). */
    public record Row(LocalDate date, long productId, String code, String name, long a, long b) { }

    private static Row row(ResultSet r) throws SQLException {
        return new Row(LocalDate.parse(r.getString(1)), r.getLong(2), r.getString(3), r.getString(4), r.getLong(5), r.getLong(6));
    }

    public List<Row> cut(Connection c, LocalDate from, LocalDate to) throws SQLException {
        return Sql.list(c, "SELECT substr(cc.completed_at,1,10), v.product_id, pr.code, pr.name, cr.completed_qty, 0 FROM cutting_completions cc"
                + " JOIN cutting_records cr ON cr.id=cc.cutting_record_id JOIN production_orders p ON p.id=cr.production_order_id" + GARMENT
                + " WHERE substr(cc.completed_at,1,10) BETWEEN ? AND ?", AnalyticsRepository::row, from, to);
    }

    /** a = finished, b = rejected in sewing, by work date. */
    public List<Row> sewn(Connection c, LocalDate from, LocalDate to) throws SQLException {
        return Sql.list(c, "SELECT d.work_date, v.product_id, pr.code, pr.name, sp.completed_qty, sp.rejected_qty FROM sewing_output_days d"
                + " JOIN sewing_progress sp ON sp.id=d.progress_id JOIN sewing_records sr ON sr.id=sp.sewing_record_id JOIN production_orders p ON p.id=sr.production_order_id" + GARMENT
                + " WHERE d.work_date BETWEEN ? AND ?", AnalyticsRepository::row, from, to);
    }

    /** a = accepted, b = rejected by quality decisions. */
    public List<Row> quality(Connection c, LocalDate from, LocalDate to) throws SQLException {
        return Sql.list(c, "SELECT substr(qd.occurred_at,1,10), v.product_id, pr.code, pr.name, qd.accepted_qty, qd.rejected_qty FROM quality_decisions qd"
                + " JOIN quality_inspections qi ON qi.id=qd.inspection_id JOIN production_orders p ON p.id=qi.production_order_id" + GARMENT
                + " WHERE substr(qd.occurred_at,1,10) BETWEEN ? AND ?", AnalyticsRepository::row, from, to);
    }

    public List<Row> shipped(Connection c, LocalDate from, LocalDate to) throws SQLException {
        return Sql.list(c, "SELECT substr(s.posted_at,1,10), v.product_id, pr.code, pr.name, i.quantity, 0 FROM shipment_items i"
                + " JOIN shipments s ON s.id=i.shipment_id AND s.status='POSTED' JOIN finished_stock f ON f.id=i.finished_stock_id"
                + " JOIN production_orders p ON p.id=f.production_order_id" + GARMENT
                + " WHERE substr(s.posted_at,1,10) BETWEEN ? AND ?", AnalyticsRepository::row, from, to);
    }

    /** {waste, gross} of metre/kilogram consumption in batches completed in the period. */
    public long[] waste(Connection c, LocalDate from, LocalDate to) throws SQLException {
        return Sql.one(c, """
                SELECT coalesce(sum(x.waste_qty), 0), coalesce(sum(x.gross_qty), 0) FROM cutting_consumptions x
                JOIN cutting_completions cc ON cc.cutting_record_id=x.cutting_record_id JOIN cutting_allocations a ON a.id=x.allocation_id
                JOIN stock_lots sl ON sl.id=a.lot_id JOIN materials m ON m.id=sl.material_id
                WHERE m.unit<>'PIECE' AND substr(cc.completed_at,1,10) BETWEEN ? AND ?""", r -> new long[]{r.getLong(1), r.getLong(2)}, from, to).orElse(new long[]{0, 0});
    }

    /** A posted shipment of the period with its order's due date (nullable) and pieces. */
    public record Dispatch(String shipmentNumber, String orderNumber, String customer, LocalDate due, LocalDate dispatched, long pieces) { }

    public List<Dispatch> dispatches(Connection c, LocalDate from, LocalDate to) throws SQLException {
        return Sql.list(c, """
                SELECT s.shipment_number, o.order_number, cu.name, sc.due_date, substr(s.posted_at,1,10),
                       coalesce((SELECT sum(i.quantity) FROM shipment_items i WHERE i.shipment_id=s.id), 0)
                FROM shipments s JOIN customer_orders o ON o.id=s.order_id JOIN customers cu ON cu.id=o.customer_id
                LEFT JOIN order_schedule sc ON sc.order_id=o.id
                WHERE s.status='POSTED' AND substr(s.posted_at,1,10) BETWEEN ? AND ? ORDER BY s.posted_at""",
                r -> new Dispatch(r.getString(1), r.getString(2), r.getString(3), r.getString(4) == null ? null : LocalDate.parse(r.getString(4)),
                        LocalDate.parse(r.getString(5)), r.getLong(6)), from, to);
    }

    // ------------------------------------------------------------------ stock

    /** Company stock of a material with its category (null) and current unit cost (null). */
    public record StockRow(long materialId, String category, long onHand, Long unitCostMinor) { }

    public List<StockRow> companyStock(Connection c) throws SQLException {
        return Sql.list(c, """
                SELECT m.id, sp.category, coalesce(sum(CASE WHEN o.customer_id IS NULL THEN l.physical_qty END), 0), mc.unit_cost_minor
                FROM materials m LEFT JOIN stock_lots l ON l.material_id=m.id LEFT JOIN warehouse_owners o ON o.warehouse_id=l.warehouse_id
                LEFT JOIN material_specs sp ON sp.material_id=m.id LEFT JOIN material_costs mc ON mc.material_id=m.id GROUP BY m.id, sp.category, mc.unit_cost_minor""",
                r -> new StockRow(r.getLong(1), r.getString(2), r.getLong(3), Sql.nullableLong(r, "unit_cost_minor")));
    }

    /** Movements of company warehouses in the period: received, consumed, net count adjustment (transfers excluded). */
    public record FlowRow(long materialId, String code, String name, MaterialUnit unit, long received, long consumed, long adjusted, Long unitCostMinor) { }

    public List<FlowRow> flows(Connection c, LocalDate from, LocalDate to) throws SQLException {
        return Sql.list(c, """
                SELECT m.id, m.code, m.name, m.unit,
                       coalesce(sum(CASE WHEN sm.kind='RECEIPT' AND sm.operation_key NOT LIKE 'COUNT:%' THEN sm.quantity END), 0),
                       coalesce(sum(CASE WHEN sm.kind IN ('CONSUMPTION','RESERVATION_CONSUMPTION') AND sm.operation_key NOT LIKE 'COUNT:%' THEN sm.quantity END), 0),
                       coalesce(sum(CASE WHEN sm.operation_key LIKE 'COUNT:%' THEN sm.physical_delta END), 0), mc.unit_cost_minor
                FROM stock_movements sm JOIN stock_lots l ON l.id=sm.lot_id JOIN materials m ON m.id=l.material_id
                LEFT JOIN warehouse_owners o ON o.warehouse_id=l.warehouse_id LEFT JOIN material_costs mc ON mc.material_id=m.id
                WHERE o.customer_id IS NULL AND sm.operation_key NOT LIKE 'transfer-%' AND substr(sm.occurred_at,1,10) BETWEEN ? AND ?
                GROUP BY m.id, mc.unit_cost_minor ORDER BY m.code""",
                r -> new FlowRow(r.getLong(1), r.getString(2), r.getString(3), MaterialUnit.valueOf(r.getString(4)), r.getLong(5), r.getLong(6), r.getLong(7),
                        Sql.nullableLong(r, "unit_cost_minor")), from, to);
    }

    /** Company lots with stock and the time of their last physical movement (reservations do not count). */
    public record LotRow(String materialCode, String materialName, MaterialUnit unit, String lotCode, String rollCode, String warehouse, long quantity,
                         Long unitCostMinor, String lastMovement) { }

    public List<LotRow> idleLots(Connection c, int days) throws SQLException {
        return Sql.list(c, """
                SELECT * FROM (
                  SELECT m.code, m.name, m.unit, l.lot_code, l.roll_code, w.code, l.physical_qty, mc.unit_cost_minor,
                         (SELECT max(sm.occurred_at) FROM stock_movements sm WHERE sm.lot_id=l.id AND sm.kind NOT IN ('RESERVE','RELEASE')) AS last_movement
                  FROM stock_lots l JOIN materials m ON m.id=l.material_id JOIN warehouses w ON w.id=l.warehouse_id
                  LEFT JOIN warehouse_owners o ON o.warehouse_id=l.warehouse_id LEFT JOIN material_costs mc ON mc.material_id=m.id
                  WHERE o.customer_id IS NULL AND l.physical_qty > 0
                ) idle WHERE last_movement IS NULL OR last_movement < to_char((clock_timestamp() AT TIME ZONE 'UTC') + CAST(? AS interval), 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"') ORDER BY last_movement""",
                r -> new LotRow(r.getString(1), r.getString(2), MaterialUnit.valueOf(r.getString(3)), r.getString(4), r.getString(5), r.getString(6), r.getLong(7),
                        Sql.nullableLong(r, "unit_cost_minor"), r.getString("last_movement")), "-" + days + " days");
    }

    // ------------------------------------------------------------------ traceability

    /** Cutting consumption of lots matching {@code like} by lot, roll, material, work order or customer order (newest first). */
    public List<LotUsage> lotUsage(Connection c, String like, int limit) throws SQLException {
        return Sql.list(c, """
                SELECT sl.lot_code, sl.roll_code, m.code, m.name, m.unit, w.code, cr.cutting_number, p.production_number, o.order_number, cu.name,
                       pr.code, v.size, v.color, x.gross_qty, x.waste_qty, cc.completed_at, coalesce(sh.shade, ''), ap.reason
                FROM cutting_consumptions x JOIN cutting_allocations a ON a.id=x.allocation_id JOIN stock_lots sl ON sl.id=a.lot_id
                JOIN materials m ON m.id=sl.material_id JOIN warehouses w ON w.id=sl.warehouse_id JOIN cutting_records cr ON cr.id=x.cutting_record_id
                JOIN production_orders p ON p.id=cr.production_order_id JOIN order_lines l ON l.id=p.order_line_id JOIN customer_orders o ON o.id=l.order_id
                JOIN customers cu ON cu.id=o.customer_id JOIN product_variants v ON v.id=l.variant_id JOIN products pr ON pr.id=v.product_id
                LEFT JOIN cutting_completions cc ON cc.cutting_record_id=cr.id LEFT JOIN stock_lot_shades sh ON sh.lot_id=sl.id
                LEFT JOIN cutting_shade_approvals ap ON ap.cutting_record_id=cr.id AND ap.lot_id=sl.id
                WHERE x.gross_qty > 0 AND (sl.lot_code ILIKE ? OR sl.roll_code ILIKE ? OR m.code ILIKE ? OR p.production_number ILIKE ? OR o.order_number ILIKE ?)
                ORDER BY cr.id DESC, m.code, sl.lot_code, sl.roll_code LIMIT ?""",
                r -> new LotUsage(r.getString(1), r.getString(2), r.getString(3), r.getString(4), MaterialUnit.valueOf(r.getString(5)), r.getString(6),
                        r.getString(7), r.getString(8), r.getString(9), r.getString(10), r.getString(11), r.getString(12), r.getString(13),
                        r.getLong(14), r.getLong(15), r.getString(16), r.getString(17), r.getString(18)), like, like, like, like, like, limit);
    }
}
