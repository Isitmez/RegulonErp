package com.regulon.materials.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.materials.domain.OrderRequirement;
import com.regulon.orders.domain.OrderStatus;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class RequirementsRepository {
    /** Unreserved quantity of a material in a warehouse. */
    public long available(Connection c, long materialId, long warehouseId) throws SQLException {
        // Accumulated in Java with exact arithmetic so an overflow is detected instead of wrapping or using a floating SUM.
        long total = 0;
        for (long free : Sql.list(c, "SELECT physical_qty, reserved_qty FROM stock_lots WHERE material_id=? AND warehouse_id=? ORDER BY id",
                r -> Math.subtractExact(r.getLong(1), r.getLong(2)), materialId, warehouseId)) total = Math.addExact(total, free);
        return total;
    }

    // ------------------------------------------------------------------ requirements overview

    /** An order that can still need material, in priority order: confirmed before draft, earliest due date first. */
    public record OpenOrder(long id, String number, long customerId, String customer, OrderStatus status, LocalDate due) { }

    public List<OpenOrder> openOrders(Connection c) throws SQLException {
        return Sql.list(c, """
                SELECT o.id, o.order_number, o.customer_id, cu.name, o.status, s.due_date FROM customer_orders o
                JOIN customers cu ON cu.id=o.customer_id LEFT JOIN order_schedule s ON s.order_id=o.id
                WHERE o.status IN ('DRAFT','CONFIRMED','IN_PRODUCTION','PARTIALLY_FULFILLED')
                ORDER BY o.status='DRAFT', coalesce(s.due_date, '9999-12-31'), o.id""",
                r -> new OpenOrder(r.getLong(1), r.getString(2), r.getLong(3), r.getString(4), OrderStatus.valueOf(r.getString(5)),
                        r.getString(6) == null ? null : LocalDate.parse(r.getString(6))));
    }

    /** An order line with its product and the pieces planned in (non-cancelled) work orders and already cut. */
    public record LineRow(long id, long variantId, String sku, long productId, String productCode, String productName, String size, String colour,
                          long quantity, long planned, long cut) { }

    public List<LineRow> lines(Connection c, long orderId) throws SQLException {
        return Sql.list(c, """
                SELECT l.id, l.variant_id, v.sku, v.product_id, p.code, p.name, v.size, v.color, l.quantity,
                       coalesce((SELECT sum(po.quantity) FROM production_orders po WHERE po.order_line_id=l.id AND po.status<>'CANCELLED'), 0) AS planned,
                       coalesce((SELECT sum(cr.completed_qty) FROM cutting_records cr JOIN production_orders po ON po.id=cr.production_order_id
                                 WHERE po.order_line_id=l.id AND po.status<>'CANCELLED' AND cr.status='COMPLETED'), 0) AS cut
                FROM order_lines l JOIN product_variants v ON v.id=l.variant_id JOIN products p ON p.id=v.product_id
                WHERE l.order_id=? ORDER BY p.code, v.color, l.id""",
                r -> new LineRow(r.getLong(1), r.getLong(2), r.getString(3), r.getLong(4), r.getString(5), r.getString(6), r.getString(7), r.getString(8),
                        r.getLong(9), r.getLong("planned"), r.getLong("cut")), orderId);
    }

    /**
     * Material still needed by a line's work orders: recipe snapshot × pieces not cut yet, minus what their planned
     * cutting batches already reserved (never below zero per work order and material).
     */
    public Map<Long, Long> productionNeed(Connection c, long lineId) throws SQLException {
        var result = new LinkedHashMap<Long, Long>();
        for (var row : Sql.list(c, """
                SELECT pm.material_id,
                       GREATEST(0, pm.quantity_per_unit * (po.quantity - coalesce((SELECT sum(cr.completed_qty) FROM cutting_records cr
                            WHERE cr.production_order_id=po.id AND cr.status='COMPLETED'), 0))
                          - coalesce((SELECT sum(r.remaining_qty) FROM cutting_allocations a JOIN cutting_records cr ON cr.id=a.cutting_record_id
                            JOIN stock_reservations r ON r.id=a.reservation_id JOIN stock_lots sl ON sl.id=a.lot_id
                            WHERE cr.production_order_id=po.id AND cr.status='PLANNED' AND r.status='ACTIVE' AND sl.material_id=pm.material_id), 0))
                FROM production_materials pm JOIN production_orders po ON po.id=pm.production_order_id
                WHERE po.order_line_id=? AND po.status<>'CANCELLED'""", r -> new long[]{r.getLong(1), r.getLong(2)}, lineId))
            if (row[1] > 0) result.merge(row[0], row[1], Math::addExact);
        return result;
    }

    /** Non-empty recipe versions of a variant, oldest first (the last one is the latest). */
    public List<OrderRequirement.Option> options(Connection c, long variantId) throws SQLException {
        return Sql.list(c, """
                SELECT b.id, b.version FROM bom_versions b WHERE b.variant_id=? AND EXISTS(SELECT 1 FROM bom_components x WHERE x.bom_version_id=b.id)
                ORDER BY b.id""", r -> new OrderRequirement.Option(r.getLong(1), r.getString(2)), variantId);
    }

    public Map<Long, Long> components(Connection c, long bomVersionId) throws SQLException {
        var result = new LinkedHashMap<Long, Long>();
        for (var row : Sql.list(c, "SELECT material_id, quantity_per_unit FROM bom_components WHERE bom_version_id=? ORDER BY material_id",
                r -> new long[]{r.getLong(1), r.getLong(2)}, bomVersionId)) result.put(row[0], row[1]);
        return result;
    }

    public Optional<Long> bomVariant(Connection c, long bomVersionId) throws SQLException {
        return Sql.one(c, "SELECT variant_id FROM bom_versions WHERE id=?", r -> r.getLong(1), bomVersionId);
    }

    public record MaterialInfo(long id, String code, String name, MaterialUnit unit, Long unitCostMinor) { }

    public Map<Long, MaterialInfo> materials(Connection c) throws SQLException {
        var result = new LinkedHashMap<Long, MaterialInfo>();
        for (var m : Sql.list(c, "SELECT m.id, m.code, m.name, m.unit, mc.unit_cost_minor FROM materials m LEFT JOIN material_costs mc ON mc.material_id=m.id ORDER BY m.code",
                r -> new MaterialInfo(r.getLong(1), r.getString(2), r.getString(3), MaterialUnit.valueOf(r.getString(4)), Sql.nullableLong(r, "unit_cost_minor"))))
            result.put(m.id(), m);
        return result;
    }

    /** Free stock of a material in a customer's own warehouses. */
    public long customerAvailable(Connection c, long materialId, long customerId) throws SQLException {
        return Sql.number(c, """
                SELECT coalesce(sum(l.physical_qty - l.reserved_qty), 0) FROM stock_lots l JOIN warehouse_owners o ON o.warehouse_id=l.warehouse_id
                WHERE l.material_id=? AND o.customer_id=?""", materialId, customerId);
    }
}
