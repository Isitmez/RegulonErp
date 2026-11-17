package com.regulon.quality.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.quality.domain.FinishedStock;
import com.regulon.quality.domain.InspectionStatus;
import com.regulon.quality.domain.QualityDecision;
import com.regulon.quality.domain.QualityInspection;
import com.regulon.quality.domain.QualitySummary;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/** JDBC mapping only. Every method uses the service-owned transaction connection. */
public final class QualityRepository {
    public record SewingSource(long id, long productionOrderId, long completedQuantity, long variantId, String productionStatus) { }

    public Optional<SewingSource> sewing(Connection c, long id) throws SQLException {
        return Sql.one(c, """
                SELECT s.id, s.production_order_id, s.completed_qty, l.variant_id, p.status
                FROM sewing_records s JOIN production_orders p ON p.id=s.production_order_id
                JOIN order_lines l ON l.id=p.order_line_id WHERE s.id=?""",
                r -> new SewingSource(r.getLong(1), r.getLong(2), r.getLong(3), r.getLong(4), r.getString(5)), id);
    }

    public boolean productionExists(Connection c, long id) throws SQLException {
        return Sql.exists(c, "SELECT 1 FROM production_orders WHERE id=?", id);
    }

    public boolean warehouseExists(Connection c, long id) throws SQLException {
        return Sql.exists(c, "SELECT 1 FROM warehouses WHERE id=?", id);
    }

    public long inspectedFromSewing(Connection c, long sewingId) throws SQLException {
        return Sql.number(c, "SELECT coalesce(sum(inspected_qty), 0) FROM quality_inspections WHERE sewing_record_id=?", sewingId);
    }

    // ------------------------------------------------------------------ inspections and decisions

    public QualityInspection insert(Connection c, String number, long sewing, long production, long warehouse, long quantity, long actor) throws SQLException {
        long id = Sql.insert(c, """
                INSERT INTO quality_inspections(inspection_number, sewing_record_id, production_order_id, warehouse_id,
                    inspected_qty, accepted_qty, rejected_qty, status, created_by) VALUES (?, ?, ?, ?, ?, 0, 0, 'PENDING', ?)""",
                number, sewing, production, warehouse, quantity, actor);
        return find(c, id).orElseThrow(() -> new SQLException("Inserted quality inspection missing"));
    }

    public Optional<QualityInspection> find(Connection c, long id) throws SQLException {
        return Sql.one(c, "SELECT * FROM quality_inspections WHERE id=?", QualityRepository::map, id);
    }

    public List<QualityInspection> list(Connection c, long production, int limit, int offset) throws SQLException {
        return Sql.list(c, "SELECT * FROM quality_inspections WHERE production_order_id=? ORDER BY id LIMIT ? OFFSET ?", QualityRepository::map, production, limit, offset);
    }

    public boolean operationExists(Connection c, String key) throws SQLException {
        return Sql.exists(c, "SELECT 1 FROM quality_decisions WHERE operation_key=?", key);
    }

    public void update(Connection c, long id, long accepted, long rejected, InspectionStatus status) throws SQLException {
        if (Sql.update(c, "UPDATE quality_inspections SET accepted_qty=?, rejected_qty=?, status=? WHERE id=?", accepted, rejected, status, id) != 1)
            throw missing("Quality inspection");
    }

    public long decision(Connection c, String key, long inspection, long accepted, long rejected, String reason, long actor) throws SQLException {
        return Sql.insert(c, "INSERT INTO quality_decisions(operation_key, inspection_id, accepted_qty, rejected_qty, rejection_reason, actor_user_id) VALUES (?, ?, ?, ?, ?, ?)",
                key, inspection, accepted, rejected, reason, actor);
    }

    public List<QualityDecision> history(Connection c, long inspection) throws SQLException {
        return Sql.list(c, "SELECT * FROM quality_decisions WHERE inspection_id=? ORDER BY id",
                r -> new QualityDecision(r.getLong("id"), r.getString("operation_key"), inspection, r.getLong("accepted_qty"), r.getLong("rejected_qty"),
                        r.getString("rejection_reason"), r.getLong("actor_user_id"), r.getString("occurred_at")), inspection);
    }

    // ------------------------------------------------------------------ finished stock

    /** Adds approved pieces to the production's finished stock in that warehouse (created on first approval); returns the stock id. */
    public long addApproved(Connection c, long production, long variant, long warehouse, long quantity) throws SQLException {
        return Sql.one(c, """
                INSERT INTO finished_stock(production_order_id, variant_id, warehouse_id, approved_qty, shipped_qty)
                VALUES (?, ?, ?, ?, 0) ON CONFLICT(production_order_id, warehouse_id)
                DO UPDATE SET approved_qty=finished_stock.approved_qty+excluded.approved_qty RETURNING id""",
                r -> r.getLong(1), production, variant, warehouse, quantity).orElseThrow();
    }

    public void approvalMovement(Connection c, long decision, long stock, long quantity, long actor) throws SQLException {
        Sql.update(c, "INSERT INTO finished_goods_movements(operation_key, finished_stock_id, kind, quantity, quantity_delta, actor_user_id) VALUES (?, ?, 'APPROVAL', ?, ?, ?)",
                "QUALITY:" + decision, stock, quantity, quantity, actor);
    }

    public QualitySummary summary(Connection c, long production) throws SQLException {
        long sewing = Sql.number(c, "SELECT coalesce(sum(completed_qty), 0) FROM sewing_records WHERE production_order_id=?", production);
        return Sql.one(c, "SELECT coalesce(sum(inspected_qty), 0), coalesce(sum(accepted_qty), 0), coalesce(sum(rejected_qty), 0) FROM quality_inspections WHERE production_order_id=?",
                r -> new QualitySummary(production, sewing, r.getLong(1), r.getLong(2), r.getLong(3)), production).orElseThrow();
    }

    public List<FinishedStock> finishedStock(Connection c, long production) throws SQLException {
        return Sql.list(c, "SELECT * FROM finished_stock WHERE production_order_id=? ORDER BY id",
                r -> new FinishedStock(r.getLong("id"), production, r.getLong("variant_id"), r.getLong("warehouse_id"),
                        r.getLong("approved_qty"), r.getLong("shipped_qty")), production);
    }

    private static QualityInspection map(ResultSet r) throws SQLException {
        return new QualityInspection(r.getLong("id"), r.getString("inspection_number"), r.getLong("sewing_record_id"),
                r.getLong("production_order_id"), r.getLong("warehouse_id"), r.getLong("inspected_qty"),
                r.getLong("accepted_qty"), r.getLong("rejected_qty"), InspectionStatus.valueOf(r.getString("status")),
                r.getLong("created_by"), r.getString("created_at"));
    }
}
