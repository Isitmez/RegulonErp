package com.regulon.sewing.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.sewing.domain.SewingProgress;
import com.regulon.sewing.domain.SewingRecord;
import com.regulon.sewing.domain.SewingStatus;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/** JDBC mapping only; the application owns the shared transaction connection. */
public final class SewingRepository {
    public record CuttingSource(long id, long productionOrderId, long completedQuantity, String status) { }

    public Optional<CuttingSource> cutting(Connection c, long id) throws SQLException {
        return Sql.one(c, "SELECT id, production_order_id, completed_qty, status FROM cutting_records WHERE id=?",
                r -> new CuttingSource(r.getLong(1), r.getLong(2), r.getLong(3), r.getString(4)), id);
    }

    public long transferredFromCutting(Connection c, long cuttingId) throws SQLException {
        return Sql.number(c, "SELECT coalesce(sum(received_qty), 0) FROM sewing_records WHERE cutting_record_id=?", cuttingId);
    }

    public SewingRecord insert(Connection c, String number, long production, long cutting, long received, long actor) throws SQLException {
        long id = Sql.insert(c, """
                INSERT INTO sewing_records(sewing_number, production_order_id, cutting_record_id, received_qty, completed_qty, rejected_qty, status, created_by)
                VALUES (?, ?, ?, ?, 0, 0, 'IN_PROGRESS', ?)""", number, production, cutting, received, actor);
        return find(c, id).orElseThrow(() -> new SQLException("Inserted sewing record missing"));
    }

    public Optional<SewingRecord> find(Connection c, long id) throws SQLException {
        return Sql.one(c, "SELECT * FROM sewing_records WHERE id=?", SewingRepository::map, id);
    }

    public List<SewingRecord> list(Connection c, long production, int limit, int offset) throws SQLException {
        return Sql.list(c, "SELECT * FROM sewing_records WHERE production_order_id=? ORDER BY id LIMIT ? OFFSET ?", SewingRepository::map, production, limit, offset);
    }

    public boolean operationExists(Connection c, String key) throws SQLException {
        return Sql.exists(c, "SELECT 1 FROM sewing_progress WHERE operation_key=?", key);
    }

    public void updateProgress(Connection c, long id, long completed, long rejected, SewingStatus status) throws SQLException {
        if (Sql.update(c, "UPDATE sewing_records SET completed_qty=?, rejected_qty=?, status=? WHERE id=?", completed, rejected, status, id) != 1)
            throw missing("Sewing record");
    }

    public long progress(Connection c, String key, long record, long completed, long rejected, String reason, long actor) throws SQLException {
        return Sql.insert(c, "INSERT INTO sewing_progress(operation_key, sewing_record_id, completed_qty, rejected_qty, rejection_reason, actor_user_id) VALUES (?, ?, ?, ?, ?, ?)",
                key, record, completed, rejected, reason, actor);
    }

    public long processedForProduction(Connection c, long production) throws SQLException {
        return Sql.number(c, "SELECT coalesce(sum(completed_qty + rejected_qty), 0) FROM sewing_records WHERE production_order_id=?", production);
    }

    public long completedCuttingForProduction(Connection c, long production) throws SQLException {
        return Sql.number(c, "SELECT coalesce(sum(completed_qty), 0) FROM cutting_records WHERE production_order_id=? AND status='COMPLETED'", production);
    }

    /** Open sewing records of a cutting batch, oldest first. */
    public List<SewingRecord> openForCutting(Connection c, long cuttingId) throws SQLException {
        return Sql.list(c, "SELECT * FROM sewing_records WHERE cutting_record_id=? AND status='IN_PROGRESS' ORDER BY id", SewingRepository::map, cuttingId);
    }

    /** Whether the record's cutting batch was split into bundles (its output then comes from bundle scans). */
    public boolean bundled(Connection c, long record) throws SQLException {
        return Sql.exists(c, "SELECT 1 FROM sewing_records sr JOIN cutting_bundles b ON b.cutting_record_id=sr.cutting_record_id WHERE sr.id=?", record);
    }

    public List<SewingProgress> history(Connection c, long record) throws SQLException {
        return Sql.list(c, "SELECT * FROM sewing_progress WHERE sewing_record_id=? ORDER BY id",
                r -> new SewingProgress(r.getLong("id"), r.getString("operation_key"), record, r.getLong("completed_qty"), r.getLong("rejected_qty"),
                        r.getString("rejection_reason"), r.getLong("actor_user_id"), r.getString("occurred_at")), record);
    }

    private static SewingRecord map(ResultSet r) throws SQLException {
        return new SewingRecord(r.getLong("id"), r.getString("sewing_number"), r.getLong("production_order_id"), r.getLong("cutting_record_id"),
                r.getLong("received_qty"), r.getLong("completed_qty"), r.getLong("rejected_qty"), SewingStatus.valueOf(r.getString("status")),
                r.getLong("created_by"), r.getString("created_at"));
    }
}
