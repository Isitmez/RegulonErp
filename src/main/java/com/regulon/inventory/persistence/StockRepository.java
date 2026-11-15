package com.regulon.inventory.persistence;

import com.regulon.inventory.domain.*;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.*;

/** Persistence only. The caller owns the shared transaction connection. */
public final class StockRepository {
    public boolean allocatedToCutting(Connection c, long reservationId) throws SQLException {
        try (var statement = c.prepareStatement("SELECT 1 FROM cutting_allocations WHERE reservation_id=?")) {
            statement.setLong(1, reservationId);
            try (var result = statement.executeQuery()) { return result.next(); }
        }
    }

    public Optional<MaterialUnit> materialUnit(Connection c, long materialId) throws SQLException {
        try (var s = c.prepareStatement("SELECT unit FROM materials WHERE id=?")) {
            s.setLong(1, materialId);
            try (var r = s.executeQuery()) { return r.next() ? Optional.of(MaterialUnit.valueOf(r.getString(1))) : Optional.empty(); }
        }
    }

    public boolean warehouseExists(Connection c, long warehouseId) throws SQLException {
        try (var s = c.prepareStatement("SELECT 1 FROM warehouses WHERE id=?")) {
            s.setLong(1, warehouseId);
            try (var r = s.executeQuery()) { return r.next(); }
        }
    }

    public boolean operationExists(Connection c, String key) throws SQLException {
        try (var s = c.prepareStatement("SELECT 1 FROM stock_movements WHERE operation_key=?")) {
            s.setString(1, key);
            try (var r = s.executeQuery()) { return r.next(); }
        }
    }

    public Optional<StockLot> findLot(Connection c, long id) throws SQLException {
        try (var s = c.prepareStatement("SELECT * FROM stock_lots WHERE id=?")) {
            s.setLong(1, id);
            try (var r = s.executeQuery()) { return r.next() ? Optional.of(lot(r)) : Optional.empty(); }
        }
    }

    public Optional<StockLot> findLot(Connection c,long material,long warehouse,String lot,String roll) throws SQLException {
        try (var s = c.prepareStatement("SELECT * FROM stock_lots WHERE material_id=? AND warehouse_id=? AND lot_code=? AND roll_code=?")) {
            s.setLong(1, material); s.setLong(2, warehouse); s.setString(3, lot); s.setString(4, roll);
            try (var r = s.executeQuery()) { return r.next() ? Optional.of(lot(r)) : Optional.empty(); }
        }
    }

    public List<StockLot> lots(Connection c, long warehouse, int limit, int offset) throws SQLException {
        try (var statement = c.prepareStatement("SELECT * FROM stock_lots WHERE warehouse_id=? ORDER BY id LIMIT ? OFFSET ?")) {
            statement.setLong(1, warehouse); statement.setInt(2, limit); statement.setInt(3, offset);
            var result = new ArrayList<StockLot>();
            try (var rows = statement.executeQuery()) { while (rows.next()) result.add(lot(rows)); }
            return List.copyOf(result);
        }
    }

    public StockLot createLot(Connection c,long material,long warehouse,String lot,String roll) throws SQLException {
        try (var s = c.prepareStatement("INSERT INTO stock_lots(material_id,warehouse_id,lot_code,roll_code,physical_qty,reserved_qty) VALUES (?,?,?,?,0,0)")) {
            s.setLong(1, material); s.setLong(2, warehouse); s.setString(3, lot); s.setString(4, roll); s.executeUpdate();
            return findLot(c,lastId(c)).orElseThrow(() -> new SQLException("Inserted stock lot missing"));
        } catch (SQLException e) { throw translate(e); }
    }

    public void setBalance(Connection c,long lot,long physical,long reserved) throws SQLException {
        try (var s = c.prepareStatement("UPDATE stock_lots SET physical_qty=?,reserved_qty=? WHERE id=?")) {
            s.setLong(1, physical); s.setLong(2, reserved); s.setLong(3, lot);
            if (s.executeUpdate()!=1) throw missing("Stock lot");
        }
    }

    public long insertReservation(Connection c,String reference,long lot,long quantity,long actor) throws SQLException {
        try (var s = c.prepareStatement("INSERT INTO stock_reservations(reference,lot_id,quantity,remaining_qty,status,created_by) VALUES (?,?,?,?,'ACTIVE',?)")) {
            s.setString(1, reference); s.setLong(2, lot); s.setLong(3, quantity); s.setLong(4, quantity); s.setLong(5, actor); s.executeUpdate();
            return lastId(c);
        } catch (SQLException e) { throw translate(e); }
    }

    public Optional<StockReservation> reservation(Connection c,long id) throws SQLException {
        try (var s = c.prepareStatement("SELECT * FROM stock_reservations WHERE id=?")) {
            s.setLong(1, id);
            try (var r = s.executeQuery()) {
                return r.next() ? Optional.of(new StockReservation(r.getLong("id"),r.getString("reference"),r.getLong("lot_id"),
                        r.getLong("quantity"),r.getLong("remaining_qty"),r.getString("status"),r.getLong("created_by"),r.getString("created_at"))) : Optional.empty();
            }
        }
    }

    public void setReservation(Connection c,long id,long remaining,String status) throws SQLException {
        try (var s = c.prepareStatement("UPDATE stock_reservations SET remaining_qty=?,status=? WHERE id=?")) {
            s.setLong(1,remaining); s.setString(2,status); s.setLong(3,id);
            if(s.executeUpdate()!=1) throw missing("Reservation");
        }
    }

    public void movement(Connection c,String key,long lot,String kind,long quantity,long physicalDelta,
                         long reservedDelta,Long reservation,long actor) throws SQLException {
        try (var s = c.prepareStatement("INSERT INTO stock_movements(operation_key,lot_id,kind,quantity,physical_delta,reserved_delta,reservation_id,actor_user_id) VALUES (?,?,?,?,?,?,?,?)")) {
            s.setString(1,key); s.setLong(2,lot); s.setString(3,kind); s.setLong(4,quantity);
            s.setLong(5,physicalDelta); s.setLong(6,reservedDelta);
            if(reservation==null) s.setNull(7,Types.BIGINT); else s.setLong(7,reservation);
            s.setLong(8,actor); s.executeUpdate();
        } catch (SQLException e) { throw translate(e); }
    }

    public StockBalance balance(Connection c,long material,long warehouse) throws SQLException {
        try (var s=c.prepareStatement("SELECT coalesce(sum(physical_qty),0),coalesce(sum(reserved_qty),0) FROM stock_lots WHERE material_id=? AND warehouse_id=?")) {
            s.setLong(1,material); s.setLong(2,warehouse);
            try(var r=s.executeQuery()) { r.next(); return new StockBalance(material,warehouse,r.getLong(1),r.getLong(2)); }
        }
    }

    public List<StockBalance> lowStock(Connection c,long warehouse,long threshold,int limit,int offset) throws SQLException {
        try(var s=c.prepareStatement("SELECT m.id,coalesce(sum(l.physical_qty),0),coalesce(sum(l.reserved_qty),0) FROM materials m LEFT JOIN stock_lots l ON l.material_id=m.id AND l.warehouse_id=? GROUP BY m.id HAVING coalesce(sum(l.physical_qty-l.reserved_qty),0)<=? ORDER BY m.id LIMIT ? OFFSET ?")) {
            s.setLong(1,warehouse);s.setLong(2,threshold);s.setInt(3,limit);s.setInt(4,offset);
            List<StockBalance> result=new ArrayList<>();
            try(var r=s.executeQuery()) { while(r.next()) result.add(new StockBalance(r.getLong(1),warehouse,r.getLong(2),r.getLong(3))); }
            return List.copyOf(result);
        }
    }

    public List<StockMovement> history(Connection c,long lot,int limit,int offset) throws SQLException {
        try(var s=c.prepareStatement("SELECT * FROM stock_movements WHERE lot_id=? ORDER BY id LIMIT ? OFFSET ?")) {
            s.setLong(1,lot);s.setInt(2,limit);s.setInt(3,offset);
            List<StockMovement> result=new ArrayList<>();
            try(var r=s.executeQuery()) { while(r.next()) {
                long reservation=r.getLong("reservation_id"); Long reference=r.wasNull()?null:reservation;
                result.add(new StockMovement(r.getLong("id"),r.getString("operation_key"),lot,r.getString("kind"),
                        r.getLong("quantity"),r.getLong("physical_delta"),r.getLong("reserved_delta"),reference,
                        r.getLong("actor_user_id"),r.getString("occurred_at")));
            }}
            return List.copyOf(result);
        }
    }

    private StockLot lot(ResultSet r) throws SQLException {
        return new StockLot(r.getLong("id"),r.getLong("material_id"),r.getLong("warehouse_id"),r.getString("lot_code"),
                r.getString("roll_code"),r.getLong("physical_qty"),r.getLong("reserved_qty"));
    }
}
