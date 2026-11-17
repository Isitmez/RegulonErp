package com.regulon.costing.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.costing.domain.CostEstimate;
import com.regulon.costing.domain.MaterialCostLine;
import com.regulon.costing.domain.MaterialCostPosting;
import com.regulon.costing.domain.MinorMoney;
import com.regulon.costing.domain.OperationCost;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/** SQL mapping only; callers own the shared transaction. */
public final class CostRepository {
    public record ProductionInfo(long id, long quantity, String status) { }

    // ------------------------------------------------------------------ production context

    public long orderIdForProduction(Connection c, long productionId) throws SQLException {
        return Sql.one(c, "SELECT l.order_id FROM production_orders p JOIN order_lines l ON l.id=p.order_line_id WHERE p.id=?", r -> r.getLong(1), productionId)
                .orElseThrow(() -> missing("Production order"));
    }

    public Optional<ProductionInfo> production(Connection c, long id) throws SQLException {
        return Sql.one(c, "SELECT quantity, status FROM production_orders WHERE id=?", r -> new ProductionInfo(id, r.getLong(1), r.getString(2)), id);
    }

    public boolean orderExists(Connection c, long id) throws SQLException {
        return Sql.exists(c, "SELECT 1 FROM customer_orders WHERE id=?", id);
    }

    public List<Long> productionsForOrder(Connection c, long id) throws SQLException {
        return Sql.list(c, "SELECT p.id FROM production_orders p JOIN order_lines l ON l.id=p.order_line_id WHERE l.order_id=? AND p.status<>'CANCELLED' ORDER BY p.id",
                r -> r.getLong(1), id);
    }

    /** Material id → quantity per unit, from the BOM frozen at planning time. */
    public Map<Long, Long> snapshot(Connection c, long productionId) throws SQLException {
        Map<Long, Long> result = new TreeMap<>();
        for (long[] row : Sql.list(c, "SELECT material_id, quantity_per_unit FROM production_materials WHERE production_order_id=? ORDER BY material_id",
                r -> new long[] {r.getLong(1), r.getLong(2)}, productionId)) result.put(row[0], row[1]);
        return result;
    }

    public long completedCutting(Connection c, long productionId) throws SQLException {
        return Sql.number(c, "SELECT coalesce(sum(completed_qty), 0) FROM cutting_records WHERE production_order_id=? AND status='COMPLETED'", productionId);
    }

    /** Material id → gross quantity actually consumed by completed cutting (exact addition, no floating SUM). */
    public Map<Long, Long> grossConsumption(Connection c, long productionId) throws SQLException {
        Map<Long, Long> result = new TreeMap<>();
        for (long[] row : Sql.list(c, """
                SELECT l.material_id, x.gross_qty FROM cutting_consumptions x
                JOIN cutting_records c ON c.id=x.cutting_record_id
                JOIN cutting_allocations a ON a.id=x.allocation_id JOIN stock_lots l ON l.id=a.lot_id
                WHERE c.production_order_id=? AND c.status='COMPLETED' ORDER BY l.material_id, x.id""",
                r -> new long[] {r.getLong(1), r.getLong(2)}, productionId))
            if (row[1] > 0) result.merge(row[0], row[1], Math::addExact);
        return result;
    }

    // ------------------------------------------------------------------ estimates

    public CostEstimate insertEstimate(Connection c, String key, long production, long material, long operation, long actor, List<MaterialCostLine> lines) throws SQLException {
        long id = Sql.insert(c, "INSERT INTO cost_estimates(operation_key, production_order_id, material_total_minor, operation_total_minor, created_by) VALUES (?, ?, ?, ?, ?)",
                key, production, material, operation, actor);
        for (var line : lines)
            Sql.update(c, "INSERT INTO cost_estimate_materials(estimate_id, material_id, quantity, unit_cost_minor, total_minor) VALUES (?, ?, ?, ?, ?)",
                    id, line.materialId(), line.quantity(), line.unitCostMinor(), line.totalMinor());
        return estimate(c, production).orElseThrow(() -> new SQLException("Inserted estimate missing"));
    }

    public Optional<CostEstimate> estimate(Connection c, long production) throws SQLException {
        var head = Sql.one(c, "SELECT * FROM cost_estimates WHERE production_order_id=?", r -> new CostEstimate(r.getLong("id"), r.getString("operation_key"), production,
                r.getLong("material_total_minor"), r.getLong("operation_total_minor"), r.getString("currency"), r.getLong("created_by"), r.getString("created_at"), List.of()), production);
        if (head.isEmpty()) return Optional.empty();
        var h = head.get();
        return Optional.of(new CostEstimate(h.id(), h.operationKey(), production, h.materialTotalMinor(), h.operationTotalMinor(), h.currency(), h.createdBy(), h.createdAt(),
                lines(c, "SELECT material_id, quantity, unit_cost_minor, total_minor FROM cost_estimate_materials WHERE estimate_id=? ORDER BY material_id", h.id())));
    }

    // ------------------------------------------------------------------ actual material costs

    public MaterialCostPosting insertMaterialPosting(Connection c, String key, long production, long total, long actor, List<MaterialCostLine> lines) throws SQLException {
        long id = Sql.insert(c, "INSERT INTO material_cost_postings(operation_key, production_order_id, total_minor, created_by) VALUES (?, ?, ?, ?)", key, production, total, actor);
        for (var line : lines)
            Sql.update(c, "INSERT INTO material_cost_lines(posting_id, material_id, gross_qty, unit_cost_minor, total_minor) VALUES (?, ?, ?, ?, ?)",
                    id, line.materialId(), line.quantity(), line.unitCostMinor(), line.totalMinor());
        return materialPosting(c, production).orElseThrow(() -> new SQLException("Inserted material cost missing"));
    }

    public Optional<MaterialCostPosting> materialPosting(Connection c, long production) throws SQLException {
        var head = Sql.one(c, "SELECT * FROM material_cost_postings WHERE production_order_id=?", r -> new MaterialCostPosting(r.getLong("id"), r.getString("operation_key"),
                production, r.getLong("total_minor"), r.getString("currency"), r.getLong("created_by"), r.getString("created_at"), List.of()), production);
        if (head.isEmpty()) return Optional.empty();
        var h = head.get();
        return Optional.of(new MaterialCostPosting(h.id(), h.operationKey(), production, h.totalMinor(), h.currency(), h.createdBy(), h.createdAt(),
                lines(c, "SELECT material_id, gross_qty, unit_cost_minor, total_minor FROM material_cost_lines WHERE posting_id=? ORDER BY material_id", h.id())));
    }

    // ------------------------------------------------------------------ operation costs

    public OperationCost insertOperation(Connection c, String key, long production, String description, long amount, long actor) throws SQLException {
        long id = Sql.insert(c, "INSERT INTO operation_costs(operation_key, production_order_id, description, amount_minor, actor_user_id) VALUES (?, ?, ?, ?, ?)",
                key, production, description, amount, actor);
        String occurredAt = Sql.one(c, "SELECT occurred_at FROM operation_costs WHERE id=?", r -> r.getString(1), id).orElseThrow();
        return new OperationCost(id, key, production, description, amount, MinorMoney.CURRENCY, actor, occurredAt);
    }

    public List<OperationCost> operations(Connection c, long production) throws SQLException {
        return Sql.list(c, "SELECT * FROM operation_costs WHERE production_order_id=? ORDER BY id",
                r -> new OperationCost(r.getLong("id"), r.getString("operation_key"), production, r.getString("description"), r.getLong("amount_minor"),
                        r.getString("currency"), r.getLong("actor_user_id"), r.getString("occurred_at")), production);
    }

    private static List<MaterialCostLine> lines(Connection c, String sql, long parent) throws SQLException {
        return Sql.list(c, sql, r -> new MaterialCostLine(r.getLong(1), r.getLong(2), r.getLong(3), r.getLong(4)), parent);
    }
}
