package com.regulon.inventory.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.inventory.domain.StockBalance;
import com.regulon.inventory.domain.StockLot;
import com.regulon.inventory.domain.StockMovement;
import com.regulon.inventory.domain.StockReservation;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/** Persistence only. The caller owns the shared transaction connection. */
public final class StockRepository {
    private static final String LOT_SELECT = "SELECT l.*, s.shade AS shade FROM stock_lots l LEFT JOIN stock_lot_shades s ON s.lot_id=l.id ";

    public void insertShade(Connection c, long lotId, String shade, long actor) throws SQLException {
        Sql.update(c, "INSERT INTO stock_lot_shades(lot_id, shade, created_by) VALUES (?, ?, ?)", lotId, shade, actor);
    }


    public boolean allocatedToCutting(Connection c, long reservationId) throws SQLException {
        return Sql.exists(c, "SELECT 1 FROM cutting_allocations WHERE reservation_id=?", reservationId);
    }

    public Optional<MaterialUnit> materialUnit(Connection c, long materialId) throws SQLException {
        return Sql.one(c, "SELECT unit FROM materials WHERE id=?", r -> MaterialUnit.valueOf(r.getString(1)), materialId);
    }

    public Optional<Long> warehouseOwner(Connection c, long warehouseId) throws SQLException {
        return Sql.one(c, "SELECT customer_id FROM warehouse_owners WHERE warehouse_id=?", r -> r.getLong(1), warehouseId);
    }

    public Optional<Long> productionCustomer(Connection c, long productionId) throws SQLException {
        return Sql.one(c, """
                SELECT o.customer_id FROM production_orders p JOIN order_lines l ON l.id=p.order_line_id
                JOIN customer_orders o ON o.id=l.order_id WHERE p.id=?""", r -> r.getLong(1), productionId);
    }

    public Optional<String> warehouseCode(Connection c, long warehouseId) throws SQLException {
        return Sql.one(c, "SELECT code FROM warehouses WHERE id=?", r -> r.getString(1), warehouseId);
    }

    public Optional<String> materialCode(Connection c, long materialId) throws SQLException {
        return Sql.one(c, "SELECT code FROM materials WHERE id=?", r -> r.getString(1), materialId);
    }

    public boolean warehouseExists(Connection c, long warehouseId) throws SQLException {
        return Sql.exists(c, "SELECT 1 FROM warehouses WHERE id=?", warehouseId);
    }

    public boolean operationExists(Connection c, String key) throws SQLException {
        return Sql.exists(c, "SELECT 1 FROM stock_movements WHERE operation_key=?", key);
    }

    /**
     * Lots of a material with available stock that a production of {@code customerId} may use: company stock and the
     * customer's own warehouses. The customer's own fabric comes first, then the oldest lots.
     */
    public List<StockLot> allocatableLots(Connection c, long materialId, Long customerId) throws SQLException {
        return Sql.list(c, """
                SELECT l.*, s.shade AS shade FROM stock_lots l LEFT JOIN stock_lot_shades s ON s.lot_id=l.id LEFT JOIN warehouse_owners o ON o.warehouse_id=l.warehouse_id
                WHERE l.material_id=? AND l.physical_qty-l.reserved_qty>0 AND (o.customer_id IS NULL OR o.customer_id=?)
                ORDER BY o.customer_id IS NULL, l.id""", StockRepository::lot, materialId, customerId);
    }

    public Optional<StockLot> findLot(Connection c, long id) throws SQLException {
        return Sql.one(c, LOT_SELECT + "WHERE l.id=?", StockRepository::lot, id);
    }

    public Optional<StockLot> findLot(Connection c, long material, long warehouse, String lot, String roll) throws SQLException {
        return Sql.one(c, LOT_SELECT + "WHERE l.material_id=? AND l.warehouse_id=? AND l.lot_code=? AND l.roll_code=?",
                StockRepository::lot, material, warehouse, lot, roll);
    }

    public List<StockLot> lots(Connection c, long warehouse, int limit, int offset) throws SQLException {
        return Sql.list(c, LOT_SELECT + "WHERE l.warehouse_id=? ORDER BY l.id LIMIT ? OFFSET ?", StockRepository::lot, warehouse, limit, offset);
    }

    public StockLot createLot(Connection c, long material, long warehouse, String lot, String roll) throws SQLException {
        long id = Sql.insert(c, "INSERT INTO stock_lots(material_id, warehouse_id, lot_code, roll_code, physical_qty, reserved_qty) VALUES (?, ?, ?, ?, 0, 0)",
                material, warehouse, lot, roll);
        return findLot(c, id).orElseThrow(() -> new SQLException("Inserted stock lot missing"));
    }

    public void setBalance(Connection c, long lot, long physical, long reserved) throws SQLException {
        if (Sql.update(c, "UPDATE stock_lots SET physical_qty=?, reserved_qty=? WHERE id=?", physical, reserved, lot) != 1) throw missing("Stock lot");
    }

    public long insertReservation(Connection c, String reference, long lot, long quantity, long actor) throws SQLException {
        return Sql.insert(c, "INSERT INTO stock_reservations(reference, lot_id, quantity, remaining_qty, status, created_by) VALUES (?, ?, ?, ?, 'ACTIVE', ?)",
                reference, lot, quantity, quantity, actor);
    }

    public Optional<StockReservation> reservation(Connection c, long id) throws SQLException {
        return Sql.one(c, "SELECT * FROM stock_reservations WHERE id=?", r -> new StockReservation(r.getLong("id"), r.getString("reference"),
                r.getLong("lot_id"), r.getLong("quantity"), r.getLong("remaining_qty"), r.getString("status"), r.getLong("created_by"), r.getString("created_at")), id);
    }

    public void setReservation(Connection c, long id, long remaining, String status) throws SQLException {
        if (Sql.update(c, "UPDATE stock_reservations SET remaining_qty=?, status=? WHERE id=?", remaining, status, id) != 1) throw missing("Reservation");
    }

    /** Appends one immutable ledger entry; {@code physicalDelta}/{@code reservedDelta} are signed changes to the lot. */
    public void movement(Connection c, String key, long lot, String kind, long quantity, long physicalDelta,
                         long reservedDelta, Long reservation, long actor) throws SQLException {
        Sql.update(c, """
                INSERT INTO stock_movements(operation_key, lot_id, kind, quantity, physical_delta, reserved_delta, reservation_id, actor_user_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)""", key, lot, kind, quantity, physicalDelta, reservedDelta, reservation, actor);
    }

    public StockBalance balance(Connection c, long material, long warehouse) throws SQLException {
        return Sql.one(c, "SELECT coalesce(sum(physical_qty), 0), coalesce(sum(reserved_qty), 0) FROM stock_lots WHERE material_id=? AND warehouse_id=?",
                r -> new StockBalance(material, warehouse, r.getLong(1), r.getLong(2)), material, warehouse).orElseThrow();
    }

    public List<StockBalance> lowStock(Connection c, long warehouse, long threshold, int limit, int offset) throws SQLException {
        return Sql.list(c, """
                SELECT m.id, coalesce(sum(l.physical_qty), 0), coalesce(sum(l.reserved_qty), 0)
                FROM materials m LEFT JOIN stock_lots l ON l.material_id=m.id AND l.warehouse_id=?
                GROUP BY m.id HAVING coalesce(sum(l.physical_qty - l.reserved_qty), 0) <= ? ORDER BY m.id LIMIT ? OFFSET ?""",
                r -> new StockBalance(r.getLong(1), warehouse, r.getLong(2), r.getLong(3)), warehouse, threshold, limit, offset);
    }

    public List<StockMovement> history(Connection c, long lot, int limit, int offset) throws SQLException {
        return Sql.list(c, "SELECT * FROM stock_movements WHERE lot_id=? ORDER BY id LIMIT ? OFFSET ?",
                r -> new StockMovement(r.getLong("id"), r.getString("operation_key"), lot, r.getString("kind"), r.getLong("quantity"),
                        r.getLong("physical_delta"), r.getLong("reserved_delta"), Sql.nullableLong(r, "reservation_id"),
                        r.getLong("actor_user_id"), r.getString("occurred_at")), lot, limit, offset);
    }

    private static StockLot lot(ResultSet r) throws SQLException {
        return new StockLot(r.getLong("id"), r.getLong("material_id"), r.getLong("warehouse_id"), r.getString("lot_code"),
                r.getString("roll_code"), r.getLong("physical_qty"), r.getLong("reserved_qty"),
                r.getString("shade") == null ? "" : r.getString("shade"));
    }
}
