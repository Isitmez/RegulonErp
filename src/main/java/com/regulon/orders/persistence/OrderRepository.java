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
                SELECT * FROM customer_orders WHERE (? IS NULL OR instr(upper(order_number), upper(?)) > 0)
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

    private static CustomerOrder map(ResultSet r) throws SQLException {
        return new CustomerOrder(r.getLong("id"), r.getString("order_number"), r.getLong("customer_id"),
                OrderStatus.valueOf(r.getString("status")), r.getLong("created_by"), r.getString("created_at"));
    }

    private static OrderLine mapLine(ResultSet r) throws SQLException {
        return new OrderLine(r.getLong("id"), r.getLong("order_id"), r.getLong("variant_id"), r.getLong("quantity"));
    }
}
