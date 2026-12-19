package com.regulon.activity.persistence;

import com.regulon.activity.domain.ActivityEvent;
import com.regulon.common.infrastructure.database.Sql;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;

/**
 * Unified activity history: explicit {@code activity_events} plus events derived from the existing ledgers
 * (order/production history, stock movements, receipts, costing, shipments, transfers, subcontracting), with readable
 * details (material codes, quantities in their unit, warehouse codes, document numbers, TRY amounts).
 * The caller owns the transaction. No values are interpolated into SQL.
 */
public final class ActivityRepository {
    private static final String QTY = "rtrim(rtrim(to_char(%s/1000.0, 'FM999999999999990.000'),'0'),'.')";
    private static final String UNIT = "CASE %s WHEN 'METER' THEN ' m' WHEN 'KILOGRAM' THEN ' kg' ELSE ' pcs' END";
    private static final String TRY = "'₺'||to_char(%s/100.0, 'FM999999999999990.00')";

    private static String qty(String column) { return QTY.replace("%s", column); }
    private static String unit(String column) { return UNIT.replace("%s", column); }
    private static String lira(String column) { return TRY.replace("%s", column); }

    private static final String EVENTS = """
            SELECT occurred_at,actor_user_id,module,action,record,detail,'A'||id tie FROM activity_events
            UNION ALL SELECT h.occurred_at,h.actor_user_id,'Orders',h.to_status,o.order_number,
                   CASE WHEN h.from_status IS NULL THEN 'Order created' ELSE 'Status changed from '||replace(lower(h.from_status),'_',' ') END,'O'||h.id
                   FROM order_history h JOIN customer_orders o ON o.id=h.order_id
            UNION ALL SELECT h.occurred_at,h.actor_user_id,'Production',h.to_status,p.production_number,
                   CASE WHEN h.from_status IS NULL THEN 'Work order created' ELSE 'Status changed from '||replace(lower(h.from_status),'_',' ') END,'P'||h.id
                   FROM production_history h JOIN production_orders p ON p.id=h.production_order_id
            UNION ALL SELECT m.occurred_at,m.actor_user_id,'Inventory',m.kind,l.lot_code||CASE WHEN l.roll_code<>'' THEN ' / '||l.roll_code ELSE '' END,
                   mat.code||' · '||""" + qty("m.quantity") + "||" + unit("mat.unit") + """
                   ||' · '||w.code,'I'||m.id
                   FROM stock_movements m JOIN stock_lots l ON l.id=m.lot_id JOIN materials mat ON mat.id=l.material_id JOIN warehouses w ON w.id=l.warehouse_id
            UNION ALL SELECT g.received_at,g.actor_user_id,'Purchasing','RECEIVED',p.order_number,'Received into '||w.code,'G'||g.id
                   FROM goods_receipts g JOIN purchase_orders p ON p.id=g.purchase_order_id JOIN warehouses w ON w.id=g.warehouse_id
            UNION ALL SELECT p.created_at,p.created_by,'Purchasing','CREATED',p.order_number,'Purchase order from '||s.name,'PC'||p.id
                   FROM purchase_orders p JOIN suppliers s ON s.id=p.supplier_id
            UNION ALL SELECT b.created_at,b.created_by,'Material Requirements','BOM_CREATED',b.version,'Recipe for '||v.sku,'B'||b.id
                   FROM bom_versions b JOIN product_variants v ON v.id=b.variant_id
            UNION ALL SELECT c.created_at,c.created_by,'Cutting','CREATED',c.cutting_number,'Work order '||p.production_number||' · '||c.planned_qty||' pcs','C'||c.id
                   FROM cutting_records c JOIN production_orders p ON p.id=c.production_order_id
            UNION ALL SELECT s.occurred_at,s.actor_user_id,'Sewing','PROGRESS',r.sewing_number,s.completed_qty||' finished, '||s.rejected_qty||' rejected','SW'||s.id
                   FROM sewing_progress s JOIN sewing_records r ON r.id=s.sewing_record_id
            UNION ALL SELECT q.occurred_at,q.actor_user_id,'Quality','DECISION',i.inspection_number,q.accepted_qty||' accepted, '||q.rejected_qty||' rejected','Q'||q.id
                   FROM quality_decisions q JOIN quality_inspections i ON i.id=q.inspection_id
            UNION ALL SELECT e.created_at,e.created_by,'Costing','ESTIMATE',p.production_number,'Planned cost '||""" + lira("(e.material_total_minor+e.operation_total_minor)") + """
                   ,'CE'||e.id FROM cost_estimates e JOIN production_orders p ON p.id=e.production_order_id
            UNION ALL SELECT m.created_at,m.created_by,'Costing','MATERIAL_COST',p.production_number,'Material cost '||""" + lira("m.total_minor") + """
                   ,'CM'||m.id FROM material_cost_postings m JOIN production_orders p ON p.id=m.production_order_id
            UNION ALL SELECT o.occurred_at,o.actor_user_id,'Costing','OPERATION_COST',p.production_number,o.description||' · '||""" + lira("o.amount_minor") + """
                   ,'CO'||o.id FROM operation_costs o JOIN production_orders p ON p.id=o.production_order_id
            UNION ALL SELECT s.created_at,s.created_by,'Shipments','CREATED',s.shipment_number,'Shipment for '||o.order_number,'SH'||s.id
                   FROM shipments s JOIN customer_orders o ON o.id=s.order_id
            UNION ALL SELECT m.occurred_at,m.actor_user_id,'Shipments',m.kind,'Stock #'||m.finished_stock_id,m.quantity||' pcs','FM'||m.id
                   FROM finished_goods_movements m WHERE m.kind='SHIPMENT'
            UNION ALL SELECT a.occurred_at,a.actor_id,'Delivery',a.event,o.order_number,a.detail,'D'||a.id
                   FROM operational_audit a JOIN customer_orders o ON o.id=a.order_id
            UNION ALL SELECT dispatched_at,dispatched_by,'Warehouse Transfers','DISPATCHED',transfer_number,""" + qty("quantity") + """
                   ||' sent','TD'||id FROM warehouse_transfers WHERE dispatched_at IS NOT NULL
            UNION ALL SELECT t.received_at,t.received_by,'Warehouse Transfers','RECEIVED',t.transfer_number,'Received into '||w.code,'TR'||t.id
                   FROM warehouse_transfers t JOIN warehouses w ON w.id=t.destination_warehouse_id WHERE t.received_at IS NOT NULL
            UNION ALL SELECT j.sent_at,j.sent_by,'Subcontracting','SENT',j.job_number,'Work order '||p.production_number,'SS'||j.id
                   FROM subcontract_jobs j JOIN production_orders p ON p.id=j.production_order_id WHERE j.sent_at IS NOT NULL
            UNION ALL SELECT r.occurred_at,r.actor_id,'Subcontracting','RECEIVED',j.job_number,r.accepted_quantity||' accepted, '||r.rejected_quantity||' rejected','SR'||r.id
                   FROM subcontract_receipts r JOIN subcontract_jobs j ON j.id=r.job_id
            """;

    private static final String FILTER = " WHERE (? IS NULL OR strpos(lower(e.record||' '||e.action||' '||e.detail||' '||coalesce(u.username, '')), lower(?)) > 0)"
            + " AND (? IS NULL OR e.module=?) AND (? IS NULL OR u.username=?)"
            + " AND (? IS NULL OR substr(e.occurred_at,1,10) >= ?) AND (? IS NULL OR substr(e.occurred_at,1,10) <= ?)";

    /** Records an explicit activity event inside the caller's transaction. */
    public static void record(Connection c, long actor, String module, String action, String record, String detail) throws SQLException {
        Sql.update(c, "INSERT INTO activity_events(actor_user_id, module, action, record, detail) VALUES (?, ?, ?, ?, ?)",
                actor, module, action, record, detail == null ? "" : detail);
    }

    public List<ActivityEvent> list(Connection c, String term, String module, int limit, int offset) throws SQLException {
        return search(c, term, module, null, null, null, limit, offset);
    }

    /** Events matching all given filters (null = any), newest first. Dates compare the UTC day of the event. */
    public List<ActivityEvent> search(Connection c, String term, String module, String user, LocalDate from, LocalDate to, int limit, int offset) throws SQLException {
        String sql = "SELECT e.occurred_at, coalesce(u.username, 'Unknown / not recorded'), e.module, e.action, e.record, e.detail FROM (" + EVENTS + ") e"
                + " LEFT JOIN users u ON u.id=e.actor_user_id" + FILTER + " ORDER BY e.occurred_at DESC, e.tie DESC LIMIT ? OFFSET ?";
        return Sql.list(c, sql, r -> new ActivityEvent(r.getString(1), r.getString(2), r.getString(3), r.getString(4), r.getString(5), r.getString(6)),
                term, term, module, module, user, user, from, from, to, to, limit, offset);
    }

    /** Per {day, module, user}: number of events in the period (UTC days). */
    public record Count(LocalDate day, String module, String user, long events) { }

    public List<Count> counts(Connection c, LocalDate from, LocalDate to) throws SQLException {
        return Sql.list(c, "SELECT substr(e.occurred_at,1,10), e.module, coalesce(u.username, 'Unknown / not recorded'), count(*) FROM (" + EVENTS + ") e"
                + " LEFT JOIN users u ON u.id=e.actor_user_id WHERE (? IS NULL OR substr(e.occurred_at,1,10) >= ?) AND (? IS NULL OR substr(e.occurred_at,1,10) <= ?)"
                + " GROUP BY 1, 2, 3", r -> new Count(LocalDate.parse(r.getString(1)), r.getString(2), r.getString(3), r.getLong(4)), from, from, to, to);
    }

    public java.util.Optional<String> latest(Connection c) throws SQLException {
        return Sql.one(c, "SELECT max(occurred_at) FROM (" + EVENTS + ")", r -> r.getString(1));
    }

    public List<String> modules(Connection c) throws SQLException {
        return Sql.list(c, "SELECT DISTINCT module FROM (" + EVENTS + ") ORDER BY module", r -> r.getString(1));
    }

    public List<String> users(Connection c) throws SQLException {
        return Sql.list(c, "SELECT DISTINCT u.username FROM (" + EVENTS + ") e JOIN users u ON u.id=e.actor_user_id ORDER BY u.username", r -> r.getString(1));
    }
}
