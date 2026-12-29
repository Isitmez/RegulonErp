package com.regulon.returns.persistence;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.Sql;
import com.regulon.returns.domain.ReplacementDispatch;
import com.regulon.returns.domain.ReturnRecord;
import com.regulon.returns.domain.ReturnRelease;
import com.regulon.returns.domain.ReturnStatus;
import com.regulon.returns.domain.ReturnView;
import com.regulon.returns.domain.ReturnableItem;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/** Customer returns, their rework events, quality releases and replacement dispatches. */
public final class ReturnRepository {
    private static final String RELEASE_SELECT = """
            SELECT q.*, f.variant_id, f.production_order_id,
                coalesce((SELECT sum(d.quantity) FROM replacement_dispatches d WHERE d.release_id=q.id), 0) dispatched_quantity
            FROM return_releases q JOIN customer_returns r ON r.id=q.return_id
            JOIN shipment_items i ON i.id=r.shipment_item_id JOIN finished_stock f ON f.id=i.finished_stock_id
            """;

    // ------------------------------------------------------------------ returns

    /** A return must come from a posted shipment and cannot exceed what was shipped minus earlier returns. */
    public void validateAvailable(Connection c, long item, long quantity) throws SQLException {
        record Shipped(long quantity, String status, long returned) { }
        var shipped = Sql.one(c, """
                SELECT i.quantity, s.status, coalesce((SELECT sum(r.quantity) FROM customer_returns r WHERE r.shipment_item_id=i.id), 0)
                FROM shipment_items i JOIN shipments s ON s.id=i.shipment_id WHERE i.id=?""",
                r -> new Shipped(r.getLong(1), r.getString(2), r.getLong(3)), item).orElseThrow(() -> missing("Shipment item"));
        if (!shipped.status().equals("POSTED") || quantity > shipped.quantity() - shipped.returned())
            throw new RegulonException(ErrorCode.BUSINESS_RULE, "Return exceeds posted shipment quantity or shipment is not posted");
    }

    public ReturnRecord insert(Connection c, String number, long item, long quantity, String reason) throws SQLException {
        long id = Sql.insert(c, "INSERT INTO customer_returns(return_number, shipment_item_id, quantity, reason, status, resolution_notes) VALUES (?, ?, ?, ?, 'RECEIVED', '')",
                number, item, quantity, reason);
        return find(c, id).orElseThrow(() -> missing("Return"));
    }

    public Optional<ReturnRecord> find(Connection c, long id) throws SQLException {
        return Sql.one(c, "SELECT * FROM customer_returns WHERE id=?", ReturnRepository::map, id);
    }

    public List<ReturnRecord> list(Connection c, int limit, int offset) throws SQLException {
        return Sql.list(c, "SELECT * FROM customer_returns ORDER BY id LIMIT ? OFFSET ?", ReturnRepository::map, limit, offset);
    }

    /** Returns with shipment, order, garment, quality release and replacement progress: open ones first, newest first. */
    public List<ReturnView> views(Connection c, int limit) throws SQLException {
        return Sql.list(c, """
                SELECT r.*, s.shipment_number, o.id AS order_id, o.order_number, cu.name AS customer, pr.id AS product_id, pr.code AS product_code,
                       pr.name AS product_name, v.size, v.color,
                       (SELECT min(e.occurred_at) FROM return_events e WHERE e.return_id=r.id) AS received_at,
                       (SELECT max(e.occurred_at) FROM return_events e WHERE e.return_id=r.id) AS updated_at,
                       q.id AS release_id, coalesce(q.accepted_quantity, 0) AS accepted, coalesce(q.rejected_quantity, 0) AS rejected,
                       coalesce((SELECT sum(d.quantity) FROM replacement_dispatches d WHERE d.release_id=q.id), 0) AS replaced,
                       coalesce((SELECT sum(d.quantity) FROM replacement_dispatches d WHERE d.release_id=q.id AND d.delivered_at IS NOT NULL), 0) AS replaced_delivered,
                       (SELECT d.id FROM replacement_dispatches d WHERE d.release_id=q.id AND d.delivered_at IS NULL ORDER BY d.id DESC LIMIT 1) AS open_dispatch_id,
                       (SELECT d.dispatch_number FROM replacement_dispatches d WHERE d.release_id=q.id AND d.delivered_at IS NULL ORDER BY d.id DESC LIMIT 1) AS open_dispatch_number,
                       sd.receiver, sd.address
                FROM customer_returns r JOIN shipment_items i ON i.id=r.shipment_item_id JOIN shipments s ON s.id=i.shipment_id
                JOIN customer_orders o ON o.id=s.order_id JOIN customers cu ON cu.id=o.customer_id
                JOIN finished_stock f ON f.id=i.finished_stock_id JOIN product_variants v ON v.id=f.variant_id JOIN products pr ON pr.id=v.product_id
                LEFT JOIN return_releases q ON q.return_id=r.id LEFT JOIN shipment_delivery sd ON sd.shipment_id=s.id
                ORDER BY CASE WHEN r.status IN ('RECEIVED', 'REWORK') THEN 0 WHEN r.status='SCRAPPED' THEN 2 ELSE 1 END, r.id DESC LIMIT ?""",
                r -> new ReturnView(map(r), r.getString("shipment_number"), r.getLong("order_id"), r.getString("order_number"), r.getString("customer"),
                        r.getLong("product_id"), r.getString("product_code"), r.getString("product_name"), r.getString("size"), r.getString("color"),
                        r.getString("received_at"), r.getString("updated_at"), Sql.nullableLong(r, "release_id"), r.getLong("accepted"), r.getLong("rejected"),
                        r.getLong("replaced"), r.getLong("replaced_delivered"), Sql.nullableLong(r, "open_dispatch_id"), r.getString("open_dispatch_number"),
                        r.getString("receiver"), r.getString("address")), limit);
    }

    /** Posted shipment lines with pieces that have not been returned yet, newest shipments first. */
    public List<ReturnableItem> returnable(Connection c, int limit) throws SQLException {
        return Sql.list(c, """
                SELECT * FROM (
                    SELECT i.id, s.shipment_number, o.order_number, cu.name AS customer, pr.id AS product_id, pr.code AS product_code, pr.name AS product_name,
                           v.size, v.color, i.quantity, coalesce((SELECT sum(r.quantity) FROM customer_returns r WHERE r.shipment_item_id=i.id), 0) AS returned,
                           s.posted_at
                    FROM shipment_items i JOIN shipments s ON s.id=i.shipment_id AND s.status='POSTED'
                    JOIN customer_orders o ON o.id=s.order_id JOIN customers cu ON cu.id=o.customer_id
                    JOIN finished_stock f ON f.id=i.finished_stock_id JOIN product_variants v ON v.id=f.variant_id JOIN products pr ON pr.id=v.product_id)
                WHERE quantity > returned ORDER BY posted_at DESC, id LIMIT ?""",
                r -> new ReturnableItem(r.getLong("id"), r.getString("shipment_number"), r.getString("order_number"), r.getString("customer"),
                        r.getLong("product_id"), r.getString("product_code"), r.getString("product_name"), r.getString("size"), r.getString("color"),
                        r.getLong("quantity"), r.getLong("returned"), r.getString("posted_at")), limit);
    }

    /** Moves the return to {@code status}; fails if another user changed it in the meantime. */
    public ReturnRecord transition(Connection c, ReturnRecord row, ReturnStatus status, String notes) throws SQLException {
        if (Sql.update(c, "UPDATE customer_returns SET status=?, resolution_notes=? WHERE id=? AND status=?", status, notes, row.id(), row.status()) != 1)
            throw new RegulonException(ErrorCode.BUSINESS_RULE, "Return state changed");
        return find(c, row.id()).orElseThrow(() -> missing("Return"));
    }

    public void event(Connection c, long returnId, String event, String notes, long actor) throws SQLException {
        Sql.update(c, "INSERT INTO return_events(return_id, event, notes, actor_id) VALUES (?, ?, ?, ?)", returnId, event, notes, actor);
    }

    public boolean warehouseExists(Connection c, long id) throws SQLException {
        return Sql.exists(c, "SELECT 1 FROM warehouses WHERE id=?", id);
    }

    // ------------------------------------------------------------------ quality releases

    public ReturnRelease release(Connection c, long returnId, long warehouse, long accepted, long rejected, String notes, long actor) throws SQLException {
        long id = Sql.insert(c, "INSERT INTO return_releases(return_id, warehouse_id, accepted_quantity, rejected_quantity, notes, actor_id) VALUES (?, ?, ?, ?, ?, ?)",
                returnId, warehouse, accepted, rejected, notes, actor);
        return releaseById(c, id).orElseThrow(() -> missing("Return release"));
    }

    public Optional<ReturnRelease> releaseById(Connection c, long id) throws SQLException {
        return Sql.one(c, RELEASE_SELECT + " WHERE q.id=?", ReturnRepository::mapRelease, id);
    }

    public Optional<ReturnRelease> releaseForReturn(Connection c, long returnId) throws SQLException {
        return Sql.one(c, RELEASE_SELECT + " WHERE q.return_id=?", ReturnRepository::mapRelease, returnId);
    }

    public List<ReturnRelease> releases(Connection c, int limit, int offset) throws SQLException {
        return Sql.list(c, RELEASE_SELECT + " ORDER BY q.id DESC LIMIT ? OFFSET ?", ReturnRepository::mapRelease, limit, offset);
    }

    // ------------------------------------------------------------------ replacements

    public ReplacementDispatch dispatch(Connection c, String number, long release, long quantity, String receiver, String address, long actor) throws SQLException {
        long id = Sql.insert(c, "INSERT INTO replacement_dispatches(dispatch_number, release_id, quantity, receiver, address, dispatched_by) VALUES (?, ?, ?, ?, ?, ?)",
                number, release, quantity, receiver, address, actor);
        return replacement(c, id).orElseThrow(() -> missing("Replacement dispatch"));
    }

    public Optional<ReplacementDispatch> replacement(Connection c, long id) throws SQLException {
        return Sql.one(c, "SELECT * FROM replacement_dispatches WHERE id=?", ReturnRepository::mapReplacement, id);
    }

    public List<ReplacementDispatch> replacements(Connection c, int limit, int offset) throws SQLException {
        return Sql.list(c, "SELECT * FROM replacement_dispatches ORDER BY id DESC LIMIT ? OFFSET ?", ReturnRepository::mapReplacement, limit, offset);
    }

    public ReplacementDispatch deliver(Connection c, long id, long actor) throws SQLException {
        if (Sql.update(c, "UPDATE replacement_dispatches SET delivered_by=?, delivered_at=to_char(clock_timestamp() AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS.MS\"Z\"') WHERE id=? AND delivered_at IS NULL", actor, id) != 1)
            throw new RegulonException(ErrorCode.DUPLICATE_OPERATION, "Replacement is already delivered");
        return replacement(c, id).orElseThrow(() -> missing("Replacement dispatch"));
    }

    // ------------------------------------------------------------------ mapping

    private static ReturnRecord map(ResultSet r) throws SQLException {
        return new ReturnRecord(r.getLong("id"), r.getString("return_number"), r.getLong("shipment_item_id"), r.getLong("quantity"),
                r.getString("reason"), ReturnStatus.valueOf(r.getString("status")), r.getString("resolution_notes"));
    }

    private static ReturnRelease mapRelease(ResultSet r) throws SQLException {
        return new ReturnRelease(r.getLong("id"), r.getLong("return_id"), r.getLong("warehouse_id"), r.getLong("variant_id"), r.getLong("production_order_id"),
                r.getLong("accepted_quantity"), r.getLong("rejected_quantity"), r.getLong("dispatched_quantity"), r.getString("notes"),
                r.getLong("actor_id"), r.getString("occurred_at"));
    }

    private static ReplacementDispatch mapReplacement(ResultSet r) throws SQLException {
        return new ReplacementDispatch(r.getLong("id"), r.getString("dispatch_number"), r.getLong("release_id"), r.getLong("quantity"),
                r.getString("receiver"), r.getString("address"), r.getLong("dispatched_by"), r.getString("dispatched_at"),
                Sql.nullableLong(r, "delivered_by"), r.getString("delivered_at"));
    }
}
