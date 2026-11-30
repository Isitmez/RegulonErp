package com.regulon.cutting.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.cutting.domain.CuttingAllocation;
import com.regulon.cutting.domain.CuttingConsumption;
import com.regulon.cutting.domain.CuttingRecord;
import com.regulon.cutting.domain.CuttingStatus;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** SQL mapping only; the application owns the supplied transaction. */
public final class CuttingRepository {

    public long insert(Connection c, String number, long production, long planned, long actor) throws SQLException {
        return Sql.insert(c, "INSERT INTO cutting_records(cutting_number, production_order_id, planned_qty, status, created_by) VALUES (?, ?, ?, 'PLANNED', ?)",
                number, production, planned, actor);
    }

    public Optional<CuttingRecord> find(Connection c, long id) throws SQLException {
        var head = Sql.one(c, "SELECT * FROM cutting_records WHERE id=?", r -> new CuttingRecord(id, r.getString("cutting_number"),
                r.getLong("production_order_id"), r.getLong("planned_qty"), r.getLong("completed_qty"), CuttingStatus.valueOf(r.getString("status")),
                r.getString("operation_key"), r.getLong("created_by"), r.getString("created_at"), List.of(), List.of()), id);
        if (head.isEmpty()) return Optional.empty();
        var h = head.get();
        return Optional.of(new CuttingRecord(h.id(), h.cuttingNumber(), h.productionOrderId(), h.plannedQuantity(), h.completedQuantity(), h.status(),
                h.operationKey(), h.createdBy(), h.createdAt(), allocations(c, id), consumptions(c, id)));
    }

    public List<CuttingRecord> list(Connection c, long production, int limit, int offset) throws SQLException {
        var result = new ArrayList<CuttingRecord>();
        for (long id : Sql.list(c, "SELECT id FROM cutting_records WHERE production_order_id=? ORDER BY id LIMIT ? OFFSET ?", r -> r.getLong(1), production, limit, offset))
            result.add(find(c, id).orElseThrow(() -> new SQLException("Cutting record missing")));
        return List.copyOf(result);
    }

    public long plannedQuantity(Connection c, long production) throws SQLException {
        return Sql.number(c, "SELECT coalesce(sum(planned_qty), 0) FROM cutting_records WHERE production_order_id=? AND status<>'CANCELLED'", production);
    }

    public long completedQuantity(Connection c, long production) throws SQLException {
        return Sql.number(c, "SELECT coalesce(sum(completed_qty), 0) FROM cutting_records WHERE production_order_id=? AND status='COMPLETED'", production);
    }

    public boolean operationExists(Connection c, String key) throws SQLException {
        return Sql.exists(c, "SELECT 1 FROM cutting_records WHERE operation_key=?", key);
    }

    public long allocate(Connection c, long cutting, long lot, long reservation, long quantity) throws SQLException {
        return Sql.insert(c, "INSERT INTO cutting_allocations(cutting_record_id, lot_id, reservation_id, quantity) VALUES (?, ?, ?, ?)", cutting, lot, reservation, quantity);
    }

    public List<CuttingAllocation> allocations(Connection c, long cutting) throws SQLException {
        return Sql.list(c, "SELECT * FROM cutting_allocations WHERE cutting_record_id=? ORDER BY id",
                r -> new CuttingAllocation(r.getLong("id"), cutting, r.getLong("lot_id"), r.getLong("reservation_id"), r.getLong("quantity")), cutting);
    }

    public void consumption(Connection c, long cutting, long allocation, long gross, long waste) throws SQLException {
        Sql.update(c, "INSERT INTO cutting_consumptions(cutting_record_id, allocation_id, gross_qty, waste_qty) VALUES (?, ?, ?, ?)", cutting, allocation, gross, waste);
    }

    public List<CuttingConsumption> consumptions(Connection c, long cutting) throws SQLException {
        return Sql.list(c, "SELECT * FROM cutting_consumptions WHERE cutting_record_id=? ORDER BY id",
                r -> new CuttingConsumption(r.getLong("id"), cutting, r.getLong("allocation_id"), r.getLong("gross_qty"), r.getLong("waste_qty")), cutting);
    }

    public void complete(Connection c, long id, long completed, String key) throws SQLException {
        Sql.update(c, "UPDATE cutting_records SET completed_qty=?, status='COMPLETED', operation_key=? WHERE id=?", completed, key, id);
    }

    /** Records when a batch was completed (batches completed before schema 16 have no time). */
    public void completedNow(Connection c, long id) throws SQLException {
        Sql.update(c, "INSERT INTO cutting_completions(cutting_record_id) VALUES (?)", id);
    }

    public void cancel(Connection c, long id) throws SQLException {
        Sql.update(c, "UPDATE cutting_records SET status='CANCELLED' WHERE id=?", id);
    }
}
