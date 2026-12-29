package com.regulon.inventory.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.inventory.domain.*;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Stock overview, lots, movement history, minimum levels and stock counts. SQL only; the caller owns the transaction. */
public final class StockControlRepository {

    /** Per material: company on hand, reserved, customer-owned, lots with stock, unit cost, minimum and placed purchase quantity. */
    public record MaterialRow(long id, String code, String name, MaterialUnit unit, MaterialCategory category, long onHand, long reserved,
                              long customerOwned, int lots, Long unitCost, Long minimum, long onOrder) { }

    public List<MaterialRow> materials(Connection c) throws SQLException {
        return Sql.list(c, """
                SELECT m.id, m.code, m.name, m.unit, sp.category,
                       coalesce(sum(CASE WHEN o.customer_id IS NULL THEN l.physical_qty END), 0) AS on_hand,
                       coalesce(sum(CASE WHEN o.customer_id IS NULL THEN l.reserved_qty END), 0) AS reserved,
                       coalesce(sum(CASE WHEN o.customer_id IS NOT NULL THEN l.physical_qty END), 0) AS customer_owned,
                       count(CASE WHEN l.physical_qty > 0 THEN 1 END) AS lots, mc.unit_cost_minor, lv.min_qty,
                       (SELECT coalesce(sum(pl.quantity - pl.received_qty), 0) FROM purchase_order_lines pl JOIN purchase_orders po ON po.id=pl.purchase_order_id
                        WHERE pl.material_id=m.id AND po.status IN ('ORDERED','PARTIALLY_RECEIVED')) AS on_order
                FROM materials m LEFT JOIN stock_lots l ON l.material_id=m.id LEFT JOIN warehouse_owners o ON o.warehouse_id=l.warehouse_id
                LEFT JOIN material_specs sp ON sp.material_id=m.id LEFT JOIN material_costs mc ON mc.material_id=m.id
                LEFT JOIN material_stock_levels lv ON lv.material_id=m.id
                GROUP BY m.id, sp.category, mc.unit_cost_minor, lv.min_qty ORDER BY m.code""",
                r -> new MaterialRow(r.getLong(1), r.getString(2), r.getString(3), MaterialUnit.valueOf(r.getString(4)),
                        r.getString(5) == null ? null : MaterialCategory.valueOf(r.getString(5)), r.getLong("on_hand"), r.getLong("reserved"),
                        r.getLong("customer_owned"), r.getInt("lots"), Sql.nullableLong(r, "unit_cost_minor"), Sql.nullableLong(r, "min_qty"), r.getLong("on_order")));
    }

    public List<StockLotRow> lots(Connection c, long material) throws SQLException {
        return Sql.list(c, """
                SELECT l.id, l.lot_code, l.roll_code, coalesce(sh.shade, '') AS shade, l.warehouse_id, w.code || ' · ' || w.name AS warehouse, cu.name AS owner, l.physical_qty, l.reserved_qty,
                       (SELECT min(sm.occurred_at) FROM stock_movements sm WHERE sm.lot_id=l.id AND sm.kind='RECEIPT') AS received
                FROM stock_lots l JOIN warehouses w ON w.id=l.warehouse_id LEFT JOIN warehouse_owners o ON o.warehouse_id=l.warehouse_id
                LEFT JOIN customers cu ON cu.id=o.customer_id LEFT JOIN stock_lot_shades sh ON sh.lot_id=l.id
                WHERE l.material_id=? AND l.physical_qty > 0 ORDER BY received, l.id""",
                r -> new StockLotRow(r.getLong(1), r.getString(2), r.getString(3), r.getString("shade"), r.getLong("warehouse_id"), r.getString("warehouse"), r.getString("owner"),
                        r.getLong("physical_qty"), r.getLong("reserved_qty"), r.getString("received"), null), material);
    }

    public List<StockMovementRow> movements(Connection c, long material, int limit) throws SQLException {
        return Sql.list(c, """
                SELECT m.id, m.occurred_at, m.kind, m.physical_delta, m.reserved_delta, l.lot_code, l.roll_code, w.code, u.username, m.operation_key
                FROM stock_movements m JOIN stock_lots l ON l.id=m.lot_id JOIN warehouses w ON w.id=l.warehouse_id JOIN users u ON u.id=m.actor_user_id
                WHERE l.material_id=? ORDER BY m.id DESC LIMIT ?""",
                r -> new StockMovementRow(r.getLong(1), r.getString(2), r.getString(3), StockMovementRow.source(r.getString(10), r.getString(3)),
                        r.getLong(4), r.getLong(5), r.getString(6), r.getString(7), r.getString(8), r.getString(9), r.getString(10)), material, limit);
    }

    public boolean materialExists(Connection c, long material) throws SQLException {
        return Sql.exists(c, "SELECT 1 FROM materials WHERE id=?", material);
    }

    public Map<Long, Long> levels(Connection c) throws SQLException {
        var result = new LinkedHashMap<Long, Long>();
        for (var row : Sql.list(c, "SELECT material_id, min_qty FROM material_stock_levels ORDER BY material_id", r -> new long[]{r.getLong(1), r.getLong(2)}))
            result.put(row[0], row[1]);
        return result;
    }

    public void setLevel(Connection c, long material, Long minimum) throws SQLException {
        Sql.update(c, "DELETE FROM material_stock_levels WHERE material_id=?", material);
        if (minimum != null && minimum > 0) Sql.update(c, "INSERT INTO material_stock_levels(material_id, min_qty) VALUES (?, ?)", material, minimum);
    }

    // ------------------------------------------------------------------ counts

    public long insertCount(Connection c, String number, long warehouse, String note, long actor) throws SQLException {
        long id = Sql.insert(c, "INSERT INTO stock_counts(count_number, warehouse_id, status, note, created_by) VALUES (?, ?, 'DRAFT', ?, ?)", number, warehouse, note, actor);
        Sql.update(c, "INSERT INTO stock_count_lines(count_id, lot_id, expected_qty) SELECT ?, id, physical_qty FROM stock_lots WHERE warehouse_id=? AND physical_qty > 0",
                id, warehouse);
        return id;
    }

    public Optional<Long> openCount(Connection c, long warehouse) throws SQLException {
        return Sql.one(c, "SELECT id FROM stock_counts WHERE warehouse_id=? AND status='DRAFT'", r -> r.getLong(1), warehouse);
    }

    public Optional<StockCount> count(Connection c, long id) throws SQLException {
        var head = Sql.one(c, """
                SELECT sc.id, sc.count_number, sc.warehouse_id, w.code || ' · ' || w.name, sc.status, sc.note, sc.created_at, sc.posted_at
                FROM stock_counts sc JOIN warehouses w ON w.id=sc.warehouse_id WHERE sc.id=?""",
                r -> new StockCount(r.getLong(1), r.getString(2), r.getLong(3), r.getString(4), StockCount.Status.valueOf(r.getString(5)), r.getString(6),
                        r.getString(7), r.getString(8), List.of()), id);
        if (head.isEmpty()) return Optional.empty();
        var h = head.get();
        return Optional.of(new StockCount(h.id(), h.countNumber(), h.warehouseId(), h.warehouse(), h.status(), h.note(), h.createdAt(), h.postedAt(), lines(c, id)));
    }

    private List<StockCount.Line> lines(Connection c, long count) throws SQLException {
        return Sql.list(c, """
                SELECT x.lot_id, l.material_id, m.code, m.name, m.unit, l.lot_code, l.roll_code, x.expected_qty, x.counted_qty, l.physical_qty, l.reserved_qty,
                       CASE WHEN o.customer_id IS NULL THEN mc.unit_cost_minor END AS unit_cost
                FROM stock_count_lines x JOIN stock_lots l ON l.id=x.lot_id JOIN materials m ON m.id=l.material_id
                LEFT JOIN material_costs mc ON mc.material_id=m.id LEFT JOIN warehouse_owners o ON o.warehouse_id=l.warehouse_id
                WHERE x.count_id=? ORDER BY m.code, l.lot_code, l.roll_code""", StockControlRepository::line, count);
    }

    private static StockCount.Line line(ResultSet r) throws SQLException {
        return new StockCount.Line(r.getLong(1), r.getLong(2), r.getString(3), r.getString(4), MaterialUnit.valueOf(r.getString(5)), r.getString(6), r.getString(7),
                r.getLong(8), Sql.nullableLong(r, "counted_qty"), r.getLong(10), r.getLong(11), Sql.nullableLong(r, "unit_cost"));
    }

    public List<Long> recentCounts(Connection c, int limit) throws SQLException {
        return Sql.list(c, "SELECT id FROM stock_counts ORDER BY id DESC LIMIT ?", r -> r.getLong(1), limit);
    }

    public boolean setCounted(Connection c, long count, long lot, Long counted) throws SQLException {
        return Sql.update(c, "UPDATE stock_count_lines SET counted_qty=? WHERE count_id=? AND lot_id=?", counted, count, lot) == 1;
    }

    public void status(Connection c, long count, StockCount.Status status, Long postedBy) throws SQLException {
        if (status == StockCount.Status.POSTED)
            Sql.update(c, "UPDATE stock_counts SET status='POSTED', posted_by=?, posted_at=to_char(clock_timestamp() AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS.MS\"Z\"') WHERE id=?", postedBy, count);
        else Sql.update(c, "UPDATE stock_counts SET status=? WHERE id=?", status, count);
    }
}
