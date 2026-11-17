package com.regulon.production.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.materials.domain.BomComponentInput;
import com.regulon.production.domain.ProductionHistory;
import com.regulon.production.domain.ProductionMaterial;
import com.regulon.production.domain.ProductionOrder;
import com.regulon.production.domain.ProductionStatus;
import com.regulon.production.domain.ProductionWip;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/** Uses the application service's connection; never begins, commits or closes a transaction. */
public final class ProductionRepository {

    public ProductionOrder insert(Connection c, String number, long line, long bom, long quantity, LocalDate start, LocalDate end, long actor) throws SQLException {
        long id = Sql.insert(c, """
                INSERT INTO production_orders(production_number, order_line_id, bom_version_id, quantity, planned_start, planned_end, status, created_by)
                VALUES (?, ?, ?, ?, ?, ?, 'PLANNED', ?)""", number, line, bom, quantity, start, end, actor);
        return find(c, id).orElseThrow(() -> new SQLException("Inserted production order missing"));
    }

    /** Freezes the BOM components at planning time so later BOM edits do not change this production. */
    public void insertSnapshot(Connection c, long production, List<BomComponentInput> components) throws SQLException {
        for (var component : components)
            Sql.update(c, "INSERT INTO production_materials(production_order_id, material_id, quantity_per_unit) VALUES (?, ?, ?)",
                    production, component.materialId(), component.quantityPerUnit());
    }

    public Optional<ProductionOrder> find(Connection c, long id) throws SQLException {
        return Sql.one(c, "SELECT * FROM production_orders WHERE id=?", ProductionRepository::map, id);
    }

    public List<ProductionOrder> list(Connection c, int limit, int offset) throws SQLException {
        return Sql.list(c, "SELECT * FROM production_orders ORDER BY id LIMIT ? OFFSET ?", ProductionRepository::map, limit, offset);
    }

    public long plannedForLine(Connection c, long line) throws SQLException {
        return Sql.number(c, "SELECT coalesce(sum(quantity), 0) FROM production_orders WHERE order_line_id=? AND status<>'CANCELLED'", line);
    }

    public List<ProductionMaterial> snapshot(Connection c, long id) throws SQLException {
        return Sql.list(c, "SELECT material_id, quantity_per_unit FROM production_materials WHERE production_order_id=? ORDER BY material_id",
                r -> new ProductionMaterial(id, r.getLong(1), r.getLong(2)), id);
    }

    public void status(Connection c, long id, ProductionStatus state) throws SQLException {
        if (Sql.update(c, "UPDATE production_orders SET status=? WHERE id=?", state, id) != 1) throw missing("Production order");
    }

    public void history(Connection c, long id, ProductionStatus from, ProductionStatus to, long actor) throws SQLException {
        Sql.update(c, "INSERT INTO production_history(production_order_id, from_status, to_status, actor_user_id) VALUES (?, ?, ?, ?)", id, from, to, actor);
    }

    public List<ProductionHistory> history(Connection c, long id) throws SQLException {
        return Sql.list(c, "SELECT * FROM production_history WHERE production_order_id=? ORDER BY id", r -> {
            String from = r.getString("from_status");
            return new ProductionHistory(r.getLong("id"), id, from == null ? null : ProductionStatus.valueOf(from),
                    ProductionStatus.valueOf(r.getString("to_status")), r.getLong("actor_user_id"), r.getString("occurred_at"));
        }, id);
    }

    /** Work in progress across the cutting, sewing and quality stages of one production order. */
    public ProductionWip wip(Connection c, ProductionOrder order) throws SQLException {
        long qualityDecided = Sql.number(c, "SELECT coalesce(sum(accepted_qty + rejected_qty), 0) FROM quality_inspections WHERE production_order_id=?", order.id());
        long cut = Sql.number(c, "SELECT coalesce(sum(completed_qty), 0) FROM cutting_records WHERE production_order_id=? AND status='COMPLETED'", order.id());
        return Sql.one(c, "SELECT coalesce(sum(received_qty), 0), coalesce(sum(completed_qty), 0), coalesce(sum(rejected_qty), 0) FROM sewing_records WHERE production_order_id=?",
                r -> new ProductionWip(order.quantity(), cut, r.getLong(1), r.getLong(2), r.getLong(3), qualityDecided, order.status() == ProductionStatus.CANCELLED),
                order.id()).orElseThrow();
    }

    private static ProductionOrder map(ResultSet r) throws SQLException {
        return new ProductionOrder(r.getLong("id"), r.getString("production_number"), r.getLong("order_line_id"),
                r.getLong("bom_version_id"), r.getLong("quantity"), LocalDate.parse(r.getString("planned_start")),
                LocalDate.parse(r.getString("planned_end")), ProductionStatus.valueOf(r.getString("status")),
                r.getLong("created_by"), r.getString("created_at"));
    }
}
