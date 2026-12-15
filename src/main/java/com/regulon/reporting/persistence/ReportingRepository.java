package com.regulon.reporting.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.production.domain.ProductionStatus;
import com.regulon.reporting.domain.FabricTrace;
import com.regulon.reporting.domain.InventoryBalance;
import com.regulon.reporting.domain.OrderFulfillmentLine;
import com.regulon.reporting.domain.ProductionOverview;
import com.regulon.reporting.domain.SecurityAuditEvent;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Read-only projections over persisted records; no independent transaction or commits. */
public final class ReportingRepository {

    public boolean orderExists(Connection c, long id) throws SQLException {
        return Sql.exists(c, "SELECT 1 FROM customer_orders WHERE id=?", id);
    }

    public boolean productionExists(Connection c, long id) throws SQLException {
        return Sql.exists(c, "SELECT 1 FROM production_orders WHERE id=?", id);
    }

    public boolean warehouseExists(Connection c, long id) throws SQLException {
        return Sql.exists(c, "SELECT 1 FROM warehouses WHERE id=?", id);
    }

    /** Ordered vs. shipped (posted shipments only) per order line. */
    public List<OrderFulfillmentLine> orderFulfillment(Connection c, long orderId, int limit, int offset) throws SQLException {
        return Sql.list(c, """
                SELECT l.id, l.variant_id, v.sku, l.quantity,
                    coalesce((SELECT sum(i.quantity) FROM shipment_items i
                        JOIN shipments s ON s.id=i.shipment_id AND s.status='POSTED'
                        JOIN finished_stock f ON f.id=i.finished_stock_id
                        JOIN production_orders p ON p.id=f.production_order_id WHERE p.order_line_id=l.id), 0) AS shipped
                FROM order_lines l JOIN product_variants v ON v.id=l.variant_id
                WHERE l.order_id=? ORDER BY l.id LIMIT ? OFFSET ?""",
                r -> new OrderFulfillmentLine(r.getLong(1), r.getLong(2), r.getString(3), r.getLong(4), r.getLong(5), r.getLong(4) - r.getLong(5)),
                orderId, limit, offset);
    }

    public Optional<ProductionOverview> productionOverview(Connection c, long productionId) throws SQLException {
        // Each independent stage is aggregated in its own subquery, preventing fan-out across records.
        return Sql.one(c, """
                SELECT p.id, p.production_number, p.status, p.quantity,
                    coalesce((SELECT sum(c.completed_qty) FROM cutting_records c WHERE c.production_order_id=p.id AND c.status='COMPLETED'), 0),
                    coalesce((SELECT sum(s.received_qty) FROM sewing_records s WHERE s.production_order_id=p.id), 0),
                    coalesce((SELECT sum(s.completed_qty) FROM sewing_records s WHERE s.production_order_id=p.id), 0),
                    coalesce((SELECT sum(s.rejected_qty) FROM sewing_records s WHERE s.production_order_id=p.id), 0),
                    coalesce((SELECT sum(q.inspected_qty) FROM quality_inspections q WHERE q.production_order_id=p.id), 0),
                    coalesce((SELECT sum(q.accepted_qty) FROM quality_inspections q WHERE q.production_order_id=p.id), 0),
                    coalesce((SELECT sum(q.rejected_qty) FROM quality_inspections q WHERE q.production_order_id=p.id), 0),
                    coalesce((SELECT sum(f.approved_qty) FROM finished_stock f WHERE f.production_order_id=p.id), 0),
                    coalesce((SELECT sum(f.shipped_qty) FROM finished_stock f WHERE f.production_order_id=p.id), 0)
                FROM production_orders p WHERE p.id=?""", r -> {
            long valid = r.getLong(7), accepted = r.getLong(10), rejected = r.getLong(11);
            return new ProductionOverview(r.getLong(1), r.getString(2), ProductionStatus.valueOf(r.getString(3)),
                    r.getLong(4), r.getLong(5), r.getLong(6), valid, r.getLong(8), r.getLong(9), accepted, rejected,
                    valid - accepted - rejected, r.getLong(12), r.getLong(13));
        }, productionId);
    }

    public List<InventoryBalance> inventoryBalances(Connection c, long warehouse, int limit, int offset) throws SQLException {
        return Sql.list(c, """
                SELECT m.id, m.code, m.name, m.unit, coalesce(sum(l.physical_qty), 0), coalesce(sum(l.reserved_qty), 0)
                FROM materials m LEFT JOIN stock_lots l ON l.material_id=m.id AND l.warehouse_id=?
                GROUP BY m.id ORDER BY m.id LIMIT ? OFFSET ?""",
                r -> new InventoryBalance(r.getLong(1), r.getString(2), r.getString(3), MaterialUnit.valueOf(r.getString(4)),
                        warehouse, r.getLong(5), r.getLong(6), r.getLong(5) - r.getLong(6)), warehouse, limit, offset);
    }

    /** Lot/roll traceability for a production: which fabric was cut, and from which goods receipts it came. */
    public List<FabricTrace> fabricTrace(Connection c, long production, int limit, int offset) throws SQLException {
        var traces = Sql.list(c, """
                SELECT c.id, c.cutting_number, a.id, l.id, l.material_id, m.code, l.warehouse_id, l.lot_code, l.roll_code, x.gross_qty, x.waste_qty
                FROM cutting_consumptions x JOIN cutting_allocations a ON a.id=x.allocation_id
                JOIN cutting_records c ON c.id=x.cutting_record_id JOIN stock_lots l ON l.id=a.lot_id
                JOIN materials m ON m.id=l.material_id WHERE c.production_order_id=? ORDER BY c.id, a.id LIMIT ? OFFSET ?""",
                r -> new FabricTrace(r.getLong(1), r.getString(2), r.getLong(3), r.getLong(4), r.getLong(5), r.getString(6), r.getLong(7),
                        r.getString(8), r.getString(9), r.getLong(10), r.getLong(11), List.of()), production, limit, offset);
        var result = new ArrayList<FabricTrace>();
        for (var t : traces)
            result.add(new FabricTrace(t.cuttingRecordId(), t.cuttingNumber(), t.allocationId(), t.lotId(), t.materialId(), t.materialCode(), t.warehouseId(),
                    t.lotCode(), t.rollCode(), t.grossQuantity(), t.wasteQuantity(), receiptKeys(c, t.lotId(), t.cuttingRecordId(), t.allocationId())));
        return List.copyOf(result);
    }

    /** Receipts that put stock into the lot before this cutting consumed it. */
    private List<String> receiptKeys(Connection c, long lot, long cutting, long allocation) throws SQLException {
        return Sql.list(c, """
                SELECT DISTINCT r.id, r.receipt_key FROM goods_receipt_lines l JOIN goods_receipts r ON r.id=l.receipt_id
                JOIN stock_movements receipt ON receipt.operation_key='PO_RECEIPT:'||r.id||':'||l.purchase_order_line_id
                    AND receipt.lot_id=l.lot_id AND receipt.kind='RECEIPT'
                JOIN stock_movements consumption ON consumption.operation_key=?
                    AND consumption.lot_id=l.lot_id AND consumption.kind='RESERVATION_CONSUMPTION'
                WHERE l.lot_id=? AND receipt.id<consumption.id ORDER BY r.id""",
                r -> r.getString(2), "CUT_CONSUME:" + cutting + ":" + allocation, lot);
    }

    public List<SecurityAuditEvent> securityAudit(Connection c, int limit, int offset) throws SQLException {
        return Sql.list(c, "SELECT id, actor_user_id, event_type, subject_user_id, occurred_at FROM security_audit ORDER BY id LIMIT ? OFFSET ?",
                r -> new SecurityAuditEvent(r.getLong("id"), Sql.nullableLong(r, "actor_user_id"), r.getString("event_type"),
                        Sql.nullableLong(r, "subject_user_id"), r.getLong("occurred_at")), limit, offset);
    }
}
