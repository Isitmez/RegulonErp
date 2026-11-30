package com.regulon.production.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.materials.domain.BomComponentInput;
import com.regulon.production.domain.ProductionHistory;
import com.regulon.production.domain.ProductionMaterial;
import com.regulon.production.domain.ProductionOrder;
import com.regulon.production.domain.BoardItem;
import com.regulon.production.domain.CapacitySettings;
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

    // ------------------------------------------------------------------ planning

    public record PlanningLine(long lineId, long variantId, long productId, String sku, long quantity, long planned) { }

    public List<PlanningLine> planningLines(Connection c, long orderId) throws SQLException {
        return Sql.list(c, """
                SELECT l.id, l.variant_id, v.product_id, v.sku, l.quantity,
                       coalesce((SELECT sum(p.quantity) FROM production_orders p WHERE p.order_line_id=l.id AND p.status<>'CANCELLED'), 0)
                FROM order_lines l JOIN product_variants v ON v.id=l.variant_id WHERE l.order_id=? ORDER BY v.product_id, l.id""",
                r -> new PlanningLine(r.getLong(1), r.getLong(2), r.getLong(3), r.getString(4), r.getLong(5), r.getLong(6)), orderId);
    }

    public record LatestBom(long id, String version) { }

    /** The newest non-empty BOM version of a variant. */
    public Optional<LatestBom> latestBom(Connection c, long variantId) throws SQLException {
        return Sql.one(c, """
                SELECT b.id, b.version FROM bom_versions b WHERE b.variant_id=? AND EXISTS(SELECT 1 FROM bom_components x WHERE x.bom_version_id=b.id)
                ORDER BY b.id DESC LIMIT 1""", r -> new LatestBom(r.getLong(1), r.getString(2)), variantId);
    }

    public Optional<Long> productOfLine(Connection c, long lineId) throws SQLException {
        return Sql.one(c, "SELECT v.product_id FROM order_lines l JOIN product_variants v ON v.id=l.variant_id WHERE l.id=?", r -> r.getLong(1), lineId);
    }

    /** Total SAM of the product's sewing operations, empty without operations. */
    public Optional<Long> routingSam(Connection c, long productId) throws SQLException {
        return Sql.number(c, "SELECT COUNT(*) FROM product_operations WHERE product_id=?", productId) == 0 ? Optional.empty()
                : Optional.of(Sql.number(c, "SELECT SUM(sam_milli) FROM product_operations WHERE product_id=?", productId));
    }

    public int efficiencyBp(Connection c) throws SQLException {
        return Sql.one(c, "SELECT efficiency_bp FROM costing_settings WHERE id=1", r -> r.getInt(1)).orElse(10_000);
    }

    public CapacitySettings capacity(Connection c) throws SQLException {
        return Sql.one(c, "SELECT operators, minutes_per_day, workdays_per_week FROM production_settings WHERE id=1",
                r -> new CapacitySettings(r.getInt(1), r.getInt(2), r.getInt(3))).orElse(new CapacitySettings(12, 540, 6));
    }

    public void saveCapacity(Connection c, CapacitySettings s) throws SQLException {
        Sql.update(c, """
                INSERT INTO production_settings(id, operators, minutes_per_day, workdays_per_week) VALUES (1, ?, ?, ?)
                ON CONFLICT(id) DO UPDATE SET operators=excluded.operators, minutes_per_day=excluded.minutes_per_day, workdays_per_week=excluded.workdays_per_week""",
                s.operators(), s.minutesPerDay(), s.workdaysPerWeek());
    }

    /** Open (not cancelled) production orders with order, customer, product and due date, in planned-start order. */
    public List<BoardItem> board(Connection c) throws SQLException {
        return Sql.list(c, """
                SELECT p.*, o.id AS order_id, o.order_number, o.customer_id, cu.name AS customer, v.product_id, pr.code AS product_code, pr.name AS product_name,
                       v.sku, v.size, v.color, s.due_date
                FROM production_orders p JOIN order_lines l ON l.id=p.order_line_id JOIN customer_orders o ON o.id=l.order_id
                JOIN customers cu ON cu.id=o.customer_id JOIN product_variants v ON v.id=l.variant_id JOIN products pr ON pr.id=v.product_id
                LEFT JOIN order_schedule s ON s.order_id=o.id
                WHERE p.status<>'CANCELLED' ORDER BY p.planned_start, p.id LIMIT 500""",
                r -> new BoardItem(map(r), r.getLong("order_id"), r.getString("order_number"), r.getLong("customer_id"), r.getString("customer"), r.getLong("product_id"),
                        r.getString("product_code"), r.getString("product_name"), r.getString("sku"), r.getString("size"), r.getString("color"),
                        r.getString("due_date") == null ? null : LocalDate.parse(r.getString("due_date"))));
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
