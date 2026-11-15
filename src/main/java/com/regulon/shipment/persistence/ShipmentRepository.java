package com.regulon.shipment.persistence;

import com.regulon.shipment.domain.*;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.*;

/** All writes use the application service's transaction connection. */
public final class ShipmentRepository {
    private static final String STOCK_SELECT = """
            SELECT f.*, p.order_line_id, l.order_id FROM finished_stock f
            JOIN production_orders p ON p.id=f.production_order_id
            JOIN order_lines l ON l.id=p.order_line_id
            """;

    public long insert(Connection connection, String number, long orderId, long actor) throws SQLException {
        try (var statement = connection.prepareStatement(
                "INSERT INTO shipments(shipment_number,order_id,status,created_by) VALUES (?,?,'DRAFT',?)")) {
            statement.setString(1,number); statement.setLong(2,orderId); statement.setLong(3,actor);
            statement.executeUpdate(); return lastId(connection);
        } catch (SQLException failure) { throw translate(failure); }
    }

    public Optional<Shipment> find(Connection connection,long id) throws SQLException {
        try (var statement=connection.prepareStatement("SELECT * FROM shipments WHERE id=?")) {
            statement.setLong(1,id);
            try (var result=statement.executeQuery()) {
                return result.next()?Optional.of(map(connection,result)):Optional.empty();
            }
        }
    }

    public List<Shipment> list(Connection connection,Long orderId,int limit,int offset) throws SQLException {
        try (var statement=connection.prepareStatement("SELECT * FROM shipments WHERE (? IS NULL OR order_id=?) ORDER BY id LIMIT ? OFFSET ?")) {
            if (orderId==null) { statement.setNull(1,java.sql.Types.BIGINT); statement.setNull(2,java.sql.Types.BIGINT); }
            else { statement.setLong(1,orderId); statement.setLong(2,orderId); }
            statement.setInt(3,limit); statement.setInt(4,offset);
            var shipments=new ArrayList<Shipment>();
            try (var result=statement.executeQuery()) { while(result.next()) shipments.add(map(connection,result)); }
            return List.copyOf(shipments);
        }
    }

    public List<ShipmentItem> items(Connection connection,long shipmentId) throws SQLException {
        try (var statement=connection.prepareStatement("SELECT * FROM shipment_items WHERE shipment_id=? ORDER BY id")) {
            statement.setLong(1,shipmentId); var values=new ArrayList<ShipmentItem>();
            try (var result=statement.executeQuery()) {
                while(result.next()) values.add(new ShipmentItem(result.getLong("id"),shipmentId,
                        result.getLong("finished_stock_id"),result.getLong("quantity")));
            }
            return List.copyOf(values);
        }
    }

    public long insertItem(Connection connection,long shipmentId,long stockId,long quantity) throws SQLException {
        try (var statement=connection.prepareStatement("INSERT INTO shipment_items(shipment_id,finished_stock_id,quantity) VALUES (?,?,?)")) {
            statement.setLong(1,shipmentId); statement.setLong(2,stockId); statement.setLong(3,quantity);
            statement.executeUpdate(); return lastId(connection);
        } catch (SQLException failure) { throw translate(failure); }
    }

    public void updateItem(Connection connection,long itemId,long quantity) throws SQLException {
        try (var statement=connection.prepareStatement("UPDATE shipment_items SET quantity=? WHERE id=?")) {
            statement.setLong(1,quantity); statement.setLong(2,itemId);
            if(statement.executeUpdate()!=1) throw missing("Shipment item");
        }
    }

    public void removeItem(Connection connection,long itemId) throws SQLException {
        try (var statement=connection.prepareStatement("DELETE FROM shipment_items WHERE id=?")) {
            statement.setLong(1,itemId);
            if(statement.executeUpdate()!=1) throw missing("Shipment item");
        }
    }

    public Optional<FinishedStock> stock(Connection connection,long stockId) throws SQLException {
        try (var statement=connection.prepareStatement(STOCK_SELECT+" WHERE f.id=?")) {
            statement.setLong(1,stockId);
            try (var result=statement.executeQuery()) { return result.next()?Optional.of(stock(result)):Optional.empty(); }
        }
    }

    public List<FinishedStock> availableStock(Connection connection,long orderId,int limit,int offset) throws SQLException {
        try (var statement=connection.prepareStatement(STOCK_SELECT+
                " WHERE l.order_id=? AND f.approved_qty>f.shipped_qty ORDER BY f.id LIMIT ? OFFSET ?")) {
            statement.setLong(1,orderId); statement.setInt(2,limit); statement.setInt(3,offset);
            var values=new ArrayList<FinishedStock>();
            try (var result=statement.executeQuery()) { while(result.next()) values.add(stock(result)); }
            return List.copyOf(values);
        }
    }

    public boolean operationExists(Connection connection,String key) throws SQLException {
        try (var statement=connection.prepareStatement("SELECT 1 FROM shipments WHERE operation_key=?")) {
            statement.setString(1,key); try(var result=statement.executeQuery()) { return result.next(); }
        }
    }

    public long shippedForOrderLine(Connection connection,long lineId) throws SQLException {
        try (var statement=connection.prepareStatement("""
                SELECT coalesce(sum(i.quantity),0) FROM shipment_items i
                JOIN shipments s ON s.id=i.shipment_id AND s.status='POSTED'
                JOIN finished_stock f ON f.id=i.finished_stock_id
                JOIN production_orders p ON p.id=f.production_order_id
                WHERE p.order_line_id=?
                """)) {
            statement.setLong(1,lineId); try (var result=statement.executeQuery()) { result.next(); return result.getLong(1); }
        }
    }

    public void shipStock(Connection connection,long stockId,long quantity) throws SQLException {
        try (var statement=connection.prepareStatement("UPDATE finished_stock SET shipped_qty=shipped_qty+? WHERE id=?")) {
            statement.setLong(1,quantity); statement.setLong(2,stockId);
            if(statement.executeUpdate()!=1) throw missing("Finished stock");
        }
    }

    public void movement(Connection connection,long shipmentId,long stockId,long quantity,long actor) throws SQLException {
        try (var statement=connection.prepareStatement("""
                INSERT INTO finished_goods_movements(operation_key,finished_stock_id,kind,quantity,quantity_delta,actor_user_id)
                VALUES (?,?,'SHIPMENT',?,?,?)
                """)) {
            statement.setString(1,"SHIPMENT:"+shipmentId+":"+stockId); statement.setLong(2,stockId);
            statement.setLong(3,quantity); statement.setLong(4,-quantity); statement.setLong(5,actor);
            statement.executeUpdate();
        } catch (SQLException failure) { throw translate(failure); }
    }

    public void post(Connection connection,long shipmentId,String operationKey) throws SQLException {
        try (var statement=connection.prepareStatement("""
                UPDATE shipments SET status='POSTED',operation_key=?,posted_at=strftime('%Y-%m-%dT%H:%M:%fZ','now') WHERE id=?
                """)) {
            statement.setString(1,operationKey); statement.setLong(2,shipmentId);
            if(statement.executeUpdate()!=1) throw missing("Shipment");
        } catch (SQLException failure) { throw translate(failure); }
    }

    public void cancel(Connection connection,long shipmentId) throws SQLException {
        try (var statement=connection.prepareStatement("UPDATE shipments SET status='CANCELLED' WHERE id=?")) {
            statement.setLong(1,shipmentId); if(statement.executeUpdate()!=1) throw missing("Shipment");
        }
    }

    private Shipment map(Connection connection,ResultSet result) throws SQLException {
        long id=result.getLong("id");
        return new Shipment(id,result.getString("shipment_number"),result.getLong("order_id"),
                ShipmentStatus.valueOf(result.getString("status")),result.getString("operation_key"),
                result.getLong("created_by"),result.getString("created_at"),result.getString("posted_at"),items(connection,id));
    }

    private static FinishedStock stock(ResultSet result) throws SQLException {
        return new FinishedStock(result.getLong("id"),result.getLong("production_order_id"),result.getLong("order_line_id"),
                result.getLong("order_id"),result.getLong("variant_id"),result.getLong("warehouse_id"),
                result.getLong("approved_qty"),result.getLong("shipped_qty"));
    }
}
