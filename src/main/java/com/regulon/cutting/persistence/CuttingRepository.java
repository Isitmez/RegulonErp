package com.regulon.cutting.persistence;

import com.regulon.cutting.domain.*;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.*;

/** SQL mapping only; the application owns the supplied transaction. */
public final class CuttingRepository {
    public long insert(Connection c, String number, long production, long planned, long actor) throws SQLException {
        try (var s = c.prepareStatement("INSERT INTO cutting_records(cutting_number,production_order_id,planned_qty,status,created_by) VALUES (?,?,?,'PLANNED',?)")) {
            s.setString(1, number); s.setLong(2, production); s.setLong(3, planned); s.setLong(4, actor);
            s.executeUpdate(); return lastId(c);
        } catch (SQLException e) { throw translate(e); }
    }

    public Optional<CuttingRecord> find(Connection c, long id) throws SQLException {
        try (var s = c.prepareStatement("SELECT * FROM cutting_records WHERE id=?")) {
            s.setLong(1, id);
            try (var r = s.executeQuery()) {
                if (!r.next()) return Optional.empty();
                return Optional.of(new CuttingRecord(id, r.getString("cutting_number"), r.getLong("production_order_id"),
                        r.getLong("planned_qty"), r.getLong("completed_qty"), CuttingStatus.valueOf(r.getString("status")),
                        r.getString("operation_key"), r.getLong("created_by"), r.getString("created_at"),
                        allocations(c, id), consumptions(c, id)));
            }
        }
    }

    public List<CuttingRecord> list(Connection c, long production, int limit, int offset) throws SQLException {
        var ids = new ArrayList<Long>();
        try (var s = c.prepareStatement("SELECT id FROM cutting_records WHERE production_order_id=? ORDER BY id LIMIT ? OFFSET ?")) {
            s.setLong(1, production); s.setInt(2, limit); s.setInt(3, offset);
            try (var r = s.executeQuery()) { while (r.next()) ids.add(r.getLong(1)); }
        }
        var result = new ArrayList<CuttingRecord>();
        for (long id : ids) result.add(find(c, id).orElseThrow(() -> new SQLException("Cutting record missing")));
        return List.copyOf(result);
    }

    public long plannedQuantity(Connection c, long production) throws SQLException {
        try (var s = c.prepareStatement("SELECT coalesce(sum(planned_qty),0) FROM cutting_records WHERE production_order_id=? AND status<>'CANCELLED'")) {
            s.setLong(1, production); try (var r = s.executeQuery()) { r.next(); return r.getLong(1); }
        }
    }

    public long completedQuantity(Connection c, long production) throws SQLException {
        try (var s = c.prepareStatement("SELECT coalesce(sum(completed_qty),0) FROM cutting_records WHERE production_order_id=? AND status='COMPLETED'")) {
            s.setLong(1, production); try (var r = s.executeQuery()) { r.next(); return r.getLong(1); }
        }
    }

    public boolean operationExists(Connection c, String key) throws SQLException {
        try (var s = c.prepareStatement("SELECT 1 FROM cutting_records WHERE operation_key=?")) {
            s.setString(1, key); try (var r = s.executeQuery()) { return r.next(); }
        }
    }

    public long allocate(Connection c, long cutting, long lot, long reservation, long quantity) throws SQLException {
        try (var s = c.prepareStatement("INSERT INTO cutting_allocations(cutting_record_id,lot_id,reservation_id,quantity) VALUES (?,?,?,?)")) {
            s.setLong(1, cutting); s.setLong(2, lot); s.setLong(3, reservation); s.setLong(4, quantity);
            s.executeUpdate(); return lastId(c);
        } catch (SQLException e) { throw translate(e); }
    }

    public List<CuttingAllocation> allocations(Connection c, long cutting) throws SQLException {
        var result = new ArrayList<CuttingAllocation>();
        try (var s = c.prepareStatement("SELECT * FROM cutting_allocations WHERE cutting_record_id=? ORDER BY id")) {
            s.setLong(1, cutting);
            try (var r = s.executeQuery()) {
                while (r.next()) result.add(new CuttingAllocation(r.getLong("id"), cutting, r.getLong("lot_id"),
                        r.getLong("reservation_id"), r.getLong("quantity")));
            }
        }
        return List.copyOf(result);
    }

    public void consumption(Connection c, long cutting, long allocation, long gross, long waste) throws SQLException {
        try (var s = c.prepareStatement("INSERT INTO cutting_consumptions(cutting_record_id,allocation_id,gross_qty,waste_qty) VALUES (?,?,?,?)")) {
            s.setLong(1, cutting); s.setLong(2, allocation); s.setLong(3, gross); s.setLong(4, waste); s.executeUpdate();
        } catch (SQLException e) { throw translate(e); }
    }

    public List<CuttingConsumption> consumptions(Connection c, long cutting) throws SQLException {
        var result = new ArrayList<CuttingConsumption>();
        try (var s = c.prepareStatement("SELECT * FROM cutting_consumptions WHERE cutting_record_id=? ORDER BY id")) {
            s.setLong(1, cutting);
            try (var r = s.executeQuery()) {
                while (r.next()) result.add(new CuttingConsumption(r.getLong("id"), cutting,
                        r.getLong("allocation_id"), r.getLong("gross_qty"), r.getLong("waste_qty")));
            }
        }
        return List.copyOf(result);
    }

    public void complete(Connection c, long id, long completed, String key) throws SQLException {
        try (var s = c.prepareStatement("UPDATE cutting_records SET completed_qty=?,status='COMPLETED',operation_key=? WHERE id=?")) {
            s.setLong(1, completed); s.setString(2, key); s.setLong(3, id); s.executeUpdate();
        } catch (SQLException e) { throw translate(e); }
    }

    public void cancel(Connection c, long id) throws SQLException {
        try (var s = c.prepareStatement("UPDATE cutting_records SET status='CANCELLED' WHERE id=?")) {
            s.setLong(1, id); s.executeUpdate();
        }
    }
}
