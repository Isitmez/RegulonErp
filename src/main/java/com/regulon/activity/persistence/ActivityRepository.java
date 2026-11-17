package com.regulon.activity.persistence;

import com.regulon.activity.domain.ActivityEvent;
import com.regulon.common.infrastructure.database.Sql;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

/**
 * Unified activity history: explicit {@code activity_events} plus events derived from the existing ledgers
 * (order/production history, stock movements, receipts, costing, shipments, transfers, subcontracting).
 * The caller owns the transaction. No values are interpolated into SQL.
 */
public final class ActivityRepository {
    private static final String EVENTS = """
            SELECT occurred_at,actor_user_id,module,action,record,detail,'A'||id tie FROM activity_events
            UNION ALL SELECT h.occurred_at,h.actor_user_id,'Orders',h.to_status,o.order_number,coalesce(h.from_status,'NEW'),'O'||h.id FROM order_history h JOIN customer_orders o ON o.id=h.order_id
            UNION ALL SELECT h.occurred_at,h.actor_user_id,'Production',h.to_status,p.production_number,coalesce(h.from_status,'NEW'),'P'||h.id FROM production_history h JOIN production_orders p ON p.id=h.production_order_id
            UNION ALL SELECT m.occurred_at,m.actor_user_id,'Inventory',m.kind,l.lot_code,'Quantity: '||m.quantity||' (thousandths); warehouse #'||l.warehouse_id,'I'||m.id FROM stock_movements m JOIN stock_lots l ON l.id=m.lot_id
            UNION ALL SELECT g.received_at,g.actor_user_id,'Purchasing','RECEIVED',p.order_number,'Warehouse #'||g.warehouse_id,'G'||g.id FROM goods_receipts g JOIN purchase_orders p ON p.id=g.purchase_order_id
            UNION ALL SELECT p.created_at,p.created_by,'Purchasing','CREATED',p.order_number,'Purchase order','PC'||p.id FROM purchase_orders p
            UNION ALL SELECT created_at,created_by,'Material Requirements','BOM_CREATED',version,'Variant #'||variant_id,'B'||id FROM bom_versions
            UNION ALL SELECT created_at,created_by,'Cutting','CREATED',cutting_number,'Production #'||production_order_id,'C'||id FROM cutting_records
            UNION ALL SELECT s.occurred_at,s.actor_user_id,'Sewing','PROGRESS',r.sewing_number,'Completed: '||s.completed_qty||'; rejected: '||s.rejected_qty,'SW'||s.id FROM sewing_progress s JOIN sewing_records r ON r.id=s.sewing_record_id
            UNION ALL SELECT q.occurred_at,q.actor_user_id,'Quality','DECISION',i.inspection_number,'Accepted: '||q.accepted_qty||'; rejected: '||q.rejected_qty,'Q'||q.id FROM quality_decisions q JOIN quality_inspections i ON i.id=q.inspection_id
            UNION ALL SELECT created_at,created_by,'Costing','ESTIMATE','Production #'||production_order_id,'TRY minor units: '||(material_total_minor+operation_total_minor),'CE'||id FROM cost_estimates
            UNION ALL SELECT created_at,created_by,'Costing','MATERIAL_COST','Production #'||production_order_id,'TRY minor units: '||total_minor,'CM'||id FROM material_cost_postings
            UNION ALL SELECT occurred_at,actor_user_id,'Costing','OPERATION_COST','Production #'||production_order_id,description||'; TRY minor units: '||amount_minor,'CO'||id FROM operation_costs
            UNION ALL SELECT created_at,created_by,'Shipments','CREATED',shipment_number,'Order #'||order_id,'SH'||id FROM shipments
            UNION ALL SELECT m.occurred_at,m.actor_user_id,'Shipments',m.kind,'Stock #'||m.finished_stock_id,'Quantity: '||m.quantity,'FM'||m.id FROM finished_goods_movements m WHERE m.kind='SHIPMENT'
            UNION ALL SELECT occurred_at,actor_id,'Delivery',event,'Order #'||order_id,detail,'D'||id FROM operational_audit
            UNION ALL SELECT dispatched_at,dispatched_by,'Warehouse Transfers','DISPATCHED',transfer_number,'Quantity (thousandths): '||quantity,'TD'||id FROM warehouse_transfers WHERE dispatched_at IS NOT NULL
            UNION ALL SELECT received_at,received_by,'Warehouse Transfers','RECEIVED',transfer_number,'Destination warehouse #'||destination_warehouse_id,'TR'||id FROM warehouse_transfers WHERE received_at IS NOT NULL
            UNION ALL SELECT sent_at,sent_by,'Subcontracting','SENT',job_number,'Production #'||production_order_id,'SS'||id FROM subcontract_jobs WHERE sent_at IS NOT NULL
            UNION ALL SELECT r.occurred_at,r.actor_id,'Subcontracting','RECEIVED',j.job_number,'Accepted: '||r.accepted_quantity||'; rejected: '||r.rejected_quantity,'SR'||r.id FROM subcontract_receipts r JOIN subcontract_jobs j ON j.id=r.job_id
            """;

    /** Records an explicit activity event inside the caller's transaction. */
    public static void record(Connection c, long actor, String module, String action, String record, String detail) throws SQLException {
        Sql.update(c, "INSERT INTO activity_events(actor_user_id, module, action, record, detail) VALUES (?, ?, ?, ?, ?)",
                actor, module, action, record, detail == null ? "" : detail);
    }

    public List<ActivityEvent> list(Connection c, String term, String module, int limit, int offset) throws SQLException {
        String sql = "SELECT e.occurred_at, coalesce(u.username, 'Unknown / not recorded'), e.module, e.action, e.record, e.detail FROM (" + EVENTS + ") e"
                + " LEFT JOIN users u ON u.id=e.actor_user_id"
                + " WHERE (? IS NULL OR instr(lower(e.record||' '||e.action||' '||e.detail||' '||coalesce(u.username, '')), lower(?)) > 0)"
                + " AND (? IS NULL OR e.module=?) ORDER BY e.occurred_at DESC, e.tie DESC LIMIT ? OFFSET ?";
        return Sql.list(c, sql, r -> new ActivityEvent(r.getString(1), r.getString(2), r.getString(3), r.getString(4), r.getString(5), r.getString(6)),
                term, term, module, module, limit, offset);
    }

    public List<String> modules(Connection c) throws SQLException {
        return Sql.list(c, "SELECT DISTINCT module FROM (" + EVENTS + ") ORDER BY module", r -> r.getString(1));
    }
}
