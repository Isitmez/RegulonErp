package com.regulon.fulfillment.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.fulfillment.domain.Fulfillment.Delivery;
import com.regulon.fulfillment.domain.Fulfillment.Event;
import com.regulon.fulfillment.domain.Fulfillment.Schedule;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/** Order due dates, delivery details, the operational audit and the per-order timeline. */
public final class FulfillmentRepository {
    public record ShipmentState(long orderId, String status) { }

    /** Every stage that belongs to one order, merged into a single chronological timeline (11 order-id parameters). */
    private static final String TIMELINE = """
            SELECT occurred_at, source, event, detail, actor FROM (
              SELECT occurred_at, 'ORDER' source, to_status event, coalesce(from_status, 'NEW') detail, actor_user_id actor, 'O' || id tie FROM order_history WHERE order_id=?
              UNION ALL SELECT h.occurred_at, 'PRODUCTION', h.to_status, p.production_number || ': ' || coalesce(h.from_status, 'NEW'), h.actor_user_id, 'P' || h.id FROM production_history h JOIN production_orders p ON p.id=h.production_order_id JOIN order_lines l ON l.id=p.order_line_id WHERE l.order_id=?
              UNION ALL SELECT occurred_at, 'FULFILLMENT', event, detail, actor_id, 'F' || id FROM operational_audit WHERE order_id=?
              UNION ALL SELECT sh.posted_at, 'SHIPMENT', 'POSTED', sh.shipment_number, coalesce((SELECT m.actor_user_id FROM finished_goods_movements m JOIN shipment_items i ON i.shipment_id=sh.id AND i.finished_stock_id=m.finished_stock_id WHERE m.operation_key='SHIPMENT:' || sh.id || ':' || i.finished_stock_id LIMIT 1), 0), 'S' || sh.id FROM shipments sh WHERE sh.order_id=? AND sh.posted_at IS NOT NULL
              UNION ALL SELECT r.created_at, 'CUTTING', 'CREATED', r.cutting_number, r.created_by, 'C' || r.id FROM cutting_records r JOIN production_orders p ON p.id=r.production_order_id JOIN order_lines l ON l.id=p.order_line_id WHERE l.order_id=?
              UNION ALL SELECT h.occurred_at, 'SEWING', 'PROGRESS', r.sewing_number || ': completed ' || h.completed_qty || ', rejected ' || h.rejected_qty, h.actor_user_id, 'W' || h.id FROM sewing_progress h JOIN sewing_records r ON r.id=h.sewing_record_id JOIN production_orders p ON p.id=r.production_order_id JOIN order_lines l ON l.id=p.order_line_id WHERE l.order_id=?
              UNION ALL SELECT h.occurred_at, 'QUALITY', 'DECISION', r.inspection_number || ': accepted ' || h.accepted_qty || ', rejected ' || h.rejected_qty, h.actor_user_id, 'Q' || h.id FROM quality_decisions h JOIN quality_inspections r ON r.id=h.inspection_id JOIN production_orders p ON p.id=r.production_order_id JOIN order_lines l ON l.id=p.order_line_id WHERE l.order_id=?
              UNION ALL SELECT h.occurred_at, 'COSTING', 'OPERATION_COST', h.description || ': TRY minor ' || h.amount_minor, h.actor_user_id, 'K' || h.id FROM operation_costs h JOIN production_orders p ON p.id=h.production_order_id JOIN order_lines l ON l.id=p.order_line_id WHERE l.order_id=?
              UNION ALL SELECT h.occurred_at, 'RETURNS', h.event, r.return_number || ': ' || h.notes, h.actor_id, 'R' || h.id FROM return_events h JOIN customer_returns r ON r.id=h.return_id JOIN shipment_items i ON i.id=r.shipment_item_id JOIN shipments sh ON sh.id=i.shipment_id WHERE sh.order_id=?
              UNION ALL SELECT r.sent_at, 'SUBCONTRACT', 'SENT', r.job_number, r.sent_by, 'J' || r.id FROM subcontract_jobs r JOIN production_orders p ON p.id=r.production_order_id JOIN order_lines l ON l.id=p.order_line_id WHERE l.order_id=? AND r.sent_at IS NOT NULL
              UNION ALL SELECT h.occurred_at, 'SUBCONTRACT', 'RECEIVED', r.job_number || ': accepted ' || h.accepted_quantity || ', rejected ' || h.rejected_quantity, h.actor_id, 'JR' || h.id FROM subcontract_receipts h JOIN subcontract_jobs r ON r.id=h.job_id JOIN production_orders p ON p.id=r.production_order_id JOIN order_lines l ON l.id=p.order_line_id WHERE l.order_id=?
            ) ORDER BY occurred_at, tie LIMIT ? OFFSET ?
            """;

    public String orderStatus(Connection c, long id) throws SQLException {
        return Sql.one(c, "SELECT status FROM customer_orders WHERE id=?", r -> r.getString(1), id).orElse(null);
    }

    public ShipmentState shipment(Connection c, long id) throws SQLException {
        return Sql.one(c, "SELECT order_id, status FROM shipments WHERE id=?", r -> new ShipmentState(r.getLong(1), r.getString(2)), id).orElse(null);
    }

    // ------------------------------------------------------------------ due dates

    public Optional<Schedule> schedule(Connection c, long id) throws SQLException {
        return Sql.one(c, "SELECT due_date FROM order_schedule WHERE order_id=?", r -> new Schedule(id, LocalDate.parse(r.getString(1))), id);
    }

    public void schedule(Connection c, long id, LocalDate date) throws SQLException {
        Sql.update(c, "INSERT INTO order_schedule(order_id, due_date) VALUES (?, ?) ON CONFLICT(order_id) DO UPDATE SET due_date=excluded.due_date", id, date);
    }

    public List<Schedule> overdue(Connection c, LocalDate asOf, int limit, int offset) throws SQLException {
        return Sql.list(c, """
                SELECT x.order_id, x.due_date FROM order_schedule x JOIN customer_orders o ON o.id=x.order_id
                WHERE x.due_date<? AND o.status NOT IN ('FULFILLED', 'CANCELLED') ORDER BY x.due_date, x.order_id LIMIT ? OFFSET ?""",
                r -> new Schedule(r.getLong(1), LocalDate.parse(r.getString(2))), asOf, limit, offset);
    }

    // ------------------------------------------------------------------ delivery

    public Optional<Delivery> delivery(Connection c, long id) throws SQLException {
        return Sql.one(c, "SELECT * FROM shipment_delivery WHERE shipment_id=?", r -> new Delivery(id, r.getString("receiver"), r.getString("address"),
                LocalDate.parse(r.getString("planned_dispatch")), r.getString("delivered_at")), id);
    }

    public void delivery(Connection c, long id, String receiver, String address, LocalDate date) throws SQLException {
        Sql.update(c, """
                INSERT INTO shipment_delivery(shipment_id, receiver, address, planned_dispatch) VALUES (?, ?, ?, ?)
                ON CONFLICT(shipment_id) DO UPDATE SET receiver=excluded.receiver, address=excluded.address, planned_dispatch=excluded.planned_dispatch""",
                id, receiver, address, date);
    }

    public void delivered(Connection c, long id) throws SQLException {
        Sql.update(c, "UPDATE shipment_delivery SET delivered_at=to_char(clock_timestamp() AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS.MS\"Z\"') WHERE shipment_id=?", id);
    }

    // ------------------------------------------------------------------ audit & timeline

    public void audit(Connection c, long order, Long shipment, String event, String detail, long actor) throws SQLException {
        Sql.update(c, "INSERT INTO operational_audit(order_id, shipment_id, event, detail, actor_id) VALUES (?, ?, ?, ?, ?)", order, shipment, event, detail, actor);
    }

    public List<Event> timeline(Connection c, long id, int limit, int offset) throws SQLException {
        Object[] params = new Object[13];
        for (int i = 0; i < 11; i++) params[i] = id; // the same order id for each UNION branch
        params[11] = limit; params[12] = offset;
        return Sql.list(c, TIMELINE, r -> new Event(r.getString(1), r.getString(2), r.getString(3), r.getString(4), r.getLong(5)), params);
    }
}
