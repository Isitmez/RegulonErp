package com.regulon.shipment.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.shipment.domain.FinishedStock;
import com.regulon.shipment.domain.Shipment;
import com.regulon.shipment.domain.ShipmentItem;
import com.regulon.shipment.domain.ShipmentStatus;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/** All writes use the application service's transaction connection. */
public final class ShipmentRepository {
    private static final String STOCK_SELECT = """
            SELECT f.*, p.order_line_id, l.order_id FROM finished_stock f
            JOIN production_orders p ON p.id=f.production_order_id
            JOIN order_lines l ON l.id=p.order_line_id
            """;

    /** Shipment header without items; {@link #find}/{@link #list} attach the items. */
    private record Head(long id, String number, long orderId, ShipmentStatus status, String operationKey, long createdBy, String createdAt, String postedAt) { }

    // ------------------------------------------------------------------ shipments

    public long insert(Connection c, String number, long orderId, long actor) throws SQLException {
        return Sql.insert(c, "INSERT INTO shipments(shipment_number, order_id, status, created_by) VALUES (?, ?, 'DRAFT', ?)", number, orderId, actor);
    }

    public Optional<Shipment> find(Connection c, long id) throws SQLException {
        var head = Sql.one(c, "SELECT * FROM shipments WHERE id=?", ShipmentRepository::head, id);
        return head.isEmpty() ? Optional.empty() : Optional.of(withItems(c, head.get()));
    }

    public List<Shipment> list(Connection c, Long orderId, int limit, int offset) throws SQLException {
        var shipments = new ArrayList<Shipment>();
        for (var head : Sql.list(c, "SELECT * FROM shipments WHERE (? IS NULL OR order_id=?) ORDER BY id LIMIT ? OFFSET ?",
                ShipmentRepository::head, orderId, orderId, limit, offset)) shipments.add(withItems(c, head));
        return List.copyOf(shipments);
    }

    public boolean operationExists(Connection c, String key) throws SQLException {
        return Sql.exists(c, "SELECT 1 FROM shipments WHERE operation_key=?", key);
    }

    public void post(Connection c, long shipmentId, String operationKey) throws SQLException {
        if (Sql.update(c, "UPDATE shipments SET status='POSTED', operation_key=?, posted_at=strftime('%Y-%m-%dT%H:%M:%fZ','now') WHERE id=?", operationKey, shipmentId) != 1)
            throw missing("Shipment");
    }

    public void cancel(Connection c, long shipmentId) throws SQLException {
        if (Sql.update(c, "UPDATE shipments SET status='CANCELLED' WHERE id=?", shipmentId) != 1) throw missing("Shipment");
    }

    // ------------------------------------------------------------------ items

    public List<ShipmentItem> items(Connection c, long shipmentId) throws SQLException {
        return Sql.list(c, "SELECT * FROM shipment_items WHERE shipment_id=? ORDER BY id",
                r -> new ShipmentItem(r.getLong("id"), shipmentId, r.getLong("finished_stock_id"), r.getLong("quantity")), shipmentId);
    }

    public long insertItem(Connection c, long shipmentId, long stockId, long quantity) throws SQLException {
        return Sql.insert(c, "INSERT INTO shipment_items(shipment_id, finished_stock_id, quantity) VALUES (?, ?, ?)", shipmentId, stockId, quantity);
    }

    public void updateItem(Connection c, long itemId, long quantity) throws SQLException {
        if (Sql.update(c, "UPDATE shipment_items SET quantity=? WHERE id=?", quantity, itemId) != 1) throw missing("Shipment item");
    }

    public void removeItem(Connection c, long itemId) throws SQLException {
        if (Sql.update(c, "DELETE FROM shipment_items WHERE id=?", itemId) != 1) throw missing("Shipment item");
    }

    // ------------------------------------------------------------------ finished stock

    public Optional<FinishedStock> stock(Connection c, long stockId) throws SQLException {
        return Sql.one(c, STOCK_SELECT + " WHERE f.id=?", ShipmentRepository::stock, stockId);
    }

    public List<FinishedStock> availableStock(Connection c, long orderId, int limit, int offset) throws SQLException {
        return Sql.list(c, STOCK_SELECT + " WHERE l.order_id=? AND f.approved_qty>f.shipped_qty ORDER BY f.id LIMIT ? OFFSET ?",
                ShipmentRepository::stock, orderId, limit, offset);
    }

    public long shippedForOrderLine(Connection c, long lineId) throws SQLException {
        return Sql.number(c, """
                SELECT coalesce(sum(i.quantity), 0) FROM shipment_items i
                JOIN shipments s ON s.id=i.shipment_id AND s.status='POSTED'
                JOIN finished_stock f ON f.id=i.finished_stock_id
                JOIN production_orders p ON p.id=f.production_order_id
                WHERE p.order_line_id=?""", lineId);
    }

    public void shipStock(Connection c, long stockId, long quantity) throws SQLException {
        if (Sql.update(c, "UPDATE finished_stock SET shipped_qty=shipped_qty+? WHERE id=?", quantity, stockId) != 1) throw missing("Finished stock");
    }

    public void movement(Connection c, long shipmentId, long stockId, long quantity, long actor) throws SQLException {
        Sql.update(c, "INSERT INTO finished_goods_movements(operation_key, finished_stock_id, kind, quantity, quantity_delta, actor_user_id) VALUES (?, ?, 'SHIPMENT', ?, ?, ?)",
                "SHIPMENT:" + shipmentId + ":" + stockId, stockId, quantity, -quantity, actor);
    }

    // ------------------------------------------------------------------ mapping

    private Shipment withItems(Connection c, Head h) throws SQLException {
        return new Shipment(h.id(), h.number(), h.orderId(), h.status(), h.operationKey(), h.createdBy(), h.createdAt(), h.postedAt(), items(c, h.id()));
    }

    private static Head head(ResultSet r) throws SQLException {
        return new Head(r.getLong("id"), r.getString("shipment_number"), r.getLong("order_id"), ShipmentStatus.valueOf(r.getString("status")),
                r.getString("operation_key"), r.getLong("created_by"), r.getString("created_at"), r.getString("posted_at"));
    }

    private static FinishedStock stock(ResultSet r) throws SQLException {
        return new FinishedStock(r.getLong("id"), r.getLong("production_order_id"), r.getLong("order_line_id"), r.getLong("order_id"),
                r.getLong("variant_id"), r.getLong("warehouse_id"), r.getLong("approved_qty"), r.getLong("shipped_qty"));
    }
}
