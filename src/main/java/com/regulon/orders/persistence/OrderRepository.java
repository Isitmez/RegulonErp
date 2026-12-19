package com.regulon.orders.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.orders.domain.CustomerOrder;
import com.regulon.orders.domain.OrderHistory;
import com.regulon.orders.domain.OrderLine;
import com.regulon.orders.domain.OrderStatus;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

/** SQL mapping only; all methods use the application service's connection. */
public final class OrderRepository {

    public CustomerOrder insert(Connection c, String number, long customerId, long actor) throws SQLException {
        long id = Sql.insert(c, "INSERT INTO customer_orders(order_number, customer_id, status, created_by) VALUES (?, ?, 'DRAFT', ?)", number, customerId, actor);
        return find(c, id).orElseThrow(() -> new SQLException("Inserted order missing"));
    }

    public Optional<CustomerOrder> find(Connection c, long id) throws SQLException {
        return Sql.one(c, "SELECT * FROM customer_orders WHERE id=?", OrderRepository::map, id);
    }

    public List<CustomerOrder> search(Connection c, String number, Long customerId, OrderStatus status, int limit, int offset) throws SQLException {
        return Sql.list(c, """
                SELECT * FROM customer_orders WHERE (? IS NULL OR strpos(upper(order_number), upper(?)) > 0)
                AND (? IS NULL OR customer_id=?) AND (? IS NULL OR status=?) ORDER BY id LIMIT ? OFFSET ?
                """, OrderRepository::map, number, number, customerId, customerId, status, status, limit, offset);
    }

    public void status(Connection c, long id, OrderStatus status) throws SQLException {
        Sql.update(c, "UPDATE customer_orders SET status=? WHERE id=?", status, id);
    }

    public OrderLine insertLine(Connection c, long orderId, long variantId, long quantity) throws SQLException {
        long id = Sql.insert(c, "INSERT INTO order_lines(order_id, variant_id, quantity) VALUES (?, ?, ?)", orderId, variantId, quantity);
        return line(c, id).orElseThrow(() -> new SQLException("Inserted order line missing"));
    }

    public Optional<OrderLine> line(Connection c, long id) throws SQLException {
        return Sql.one(c, "SELECT * FROM order_lines WHERE id=?", OrderRepository::mapLine, id);
    }

    public List<OrderLine> lines(Connection c, long orderId) throws SQLException {
        return Sql.list(c, "SELECT * FROM order_lines WHERE order_id=? ORDER BY id", OrderRepository::mapLine, orderId);
    }

    public OrderLine updateLine(Connection c, OrderLine line) throws SQLException {
        Sql.update(c, "UPDATE order_lines SET quantity=? WHERE id=?", line.quantity(), line.id());
        return line;
    }

    public void removeLine(Connection c, long id) throws SQLException {
        Sql.update(c, "DELETE FROM order_lines WHERE id=?", id);
    }

    public void history(Connection c, long id, OrderStatus from, OrderStatus to, long actor) throws SQLException {
        Sql.update(c, "INSERT INTO order_history(order_id, from_status, to_status, actor_user_id) VALUES (?, ?, ?, ?)", id, from, to, actor);
    }

    public List<OrderHistory> history(Connection c, long id) throws SQLException {
        return Sql.list(c, "SELECT * FROM order_history WHERE order_id=? ORDER BY id", r -> {
            String from = r.getString("from_status");
            return new OrderHistory(r.getLong("id"), id, from == null ? null : OrderStatus.valueOf(from),
                    OrderStatus.valueOf(r.getString("to_status")), r.getLong("actor_user_id"), r.getString("occurred_at"));
        }, id);
    }

    /** Orders newest first with customer, due date, line/piece counts and approved/shipped pieces; value is filled by the service. */
    public List<com.regulon.orders.domain.OrderRegisterRow> register(Connection c, int limit) throws SQLException {
        return Sql.list(c, """
                SELECT o.*, cu.name AS customer, sc.due_date,
                       (SELECT count(*) FROM order_lines l WHERE l.order_id=o.id) AS lines,
                       (SELECT count(DISTINCT v.product_id) FROM order_lines l JOIN product_variants v ON v.id=l.variant_id WHERE l.order_id=o.id) AS products,
                       coalesce((SELECT sum(l.quantity) FROM order_lines l WHERE l.order_id=o.id), 0) AS pieces,
                       coalesce((SELECT sum(f.approved_qty) FROM finished_stock f JOIN production_orders p ON p.id=f.production_order_id
                                 JOIN order_lines l ON l.id=p.order_line_id WHERE l.order_id=o.id), 0) AS approved,
                       coalesce((SELECT sum(i.quantity) FROM shipment_items i JOIN shipments s ON s.id=i.shipment_id AND s.status='POSTED' WHERE s.order_id=o.id), 0) AS shipped
                FROM customer_orders o JOIN customers cu ON cu.id=o.customer_id LEFT JOIN order_schedule sc ON sc.order_id=o.id
                ORDER BY o.id DESC LIMIT ?""",
                r -> new com.regulon.orders.domain.OrderRegisterRow(map(r), r.getString("customer"),
                        r.getString("due_date") == null ? null : java.time.LocalDate.parse(r.getString("due_date")),
                        r.getInt("lines"), r.getInt("products"), r.getLong("pieces"), r.getLong("approved"), r.getLong("shipped"), null), limit);
    }

    private static CustomerOrder map(ResultSet r) throws SQLException {
        return new CustomerOrder(r.getLong("id"), r.getString("order_number"), r.getLong("customer_id"),
                OrderStatus.valueOf(r.getString("status")), r.getLong("created_by"), r.getString("created_at"));
    }

    private static OrderLine mapLine(ResultSet r) throws SQLException {
        return new OrderLine(r.getLong("id"), r.getLong("order_id"), r.getLong("variant_id"), r.getLong("quantity"));
    }

    public boolean invoiced(Connection c, long orderId) throws SQLException {
        return Sql.exists(c, "SELECT 1 FROM commercial_invoices WHERE customer_order_id=?", orderId);
    }
}
