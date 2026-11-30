package com.regulon.purchasing.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.purchasing.domain.LastPrice;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Material needs of open production, stock, open purchases, last prices and expected dates. Uses the caller's connection. */
public final class PurchasePlanningRepository {

    public record Need(long materialId, long customerId, long gross, long reserved) { }

    /** Remaining BOM need of planned, preparing and cutting productions, and what their planned cutting already reserved. */
    public List<Need> needs(Connection c) throws SQLException {
        return Sql.list(c, """
                SELECT pm.material_id, o.customer_id,
                       pm.quantity_per_unit * (p.quantity - coalesce((SELECT sum(cr.completed_qty) FROM cutting_records cr
                            WHERE cr.production_order_id=p.id AND cr.status='COMPLETED'), 0)) AS gross,
                       coalesce((SELECT sum(r.remaining_qty) FROM cutting_allocations a JOIN cutting_records cr ON cr.id=a.cutting_record_id
                            JOIN stock_reservations r ON r.id=a.reservation_id JOIN stock_lots sl ON sl.id=a.lot_id
                            WHERE cr.production_order_id=p.id AND cr.status='PLANNED' AND r.status='ACTIVE' AND sl.material_id=pm.material_id), 0) AS reserved
                FROM production_materials pm JOIN production_orders p ON p.id=pm.production_order_id
                JOIN order_lines l ON l.id=p.order_line_id JOIN customer_orders o ON o.id=l.order_id
                WHERE p.status IN ('PLANNED','MATERIAL_PREPARATION','CUTTING')""",
                r -> new Need(r.getLong(1), r.getLong(2), r.getLong("gross"), r.getLong("reserved")));
    }

    /** customer id + ":" + material id for every material a customer keeps in their own warehouses. */
    public Set<String> customerSupplied(Connection c) throws SQLException {
        return new HashSet<>(Sql.list(c, "SELECT DISTINCT o.customer_id || ':' || l.material_id FROM stock_lots l JOIN warehouse_owners o ON o.warehouse_id=l.warehouse_id",
                r -> r.getString(1)));
    }

    public long available(Connection c, long materialId) throws SQLException {
        return Sql.number(c, """
                SELECT coalesce(sum(l.physical_qty - l.reserved_qty), 0) FROM stock_lots l LEFT JOIN warehouse_owners o ON o.warehouse_id=l.warehouse_id
                WHERE l.material_id=? AND o.customer_id IS NULL""", materialId);
    }

    /** Ordered but not yet received, including drafts so nothing is suggested twice. */
    public long onOrder(Connection c, long materialId) throws SQLException {
        return Sql.number(c, """
                SELECT coalesce(sum(pl.quantity - pl.received_qty), 0) FROM purchase_order_lines pl JOIN purchase_orders po ON po.id=pl.purchase_order_id
                WHERE pl.material_id=? AND po.status IN ('DRAFT','ORDERED','PARTIALLY_RECEIVED')""", materialId);
    }

    public record Material(long id, String code, String name, MaterialUnit unit) { }

    public Optional<Material> material(Connection c, long id) throws SQLException {
        return Sql.one(c, "SELECT id, code, name, unit FROM materials WHERE id=?", r -> new Material(r.getLong(1), r.getString(2), r.getString(3), MaterialUnit.valueOf(r.getString(4))), id);
    }

    public record LastPurchase(long supplierId, String supplier, String currency, Long unitPriceMinor) { }

    public Optional<LastPurchase> lastPurchase(Connection c, long materialId) throws SQLException {
        return Sql.one(c, """
                SELECT po.supplier_id, s.name, coalesce(t.currency, 'TRY'), pp.unit_price_minor FROM purchase_order_lines pl
                JOIN purchase_orders po ON po.id=pl.purchase_order_id JOIN suppliers s ON s.id=po.supplier_id
                LEFT JOIN purchase_order_terms t ON t.purchase_order_id=po.id LEFT JOIN purchase_line_prices pp ON pp.purchase_order_line_id=pl.id
                WHERE pl.material_id=? AND po.status<>'CANCELLED' ORDER BY po.id DESC, pl.id DESC LIMIT 1""",
                r -> new LastPurchase(r.getLong(1), r.getString(2), r.getString(3), Sql.nullableLong(r, "unit_price_minor")), materialId);
    }

    /** Latest priced purchase of each material from a supplier. */
    public Map<Long, LastPrice> lastPrices(Connection c, long supplierId) throws SQLException {
        var result = new LinkedHashMap<Long, LastPrice>();
        for (var price : Sql.list(c, """
                SELECT pl.material_id, coalesce(t.currency, 'TRY'), pp.unit_price_minor, po.order_number FROM purchase_order_lines pl
                JOIN purchase_orders po ON po.id=pl.purchase_order_id JOIN purchase_line_prices pp ON pp.purchase_order_line_id=pl.id
                LEFT JOIN purchase_order_terms t ON t.purchase_order_id=po.id
                WHERE po.supplier_id=? AND po.status<>'CANCELLED' ORDER BY po.id DESC, pl.id DESC""",
                r -> new LastPrice(r.getLong(1), r.getString(2), r.getLong(3), r.getString(4)), supplierId)) result.putIfAbsent(price.materialId(), price);
        return result;
    }

    /** The currency of the supplier's latest purchase order, if any. */
    public Optional<String> lastCurrency(Connection c, long supplierId) throws SQLException {
        return Sql.one(c, """
                SELECT coalesce(t.currency, 'TRY') FROM purchase_orders po LEFT JOIN purchase_order_terms t ON t.purchase_order_id=po.id
                WHERE po.supplier_id=? AND po.status<>'CANCELLED' ORDER BY po.id DESC LIMIT 1""", r -> r.getString(1), supplierId);
    }

    public void saveExpected(Connection c, long orderId, LocalDate date) throws SQLException {
        if (date == null) { Sql.update(c, "DELETE FROM purchase_order_dates WHERE purchase_order_id=?", orderId); return; }
        Sql.update(c, """
                INSERT INTO purchase_order_dates(purchase_order_id, expected_date) VALUES (?, ?)
                ON CONFLICT(purchase_order_id) DO UPDATE SET expected_date=excluded.expected_date""", orderId, date);
    }

    public Optional<LocalDate> expected(Connection c, long orderId) throws SQLException {
        return Sql.one(c, "SELECT expected_date FROM purchase_order_dates WHERE purchase_order_id=?", r -> LocalDate.parse(r.getString(1)), orderId);
    }

    public Optional<String> supplierName(Connection c, long supplierId) throws SQLException {
        return Sql.one(c, "SELECT name FROM suppliers WHERE id=?", r -> r.getString(1), supplierId);
    }
}
