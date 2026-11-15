package com.regulon.orders.persistence;

import com.regulon.orders.domain.*;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.*;

/** SQL mapping only; all methods use the application service's connection. */
public final class OrderRepository {
    public CustomerOrder insert(Connection c, String number, long customerId, long actor) throws SQLException {
        try (var s = c.prepareStatement("INSERT INTO customer_orders(order_number,customer_id,status,created_by) VALUES (?,?,'DRAFT',?)")) {
            s.setString(1,number); s.setLong(2,customerId); s.setLong(3,actor); s.executeUpdate();
            return find(c,lastId(c)).orElseThrow(() -> new SQLException("Inserted order missing"));
        } catch (SQLException e) { throw translate(e); }
    }

    public Optional<CustomerOrder> find(Connection c, long id) throws SQLException {
        try (var s = c.prepareStatement("SELECT * FROM customer_orders WHERE id=?")) {
            s.setLong(1,id);
            try (var r = s.executeQuery()) { return r.next() ? Optional.of(map(r)) : Optional.empty(); }
        }
    }

    public List<CustomerOrder> search(Connection c, String number, Long customerId, OrderStatus status, int limit, int offset) throws SQLException {
        try (var s = c.prepareStatement("""
                SELECT * FROM customer_orders WHERE (? IS NULL OR instr(upper(order_number),upper(?))>0)
                AND (? IS NULL OR customer_id=?) AND (? IS NULL OR status=?) ORDER BY id LIMIT ? OFFSET ?
                """)) {
            s.setString(1,number); s.setString(2,number);
            if (customerId == null) { s.setNull(3,Types.BIGINT); s.setNull(4,Types.BIGINT); }
            else { s.setLong(3,customerId); s.setLong(4,customerId); }
            String state = status == null ? null : status.name();
            s.setString(5,state); s.setString(6,state); s.setInt(7,limit); s.setInt(8,offset);
            List<CustomerOrder> result = new ArrayList<>();
            try (var r = s.executeQuery()) { while (r.next()) result.add(map(r)); }
            return List.copyOf(result);
        }
    }

    public void status(Connection c, long id, OrderStatus status) throws SQLException {
        try (var s = c.prepareStatement("UPDATE customer_orders SET status=? WHERE id=?")) {
            s.setString(1,status.name()); s.setLong(2,id); s.executeUpdate();
        }
    }

    public OrderLine insertLine(Connection c, long orderId, long variantId, long quantity) throws SQLException {
        try (var s = c.prepareStatement("INSERT INTO order_lines(order_id,variant_id,quantity) VALUES (?,?,?)")) {
            s.setLong(1,orderId); s.setLong(2,variantId); s.setLong(3,quantity); s.executeUpdate();
            return line(c,lastId(c)).orElseThrow(() -> new SQLException("Inserted order line missing"));
        } catch (SQLException e) { throw translate(e); }
    }

    public Optional<OrderLine> line(Connection c, long id) throws SQLException {
        try (var s = c.prepareStatement("SELECT * FROM order_lines WHERE id=?")) {
            s.setLong(1,id); try (var r = s.executeQuery()) { return r.next() ? Optional.of(mapLine(r)) : Optional.empty(); }
        }
    }

    public List<OrderLine> lines(Connection c, long orderId) throws SQLException {
        try (var s = c.prepareStatement("SELECT * FROM order_lines WHERE order_id=? ORDER BY id")) {
            s.setLong(1,orderId); List<OrderLine> lines = new ArrayList<>();
            try (var r = s.executeQuery()) { while (r.next()) lines.add(mapLine(r)); }
            return List.copyOf(lines);
        }
    }

    public OrderLine updateLine(Connection c, OrderLine line) throws SQLException {
        try (var s = c.prepareStatement("UPDATE order_lines SET quantity=? WHERE id=?")) {
            s.setLong(1,line.quantity()); s.setLong(2,line.id()); s.executeUpdate(); return line;
        }
    }

    public void removeLine(Connection c, long id) throws SQLException {
        try (var s = c.prepareStatement("DELETE FROM order_lines WHERE id=?")) { s.setLong(1,id); s.executeUpdate(); }
    }

    public void history(Connection c, long id, OrderStatus from, OrderStatus to, long actor) throws SQLException {
        try (var s = c.prepareStatement("INSERT INTO order_history(order_id,from_status,to_status,actor_user_id) VALUES (?,?,?,?)")) {
            s.setLong(1,id); s.setString(2,from == null ? null : from.name()); s.setString(3,to.name()); s.setLong(4,actor); s.executeUpdate();
        }
    }

    public List<OrderHistory> history(Connection c, long id) throws SQLException {
        try (var s = c.prepareStatement("SELECT * FROM order_history WHERE order_id=? ORDER BY id")) {
            s.setLong(1,id); List<OrderHistory> history = new ArrayList<>();
            try (var r = s.executeQuery()) {
                while (r.next()) {
                    String from = r.getString("from_status");
                    history.add(new OrderHistory(r.getLong("id"),id,from == null ? null : OrderStatus.valueOf(from),
                            OrderStatus.valueOf(r.getString("to_status")),r.getLong("actor_user_id"),r.getString("occurred_at")));
                }
            }
            return List.copyOf(history);
        }
    }

    private CustomerOrder map(java.sql.ResultSet r) throws SQLException {
        return new CustomerOrder(r.getLong("id"),r.getString("order_number"),r.getLong("customer_id"),
                OrderStatus.valueOf(r.getString("status")),r.getLong("created_by"),r.getString("created_at"));
    }

    private OrderLine mapLine(java.sql.ResultSet r) throws SQLException {
        return new OrderLine(r.getLong("id"),r.getLong("order_id"),r.getLong("variant_id"),r.getLong("quantity"));
    }
}
